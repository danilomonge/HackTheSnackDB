package de.pecus.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.controllers.impl.NutritionControllerImpl;
import de.pecus.api.limits.RateLimitInterceptor;
import de.pecus.api.limits.RequestSizeLimitFilter;
import de.pecus.api.services.nutrition.NutritionService;
import de.pecus.api.services.nutrition.UpstreamBudgetException;

/** Per-client rate limits, the upstream budget, the USDA cache and the body size limit. */
class LimitsTest {

    /** A clock the test moves forward. */
    static class TestClock extends Clock {
        Instant now = Instant.parse("2026-01-01T00:00:00Z");

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }
    }

    @RestController
    static class Echo {
        @PostMapping("/recipe")
        public String write(@RequestBody String body) {
            return String.valueOf(body.length());
        }

        @DeleteMapping("/recipe")
        public String remove() {
            return "ok";
        }

        @GetMapping("/recipe")
        public String read() {
            return "ok";
        }
    }

    private final TestClock clock = new TestClock();

    private MockMvc limited() {
        NutritionService service = new NutritionService(new NutritionServiceTest.FakeHttp(), "k");
        return MockMvcBuilders.standaloneSetup(new NutritionControllerImpl(service, null), new Echo())
                .addInterceptors(new RateLimitInterceptor(2, 3, clock)).build();
    }

    private static MockHttpServletRequestBuilder nutrition(String ip) {
        return get("/api/nutrition").param("ingredient", "salt").header("X-Forwarded-For", ip + ", 10.0.0.1");
    }

    private static MockHttpServletRequestBuilder write() {
        return post("/recipe").contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    @Test
    void eachClientHasItsOwnAllowanceWhichComesBack() throws Exception {
        MockMvc mvc = limited();
        mvc.perform(nutrition("1.1.1.1")).andExpect(status().isOk());
        mvc.perform(nutrition("1.1.1.1")).andExpect(status().isOk());
        mvc.perform(nutrition("1.1.1.1")).andExpect(status().isTooManyRequests())
                .andExpect(header().string("Retry-After", "60"))
                .andExpect(jsonPath("$.detail").isString());
        mvc.perform(nutrition("2.2.2.2")).andExpect(status().isOk());
        clock.now = clock.now.plus(Duration.ofSeconds(60));
        mvc.perform(nutrition("1.1.1.1")).andExpect(status().isOk());
    }

    @Test
    void theAddressSetByCloudflareWinsOverAForgedForwardedFor() throws Exception {
        MockMvc mvc = limited();
        for (int i = 0; i < 2; i++) {
            mvc.perform(nutrition("9.9.9." + i).header("CF-Connecting-IP", "3.3.3.3")).andExpect(status().isOk());
        }
        mvc.perform(nutrition("9.9.9.9").header("CF-Connecting-IP", "3.3.3.3")).andExpect(status().isTooManyRequests());
    }

    @Test
    void writesShareOneAllowanceAndReadsAndPreflightsAreFree() throws Exception {
        MockMvc mvc = limited();
        mvc.perform(write()).andExpect(status().isOk());
        mvc.perform(write()).andExpect(status().isOk());
        mvc.perform(delete("/recipe")).andExpect(status().isOk());
        mvc.perform(write()).andExpect(status().isTooManyRequests());
        mvc.perform(get("/recipe")).andExpect(status().isOk());
    }

    @Test
    void preflightsAreNeverCounted() throws Exception {
        RateLimitInterceptor interceptor = new RateLimitInterceptor(0, 0, clock);
        assertTrue(interceptor.preHandle(new MockHttpServletRequest("OPTIONS", "/recipe"),
                new MockHttpServletResponse(), null));
    }

    private static final String SUGAR = "{\"foods\":[{\"description\":\"SUGAR\",\"foodNutrients\":[]}]}";

    @Test
    void usdaResultsAreCachedForADayIncludingNoMatch() throws Exception {
        NutritionServiceTest.FakeHttp http = new NutritionServiceTest.FakeHttp();
        http.body = SUGAR;
        NutritionService service = new NutritionService(http, "k", 100, clock);

        service.lookupUsda("Sugar");
        assertEquals("SUGAR", service.lookupUsda(" sugar ").get("name"));
        service.lookupUsda("nothing");
        service.lookupUsda("nothing");
        // One request for sugar; two for "nothing" (branded, then generic foods).
        assertEquals(3, http.urls.size());

        clock.now = clock.now.plus(Duration.ofHours(25));
        service.lookupUsda("sugar");
        assertEquals(4, http.urls.size());
    }

    @Test
    void upstreamCallsHaveAnHourlyBudgetThatCacheHitsDoNotUse() throws Exception {
        NutritionServiceTest.FakeHttp http = new NutritionServiceTest.FakeHttp();
        http.body = SUGAR;
        NutritionService service = new NutritionService(http, "k", 1, clock);

        service.lookupUsda("sugar");
        service.lookupUsda("sugar");
        assertThrows(UpstreamBudgetException.class, () -> service.lookupUsda("salt"));
        assertEquals(1, http.urls.size());

        MockMvcBuilders.standaloneSetup(new NutritionControllerImpl(service, null)).build()
                .perform(get("/api/nutrition").param("ingredient", "salt"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.detail").isString());

        clock.now = clock.now.plus(Duration.ofHours(1));
        http.body = SUGAR.replace("SUGAR", "SALT");
        service.lookupUsda("salt");
        assertEquals(2, http.urls.size());
    }

    @Test
    void oversizedBodiesAreRefused() throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Echo()).addFilters(new RequestSizeLimitFilter(10, 20)).build();
        mvc.perform(post("/recipe").content("x".repeat(10))).andExpect(status().isOk());
        mvc.perform(post("/recipe").content("x".repeat(11))).andExpect(status().isContentTooLarge())
                .andExpect(jsonPath("$.detail").isString());
    }
}
