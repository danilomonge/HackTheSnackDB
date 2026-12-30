package de.pecus.api.services.nutrition;

import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Nutrition facts of pure substances on ingredient lists that USDA does not have,
 * or only as branded foods with other contents (glucose, water).
 *
 * Energy follows the conversion factors of Regulation (EU) No 1169/2011, Annex XIV:
 * carbohydrate 4, polyols 2.4, fibre 2 and organic acids 3 kcal per gram; minerals have
 * none. Sodium is its share of the molar mass (Na 22.99 g/mol; monosodium glutamate as
 * the monohydrate that is sold). A value without such a source is null ("not available").
 * All are for the dry, pure substance.
 *
 * The app's desktop lookup has the same list (hts_lib/backend/nutrition_service.py).
 */
final class PureSubstances {

    private static final Map<String, Map<String, Object>> FACTS = new HashMap<>();

    static {
        //                          kcal, carbs, fat, protein (g), sodium (mg) per 100 g
        add("dextrose", 400.0, 100.0, 0.0, 0.0, 0.0);
        add("lactose", 400.0, 100.0, 0.0, 0.0, 0.0);
        add("maltodextrin", 400.0, 100.0, 0.0, 0.0, 0.0);
        add("sorbitol", 240.0, 100.0, 0.0, 0.0, 0.0);
        add("glucose", 400.0, 100.0, 0.0, 0.0, 0.0);
        add("cellulose", 200.0, null, 0.0, 0.0, 0.0);
        add("inulin", 200.0, null, 0.0, 0.0, 0.0);
        add("citric acid", 300.0, null, 0.0, 0.0, 0.0);
        add("lactic acid", 300.0, null, 0.0, 0.0, 0.0);
        add("malic acid", 300.0, null, 0.0, 0.0, 0.0);
        add("tartaric acid", 300.0, null, 0.0, 0.0, 0.0);
        add("ammonium bicarbonate", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("calcium carbonate", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("iron", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("phosphoric acid", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("potassium carbonate", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("potassium chloride", 0.0, 0.0, 0.0, 0.0, 0.0);
        add("sodium carbonate", 0.0, 0.0, 0.0, 0.0, 43380.0);
        add("sodium nitrite", 0.0, 0.0, 0.0, 0.0, 33320.0);
        add("monosodium glutamate", null, null, 0.0, null, 12290.0);
        add("sodium benzoate", null, null, 0.0, null, 15950.0);
        add("water", 0.0, 0.0, 0.0, 0.0, 0.0);
    }

    private PureSubstances() {
    }

    /** Facts in the shape of the USDA lookup, or null if this is none of the substances. */
    static Map<String, Object> find(String ingredient) {
        return FACTS.get(ingredient.trim().toLowerCase(Locale.ROOT));
    }

    private static void add(String name, Double kcal, Double carbs, Double fat, Double protein, Double sodium) {
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("name", name);
        data.put("kcal", kcal);
        data.put("carbs", carbs);
        data.put("fat", fat);
        data.put("protein", protein);
        data.put("sodium", sodium);
        data.put("per", "100g");
        FACTS.put(name, Collections.unmodifiableMap(data));
    }
}
