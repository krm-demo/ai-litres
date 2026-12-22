package org.krmdemo.litres;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Finds words in titles and names: letter case, punctuation and е/ё do not matter, a word may be only started,
 * and longer words may have a typo. Numbers must be the same: volume 61 is not volume 62.
 */
final class TextMatch {

    /** No match. */
    static final int NONE = -1;
    /** The least score of a match that needed a typo to be forgiven. */
    static final int SIMILAR = 1000;

    private TextMatch() {
    }

    static List<String> words(String text) {
        List<String> words = new ArrayList<>();
        if (text != null) {
            for (String w : text.toLowerCase(Locale.ROOT).replace('ё', 'е').split("[^\\p{L}\\p{N}]+")) {
                if (!w.isEmpty()) {
                    words.add(w);
                }
            }
        }
        return words;
    }

    /**
     * Compares a query with a text: every word of the query must be in the text.
     *
     * @return {@link #NONE}, or how far the match is from a perfect one (0); from {@link #SIMILAR} up it has typos
     */
    static int score(List<String> query, List<String> text) {
        int score = 0;
        for (String q : query) {
            int best = NONE;
            for (String t : text) {
                int s = word(q, t);
                if (s != NONE && (best == NONE || s < best)) {
                    best = s;
                }
            }
            if (best == NONE) {
                return NONE;
            }
            score += best;
        }
        return score + Math.max(0, text.size() - query.size());
    }

    private static int word(String q, String t) {
        if (q.equals(t)) {
            return 0;
        }
        if (q.chars().anyMatch(Character::isDigit)) {
            return NONE;
        }
        if (q.length() >= 3 && t.startsWith(q)) {
            return 10;
        }
        int allowed = q.length() < 4 ? 0 : q.length() < 8 ? 1 : 2;
        if (allowed == 0 || Math.abs(q.length() - t.length()) > allowed) {
            return NONE;
        }
        int d = distance(q, t);
        return d <= allowed ? SIMILAR * d : NONE;
    }

    /** Edits between two words; two neighbouring letters swapped count as one. */
    private static int distance(String a, String b) {
        int[][] d = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) {
            for (int j = 0; j <= b.length(); j++) {
                if (i == 0 || j == 0) {
                    d[i][j] = i + j;
                    continue;
                }
                int change = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                d[i][j] = Math.min(Math.min(d[i - 1][j], d[i][j - 1]) + 1, d[i - 1][j - 1] + change);
                if (i > 1 && j > 1 && a.charAt(i - 1) == b.charAt(j - 2) && a.charAt(i - 2) == b.charAt(j - 1)) {
                    d[i][j] = Math.min(d[i][j], d[i - 2][j - 2] + 1);
                }
            }
        }
        return d[a.length()][b.length()];
    }
}
