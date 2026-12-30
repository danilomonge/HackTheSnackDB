package de.pecus.api;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import de.pecus.api.services.nutrition.Glossary;

class GlossaryTest {

    @Test
    void labelWordingBecomesTheEnglishName() {
        assertEquals("wheat flour", Glossary.english("WEIZENMEHL"));
        assertEquals("wheat flour", Glossary.english(" Weizenmehl*  (glutenhaltig) 45,5 % "));
    }

    @Test
    void otherNamesAreOnlyCleaned() {
        assertEquals("PALM OIL", Glossary.english("PALM  OIL (12%)"));
        assertEquals("(?)", Glossary.english("(?)"));
        assertEquals("", Glossary.english(null));
    }
}
