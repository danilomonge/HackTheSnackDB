package de.pecus.api.services.nutrition;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * English names of ingredients as they are written on labels (glossary.tsv).
 * Same list and rules as the app's hts_lib/backend/glossary.py; keep them in sync.
 */
public final class Glossary {

    /** Bracketed notes, percentages and footnote marks. */
    private static final Pattern NOTES = Pattern.compile("\\([^)]*\\)|\\d+([.,]\\d+)?\\s*%|\\*");
    private static final Map<String, String> ENGLISH = load();

    private Glossary() {
    }

    /** The English name, or the cleaned name itself if it is not in the list. */
    public static String english(String name) {
        String plain = NOTES.matcher(name == null ? "" : name).replaceAll(" ").strip().replaceAll("\\s+", " ");
        String known = ENGLISH.get(plain.toLowerCase(Locale.ROOT));
        if (known != null) {
            return known;
        }
        return plain.isEmpty() && name != null ? name : plain;
    }

    private static Map<String, String> load() {
        Map<String, String> names = new HashMap<>();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(
                Glossary.class.getResourceAsStream("/glossary.tsv"), StandardCharsets.UTF_8))) {
            lines.lines().filter(line -> !line.startsWith("#")).map(line -> line.split("\t"))
                    .forEach(pair -> names.put(pair[0], pair[1]));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return names;
    }
}
