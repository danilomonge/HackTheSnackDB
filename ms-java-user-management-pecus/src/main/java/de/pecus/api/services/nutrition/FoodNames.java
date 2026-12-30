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
     * Common ingredients and their generic USDA food, chosen by hand. They are looked up
     * there first: branded foods of the same short name are often something else (chocolate
     * "eggs", flavoured "water", herbs whose label rounds everything to 0).
     * The app's desktop lookup has the same list (hts_lib/backend/nutrition_service.py).
     */
    private static final Map<String, String> USDA_NAMES = Map.ofEntries(
            Map.entry("agave syrup", "Sweetener, syrup, agave"),
            Map.entry("apple juice concentrate", "Apple juice, frozen concentrate, unsweetened, undiluted, without added ascorbic acid"),
            Map.entry("apple puree", "Applesauce, canned, unsweetened, with added ascorbic acid"),
            Map.entry("apricots", "Apricots, raw"),
            Map.entry("banana", "Bananas, raw"),
            Map.entry("bananas", "Bananas, raw"),
            Map.entry("barley", "Barley, pearled, raw"),
            Map.entry("barley malt extract", "Syrups, malt"),
            Map.entry("basil", "Spices, basil, dried"),
            Map.entry("bay leaves", "Spices, bay leaf"),
            Map.entry("beef gelatin", "Gelatins, dry powder, unsweetened"),
            Map.entry("beef tallow", "Fat, beef tallow"),
            Map.entry("beets", "Beets, raw"),
            Map.entry("black currants", "Currants, european black, raw"),
            Map.entry("black pepper", "Spices, pepper, black"),
            Map.entry("carbonated water", "Beverages, carbonated, club soda"),
            Map.entry("cardamom", "Spices, cardamom"),
            Map.entry("carrots", "Carrots, raw"),
            Map.entry("cashews", "Nuts, cashew nuts, raw"),
            Map.entry("cherries", "Cherries, sweet, raw"),
            Map.entry("chicken", "Chicken, broilers or fryers, meat only, raw"),
            Map.entry("cayenne pepper", "Spices, pepper, red or cayenne"),
            Map.entry("chili powder", "Spices, chili powder"),
            Map.entry("chili pepper", "Peppers, hot chili, red, raw"),
            Map.entry("chives", "Chives, raw"),
            Map.entry("chocolate liquor", "Baking chocolate, unsweetened, squares"),
            Map.entry("cinnamon", "Spices, cinnamon, ground"),
            Map.entry("cloves", "Spices, cloves, ground"),
            Map.entry("cocoa", "Cocoa, dry powder, unsweetened"),
            Map.entry("cocoa butter", "Oil, cocoa butter"),
            Map.entry("cocoa powder", "Cocoa, dry powder, unsweetened"),
            Map.entry("coconut", "Nuts, coconut meat, raw"),
            Map.entry("coriander", "Spices, coriander seed"),
            Map.entry("cumin", "Spices, cumin seed"),
            Map.entry("curry powder", "Spices, curry powder"),
            Map.entry("dill", "Dill weed, fresh"),
            Map.entry("egg", "Egg, whole, raw, fresh"),
            Map.entry("eggs", "Egg, whole, raw, fresh"),
            Map.entry("fructose", "Sweeteners, tabletop, fructose, dry, powder"),
            Map.entry("garlic", "Garlic, raw"),
            Map.entry("garlic powder", "Spices, garlic powder"),
            Map.entry("gelatin", "Gelatins, dry powder, unsweetened"),
            Map.entry("ginger", "Ginger root, raw"),
            Map.entry("glucose syrup", "Syrups, corn, light"),
            Map.entry("gluten", "Vital wheat gluten"),
            Map.entry("lecithin", "Oil, soybean lecithin"),
            Map.entry("lemon", "Lemons, raw, without peel"),
            Map.entry("lemon juice", "Lemon juice, raw"),
            Map.entry("lime juice", "Lime juice, raw"),
            Map.entry("locust bean gum", "Gums, seed gums (includes locust bean, guar)"),
            Map.entry("malt extract", "Syrups, malt"),
            Map.entry("mango", "Mangos, raw"),
            Map.entry("milk powder", "Milk, dry, whole, without added vitamin D"),
            Map.entry("mint", "Peppermint, fresh"),
            Map.entry("molasses", "Molasses"),
            Map.entry("mushrooms", "Mushrooms, white, raw"),
            Map.entry("mustard", "Mustard, prepared, yellow"),
            Map.entry("nougat", "Candies, nougat, with almonds"),
            Map.entry("nutmeg", "Spices, nutmeg, ground"),
            Map.entry("onion", "Onions, raw"),
            Map.entry("onion powder", "Spices, onion powder"),
            Map.entry("onions", "Onions, raw"),
            Map.entry("oregano", "Spices, oregano, dried"),
            Map.entry("palm kernel oil", "Vegetable oil, palm kernel"),
            Map.entry("paprika", "Spices, paprika"),
            Map.entry("parsley", "Spices, parsley, dried"),
            Map.entry("peaches", "Peaches, yellow, raw"),
            Map.entry("peanuts", "Peanuts, all types, raw"),
            Map.entry("pears", "Pears, raw"),
            Map.entry("peas", "Peas, green, raw"),
            Map.entry("pectin", "Pectin, unsweetened, dry mix"),
            Map.entry("pistachios", "Nuts, pistachio nuts, raw"),
            Map.entry("pork gelatin", "Gelatins, dry powder, unsweetened"),
            Map.entry("potato", "Potatoes, flesh and skin, raw"),
            Map.entry("potato flakes", "Potatoes, mashed, dehydrated, flakes without milk, dry form"),
            Map.entry("red cabbage", "Cabbage, red, raw"),
            Map.entry("red wine", "Alcoholic beverage, wine, table, red"),
            Map.entry("rosemary", "Spices, rosemary, dried"),
            Map.entry("rye", "Rye grain"),
            Map.entry("shea butter", "Oil, sheanut"),
            Map.entry("sodium bicarbonate", "Leavening agents, baking soda"),
            Map.entry("soy", "Soybeans, mature seeds, raw"),
            Map.entry("soy lecithin", "Oil, soybean lecithin"),
            Map.entry("soy milk", "Soymilk, original and vanilla, unfortified"),
            Map.entry("soy protein", "Soy protein isolate"),
            Map.entry("soybeans", "Soybeans, mature seeds, raw"),
            Map.entry("spelt flour", "Spelt, uncooked"),
            Map.entry("starch", "Cornstarch"),
            Map.entry("tart cherries", "Cherries, sour, red, raw"),
            Map.entry("thyme", "Spices, thyme, dried"),
            Map.entry("tomato", "Tomatoes, red, ripe, raw, year round average"),
            Map.entry("tomatoes", "Tomatoes, red, ripe, raw, year round average"),
            Map.entry("tuna", "Fish, tuna, fresh, yellowfin, raw"),
            Map.entry("turkey", "Turkey, whole, meat only, raw"),
            Map.entry("turmeric", "Spices, turmeric, ground"),
            Map.entry("vinegar", "Vinegar, distilled"),
            Map.entry("wheat", "Wheat, soft red winter"),
            Map.entry("wheat gluten", "Vital wheat gluten"),
            Map.entry("wheat protein", "Vital wheat gluten"),
            Map.entry("whey", "Whey, sweet, fluid"),
            Map.entry("whey powder", "Whey, sweet, dried"),
            Map.entry("whey protein", "Beverages, Protein powder whey based"),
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
            "oil", "vegetable oil",
            "pea protein", "organic pea protein powder",
            "psyllium husk", "whole psyllium husks",
            "rice flakes", "rice flake",
            "vanilla sugar", "vanilla sugar, vanilla");

    private FoodNames() {
    }

    /** The name to look for among the generic foods: USDA's own name if it is known. */
    static String usdaName(String ingredient) {
        String name = ingredient.trim();
        return USDA_NAMES.getOrDefault(name.toLowerCase(Locale.ROOT), name);
    }

    /** Whether the generic food was chosen by hand, so that it goes before branded ones. */
    static boolean hasUsdaName(String ingredient) {
        return USDA_NAMES.containsKey(ingredient.trim().toLowerCase(Locale.ROOT));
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
