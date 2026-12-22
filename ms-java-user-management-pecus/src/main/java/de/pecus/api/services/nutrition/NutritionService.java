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

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import de.pecus.api.limits.FixedWindowLimiter;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Nutrition facts (USDA FoodData Central) and German → English translation for the
 * web app's nutrition dialog. Translation uses the free MyMemory API, which needs
 * no key, account or card. The USDA key stays on the server (env USDA_API_KEY);
 * the browser only calls this API.
 *
 * Same behaviour as the app's Python implementation
 * (HackTheSnack: hts_lib/backend/nutrition_service.py).
 */
@Service
public class NutritionService {

    static final String USDA_SEARCH_URL = "https://api.nal.usda.gov/fdc/v1/foods/search";
    static final String MYMEMORY_URL = "https://api.mymemory.translated.net/get";
    /**
     * Prefixed to German input for MyMemory: with this context it answers with machine
     * translation instead of noisy translation-memory matches ("Zucker" → "Sugars").
     */
    static final String GERMAN_CONTEXT = "Zutat: ";
    /** Translated ingredient names kept in memory, so repeated names cost no quota. */
    static final int TRANSLATION_CACHE_SIZE = 1000;
    /** How many USDA search hits are checked for an exact name match. */
    static final int USDA_PAGE_SIZE = 25;
    static final int USDA_CACHE_SIZE = 1000;
    static final Duration USDA_CACHE_TTL = Duration.ofHours(24);
    /** USDA allows 1,000 requests an hour per key; stay below that. */
    static final int DEFAULT_UPSTREAM_PER_HOUR = 900;

    private static final ObjectMapper JSON = new ObjectMapper();

    private final UpstreamHttp http;
    private final String usdaApiKey;
    private final String myMemoryEmail;
    private final Map<String, String> translationCache = Collections.synchronizedMap(
            new LinkedHashMap<String, String>(16, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override
                protected boolean removeEldestEntry(Map.Entry<String, String> eldest) {
                    return size() > TRANSLATION_CACHE_SIZE;
                }
            });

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

    public NutritionService(UpstreamHttp http, String usdaApiKey, String myMemoryEmail) {
        this(http, usdaApiKey, myMemoryEmail, DEFAULT_UPSTREAM_PER_HOUR, Clock.systemUTC());
    }

    @Autowired
    public NutritionService(UpstreamHttp http,
                            @Value("${app.nutrition.usda-api-key:}") String usdaApiKey,
                            @Value("${app.nutrition.mymemory-email:}") String myMemoryEmail,
                            @Value("${app.limits.upstream-per-hour:900}") int upstreamPerHour) {
        this(http, usdaApiKey, myMemoryEmail, upstreamPerHour, Clock.systemUTC());
    }

    public NutritionService(UpstreamHttp http, String usdaApiKey, String myMemoryEmail,
                            int upstreamPerHour, Clock clock) {
        this.clock = clock;
        this.upstreamBudget = new FixedWindowLimiter(upstreamPerHour, Duration.ofHours(1).toMillis(), clock);
        this.http = http;
        this.usdaApiKey = usdaApiKey == null ? "" : usdaApiKey.trim();
        this.myMemoryEmail = myMemoryEmail == null ? "" : myMemoryEmail.trim();
    }

    public boolean hasUsdaKey() {
        return !usdaApiKey.isEmpty();
    }

    /**
     * Nutrition facts per 100 g, or null if no branded USDA food has exactly this name.
     *
     * Only exact (case-insensitive) name matches are accepted, so a vague query
     * never returns data for a different food. Every value is the median over
     * all exact matches, so one unusual product does not decide the result.
     *
     * @return {name, kcal, carbs, fat, protein, sodium (mg), per}
     */
    public Map<String, Object> lookupUsda(String ingredientName) throws UpstreamException {
        String query = ingredientName == null ? "" : ingredientName.trim();
        String searched = query.toLowerCase(Locale.ROOT);
        if (!hasUsdaKey() || searched.length() < 3) {
            return null;
        }

        Cached cached = usdaCache.get(searched);
        if (cached != null && clock.millis() < cached.expires) {
            return cached.data;
        }
        Map<String, Object> data = searchUsda(query, searched);
        usdaCache.put(searched, new Cached(data, clock.millis() + USDA_CACHE_TTL.toMillis()));
        return data;
    }

    private Map<String, Object> searchUsda(String query, String searched) throws UpstreamException {
        String url = USDA_SEARCH_URL
                + "?query=" + encode(query)
                + "&api_key=" + encode(usdaApiKey)
                + "&pageSize=" + USDA_PAGE_SIZE
                + "&dataType=Branded";
        JsonNode foods = request("USDA", () -> http.get(url)).path("foods");

        List<JsonNode> matches = new ArrayList<>();
        for (JsonNode food : foods) {
            if (food.path("description").asText("").trim().toLowerCase(Locale.ROOT).equals(searched)) {
                matches.add(food);
            }
        }
        if (matches.isEmpty()) {
            return null;
        }

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", matches.get(0).path("description").asText());
        data.put("kcal", median(matches, "Energy"));
        data.put("carbs", median(matches, "Carbohydrate, by difference"));
        data.put("fat", median(matches, "Total lipid (fat)"));
        data.put("protein", median(matches, "Protein"));
        data.put("sodium", median(matches, "Sodium, Na"));
        data.put("per", "100g");
        return data;
    }

    /**
     * Translates text with MyMemory (no key; 5,000 characters a day per server IP,
     * 50,000 with MYMEMORY_EMAIL); returns it unchanged without text. Language codes
     * are case-insensitive (DE / EN). Results are cached, so each ingredient name is
     * translated only once.
     */
    public String translate(String text, String sourceLang, String targetLang) throws UpstreamException {
        if (text == null || text.trim().isEmpty()) {
            return text;
        }
        String from = sourceLang.trim().toLowerCase(Locale.ROOT);
        String to = targetLang.trim().toLowerCase(Locale.ROOT);
        String cacheKey = from + "|" + to + "|" + text.trim();
        String cached = translationCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        String translated = translateWithMyMemory(text.trim(), from, to);
        translationCache.put(cacheKey, translated);
        return translated;
    }

    /** German input gets {@link #GERMAN_CONTEXT}, which is cut from the answer again. */
    private String translateWithMyMemory(String text, String from, String to) throws UpstreamException {
        boolean withContext = "de".equals(from);
        String url = MYMEMORY_URL
                + "?q=" + encode(withContext ? GERMAN_CONTEXT + text : text)
                + "&langpair=" + encode(from + "|" + to)
                + (myMemoryEmail.isEmpty() ? "" : "&de=" + encode(myMemoryEmail));
        JsonNode body = request("MyMemory", () -> http.get(url));

        // An exhausted daily quota still answers HTTP 200, with a warning as "translation".
        int status = body.path("responseStatus").asInt(0);
        if (status != 200 || body.path("quotaFinished").asBoolean(false)) {
            throw new UpstreamException("MyMemory", status);
        }
        String translated = body.path("responseData").path("translatedText").asText("").trim();
        int colon = translated.indexOf(':');
        if (withContext && colon >= 0) {
            translated = translated.substring(colon + 1).trim();
        }
        return translated.isEmpty() ? text : translated;
    }

    // ------------------------------------------------------------------ helpers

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
        } catch (IOException e) {
            throw new UpstreamException(service, 0);
        }
    }

    /** Median of a nutrient over the matching foods (missing values skipped; 0 if none). */
    private static double median(List<JsonNode> foods, String nutrientName) {
        List<Double> values = new ArrayList<>();
        for (JsonNode food : foods) {
            for (JsonNode nutrient : food.path("foodNutrients")) {
                if (nutrientName.equals(nutrient.path("nutrientName").asText()) && nutrient.hasNonNull("value")) {
                    values.add(nutrient.path("value").asDouble());
                    break;
                }
            }
        }
        if (values.isEmpty()) {
            return 0.0;
        }
        Collections.sort(values);
        int n = values.size();
        return n % 2 == 1 ? values.get(n / 2) : (values.get(n / 2 - 1) + values.get(n / 2)) / 2.0;
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }
}
