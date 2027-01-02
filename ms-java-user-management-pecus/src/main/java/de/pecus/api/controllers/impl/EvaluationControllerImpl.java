package de.pecus.api.controllers.impl;

import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.io.Serializable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.interceptor.TransactionAspectSupport;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.auth.CurrentUser;
import de.pecus.api.auth.Ownership;
import de.pecus.api.entities.ProductDO;
import de.pecus.api.entities.EvaluationDO;
import de.pecus.api.entities.ResultItemDO;
import de.pecus.api.repositories.usuarios.EvaluationRepository;
import de.pecus.api.repositories.usuarios.ResultItemRepository;
import de.pecus.api.repositories.usuarios.RecipeRepository;
import de.pecus.api.repositories.usuarios.SubstanceRepository;
import de.pecus.api.entities.RecipeDO;
import de.pecus.api.entities.SubstanceDO;
import de.pecus.api.util.NameLookup;
import de.pecus.api.util.ResponseUtil;
import de.pecus.api.util.ServiceUtil;
import de.pecus.api.vo.ResponseErrorVO;
import de.pecus.api.vo.ResponseVO;

/**
 * Saved recipe estimations ("evaluations"). Exposed under /evaluation.
 *
 * An evaluation is one saved run of the recipe generator for a product; its
 * result items hold the estimated mean / variation percentage of every
 * ingredient. Payload of POST /evaluation:
 *
 * <pre>
 * {
 *   "idProduct": 1,
 *   "idIngredient": 2,                 // optional, defaults to the first result item
 *   "idRecipe": 3,                     // optional, defaults to the first result item
 *   "ingredientMeanPercentage": 60.0,  // optional, defaults to the first result item
 *   "ingredientStdPercentage": 1.5,    // optional, defaults to the first result item
 *   "resultList": [
 *     {"recipeId": 3, "ingredientId": 2, "ingredientMeanPercentage": 60.0, "ingredientStdPercentage": 1.5},
 *     ...
 *   ]
 * }
 * </pre>
 */
@RestController
@RequestMapping("/evaluation")
public class EvaluationControllerImpl {

    /** Far above the longest ingredient list on a label. */
    static final int MAX_RESULT_ITEMS = 100;

    /** Newest rows returned by /listResult; the server has little memory. */
    static final int MAX_LISTED_ROWS = 5000;

    private static final DateTimeFormatter ISO_FMT =
        DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'+00:00'").withZone(ZoneOffset.UTC);

    @Autowired
    private EvaluationRepository evaluationRepository;

    @Autowired
    private ResultItemRepository resultItemRepository;

    @Autowired
    private NameLookup nameLookup;

    @Autowired
    private Ownership ownership;

    @Autowired
    private RecipeRepository recipeRepository;

    @Autowired
    private SubstanceRepository substanceRepository;

    /**
     * Creates an evaluation together with all its result items in one transaction.
     *
     * @return 201 {"success": true, "data": evaluationId}; 400 when ids are missing or unknown.
     */
    @Transactional
    @PostMapping(produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResponseVO<Long>> createEvaluation(@RequestBody Map<String, Object> body) {
        try {
            Long idProduct = toLong(body.get("idProduct"));
            List<Map<String, Object>> resultList = toItemList(body.get("resultList"));

            if (idProduct == null || resultList.isEmpty()) {
                return error(HttpStatus.BAD_REQUEST, "REQUIRED_PARAMETERS_ERROR",
                        "idProduct and a non-empty resultList are required");
            }
            if (((List<?>) body.get("resultList")).size() > MAX_RESULT_ITEMS) {
                return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETERS_ERROR",
                        "resultList may have at most " + MAX_RESULT_ITEMS + " items");
            }
            if (!hasValidPercentages(body) || !resultList.stream().allMatch(EvaluationControllerImpl::hasValidPercentages)) {
                return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETERS_ERROR",
                        "Mean and std percentages must be numbers from 0 to 100");
            }
            if (!nameLookup.productExists(idProduct)) {
                return error(HttpStatus.BAD_REQUEST, "NOT_FOUND_ERROR", "Unknown product id " + idProduct);
            }
            if (!ownership.mayChange(idProduct)) {
                return error(HttpStatus.FORBIDDEN, "NOT_OWNER_ERROR", Ownership.MESSAGE);
            }
            ResponseEntity<ResponseVO<Long>> invalidReference = checkReferences(idProduct, body, resultList);
            if (invalidReference != null) {
                return invalidReference;
            }

            Map<String, Object> first = resultList.get(0);
            EvaluationDO evaluation = new EvaluationDO();
            evaluation.setProductId(idProduct);
            evaluation.setSubstanceId(firstNonNull(toLong(body.get("idIngredient")), toLong(first.get("ingredientId"))));
            evaluation.setRecipeId(firstNonNull(toLong(body.get("idRecipe")), toLong(first.get("recipeId"))));
            evaluation.setIngredientMeanPercentage(firstNonNull(
                    toDouble(body.get("ingredientMeanPercentage")), toDouble(first.get("ingredientMeanPercentage")), 0.0));
            evaluation.setIngredientStdPercentage(firstNonNull(
                    toDouble(body.get("ingredientStdPercentage")), toDouble(first.get("ingredientStdPercentage")), 0.0));
            ServiceUtil.setAuditFields(evaluation, null);
            evaluation = evaluationRepository.saveAndFlush(evaluation);

            Date created = evaluation.getCreationDate();
            List<ResultItemDO> items = new ArrayList<>();
            for (Map<String, Object> item : resultList) {
                ResultItemDO ri = new ResultItemDO();
                ri.setEvaluationId(evaluation.getId());
                ri.setProductId(idProduct);
                ri.setRecipeId(toLong(item.get("recipeId")));
                ri.setSubstanceId(toLong(item.get("ingredientId")));
                ri.setIngredientMeanPercentage(firstNonNull(toDouble(item.get("ingredientMeanPercentage")), 0.0));
                ri.setIngredientStdPercentage(firstNonNull(toDouble(item.get("ingredientStdPercentage")), 0.0));
                ServiceUtil.setAuditFields(ri, null);
                // All lines of one evaluation share its timestamp so they group together.
                ri.setCreationDate(created);
                ri.setLastModifiedDate(created);
                items.add(ri);
            }
            resultItemRepository.saveAll(items);
            resultItemRepository.flush();

            ResponseVO<Long> response = new ResponseVO<>();
            response.setSuccess(true);
            response.setData(evaluation.getId());
            return ResponseEntity.status(HttpStatus.CREATED).body(response);
        } catch (Exception e) {
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly();
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ResponseUtil.getErrorResponse(e));
        }
    }

    /** Active evaluations of a product, oldest first. */
    /**
     * Result items filtered by product, by ingredient, or by both, in the order
     * they were saved. Each item also carries ingredientName, productName and
     * evaluationDate (ISO-8601, UTC).
     */
    @Transactional(readOnly = true)
    @GetMapping(value = "/listResult", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResponseVO<List<Map<String, Object>>>> listResult(
            @RequestParam(value = "idProduct", required = false) Long idProduct,
            @RequestParam(value = "idIngredient", required = false) Long idIngredient) {
        ResponseVO<List<Map<String, Object>>> response = new ResponseVO<>();
        try {
            List<ResultItemDO> items;
            if (idProduct != null && idIngredient != null) {
                items = resultItemRepository.findByProductIdAndSubstanceId(idProduct, idIngredient, CurrentUser.id(), Limit.of(MAX_LISTED_ROWS));
            } else if (idProduct != null) {
                items = resultItemRepository.findByProductId(idProduct, CurrentUser.id(), Limit.of(MAX_LISTED_ROWS));
            } else if (idIngredient != null) {
                items = resultItemRepository.findBySubstanceId(idIngredient, CurrentUser.id(), Limit.of(MAX_LISTED_ROWS));
            } else {
                items = Collections.emptyList();
            }
            items = new ArrayList<>(items);
            Collections.reverse(items); // back to the order they were saved in
            List<Map<String, Object>> result = enrich(items);
            response.setSuccess(true);
            response.setData(result);
            response.setTotalRows((long) result.size());
            return ResponseEntity.ok(response);
        } catch (Exception e) {
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(ResponseUtil.getErrorResponse(e));
        }
    }

    // --- helpers ---

    /** Every recipe must be an active association of this product with the item's ingredient. */
    private ResponseEntity<ResponseVO<Long>> checkReferences(Long idProduct, Map<String, Object> body,
            List<Map<String, Object>> resultList) {
        Set<Long> recipeIds = new LinkedHashSet<>();
        Set<Long> ingredientIds = new LinkedHashSet<>();
        for (Map<String, Object> item : resultList) {
            Long recipeId = toLong(item.get("recipeId"));
            Long ingredientId = toLong(item.get("ingredientId"));
            if (recipeId == null || ingredientId == null) {
                return error(HttpStatus.BAD_REQUEST, "REQUIRED_PARAMETERS_ERROR",
                        "Every result item needs recipeId and ingredientId");
            }
            recipeIds.add(recipeId);
            ingredientIds.add(ingredientId);
        }

        Map<Long, RecipeDO> recipes = new HashMap<>();
        for (RecipeDO recipe : recipeRepository.findAllById(new ArrayList<Serializable>(recipeIds))) {
            if (Boolean.TRUE.equals(recipe.getActive()) && idProduct.equals(recipe.getProductId())) {
                recipes.put(recipe.getId(), recipe);
            }
        }
        Set<Long> ingredients = new HashSet<>();
        for (SubstanceDO substance : substanceRepository.findAllById(new ArrayList<Serializable>(ingredientIds))) {
            if (Boolean.TRUE.equals(substance.getActive())) {
                ingredients.add(substance.getId());
            }
        }

        for (Map<String, Object> item : resultList) {
            Long ingredientId = toLong(item.get("ingredientId"));
            RecipeDO recipe = recipes.get(toLong(item.get("recipeId")));
            if (!ingredients.contains(ingredientId)) {
                return error(HttpStatus.BAD_REQUEST, "NOT_FOUND_ERROR", "Unknown ingredient id " + ingredientId);
            }
            if (recipe == null || !ingredientId.equals(recipe.getSubstanceId())) {
                return error(HttpStatus.BAD_REQUEST, "NOT_FOUND_ERROR",
                        "recipeId " + item.get("recipeId") + " does not link this product and ingredient");
            }
        }

        // The optional top-level references mirror one of the items.
        if ((body.get("idRecipe") != null && !recipeIds.contains(toLong(body.get("idRecipe"))))
                || (body.get("idIngredient") != null && !ingredientIds.contains(toLong(body.get("idIngredient"))))) {
            return error(HttpStatus.BAD_REQUEST, "NOT_FOUND_ERROR", "idRecipe / idIngredient are not in resultList");
        }
        return null;
    }

    private static boolean hasValidPercentages(Map<String, Object> values) {
        for (String key : new String[] {"ingredientMeanPercentage", "ingredientStdPercentage"}) {
            Object raw = values.get(key);
            if (raw != null) {
                Double number = toDouble(raw);
                // Written so that NaN fails as well.
                if (number == null || !(number >= 0 && number <= 100)) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Converts result items to maps and adds names and the evaluation date (2 queries in total). */
    private List<Map<String, Object>> enrich(List<ResultItemDO> items) {
        Map<Long, String> ingredientNames = nameLookup.ingredientNames(
                items.stream().map(ResultItemDO::getSubstanceId).collect(Collectors.toList()));
        Map<Long, ProductDO> products = nameLookup.products(
                items.stream().map(ResultItemDO::getProductId).collect(Collectors.toList()));

        List<Map<String, Object>> result = new ArrayList<>();
        for (ResultItemDO ri : items) {
            Map<String, Object> m = resultItemToMap(ri);
            m.put("ingredientName", ingredientNames.getOrDefault(ri.getSubstanceId(), "Unknown"));
            ProductDO product = products.get(ri.getProductId());
            m.put("productName", product == null ? "Unknown" : product.getName());
            m.put("productPrivate", product != null && Boolean.TRUE.equals(product.getPrivateProduct()));
            m.put("evaluationDate", ri.getCreationDate() != null
                ? ISO_FMT.format(ri.getCreationDate().toInstant()) : null);
            result.add(m);
        }
        return result;
    }

    private static Map<String, Object> resultItemToMap(ResultItemDO ri) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", ri.getId());
        m.put("evaluationId", ri.getEvaluationId());
        m.put("recipeId", ri.getRecipeId());
        m.put("ingredientId", ri.getSubstanceId());
        m.put("idProduct", ri.getProductId());
        m.put("ingredientMeanPercentage", ri.getIngredientMeanPercentage());
        m.put("ingredientStdPercentage", ri.getIngredientStdPercentage());
        return m;
    }

    private static <T> ResponseEntity<ResponseVO<T>> error(HttpStatus status, String key, String message) {
        ResponseVO<T> response = new ResponseVO<>();
        response.setSuccess(false);
        response.setErrors(Collections.singletonList(
                new ResponseErrorVO(String.valueOf(status.value()), key, message, null)));
        return ResponseEntity.status(status).body(response);
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> toItemList(Object value) {
        if (!(value instanceof List)) {
            return Collections.emptyList();
        }
        List<Map<String, Object>> items = new ArrayList<>();
        for (Object o : (List<Object>) value) {
            if (o instanceof Map) {
                items.add((Map<String, Object>) o);
            }
        }
        return items;
    }

    @SafeVarargs
    private static <T> T firstNonNull(T... values) {
        for (T v : values) {
            if (v != null) return v;
        }
        return null;
    }

    private static Long toLong(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).longValue();
        try { return Long.valueOf(value.toString().trim()); } catch (NumberFormatException e) { return null; }
    }

    private static Double toDouble(Object value) {
        if (value == null) return null;
        if (value instanceof Number) return ((Number) value).doubleValue();
        try { return Double.valueOf(value.toString().trim()); } catch (NumberFormatException e) { return null; }
    }
}
