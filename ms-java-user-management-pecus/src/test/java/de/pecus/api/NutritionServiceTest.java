package de.pecus.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import de.pecus.api.services.nutrition.NutritionService;
import de.pecus.api.services.nutrition.UpstreamException;
import de.pecus.api.services.nutrition.UpstreamHttp;

/** USDA lookup, with the HTTP layer faked. */
class NutritionServiceTest {

    /** Records requests and answers with a fixed status and body. */
    static class FakeHttp implements UpstreamHttp {
        final List<String> urls = new ArrayList<>();
        int status = 200;
        String body = "{}";

        @Override
        public Result get(String url) {
            urls.add(url);
            return new Result(status, body);
        }
    }

    private static String food(String description, double kcal, double fat, Double sodium) {
        return "{\"description\":\"" + description + "\",\"foodNutrients\":["
                + "{\"nutrientName\":\"Energy\",\"value\":" + kcal + "},"
                + "{\"nutrientName\":\"Carbohydrate, by difference\",\"value\":20},"
                + "{\"nutrientName\":\"Total lipid (fat)\",\"value\":" + fat + "},"
                + "{\"nutrientName\":\"Protein\",\"value\":25}"
                + (sodium == null ? "" : ",{\"nutrientName\":\"Sodium, Na\",\"value\":" + sodium + "}")
                + "]}";
    }

    @Test
    void usdaUsesTheMedianOfAllExactBrandedMatches() throws Exception {
        FakeHttp http = new FakeHttp();
        http.body = "{\"foods\":[" + food("PRETZELS", 571, 39.3, 1390.0) + ","
                + food("PRETZEL STICKS", 600, 50, 400.0) + ","
                + food("Pretzels", 567, 49.2, 18.0) + ","
                + food("PRETZELS", 585, 46.4, 384.0) + "]}";
        NutritionService service = new NutritionService(http, "usda-key");

        Map<String, Object> data = service.lookupUsda("pretzels");

        assertEquals("PRETZELS", data.get("name"));
        assertEquals(571.0, data.get("kcal"));
        assertEquals(46.4, data.get("fat"));
        assertEquals(20.0, data.get("carbs"));
        assertEquals(25.0, data.get("protein"));
        assertEquals(384.0, data.get("sodium"));
        assertEquals("100g", data.get("per"));
        String url = http.urls.get(0);
        assertTrue(url.startsWith("https://api.nal.usda.gov/fdc/v1/foods/search?"), url);
        assertTrue(url.contains("query=pretzels") && url.contains("dataType=Branded")
                && url.contains("pageSize=25") && url.contains("api_key=usda-key"), url);
    }

    @Test
    void usdaMedianOfAnEvenNumberAveragesTheMiddleValuesAndSkipsMissingOnes() throws Exception {
        FakeHttp http = new FakeHttp();
        http.body = "{\"foods\":[" + food("SALT", 0, 0, 38000.0) + "," + food("SALT", 0, 0, 39000.0) + ","
                + food("SALT", 0, 0, null) + "]}";
        Map<String, Object> data = new NutritionService(http, "k").lookupUsda("Salt");
        assertEquals(38500.0, data.get("sodium"));
    }

    @Test
    void usdaReturnsNothingForPartialMatchesShortNamesOrMissingKey() throws Exception {
        FakeHttp http = new FakeHttp();
        http.body = "{\"foods\":[" + food("SUGAR SUBSTITUTE", 10, 0, 0.0) + "]}";
        assertNull(new NutritionService(http, "k").lookupUsda("sugar"));
        assertNull(new NutritionService(http, "k").lookupUsda("ab"));
        assertTrue(!new NutritionService(http, "").hasUsdaKey());
    }

    @Test
    void usdaQueryIsUrlEncoded() throws Exception {
        FakeHttp http = new FakeHttp();
        http.body = "{\"foods\":[]}";
        new NutritionService(http, "k").lookupUsda("Crème fraîche & M&M's");
        assertTrue(http.urls.get(0).contains("query=Cr%C3%A8me+fra%C3%AEche+%26+M%26M%27s"), http.urls.get(0));
    }

    @Test
    void upstreamErrorsAreReportedWithoutTheKey() {
        FakeHttp http = new FakeHttp();
        http.status = 429;
        UpstreamException e = assertThrows(UpstreamException.class,
                () -> new NutritionService(http, "secret-key").lookupUsda("sugar"));
        assertEquals(429, e.getStatus());
        assertTrue(!e.getMessage().contains("secret-key"));
    }

    /** Answers the branded search with nothing and the generic one with {@code foods}. */
    private static NutritionService genericFoods(List<String> urls, String... foods) {
        return new NutritionService(url -> {
            urls.add(url);
            return new UpstreamHttp.Result(200, url.contains("dataType=Branded")
                    ? "{\"foods\":[]}" : "{\"foods\":[" + String.join(",", foods) + "]}");
        }, "k");
    }

    @Test
    void genericFoodsAreUsedWhenNoBrandedFoodHasTheName() throws Exception {
        List<String> urls = new ArrayList<>();
        String palm = "{\"description\":\"Oil, palm\",\"foodNutrients\":["
                + "{\"nutrientName\":\"Energy\",\"unitName\":\"kJ\",\"value\":3699},"
                + "{\"nutrientName\":\"Energy\",\"unitName\":\"KCAL\",\"value\":884},"
                + "{\"nutrientName\":\"Total lipid (fat)\",\"unitName\":\"G\",\"value\":100}]}";
        NutritionService service = genericFoods(urls, food("Oil, palm kernel", 862, 100, 0.0), palm);

        Map<String, Object> data = service.lookupUsda("palm oil");

        assertEquals("Oil, palm", data.get("name"));
        assertEquals(884.0, data.get("kcal"));
        assertEquals(100.0, data.get("fat"));
        assertEquals(2, urls.size());
        assertTrue(urls.get(1).contains("dataType=SR+Legacy"), urls.get(1));
        service.lookupUsda("Palm Oil");
        assertEquals(2, urls.size(), "answered from the cache");
    }

    @Test
    void genericNamesMatchOnlyTheSameFood() throws Exception {
        String[][] same = {{"plums", "Plums, raw"}, {"egg white", "Egg, white, raw, fresh"},
                {"high fructose corn syrup", "Syrups, corn, high-fructose"}, {"saffron", "Spices, saffron"},
                {"blueberries", "Blueberry, raw"}};
        String[][] different = {{"chicken", "Fat, chicken"}, {"tomato", "Tomato powder"},
                {"cabbage", "Cabbage, red, raw"}, {"milk", "Milk, whole"}, {"raw", "Fresh"}};
        for (String[] pair : same) {
            assertEquals(pair[1], genericFoods(new ArrayList<>(), food(pair[1], 1, 1, 1.0))
                    .lookupUsda(pair[0]).get("name"));
        }
        for (String[] pair : different) {
            assertNull(genericFoods(new ArrayList<>(), food(pair[1], 1, 1, 1.0)).lookupUsda(pair[0]), pair[0]);
        }
    }

    @Test
    void commonIngredientsAreSearchedByTheirUsdaName() throws Exception {
        List<String> urls = new ArrayList<>();
        NutritionService service = genericFoods(urls, food("Spices, cumin, blend", 1, 1, 1.0),
                food("Spices, cumin seed", 375, 22.3, 168.0));

        assertEquals("Spices, cumin seed", service.lookupUsda("Cumin").get("name"));
        assertEquals(1, urls.size(), "branded foods are not asked");
        assertTrue(urls.get(0).contains("query=Spices%2C+cumin+seed&")
                && urls.get(0).contains("dataType=SR+Legacy"), urls.get(0));
        assertNull(genericFoods(new ArrayList<>(), food("Potato flour", 357, 0, 1.0)).lookupUsda("potato"));
    }

    @Test
    void pureSubstancesNeedNoRequest() throws Exception {
        FakeHttp http = new FakeHttp();
        NutritionService service = new NutritionService(http, "k");

        assertEquals(400.0, service.lookupUsda(" Dextrose ").get("kcal"));
        assertEquals(0.0, service.lookupUsda("Water").get("kcal"));
        assertEquals(240.0, service.lookupUsda("sorbitol").get("kcal"));
        assertEquals(43380.0, service.lookupUsda("sodium carbonate").get("sodium"));
        Map<String, Object> acid = service.lookupUsda("citric acid");
        assertEquals(300.0, acid.get("kcal"));
        assertTrue(acid.containsKey("carbs") && acid.get("carbs") == null, "unknown, not zero");
        assertTrue(http.urls.isEmpty());
    }

    @Test
    void someIngredientsAreSearchedByTheirBrandedName() throws Exception {
        FakeHttp http = new FakeHttp();
        http.body = "{\"foods\":[" + food("OAT MILK CHOCOLATE", 500, 30, 1.0) + "," + food("OATMILK", 50, 2, 42.0) + "]}";
        assertEquals("OATMILK", new NutritionService(http, "k").lookupUsda("Oat milk").get("name"));
        assertTrue(http.urls.get(0).contains("query=oatmilk&"), http.urls.get(0));
        assertEquals(1, http.urls.size());
    }
}
