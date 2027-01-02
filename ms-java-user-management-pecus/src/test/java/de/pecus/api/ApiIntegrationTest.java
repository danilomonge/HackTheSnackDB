package de.pecus.api;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.MockMvcBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import de.pecus.api.services.nutrition.NutritionService;
import de.pecus.api.services.nutrition.ProductNutrition;
import de.pecus.api.services.nutrition.UpstreamHttp;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * End-to-end tests of the REST API against a real PostgreSQL created from
 * src/main/resources/db/schema.sql (the same script applied to Supabase).
 * The requests mirror what the HackTheSnack frontend sends.
 */
@SpringBootTest
@AutoConfigureMockMvc
@Testcontainers
@Import(ApiIntegrationTest.LoggedIn.class)
class ApiIntegrationTest {

    /** Every request is sent by the user that {@link #cleanDatabase} logs in. */
    private static final String TOKEN = "integration-test-token";

    @TestConfiguration
    static class LoggedIn {
        @Bean
        MockMvcBuilderCustomizer authorization() {
            return builder -> builder.defaultRequest(get("/").header("Authorization", "Bearer " + TOKEN));
        }
    }


    @Container
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:15-alpine")
            .withInitScript("db/schema.sql");

    @DynamicPropertySource
    static void datasource(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbc;

    private final ObjectMapper json = new ObjectMapper();

    @BeforeEach
    void cleanDatabase() {
        jdbc.execute("TRUNCATE product_nutrition, product_details, result_item, evaluation, recipe, product, substance, app_session, app_user "
                + "RESTART IDENTITY CASCADE");
        long user = jdbc.queryForObject("INSERT INTO app_user (dx_username, dx_password_hash) "
                + "VALUES ('tester', 'unused') RETURNING pk_id", Long.class);
        jdbc.update("INSERT INTO app_session VALUES (encode(sha256(?::bytea), 'hex'), ?, now() + interval '1 day')",
                TOKEN, user);
    }

    // ------------------------------------------------------------------ helpers

    private JsonNode call(org.springframework.test.web.servlet.RequestBuilder request, int expectedStatus) throws Exception {
        MvcResult result = mvc.perform(request).andExpect(status().is(expectedStatus)).andReturn();
        String body = result.getResponse().getContentAsString();
        return body.isEmpty() ? null : json.readTree(body);
    }

    private long createIngredient(String name) throws Exception {
        return call(post("/ingredient").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"description\":\"" + name + "\"}"), 201).get("data").asLong();
    }

    private long createProduct(String name) throws Exception {
        return call(post("/product").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"" + name + "\",\"descripcion\":\"" + name + "\",\"idBrand\":1,\"idCategory\":1,\"idSubCategory\":1}"), 201)
                .get("data").asLong();
    }

    private long associate(long productId, long ingredientId) throws Exception {
        return call(post("/recipe").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + productId + ",\"idIngredient\":" + ingredientId + "}"), 201).get("data").asLong();
    }

    // -------------------------------------------------------------------- tests

    @Test
    void emptyListsAreSuccessfulAndEmpty() throws Exception {
        mvc.perform(get("/product/list?page=1&size=1&name="))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.success", is(true)))
                .andExpect(jsonPath("$.data", hasSize(0)));
        mvc.perform(get("/ingredient/list?page=1&size=500&name="))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data", hasSize(0)));
    }

    @Test
    void namesLongerThanTwentyCharactersAreKeptAndFindable() throws Exception {
        createIngredient("Partially hydrogenated soybean oil");
        mvc.perform(get("/ingredient/detail").param("name", "PARTIALLY HYDROGENATED SOYBEAN OIL"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("PARTIALLY HYDROGENATED SOYBEAN OIL")));

        long productId = createProduct("Chocolate Hazelnut Spread Deluxe");
        mvc.perform(get("/product/detail").param("name", "CHOCOLATE HAZELNUT SPREAD DELUXE"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is((int) productId)))
                .andExpect(jsonPath("$.data.idBrand", is(1)));
    }

    @Test
    void detailLookupByNameIgnoresCaseAndSurroundingSpaces() throws Exception {
        long ingredientId = createIngredient("Crème fraîche");
        mvc.perform(get("/ingredient/detail").param("name", "  crème Fraîche "))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is((int) ingredientId)))
                .andExpect(jsonPath("$.data.name", is("CRÈME FRAÎCHE")));

        long productId = createProduct("M&M's Peanut");
        mvc.perform(get("/product/detail").param("name", "m&m's peanut"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.id", is((int) productId)));
    }

    @Test
    void duplicatesAreRejectedWithBadRequest() throws Exception {
        createIngredient("Sugar");
        mvc.perform(post("/ingredient").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"sugar\",\"description\":\"sugar\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].key", is("DUPLICATED_ERROR")));

        createProduct("Peanut Butter");
        mvc.perform(post("/product").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Peanut Butter\",\"descripcion\":\"x\",\"idBrand\":1,\"idCategory\":1,\"idSubCategory\":1}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void productIdsAreGeneratedSequentially() throws Exception {
        long first = createProduct("First");
        long second = createProduct("Second");
        org.junit.jupiter.api.Assertions.assertTrue(first > 0 && second == first + 1);
    }

    @Test
    void removedRoutesNoLongerChangeAnything() throws Exception {
        long product = createProduct("Granola Bar");
        long ingredient = createIngredient("Oats");
        mvc.perform(delete("/product/" + product)).andExpect(status().is4xxClientError());
        mvc.perform(put("/product/" + product).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"x\"}"))
                .andExpect(status().is4xxClientError());
        mvc.perform(delete("/ingredient/" + ingredient)).andExpect(status().is4xxClientError());
        mvc.perform(get("/brand/list")).andExpect(status().isNotFound());
        mvc.perform(get("/product/detail?id=" + product)).andExpect(jsonPath("$.data.name", is("GRANOLA BAR")));
    }

    @Test
    void searchIgnoresAccentsOnBothSides() throws Exception {
        createIngredient("Caf\u00e9");
        createIngredient("M\u00fcsli");
        for (String term : new String[] {"caf\u00e9", "CAF\u00c9", "cafe"}) {
            mvc.perform(get("/ingredient/list").param("name", term))
                    .andExpect(jsonPath("$.data[*].name", contains("CAF\u00c9")));
        }
        mvc.perform(get("/ingredient/list").param("name", "m\u00fcsli").param("orderBy", "name"))
                .andExpect(jsonPath("$.data", hasSize(1)));
    }

    @Test
    void longNamesThatGrowWhenUpperCasedAreTruncated() throws Exception {
        createIngredient("\u00df".repeat(100));
    }

    @Test
    void recipeListContainsIngredientNamesInInsertionOrder() throws Exception {
        long product = createProduct("Peanut Butter");
        long peanuts = createIngredient("Peanuts");
        long salt = createIngredient("Salt");
        associate(product, peanuts);
        associate(product, salt);

        mvc.perform(get("/recipe/list?page=1&size=10&orderBy&orderType&id=" + product))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].nameIngredient", contains("PEANUTS", "SALT")))
                .andExpect(jsonPath("$.data[*].idIngredient", contains((int) peanuts, (int) salt)));
    }

    @Test
    void recipeListFollowsTheLabelOrderOfTheLatestSavedEvaluation() throws Exception {
        long product = createProduct("Granola");
        long oats = createIngredient("Oats");
        long honey = createIngredient("Honey");
        long salt = createIngredient("Salt");
        long rOats = associate(product, oats);
        long rHoney = associate(product, honey);
        long rSalt = associate(product, salt);
        saveEvaluation(product, new long[][] {{rOats, oats}, {rHoney, honey}, {rSalt, salt}});

        // Saved again with a new ingredient inserted in the middle of the label
        // and honey moved behind it: the new association gets the highest id.
        long almonds = createIngredient("Almonds");
        long rAlmonds = associate(product, almonds);
        saveEvaluation(product, new long[][] {{rOats, oats}, {rAlmonds, almonds}, {rHoney, honey}, {rSalt, salt}});

        mvc.perform(get("/recipe/list?id=" + product))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].nameIngredient", contains("OATS", "ALMONDS", "HONEY", "SALT")));

        // Ingredients associated after the latest evaluation follow in insertion order.
        long sugar = createIngredient("Sugar");
        associate(product, sugar);
        mvc.perform(get("/recipe/list?id=" + product))
                .andExpect(jsonPath("$.data[*].nameIngredient", contains("OATS", "ALMONDS", "HONEY", "SALT", "SUGAR")));
    }

    private void saveEvaluation(long product, long[][] recipeAndIngredient) throws Exception {
        StringBuilder items = new StringBuilder();
        for (long[] pair : recipeAndIngredient) {
            if (items.length() > 0) items.append(',');
            items.append("{\"recipeId\":").append(pair[0]).append(",\"ingredientId\":").append(pair[1])
                 .append(",\"ingredientMeanPercentage\":10,\"ingredientStdPercentage\":1}");
        }
        call(post("/evaluation").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"resultList\":[" + items + "]}"), 201);
    }

    @Test
    void duplicateAssociationReturns400AndDetailReturnsTheRecipe() throws Exception {
        long product = createProduct("Peanut Butter");
        long peanuts = createIngredient("Peanuts");
        long recipeId = associate(product, peanuts);

        mvc.perform(post("/recipe").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"idIngredient\":" + peanuts + "}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].key", is("DUPLICATED_ERROR")));
        mvc.perform(get("/recipe/detailRecipeByProduct?idProduct=" + product + "&idIngredient=" + peanuts))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.idRecipe", is((int) recipeId)));
    }

    @Test
    void associationWithUnknownIdsIsRejected() throws Exception {
        long product = createProduct("Peanut Butter");
        mvc.perform(post("/recipe").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"idIngredient\":999}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/recipe").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void removedIngredientDisappearsAndIsReactivatedWithTheSameId() throws Exception {
        long product = createProduct("Peanut Butter");
        long peanuts = createIngredient("Peanuts");
        long salt = createIngredient("Salt");
        associate(product, peanuts);
        long saltRecipe = associate(product, salt);

        mvc.perform(delete("/recipe/deleteByProduct/?idProduct=" + product + "&idIngredient=" + salt))
                .andExpect(status().isOk());
        mvc.perform(get("/recipe/list?id=" + product))
                .andExpect(jsonPath("$.data[*].nameIngredient", contains("PEANUTS")));

        long again = associate(product, salt);
        org.junit.jupiter.api.Assertions.assertEquals(saltRecipe, again);
    }

    @Test
    void evaluationIsStoredWithAllResultItemsAndListedWithNames() throws Exception {
        long product = createProduct("Peanut Butter");
        long peanuts = createIngredient("Peanuts");
        long salt = createIngredient("Salt");
        long r1 = associate(product, peanuts);
        long r2 = associate(product, salt);

        String payload = "{\"idProduct\":" + product + ",\"resultList\":["
                + "{\"recipeId\":" + r1 + ",\"ingredientId\":" + peanuts + ",\"ingredientMeanPercentage\":85.7,\"ingredientStdPercentage\":1.5},"
                + "{\"recipeId\":" + r2 + ",\"ingredientId\":" + salt + ",\"ingredientMeanPercentage\":14.3,\"ingredientStdPercentage\":1.5}]}";
        long evaluationId = call(post("/evaluation").contentType(MediaType.APPLICATION_JSON).content(payload), 201)
                .get("data").asLong();

        org.junit.jupiter.api.Assertions.assertEquals(85.7, jdbc.queryForObject(
                "SELECT dn_ingredient_mean FROM evaluation WHERE pk_id = ?", Double.class, evaluationId));

        mvc.perform(get("/evaluation/listResult?page=1&size=50&orderBy&orderType&idProduct=" + product + "&idIngredient="))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].ingredientName", contains("PEANUTS", "SALT")))
                .andExpect(jsonPath("$.data[0].productName", is("PEANUT BUTTER")))
                // The web app parses it with "%Y-%m-%dT%H:%M:%S.%f%z".
                .andExpect(jsonPath("$.data[0].evaluationDate",
                        matchesPattern("\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}\\.\\d{3}\\+00:00")));

        mvc.perform(get("/evaluation/listResult?idProduct=&idIngredient=" + salt))
                .andExpect(jsonPath("$.data", hasSize(1)))
                .andExpect(jsonPath("$.data[0].ingredientMeanPercentage", is(14.3)));
    }

    @Test
    void invalidEvaluationsAreRejectedWithoutPartialWrites() throws Exception {
        long product = createProduct("Peanut Butter");
        mvc.perform(post("/evaluation").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"resultList\":[]}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post("/evaluation").contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"resultList\":[{\"recipeId\":1,\"ingredientId\":12345}]}"))
                .andExpect(status().isBadRequest());
        org.junit.jupiter.api.Assertions.assertEquals(0,
                jdbc.queryForObject("SELECT count(*) FROM evaluation", Integer.class));
    }

    @Test
    void corsAllowsTheGithubPagesOriginOnly() throws Exception {
        mvc.perform(options("/product/list")
                .header("Origin", "https://danilomonge.github.io")
                .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isOk())
                .andExpect(header().string("Access-Control-Allow-Origin", "https://danilomonge.github.io"));
        mvc.perform(options("/product/list")
                .header("Origin", "https://evil.example")
                .header("Access-Control-Request-Method", "GET"))
                .andExpect(status().isForbidden());
    }

    @Test
    void healthEndpointIsUp() throws Exception {
        mvc.perform(get("/actuator/health"))
                .andExpect(status().isOk())
                .andExpect(content().json("{\"status\":\"UP\"}", JsonCompareMode.STRICT));
    }

    @Test
    void listsWithoutNameReturnEverything() throws Exception {
        createProduct("Granola");
        createIngredient("Oats");
        mvc.perform(get("/product/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name", contains("GRANOLA")));
        mvc.perform(get("/ingredient/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name", contains("OATS")));
    }

    /** The table allows it, e.g. for a row added in the database console. */
    @Test
    void aProductWithoutBrandOrCategoryDoesNotBreakTheList() throws Exception {
        createProduct("Granola");
        jdbc.update("INSERT INTO product (dx_name) VALUES ('MUESLI')");
        mvc.perform(get("/product/list"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data[*].name", contains("GRANOLA", "MUESLI")));
        mvc.perform(get("/product/detail").param("name", "Muesli"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.name", is("MUESLI")));
    }

    @Test
    void trailingSlashesAreAccepted() throws Exception {
        mvc.perform(get("/product/list/")).andExpect(status().isOk());
        mvc.perform(get("/actuator/health/")).andExpect(status().isOk());
    }

    // ------------------------------------------------------------------ accounts

    private String register(String name) throws Exception {
        return "Bearer " + call(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + name + "\",\"password\":\"long enough\"}"), 201)
                .get("token").asString();
    }

    @Test
    void writingNeedsAnAccountAndReadingDoesNot() throws Exception {
        mvc.perform(post("/product").header("Authorization", "").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\"}")).andExpect(status().isUnauthorized());
        mvc.perform(get("/product/list").header("Authorization", "")).andExpect(status().isOk());
    }

    @Test
    void onlyTheOwnerChangesAProduct() throws Exception {
        long product = createProduct("mine");
        long salt = createIngredient("salt");
        String other = register("someone.else");
        String link = "{\"idProduct\":" + product + ",\"idIngredient\":" + salt + "}";
        mvc.perform(post("/recipe").header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
                .content(link)).andExpect(status().isForbidden());
        long recipe = call(post("/recipe").contentType(MediaType.APPLICATION_JSON).content(link), 201)
                .get("data").asLong();
        mvc.perform(delete("/recipe/deleteByProduct?idProduct=" + product + "&idIngredient=" + salt)
                .header("Authorization", other)).andExpect(status().isForbidden());
        mvc.perform(post("/evaluation").header("Authorization", other).contentType(MediaType.APPLICATION_JSON)
                .content("{\"idProduct\":" + product + ",\"resultList\":[{\"recipeId\":" + recipe
                        + ",\"ingredientId\":" + salt + "}]}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void loginChecksThePasswordAndLogoutEndsTheSession() throws Exception {
        register("maria");
        mvc.perform(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"Maria\",\"password\":\"long enough\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"maria\",\"password\":\"wrong password\"}"))
                .andExpect(status().isUnauthorized());
        String token = "Bearer " + call(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\" MARIA \",\"password\":\"long enough\"}"), 200)
                .get("token").asString();
        mvc.perform(post("/auth/logout").header("Authorization", token)).andExpect(status().isNoContent());
        mvc.perform(post("/ingredient").header("Authorization", token).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"x\"}")).andExpect(status().isUnauthorized());
    }

    private static String line(String name, double mean) {
        return "{\"name\":\"" + name + "\",\"ingredientMeanPercentage\":" + mean + ",\"ingredientStdPercentage\":1}";
    }

    private JsonNode save(String product, int expectedStatus, String... lines) throws Exception {
        return call(post("/recipe/save").contentType(MediaType.APPLICATION_JSON)
                .content("{\"productName\":\"" + product + "\",\"items\":[" + String.join(",", lines) + "]}"),
                expectedStatus);
    }

    private ProductNutrition nutrition(java.util.function.Function<String, String> foods, int lookups) {
        NutritionService service = new NutritionService(url -> {
            String food = foods.apply(url);
            return new UpstreamHttp.Result(food == null ? 500 : 200, food);
        }, "key");
        return new ProductNutrition(jdbc, service, lookups);
    }

    private static String food(String name, double kcal) {
        return "{\"foods\":[{\"description\":\"" + name + "\",\"foodNutrients\":["
                + "{\"nutrientName\":\"Energy\",\"value\":" + kcal + "}]}]}";
    }

    @Test
    void nutritionOfAProductIsCalculatedFromItsNewestRecipeAndStored() throws Exception {
        java.util.function.Function<String, String> foods = url -> url.contains("SNACKFOOD") ? food("snackfood", 500) : "{}";
        long product = save("Mix", 201, line("Snackfood", 100)).get("data").get("productId").asLong();
        ProductNutrition nutrition = nutrition(foods, 100);
        nutrition.refresh();
        mvc.perform(get("/product/nutrition").header("Authorization", ""))
                .andExpect(jsonPath("$.data." + product + ".kcal", is(500.0)));

        // "Dextrose" and "Wasser" (German) are pure substances: no request needed.
        save("Mix", 201, line("Dextrose", 50), line("Wasser", 20), line("Snackfood", 20), line("Unheardof", 10));
        mvc.perform(get("/product/nutrition")).andExpect(content().json("{\"data\":{}}", JsonCompareMode.STRICT));
        nutrition.refresh();
        mvc.perform(get("/product/nutrition")).andExpect(content().json("{\"data\":{\"" + product + "\":{"
                + "\"kcal\":300.0,\"fat\":0.0,\"carbs\":50.0,\"protein\":0.0,\"sodium\":0.0,"
                + "\"incomplete\":[\"fat\",\"carbs\",\"protein\",\"sodium\",\"kcal\"],"
                + "\"missing\":[\"UNHEARDOF\"],\"missingShare\":10.0}}}", JsonCompareMode.LENIENT));
        org.junit.jupiter.api.Assertions.assertEquals(1, count("product_nutrition"));
    }

    @Test
    void nutritionIsNotStoredWhenTheLookupFailsOrTheLimitIsReached() throws Exception {
        save("Mix", 201, line("Snackfood", 60), line("Otherfood", 40));
        nutrition(url -> null, 100).refresh();
        nutrition(url -> "{}", 1).refresh();
        org.junit.jupiter.api.Assertions.assertEquals(0, count("product_nutrition"));
        nutrition(url -> "{}", 2).refresh(); // nothing known about either: stored, so it is not asked again
        mvc.perform(get("/product/nutrition")).andExpect(jsonPath("$.data[*].missingShare", contains(100.0)));
    }

    private int count(String table) {
        return jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
    }

    @Test
    void savingARecipeStoresEverythingAndReplacesTheIngredientList() throws Exception {
        JsonNode first = save("Spread", 201, line("Sugar", 60), line("Cocoa", 40)).get("data");
        long product = first.get("productId").asLong();

        JsonNode second = save("spread ", 201, line("Milk", 70), line("Sugar", 30)).get("data");

        org.junit.jupiter.api.Assertions.assertEquals(product, second.get("productId").asLong());
        org.junit.jupiter.api.Assertions.assertEquals(first.get("recipeIds").get(0).asLong(),
                second.get("recipeIds").get(1).asLong());
        JsonNode list = call(get("/recipe/list").param("id", String.valueOf(product)), 200).get("data");
        org.junit.jupiter.api.Assertions.assertEquals(2, list.size());
        org.junit.jupiter.api.Assertions.assertEquals("MILK", list.get(0).get("nameIngredient").asString());
        org.junit.jupiter.api.Assertions.assertEquals(2, count("evaluation"));
        org.junit.jupiter.api.Assertions.assertEquals(4, count("result_item"));
    }

    @Test
    void aRefusedSaveStoresNothing() throws Exception {
        save("Spread", 400, line("Sugar", 60), line("sugar", 40));
        save("Spread", 400, line("Sugar", 160));
        save("Spread", 400);
        org.junit.jupiter.api.Assertions.assertEquals(0, count("product") + count("substance"));

        long foreign = createProduct("Foreign");
        jdbc.update("UPDATE product SET dn_usuario_creador = 1 WHERE pk_id = ?", foreign);
        save("Foreign", 403, line("Sugar", 60));
        org.junit.jupiter.api.Assertions.assertEquals(0, count("substance") + count("evaluation"));
    }

    @Test
    void nulCharactersAndNonTextUserNamesAreClientErrors() throws Exception {
        call(post("/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"a\\u0000b\",\"password\":\"test-value-123\"}"), 401);
        call(post("/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":null,\"password\":\"test-value-123\"}"), 400);
        call(post("/ingredient").contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"Salt\",\"description\":\"a\\u0000b\"}"), 201);
    }

    private static byte[] png(int width, int height) throws Exception {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(width, height,
                java.awt.image.BufferedImage.TYPE_INT_RGB), "png", out);
        return out.toByteArray();
    }

    private String ticket(long product) throws Exception {
        return call(post("/product/" + product + "/photo-ticket"), 201).get("data").get("ticket").asString();
    }

    @Test
    void theOwnerAddsAPhotoAndADescription() throws Exception {
        long product = createProduct("Spread");
        String details = "/product/" + product + "/details";
        String photo = "/product/" + product + "/photo";
        mvc.perform(get(details)).andExpect(status().isOk())
                .andExpect(content().json("{\"data\":{\"description\":\"\",\"photoVersion\":null,\"editable\":true,"
                        + "\"private\":false,\"photoPending\":false,\"photoKey\":null}}",
                        JsonCompareMode.STRICT));
        mvc.perform(get(photo)).andExpect(status().isNotFound());

        call(post("/product/" + product + "/description").contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\" Stir well. \"}"), 204);
        String ticket = ticket(product);
        // The browser sends the file without a login.
        mvc.perform(put("/product/photo/" + ticket).header("Authorization", "").content(png(1800, 600)))
                .andExpect(status().isNoContent());
        mvc.perform(put("/product/photo/" + ticket).content(png(10, 10))).andExpect(status().isForbidden());

        makeModerator("tester");
        review(product, 1, true, 204);
        mvc.perform(get(details).header("Authorization", ""))
                .andExpect(content().json("{\"data\":{\"description\":\"Stir well.\",\"photoVersion\":1,\"editable\":false}}",
                        JsonCompareMode.STRICT));
        byte[] stored = mvc.perform(get(photo).header("Authorization", "")).andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.IMAGE_JPEG)).andReturn().getResponse().getContentAsByteArray();
        org.junit.jupiter.api.Assertions.assertEquals(900,
                javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(stored)).getWidth());

        mvc.perform(get("/product/photos"))
                .andExpect(content().json("{\"data\":{\"" + product + "\":1},\"keys\":{}}", JsonCompareMode.STRICT));

        call(delete(photo), 204);
        mvc.perform(get(photo)).andExpect(status().isNotFound());
        mvc.perform(put("/product/photo/" + ticket(product)).content(png(10, 10))).andExpect(status().isNoContent());
        mvc.perform(get(details)).andExpect(jsonPath("$.data.photoVersion", is(2)));
    }

    @Test
    void photosAndDescriptionsAreRefusedForOthersAndForOtherFiles() throws Exception {
        long product = createProduct("Spread");
        String other = register("someone.else");
        String text = "{\"description\":\"x\"}";
        mvc.perform(post("/product/" + product + "/photo-ticket").header("Authorization", other))
                .andExpect(status().isForbidden());
        mvc.perform(delete("/product/" + product + "/photo").header("Authorization", other))
                .andExpect(status().isForbidden());
        mvc.perform(post("/product/" + product + "/description").header("Authorization", other)
                .contentType(MediaType.APPLICATION_JSON).content(text)).andExpect(status().isForbidden());
        mvc.perform(post("/product/" + product + "/description").header("Authorization", "")
                .contentType(MediaType.APPLICATION_JSON).content(text)).andExpect(status().isUnauthorized());
        call(post("/product/" + product + "/description").contentType(MediaType.APPLICATION_JSON)
                .content("{\"description\":\"" + "x".repeat(1001) + "\"}"), 400);
        call(post("/product/999/description").contentType(MediaType.APPLICATION_JSON).content(text), 404);
        mvc.perform(put("/product/photo/" + ticket(product)).content("<svg/>")).andExpect(status().isUnsupportedMediaType());
        org.junit.jupiter.api.Assertions.assertEquals(0, count("product_details"));
    }

    // ------------------------------------------------------ private products

    /** Another account, without /auth/register, which allows few requests a minute. */
    private String login(String name) {
        long user = jdbc.queryForObject("INSERT INTO app_user (dx_username, dx_password_hash) VALUES (?, 'unused') "
                + "RETURNING pk_id", Long.class, name);
        jdbc.update("INSERT INTO app_session VALUES (encode(sha256(?::bytea), 'hex'), ?, now() + interval '1 day')",
                name, user);
        return "Bearer " + name;
    }

    private void makeModerator(String user) {
        jdbc.update("UPDATE app_user SET dn_moderator = true WHERE dx_username = ?", user);
    }

    private JsonNode review(long product, long version, boolean approved, int expectedStatus) throws Exception {
        return call(post("/product/" + product + "/photo-review").contentType(MediaType.APPLICATION_JSON)
                .content("{\"photoVersion\":" + version + ",\"approved\":" + approved + "}"), expectedStatus);
    }

    private JsonNode saveAs(String login, String product, boolean isPrivate, int expectedStatus, String... lines)
            throws Exception {
        JsonNode answer = call(post("/recipe/save").header("Authorization", login).contentType(MediaType.APPLICATION_JSON)
                .content("{\"productName\":\"" + product + "\",\"private\":" + isPrivate + ",\"items\":["
                        + String.join(",", lines) + "]}"), expectedStatus);
        return answer.get("data");
    }

    private void setPrivate(long product, boolean isPrivate, int expectedStatus) throws Exception {
        call(post("/product/" + product + "/privacy").contentType(MediaType.APPLICATION_JSON)
                .content("{\"private\":" + isPrivate + "}"), expectedStatus);
    }

    @Test
    void aPrivateProductIsInvisibleToEveryoneElse() throws Exception {
        String owner = "Bearer " + TOKEN;
        JsonNode saved = saveAs(owner, "Secret sauce", true, 201, line("Saffron", 60), line("Salt", 40));
        long product = saved.get("productId").asLong();
        long saffron = saved.get("ingredientIds").get(0).asLong();
        org.junit.jupiter.api.Assertions.assertTrue(saved.get("private").asBoolean());
        jdbc.update("INSERT INTO product_nutrition (fk_product_id, fk_evaluation_id, dx_incomplete, dx_missing, "
                + "dn_missing_share) VALUES (?, ?, '', '', 0)", product, saved.get("evaluationId").asLong());
        call(put("/product/photo/" + ticket(product)).content(png(10, 10)), 204);
        String other = login("someone.else");
        makeModerator("someone.else");

        String[][] lists = {{"/product/list", "1"}, {"/recipe/list?id=" + product, "2"},
                {"/evaluation/listResult?idProduct=" + product, "2"},
                {"/evaluation/listResult?idIngredient=" + saffron, "1"},
                {"/evaluation/listResult?idProduct=" + product + "&idIngredient=" + saffron, "1"},
                {"/product/nutrition", "1"}, {"/product/photos", "1"}, {"/ingredient/list", "2"}};
        for (String[] list : lists) {
            org.junit.jupiter.api.Assertions.assertEquals(Integer.parseInt(list[1]),
                    call(get(list[0]), 200).get("data").size(), list[0]);
            for (String login : new String[] {"", other}) {
                org.junit.jupiter.api.Assertions.assertEquals(0,
                        call(get(list[0]).header("Authorization", login), 200).get("data").size(), list[0]);
            }
        }
        String[] single = {"/product/" + product + "/details", "/product/detail?name=Secret sauce",
                "/product/detail?id=" + product, "/recipe/detailRecipeByProduct?idProduct=" + product
                        + "&idIngredient=" + saffron};
        for (String route : single) {
            call(get(route), 200);
            for (String login : new String[] {"", other}) {
                call(get(route).header("Authorization", login), 404);
            }
        }
        call(post("/product/" + product + "/description").header("Authorization", other)
                .contentType(MediaType.APPLICATION_JSON).content("{\"description\":\"x\"}"), 404);
        // Not even a moderator sees its photo; the owner's app opens it with the key.
        org.junit.jupiter.api.Assertions.assertEquals(0,
                call(get("/photos/pending").header("Authorization", other), 200).get("data").size());
        String key = call(get("/product/" + product + "/details"), 200).get("data").get("photoKey").asString();
        String photo = "/product/" + product + "/photo";
        mvc.perform(get(photo).header("Authorization", "")).andExpect(status().isNotFound());
        mvc.perform(get(photo).param("key", key).header("Authorization", "")).andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void privateNamesDoNotBlockOthersAndPublicNamesStayUnique() throws Exception {
        String owner = "Bearer " + TOKEN;
        String other = login("someone.else");
        long mine = saveAs(owner, "Cola", true, 201, line("Water", 90)).get("productId").asLong();
        long theirs = saveAs(other, "Cola", false, 201, line("Water", 80)).get("productId").asLong();
        org.junit.jupiter.api.Assertions.assertNotEquals(mine, theirs);
        // Saving again without the option changes my own recipe and never publishes it.
        JsonNode again = saveAs(owner, "Cola", false, 201, line("Water", 91));
        org.junit.jupiter.api.Assertions.assertEquals(mine, again.get("productId").asLong());
        org.junit.jupiter.api.Assertions.assertTrue(again.get("private").asBoolean());
        setPrivate(mine, false, 409);
        call(get("/product/detail?name=cola").header("Authorization", ""), 200);

        saveAs(other, "Tea", false, 201, line("Water", 99));
        call(post("/recipe/save").contentType(MediaType.APPLICATION_JSON)
                .content("{\"productName\":\"Tea\",\"items\":[" + line("Water", 98) + "]}"), 403);
        long tea = saveAs(owner, "Tea", true, 201, line("Water", 98)).get("productId").asLong();
        mvc.perform(get("/product/list")).andExpect(jsonPath("$.data", hasSize(4)));
        mvc.perform(get("/product/detail?name=tea")).andExpect(jsonPath("$.data.id", is((int) tea)));
    }

    @Test
    void theOwnerDecidesWhoSeesAProduct() throws Exception {
        long product = createProduct("Spread");
        setPrivate(product, true, 204);
        call(get("/product/detail?name=Spread").header("Authorization", ""), 404);
        setPrivate(product, false, 204);
        call(get("/product/detail?name=Spread").header("Authorization", ""), 200);
        mvc.perform(post("/product/" + product + "/privacy").header("Authorization", login("someone.else"))
                .contentType(MediaType.APPLICATION_JSON).content("{\"private\":true}")).andExpect(status().isForbidden());
        call(post("/product/" + product + "/privacy").contentType(MediaType.APPLICATION_JSON).content("{}"), 400);
    }

    // ---------------------------------------------------------- photo review

    @Test
    void photosAreShownOnceAModeratorApprovesThem() throws Exception {
        long product = createProduct("Spread");
        String photo = "/product/" + product + "/photo";
        call(put("/product/photo/" + ticket(product)).content(png(10, 10)), 204);

        JsonNode mine = call(get("/product/" + product + "/details"), 200).get("data");
        org.junit.jupiter.api.Assertions.assertTrue(mine.get("photoPending").asBoolean());
        org.junit.jupiter.api.Assertions.assertEquals(1, mine.get("photoVersion").asInt());
        mvc.perform(get("/product/" + product + "/details").header("Authorization", ""))
                .andExpect(jsonPath("$.data.photoVersion").isEmpty()).andExpect(jsonPath("$.data.photoKey").doesNotExist());
        mvc.perform(get("/product/photos").header("Authorization", "")).andExpect(jsonPath("$.data").isEmpty());
        mvc.perform(get(photo).header("Authorization", "")).andExpect(status().isNotFound());
        mvc.perform(get(photo).param("key", "")).andExpect(status().isNotFound());

        call(get("/photos/pending"), 403);
        review(product, 1, true, 403);
        makeModerator("tester");
        JsonNode pending = call(get("/photos/pending"), 200).get("data").get(0);
        mvc.perform(get(photo).param("key", pending.get("photoKey").asString())).andExpect(status().isOk());
        // Only the photo that was looked at is approved.
        review(product, 7, true, 409);
        review(product, 1, true, 204);
        org.junit.jupiter.api.Assertions.assertEquals(0, call(get("/photos/pending"), 200).get("data").size());
        mvc.perform(get(photo).header("Authorization", "")).andExpect(status().isOk());

        String author = login("author");
        long theirs = saveAs(author, "Tea", false, 201, line("Water", 99)).get("productId").asLong();
        String ticket = call(post("/product/" + theirs + "/photo-ticket").header("Authorization", author), 201)
                .get("data").get("ticket").asString();
        call(put("/product/photo/" + ticket).content(png(10, 10)), 204);
        review(theirs, 1, false, 204);
        mvc.perform(get("/product/" + theirs + "/details").header("Authorization", author))
                .andExpect(jsonPath("$.data.photoVersion").isEmpty());
        // A moderator's own new photo needs no review.
        call(put("/product/photo/" + ticket(product)).content(png(10, 10)), 204);
        mvc.perform(get("/product/photos").header("Authorization", "")).andExpect(jsonPath("$.data." + product, is(2)));
    }
}
