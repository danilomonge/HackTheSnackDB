package de.pecus.api.services.nutrition;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Compares an ingredient with the name of a generic USDA food, which puts the
 * main word first and adds the state: "Oil, palm", "Bananas, raw", "Spices, paprika".
 *
 * Both must consist of the same words. Only word order, plural, the state "raw" /
 * "fresh" / "anhydrous" and a few leading categories are ignored, so "palm oil"
 * is not "Oil, palm kernel" and "tomato" is not "Tomato powder".
 */
final class FoodNames {

    private static final Set<String> STATES = Set.of("raw", "fresh", "anhydrous");
    /** Not "fat": "Fat, chicken" is not chicken. */
    private static final Set<String> CATEGORIES = Set.of("spices", "nuts", "seeds", "leavening agents");

    /**
     * Common ingredients whose USDA name has other or more words, chosen by hand.
     * The app's desktop lookup has the same list (hts_lib/backend/nutrition_service.py).
     */
    private static final Map<String, String> USDA_NAMES = Map.ofEntries(
            Map.entry("agave syrup", "Sweetener, syrup, agave"),
            Map.entry("apple juice concentrate", "Apple juice, frozen concentrate, unsweetened, undiluted, without added ascorbic acid"),
            Map.entry("apple puree", "Applesauce, canned, unsweetened, with added ascorbic acid"),
            Map.entry("barley malt extract", "Syrups, malt"),
            Map.entry("beef gelatin", "Gelatins, dry powder, unsweetened"),
            Map.entry("beef tallow", "Fat, beef tallow"),
            Map.entry("black currants", "Currants, european black, raw"),
            Map.entry("carbonated water", "Beverages, carbonated, club soda"),
            Map.entry("chocolate liquor", "Baking chocolate, unsweetened, squares"),
            Map.entry("cloves", "Spices, cloves, ground"),
            Map.entry("cocoa butter", "Oil, cocoa butter"),
            Map.entry("coriander", "Spices, coriander seed"),
            Map.entry("cumin", "Spices, cumin seed"),
            Map.entry("dill", "Dill weed, fresh"),
            Map.entry("fructose", "Sweeteners, tabletop, fructose, dry, powder"),
            Map.entry("glucose syrup", "Syrups, corn, light"),
            Map.entry("gluten", "Vital wheat gluten"),
            Map.entry("locust bean gum", "Gums, seed gums (includes locust bean, guar)"),
            Map.entry("malt extract", "Syrups, malt"),
            Map.entry("milk powder", "Milk, dry, whole, without added vitamin D"),
            Map.entry("nutmeg", "Spices, nutmeg, ground"),
            Map.entry("nougat", "Candies, nougat, with almonds"),
            Map.entry("palm kernel oil", "Vegetable oil, palm kernel"),
            Map.entry("pectin", "Pectin, unsweetened, dry mix"),
            Map.entry("pork gelatin", "Gelatins, dry powder, unsweetened"),
            Map.entry("potato", "Potatoes, flesh and skin, raw"),
            Map.entry("potato flakes", "Potatoes, mashed, dehydrated, flakes without milk, dry form"),
            Map.entry("red wine", "Alcoholic beverage, wine, table, red"),
            Map.entry("shea butter", "Oil, sheanut"),
            Map.entry("sodium bicarbonate", "Leavening agents, baking soda"),
            Map.entry("soy", "Soybeans, mature seeds, raw"),
            Map.entry("soy lecithin", "Oil, soybean lecithin"),
            Map.entry("soy milk", "Soymilk, original and vanilla, unfortified"),
            Map.entry("soy protein", "Soy protein isolate"),
            Map.entry("soybeans", "Soybeans, mature seeds, raw"),
            Map.entry("starch", "Cornstarch"),
            Map.entry("wheat", "Wheat, soft red winter"),
            Map.entry("wheat gluten", "Vital wheat gluten"),
            Map.entry("wheat protein", "Vital wheat gluten"),
            Map.entry("whey", "Whey, sweet, fluid"),
            Map.entry("whey powder", "Whey, sweet, dried"),
            Map.entry("white wine", "Alcoholic beverage, wine, table, white"),
            Map.entry("whole egg powder", "Egg, whole, dried"),
            Map.entry("whole grain rolled oats", "Cereals, oats, regular and quick, not fortified, dry"),
            Map.entry("whole milk powder", "Milk, dry, whole, without added vitamin D"),
            Map.entry("whole rye flour", "Rye flour, dark"),
            Map.entry("yeast", "Leavening agents, yeast, baker's, compressed"));

    /** The same for ingredients that only branded foods have, under a longer name. */
    private static final Map<String, String> BRANDED_NAMES = Map.of(
            "erythritol", "erythritol sweetener",
            "oat milk", "oatmilk",
            "pea protein", "organic pea protein powder",
            "psyllium husk", "whole psyllium husks",
            "vanilla sugar", "vanilla sugar, vanilla");

    private FoodNames() {
    }

    /** The name to look for among the generic foods: USDA's own name if it is known. */
    static String usdaName(String ingredient) {
        String name = ingredient.trim();
        return USDA_NAMES.getOrDefault(name.toLowerCase(Locale.ROOT), name);
    }

    /** The name to look for among the branded foods. */
    static String brandedName(String ingredient) {
        String name = ingredient.trim();
        return BRANDED_NAMES.getOrDefault(name.toLowerCase(Locale.ROOT), name);
    }

    static boolean sameFood(String ingredient, String description) {
        Set<String> searched = words(ingredient);
        if (searched.isEmpty()) {
            return false;
        }
        if (searched.equals(words(description))) {
            return true;
        }
        int comma = description.indexOf(',');
        return comma > 0
                && CATEGORIES.contains(description.substring(0, comma).trim().toLowerCase(Locale.ROOT))
                && searched.equals(words(description.substring(comma + 1)));
    }

    private static Set<String> words(String name) {
        Set<String> words = new TreeSet<>();
        for (String word : name.toLowerCase(Locale.ROOT).split("[^\\p{L}\\p{N}]+")) {
            if (!word.isEmpty() && !STATES.contains(word)) {
                words.add(singular(word));
            }
        }
        return words;
    }

    private static String singular(String word) {
        int length = word.length();
        if (length > 4 && word.endsWith("ies")) {
            return word.substring(0, length - 3) + "y";
        }
        if (length > 4 && word.endsWith("oes")) {
            return word.substring(0, length - 2);
        }
        if (length > 3 && word.endsWith("s") && !word.endsWith("ss") && !word.endsWith("us") && !word.endsWith("is")) {
            return word.substring(0, length - 1);
        }
        return word;
    }
}
