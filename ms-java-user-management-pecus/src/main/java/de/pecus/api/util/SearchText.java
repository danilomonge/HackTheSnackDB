package de.pecus.api.util;

import java.text.Normalizer;
import java.util.Locale;

import de.pecus.api.constant.DataConstants;

/**
 * How product and ingredient names are written and compared.
 *
 * Stored names are upper-case and composed (NFC). Searching folds accents on
 * both sides with the same character table: {@link #fold(String)} for the term
 * and SQL {@code TRANSLATE(..., ACCENTED, PLAIN)} for the column, so "café",
 * "cafe" and "CAFÉ" all find each other.
 */
public final class SearchText {

    public static final String ACCENTED =
            "ÀÁÂÃÄÅÇÈÉÊËÌÍÎÏÑÒÓÔÕÖØÙÚÛÜÝàáâãäåçèéêëìíîïñòóôõöøùúûüýÿ";
    public static final String PLAIN =
            "AAAAAACEEEEIIIINOOOOOOUUUUYAAAAAACEEEEIIIINOOOOOOUUUUYY";

    private SearchText() {
    }

    /** The stored form of a name: upper-cased first, then cut ("ß" becomes "SS"). */
    public static String canonicalName(String raw) {
        if (raw == null) {
            return null;
        }
        String name = Normalizer.normalize(raw.replace("\u0000", "").trim(), Normalizer.Form.NFC)
                .toUpperCase(Locale.ROOT);
        int max = DataConstants.MAX_SIZE_ID_NOMBRE;
        // The database counts code points, not Java chars.
        if (name.codePointCount(0, name.length()) > max) {
            name = name.substring(0, name.offsetByCodePoints(0, max)).trim();
        }
        return name;
    }

    /** A search term without accents, in upper case; null stays null. */
    public static String fold(String term) {
        if (term == null) {
            return null;
        }
        String composed = Normalizer.normalize(term.replace("\u0000", "").trim(), Normalizer.Form.NFC)
                .toUpperCase(Locale.ROOT);
        StringBuilder folded = new StringBuilder(composed.length());
        for (char c : composed.toCharArray()) {
            int at = ACCENTED.indexOf(c);
            folded.append(at < 0 ? c : PLAIN.charAt(at));
        }
        return folded.toString();
    }
}
