package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class TextMatchTest {

    static int score(String query, String text) {
        return TextMatch.score(TextMatch.words(query), TextMatch.words(text));
    }

    @Test
    void caseYoAndPunctuationDoNotMatter() {
        assertEquals(0, score("ЕЛКА", "Ёлка"));
        assertEquals(0, score("мастер, и маргарита!", "Мастер и Маргарита"));
    }

    @Test
    void aWordMayBeOnlyStarted() {
        int s = score("марг", "Мастер и Маргарита");
        assertTrue(s > 0 && s < TextMatch.SIMILAR);
    }

    @Test
    void typosAreSimilarNotExact() {
        assertTrue(score("Мастер и Маргорита", "Мастер и Маргарита") >= TextMatch.SIMILAR);
        assertTrue(score("Matser", "Master and Margarita") >= TextMatch.SIMILAR);
        assertEquals(TextMatch.NONE, score("Мистика", "Мастер и Маргарита"));
    }

    @Test
    void numbersMustBeTheSame() {
        assertEquals(TextMatch.NONE, score("Том 1961", "Том 1962"));
    }

    @Test
    void everyWordOfTheQueryIsNeeded() {
        assertEquals(TextMatch.NONE, score("Мастер Дракон", "Мастер и Маргарита"));
    }
}
