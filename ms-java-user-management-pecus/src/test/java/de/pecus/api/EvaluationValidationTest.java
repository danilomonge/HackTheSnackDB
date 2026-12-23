package de.pecus.api;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.Collections;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import de.pecus.api.auth.Ownership;
import de.pecus.api.controllers.impl.EvaluationControllerImpl;
import de.pecus.api.entities.EvaluationDO;
import de.pecus.api.entities.RecipeDO;
import de.pecus.api.entities.SubstanceDO;
import de.pecus.api.repositories.usuarios.EvaluationRepository;
import de.pecus.api.repositories.usuarios.RecipeRepository;
import de.pecus.api.repositories.usuarios.ResultItemRepository;
import de.pecus.api.repositories.usuarios.SubstanceRepository;
import de.pecus.api.util.NameLookup;

/** Input validation of POST /evaluation, without a database. */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EvaluationValidationTest {

    @Mock EvaluationRepository evaluationRepository;
    @Mock ResultItemRepository resultItemRepository;
    @Mock RecipeRepository recipeRepository;
    @Mock SubstanceRepository substanceRepository;
    @Mock NameLookup nameLookup;
    @Mock Ownership ownership;
    @InjectMocks EvaluationControllerImpl controller;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
        when(nameLookup.productExists(1L)).thenReturn(true);
        when(ownership.mayChange(1L)).thenReturn(true);
        when(nameLookup.ingredientExists(10L)).thenReturn(true);
        when(recipeRepository.findAllById(any())).thenReturn(Arrays.asList(
                recipe(100L, 1L, 10L, true), recipe(200L, 2L, 10L, true), recipe(300L, 1L, 10L, false)));
        SubstanceDO substance = new SubstanceDO();
        substance.setId(10L);
        substance.setActive(true);
        when(substanceRepository.findAllById(any())).thenReturn(Collections.singletonList(substance));
        when(evaluationRepository.saveAndFlush(any())).thenAnswer(call -> {
            EvaluationDO saved = call.getArgument(0);
            saved.setId(7L);
            return saved;
        });
    }

    private static RecipeDO recipe(long id, long product, long ingredient, boolean active) {
        RecipeDO recipe = new RecipeDO();
        recipe.setId(id);
        recipe.setProductId(product);
        recipe.setSubstanceId(ingredient);
        recipe.setActive(active);
        return recipe;
    }

    private static String item(long recipeId, String mean, String std) {
        return "{\"recipeId\":" + recipeId + ",\"ingredientId\":10,\"ingredientMeanPercentage\":" + mean
                + ",\"ingredientStdPercentage\":" + std + "}";
    }

    private ResultActions send(String body) throws Exception {
        return mvc.perform(post("/evaluation").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private void rejected(String body) throws Exception {
        send(body).andExpect(status().isBadRequest());
        verify(evaluationRepository, never()).saveAndFlush(any());
    }

    private static String body(String items) {
        return "{\"idProduct\":1,\"resultList\":[" + items + "]}";
    }

    @Test
    void acceptsAValidEvaluationIncludingTheBounds() throws Exception {
        send(body(item(100, "100", "0") + "," + item(100, "0", "100"))).andExpect(status().isCreated());
    }

    @ParameterizedTest
    @ValueSource(strings = {"\"NaN\"", "\"Infinity\"", "1e999", "-0.1", "100.01", "\"abc\""})
    void rejectsImpossibleMeanAndStd(String value) throws Exception {
        rejected(body(item(100, value, "1")));
        rejected(body(item(100, "1", value)));
        rejected("{\"idProduct\":1,\"ingredientMeanPercentage\":" + value + ",\"resultList\":[" + item(100, "1", "1") + "]}");
    }

    @ParameterizedTest
    @ValueSource(longs = {999, 200, 300})
    void rejectsRecipesThatAreUnknownForeignOrRemoved(long recipeId) throws Exception {
        rejected(body(item(recipeId, "1", "1")));
    }

    @Test
    void rejectsTopLevelReferencesThatAreNotInTheResultList() throws Exception {
        rejected("{\"idProduct\":1,\"idRecipe\":999,\"resultList\":[" + item(100, "1", "1") + "]}");
        rejected("{\"idProduct\":1,\"idIngredient\":999,\"resultList\":[" + item(100, "1", "1") + "]}");
    }

    @Test
    void capsTheNumberOfResultItems() throws Exception {
        send(body(String.join(",", Collections.nCopies(100, item(100, "1", "1"))))).andExpect(status().isCreated());
        send(body(String.join(",", Collections.nCopies(101, item(100, "1", "1"))))).andExpect(status().isBadRequest());
    }
}
