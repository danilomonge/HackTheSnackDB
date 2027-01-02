package de.pecus.api.controllers.impl;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import de.pecus.api.auth.CurrentUser;
import de.pecus.api.auth.Ownership;
import de.pecus.api.entities.EvaluationDO;
import de.pecus.api.entities.ProductDO;
import de.pecus.api.entities.RecipeDO;
import de.pecus.api.entities.ResultItemDO;
import de.pecus.api.entities.SubstanceDO;
import de.pecus.api.repositories.usuarios.BrandRepository;
import de.pecus.api.repositories.usuarios.CategoryRepository;
import de.pecus.api.repositories.usuarios.EvaluationRepository;
import de.pecus.api.repositories.usuarios.ProductRepository;
import de.pecus.api.repositories.usuarios.RecipeRepository;
import de.pecus.api.repositories.usuarios.ResultItemRepository;
import de.pecus.api.repositories.usuarios.SubCategoryRepository;
import de.pecus.api.repositories.usuarios.SubstanceRepository;
import de.pecus.api.services.nutrition.RecipeSaved;
import de.pecus.api.util.SearchText;
import de.pecus.api.util.ServiceUtil;
import de.pecus.api.vo.ResponseErrorVO;
import de.pecus.api.vo.ResponseVO;

/**
 * Saves a generated recipe in one transaction: the product, its ingredients,
 * their associations and a new evaluation are all stored, or nothing is.
 *
 * <pre>
 * POST /recipe/save
 * {"productName": "Peanut butter",
 *  "items": [{"name": "Peanuts", "ingredientMeanPercentage": 90.0, "ingredientStdPercentage": 2.0}, ...]}
 * 201 {"data": {"private", "productId", "evaluationId", "ingredientIds": [...], "recipeIds": [...]}}
 * </pre>
 * With {@code "private": true} only the account that saves it sees the product. Without it, a
 * product that is private already stays private.
 */
@RestController
public class RecipeSaveController {

    private static final Long DEFAULT_REFERENCE_ID = 1L;

    private final ProductRepository products;
    private final SubstanceRepository substances;
    private final RecipeRepository recipes;
    private final EvaluationRepository evaluations;
    private final ResultItemRepository resultItems;
    private final BrandRepository brands;
    private final CategoryRepository categories;
    private final SubCategoryRepository subCategories;
    private final Ownership ownership;
    private final ApplicationEventPublisher events;

    RecipeSaveController(ProductRepository products, SubstanceRepository substances, RecipeRepository recipes,
            EvaluationRepository evaluations, ResultItemRepository resultItems, BrandRepository brands,
            CategoryRepository categories, SubCategoryRepository subCategories, Ownership ownership, ApplicationEventPublisher events) {
        this.products = products;
        this.substances = substances;
        this.recipes = recipes;
        this.evaluations = evaluations;
        this.resultItems = resultItems;
        this.brands = brands;
        this.categories = categories;
        this.subCategories = subCategories;
        this.ownership = ownership;
        this.events = events;
    }

    private record Line(String name, double mean, double std) {
    }

    @Transactional
    @PostMapping(value = "/recipe/save", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<ResponseVO<Map<String, Object>>> save(@RequestBody Map<String, Object> body) {
        String productName = body.get("productName") instanceof String text ? SearchText.canonicalName(text) : "";
        List<Line> lines = lines(body.get("items"));
        if (productName.isEmpty() || lines == null) {
            return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETERS_ERROR",
                    "productName and 1 to " + EvaluationControllerImpl.MAX_RESULT_ITEMS
                            + " items with distinct names and percentages from 0 to 100 are required");
        }

        boolean wantsPrivate = Boolean.TRUE.equals(body.get("private"));
        ProductDO product = products.findByName(productName, CurrentUser.id());
        if (product != null && !ownership.mayChange(product.getId())) {
            if (!wantsPrivate) {
                return error(HttpStatus.FORBIDDEN, "NOT_OWNER_ERROR", Ownership.MESSAGE);
            }
            product = null; // a private product may have the name of somebody else's public one
        }
        if (product == null) {
            product = createProduct(productName, wantsPrivate);
        } else if (wantsPrivate && !product.getPrivateProduct()) {
            product.setPrivateProduct(true);
            product = products.saveAndFlush(product);
        }

        List<Long> ingredientIds = new ArrayList<>();
        List<Long> recipeIds = new ArrayList<>();
        for (Line line : lines) {
            Long ingredientId = ingredientId(line.name());
            ingredientIds.add(ingredientId);
            recipeIds.add(associate(product.getId(), ingredientId));
        }
        // The stored ingredient list is exactly what was saved.
        for (RecipeDO stale : recipes.findByProductId(product.getId())) {
            if (!ingredientIds.contains(stale.getSubstanceId())) {
                ServiceUtil.setDisabledEntity(stale, null);
                recipes.save(stale);
            }
        }

        EvaluationDO evaluation = new EvaluationDO();
        evaluation.setProductId(product.getId());
        evaluation.setSubstanceId(ingredientIds.get(0));
        evaluation.setRecipeId(recipeIds.get(0));
        evaluation.setIngredientMeanPercentage(lines.get(0).mean());
        evaluation.setIngredientStdPercentage(lines.get(0).std());
        ServiceUtil.setAuditFields(evaluation, null);
        evaluation = evaluations.saveAndFlush(evaluation);

        Date created = evaluation.getCreationDate();
        List<ResultItemDO> items = new ArrayList<>();
        for (int i = 0; i < lines.size(); i++) {
            ResultItemDO item = new ResultItemDO();
            item.setEvaluationId(evaluation.getId());
            item.setProductId(product.getId());
            item.setRecipeId(recipeIds.get(i));
            item.setSubstanceId(ingredientIds.get(i));
            item.setIngredientMeanPercentage(lines.get(i).mean());
            item.setIngredientStdPercentage(lines.get(i).std());
            ServiceUtil.setAuditFields(item, null);
            // All lines of one evaluation share its timestamp so they group together.
            item.setCreationDate(created);
            item.setLastModifiedDate(created);
            items.add(item);
        }
        resultItems.saveAll(items);
        resultItems.flush();
        events.publishEvent(new RecipeSaved(product.getId()));

        ResponseVO<Map<String, Object>> response = new ResponseVO<>();
        response.setSuccess(true);
        response.setData(Map.of("private", product.getPrivateProduct(), "productId", product.getId(), "evaluationId", evaluation.getId(),
                "ingredientIds", ingredientIds, "recipeIds", recipeIds));
        return ResponseEntity.status(HttpStatus.CREATED).body(response);
    }

    private ProductDO createProduct(String name, boolean isPrivate) {
        ProductDO product = new ProductDO();
        product.setName(name);
        product.setDescripcion(name);
        product.setPrivateProduct(isPrivate);
        product.setBrand(brands.getReferenceById(DEFAULT_REFERENCE_ID));
        product.setCategory(categories.getReferenceById(DEFAULT_REFERENCE_ID));
        product.setSubCategory(subCategories.getReferenceById(DEFAULT_REFERENCE_ID));
        ServiceUtil.setAuditFields(product, null);
        product.setCreatorUsername(CurrentUser.id()); // the owner
        return products.saveAndFlush(product);
    }

    private Long ingredientId(String name) {
        SubstanceDO substance = substances.findByName(name);
        if (substance == null) {
            substance = new SubstanceDO();
            substance.setName(name);
            substance.setDescription(name);
            ServiceUtil.setAuditFields(substance, null);
            substance = substances.saveAndFlush(substance);
        }
        return substance.getId();
    }

    /** The active association, a re-activated old one (keeping its id) or a new one. */
    private Long associate(Long productId, Long ingredientId) {
        List<RecipeDO> existing = recipes.findAllByProductIdAndSubstanceId(productId, ingredientId);
        RecipeDO recipe = existing.stream().filter(r -> Boolean.TRUE.equals(r.getActive())).findFirst()
                .orElse(existing.isEmpty() ? new RecipeDO() : existing.get(0));
        if (!Boolean.TRUE.equals(recipe.getActive())) {
            recipe.setProductId(productId);
            recipe.setSubstanceId(ingredientId);
            ServiceUtil.setAuditFields(recipe, null);
            recipe = recipes.saveAndFlush(recipe);
        }
        return recipe.getId();
    }

    /** The validated lines in label order, or null if the list is not acceptable. */
    private static List<Line> lines(Object value) {
        if (!(value instanceof List<?> list) || list.isEmpty()
                || list.size() > EvaluationControllerImpl.MAX_RESULT_ITEMS) {
            return null;
        }
        List<Line> lines = new ArrayList<>();
        Set<String> names = new LinkedHashSet<>();
        for (Object element : list) {
            if (!(element instanceof Map<?, ?> item) || !(item.get("name") instanceof String text)) {
                return null;
            }
            String name = SearchText.canonicalName(text);
            Double mean = percentage(item.get("ingredientMeanPercentage"));
            Double std = percentage(item.get("ingredientStdPercentage"));
            if (name.isEmpty() || !names.add(name) || mean == null || std == null) {
                return null;
            }
            lines.add(new Line(name, mean, std));
        }
        return lines;
    }

    private static Double percentage(Object value) {
        if (value == null) {
            return 0.0;
        }
        if (value instanceof Number number && number.doubleValue() >= 0 && number.doubleValue() <= 100) {
            return number.doubleValue();
        }
        return null;
    }

    private static <T> ResponseEntity<ResponseVO<T>> error(HttpStatus status, String key, String message) {
        ResponseVO<T> response = new ResponseVO<>();
        response.setSuccess(false);
        response.setErrors(Collections.singletonList(
                new ResponseErrorVO(String.valueOf(status.value()), key, message, null)));
        return ResponseEntity.status(status).body(response);
    }
}
