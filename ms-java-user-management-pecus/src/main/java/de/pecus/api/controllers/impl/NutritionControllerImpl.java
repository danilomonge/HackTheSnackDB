package de.pecus.api.controllers.impl;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.auth.CurrentUser;
import de.pecus.api.services.nutrition.NutritionService;
import de.pecus.api.services.nutrition.ProductNutrition;
import de.pecus.api.services.nutrition.UpstreamBudgetException;
import de.pecus.api.services.nutrition.UpstreamException;

/**
 * Nutrition endpoints for the web app's nutrition dialog.
 * The web build sets {@code nutrition_proxy_url} to this API's base URL.
 *
 * <pre>
 * GET  /health                          → {"ok": true}
 * GET  /api/nutrition?ingredient=sugar  → {"data": {...} | null}
 * GET  /product/nutrition               → {"data": {"{id}": {...}, ...}}, calculated per product
 * </pre>
 *
 * Errors: 400 invalid input, 503 USDA key not configured, 502 upstream failure
 * ({"detail": "..."}, never containing URLs or keys).
 */
@RestController
public class NutritionControllerImpl {

    private static final int MAX_INGREDIENT_LENGTH = 200;

    private final NutritionService nutritionService;
    private final ProductNutrition productNutrition;

    public NutritionControllerImpl(NutritionService nutritionService, ProductNutrition productNutrition) {
        this.nutritionService = nutritionService;
        this.productNutrition = productNutrition;
    }

    @GetMapping(value = "/health", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> health() {
        return Collections.singletonMap("ok", true);
    }

    @GetMapping(value = "/api/nutrition", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<Map<String, Object>> nutrition(@RequestParam("ingredient") String ingredient) {
        String name = ingredient.trim();
        if (name.isEmpty() || name.length() > MAX_INGREDIENT_LENGTH) {
            return detail(HttpStatus.BAD_REQUEST, "ingredient must have 1 to " + MAX_INGREDIENT_LENGTH + " characters");
        }
        if (!nutritionService.hasUsdaKey()) {
            return detail(HttpStatus.SERVICE_UNAVAILABLE, "USDA_API_KEY is not configured on the server.");
        }
        try {
            Map<String, Object> body = new HashMap<>();
            body.put("data", nutritionService.lookupUsda(name));
            return ResponseEntity.ok(body);
        } catch (UpstreamException e) {
            return detail(HttpStatus.BAD_GATEWAY, e.getMessage());
        }
    }

    @GetMapping(value = "/product/nutrition", produces = MediaType.APPLICATION_JSON_VALUE)
    public Map<String, Object> productNutrition() {
        productNutrition.refreshSoon();
        return Collections.singletonMap("data", productNutrition.all(CurrentUser.id()));
    }

    @ExceptionHandler(UpstreamBudgetException.class)
    public ResponseEntity<Map<String, Object>> upstreamBudgetSpent(UpstreamBudgetException e) {
        return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .header(HttpHeaders.RETRY_AFTER, String.valueOf(e.getRetryAfterSeconds()))
                .body(Collections.singletonMap("detail", e.getMessage()));
    }

    private static ResponseEntity<Map<String, Object>> detail(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Collections.singletonMap("detail", message));
    }
}
