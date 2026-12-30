package de.pecus.api.services.nutrition;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import de.pecus.api.limits.FixedWindowLimiter;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Nutrition facts (USDA FoodData Central) for the web app's nutrition dialog.
 * The USDA key stays on the server (env USDA_API_KEY); the browser only calls
 * this API.
 *
 * Same behaviour as the app's Python implementation
 * (HackTheSnack: hts_lib/backend/nutrition_service.py).
 */
@Service
public class NutritionService {

    static final String USDA_SEARCH_URL = "https://api.nal.usda.gov/fdc/v1/foods/search";
    /** How many USDA search hits are checked for an exact name match. */
    static final int USDA_PAGE_SIZE = 25;
    /** The same for generic foods, where many longer names contain the searched one. */
    static final int USDA_GENERIC_PAGE_SIZE = 50;
    static final int USDA_CACHE_SIZE = 1000;
    static final Duration USDA_CACHE_TTL = Duration.ofHours(24);
    /** USDA allows 1,000 requests an hour per key; stay below that. */
    static final int DEFAULT_UPSTREAM_PER_HOUR = 900;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final UpstreamHttp http;
    private final String usdaApiKey;
    private final Clock clock;
    private final FixedWindowLimiter upstreamBudget;

    /** A cached USDA answer; {@code data} is null when there was no match. */
    private static final class Cached {
        private final Map<String, Object> data;
        private final long expires;

        private Cached(Map<String, Object> data, long expires) {
            this.data = data;
            this.expires = expires;
        }
    }

    private final Map<String, Cached> usdaCache = Collections.synchronizedMap(
            new LinkedHashMap<String, Cached>(16, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Cached> eldest) {
                    return size() > USDA_CACHE_SIZE;
                }
            });

    public NutritionService(UpstreamHttp http, String usdaApiKey) {
        this(http, usdaApiKey, DEFAULT_UPSTREAM_PER_HOUR, Clock.systemUTC());
    }

    @Autowired
    public NutritionService(UpstreamHttp http,
                            @Value("${app.nutrition.usda-api-key:}") String usdaApiKey,
                            @Value("${app.limits.upstream-per-hour:900}") int upstreamPerHour) {
        this(http, usdaApiKey, upstreamPerHour, Clock.systemUTC());
    }

    public NutritionService(UpstreamHttp http, String usdaApiKey, int upstreamPerHour, Clock clock) {
        this.clock = clock;
        this.upstreamBudget = new FixedWindowLimiter(upstreamPerHour, Duration.ofHours(1).toMillis(), clock);
        this.http = http;
        this.usdaApiKey = usdaApiKey == null ? "" : usdaApiKey.trim();
    }

    public boolean hasUsdaKey() {
        return !usdaApiKey.isEmpty();
    }

    /**
     * Nutrition facts per 100 g, or null if USDA has no food of this name.
     *
     * Common ingredients have a generic food chosen by hand ({@link FoodNames}). For
     * others, branded foods must have exactly this name (ignoring case). If there is none,
     * the generic foods are searched, whose names are written differently
     * ("Oil, palm", "Bananas, raw"). Both rules are strict,
     * so a vague query never returns data for a different food. Every value is the
     * median over all matches, so one unusual product does not decide the result.
     *
     * @return {name, kcal, carbs, fat, protein, sodium (mg), per}
     */
    public Map<String, Object> lookupUsda(String ingredientName) throws UpstreamException {
        String query = ingredientName == null ? "" : ingredientName.trim();
        String searched = query.toLowerCase(Locale.ROOT);
        if (!hasUsdaKey() || searched.length() < 3) {
            return null;
        }

        Map<String, Object> pure = PureSubstances.find(searched);
        if (pure != null) {
            return pure;
        }

        Cached cached = usdaCache.get(searched);
        if (cached != null && clock.millis() < cached.expires) {
            return cached.data;
        }
        Map<String, Object> data = searchUsda(query);
        usdaCache.put(searched, new Cached(data, clock.millis() + USDA_CACHE_TTL.toMillis()));
        return data;
    }

    private Map<String, Object> searchUsda(String query) throws UpstreamException {
        boolean listed = FoodNames.hasUsdaName(query);
        List<JsonNode> matches = listed ? genericFoods(query) : List.of();
        if (matches.isEmpty()) {
            String brandedName = FoodNames.brandedName(query);
            matches = search(brandedName, "Branded", USDA_PAGE_SIZE,
                    description -> description.trim().equalsIgnoreCase(brandedName));
        }
        if (matches.isEmpty() && !listed) {
            matches = genericFoods(query);
        }
        if (matches.isEmpty()) {
            return null;
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", matches.get(0).path("description").asString(""));
        data.put("kcal", median(matches, "Energy"));
        data.put("carbs", median(matches, "Carbohydrate, by difference"));
        data.put("fat", median(matches, "Total lipid (fat)"));
        data.put("protein", median(matches, "Protein"));
        data.put("sodium", median(matches, "Sodium, Na"));
        data.put("per", "100g");
        return data;
    }

    // ------------------------------------------------------------------ helpers

    private List<JsonNode> genericFoods(String query) throws UpstreamException {
        String usdaName = FoodNames.usdaName(query);
        return search(usdaName, "SR Legacy", USDA_GENERIC_PAGE_SIZE,
                description -> FoodNames.sameFood(usdaName, description));
    }

    private List<JsonNode> search(String query, String dataType, int pageSize, Predicate<String> accepts)
            throws UpstreamException {
        String url = USDA_SEARCH_URL
                + "?query=" + encode(query)
                + "&api_key=" + encode(usdaApiKey)
                + "&pageSize=" + pageSize
                + "&dataType=" + encode(dataType);
        List<JsonNode> matches = new ArrayList<>();
        for (JsonNode food : request("USDA", () -> http.get(url)).path("foods")) {
            if (accepts.test(food.path("description").asString(""))) {
                matches.add(food);
            }
        }
        return matches;
    }

    private interface Call {
        UpstreamHttp.Result run() throws IOException;
    }

    private JsonNode request(String service, Call call) throws UpstreamException {
        long retryAfter = upstreamBudget.tryAcquire("upstream");
        if (retryAfter > 0) {
            throw new UpstreamBudgetException(retryAfter);
        }
        UpstreamHttp.Result result;
        try {
            result = call.run();
        } catch (IOException | RuntimeException e) {
            throw new UpstreamException(service, 0);
        }
        if (result.status() >= 400) {
            throw new UpstreamException(service, result.status());
        }
        try {
            return JSON.readTree(result.body() == null ? "{}" : result.body());
        } catch (JacksonException e) {
            throw new UpstreamException(service, 0);
        }
    }

    /** Median of a nutrient over the matching foods (missing values skipped; null if none has it). */
    private static Double median(List<JsonNode> foods, String nutrientName) {
        List<Double> values = new ArrayList<>();
        for (JsonNode food : foods) {
            for (JsonNode nutrient : food.path("foodNutrients")) {
                if (nutrientName.equals(nutrient.path("nutrientName").asString("")) && nutrient.hasNonNull("value")
                        // Generic foods list their energy in kcal and in kJ.
                        && !"KJ".equalsIgnoreCase(nutrient.path("unitName").asString(""))) {
                    values.add(nutrient.path("value").asDouble(0.0));
                    break;
                }
            }
        }
        if (values.isEmpty()) {
            return null;
        }
        Collections.sort(values);
        int n = values.size();
        return n % 2 == 1 ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2.0;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
