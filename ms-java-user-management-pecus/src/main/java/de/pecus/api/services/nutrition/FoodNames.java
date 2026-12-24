package de.pecus.api.services.nutrition;

import java.util.Locale;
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

    private FoodNames() {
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
