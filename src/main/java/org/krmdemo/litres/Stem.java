package org.krmdemo.litres;

import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * The stem of a Russian word by the Snowball algorithm (https://snowballstem.org/algorithms/russian/stemmer.html), so
 * that "в Крыму" finds "Крым". Other words stay as they are: for them the start of a word is enough.
 *
 * <p>Expects lower case with е instead of ё, as {@link TextMatch#words} gives it.
 */
final class Stem {

    private static final String VOWELS = "аеиоуыэюя";
    /** Endings marked with '+' count only after а or я, which stays. Longer endings go first. */
    private static final List<String> GERUND = sorted("+вшись", "+вши", "+в", "ившись", "ывшись", "ивши", "ывши", "ив", "ыв");
    private static final List<String> ADJECTIVE = sorted("ее", "ие", "ые", "ое", "ими", "ыми", "ей", "ий", "ый", "ой",
        "ем", "им", "ым", "ом", "его", "ого", "ему", "ому", "их", "ых", "ую", "юю", "ая", "яя", "ою", "ею");
    private static final List<String> PARTICIPLE = sorted("+ем", "+нн", "+вш", "+ющ", "+щ", "ивш", "ывш", "ующ");
    private static final List<String> VERB = sorted("+ла", "+на", "+ете", "+йте", "+ли", "+й", "+л", "+ем", "+н", "+ло",
        "+но", "+ет", "+ют", "+ны", "+ть", "+ешь", "+нно", "ила", "ыла", "ена", "ейте", "уйте", "ите", "или", "ыли",
        "ей", "уй", "ил", "ыл", "им", "ым", "ен", "ило", "ыло", "ено", "ят", "ует", "уют", "ит", "ыт", "ены", "ить",
        "ыть", "ишь", "ую", "ю");
    private static final List<String> NOUN = sorted("а", "ев", "ов", "ие", "ье", "е", "иями", "ями", "ами", "еи", "ии",
        "и", "ией", "ей", "ой", "ий", "й", "иям", "ям", "ием", "ем", "ам", "ом", "о", "у", "ах", "иях", "ях", "ы", "ь",
        "ию", "ью", "ю", "ия", "ья", "я");

    private Stem() {
    }

    static String of(String word) {
        int rv = 0;
        while (rv < word.length() && VOWELS.indexOf(word.charAt(rv)) < 0) {
            rv++;
        }
        rv++;
        if (rv >= word.length()) {
            return word;
        }
        String head = word.substring(0, rv);
        String w = word.substring(rv);

        String s = cut(w, GERUND);
        if (s == null) {
            for (String reflexive : List.of("ся", "сь")) {
                if (w.endsWith(reflexive)) {
                    w = w.substring(0, w.length() - 2);
                    break;
                }
            }
            s = cut(w, ADJECTIVE);
            if (s != null) {
                String p = cut(s, PARTICIPLE);
                s = p == null ? s : p;
            } else {
                s = cut(w, VERB);
                if (s == null) {
                    s = cut(w, NOUN);
                }
            }
        }
        w = s == null ? w : s;
        if (w.endsWith("и")) {
            w = w.substring(0, w.length() - 1);
        }
        int r2 = region(word, region(word, 0)) - rv;
        for (String derived : List.of("ость", "ост")) {
            if (w.endsWith(derived) && w.length() - derived.length() >= r2) {
                w = w.substring(0, w.length() - derived.length());
                break;
            }
        }
        for (String superlative : List.of("ейше", "ейш")) {
            if (w.endsWith(superlative)) {
                w = w.substring(0, w.length() - superlative.length());
                break;
            }
        }
        if (w.endsWith("нн") || w.endsWith("ь")) {
            w = w.substring(0, w.length() - 1);
        }
        return head + w;
    }

    /** The word without its longest ending from the list, or null if it has none. */
    private static String cut(String w, List<String> endings) {
        for (String e : endings) {
            boolean afterA = e.charAt(0) == '+';
            String end = afterA ? e.substring(1) : e;
            if (w.endsWith(end)) {
                String rest = w.substring(0, w.length() - end.length());
                if (!afterA || rest.endsWith("а") || rest.endsWith("я")) {
                    return rest;
                }
            }
        }
        return null;
    }

    /** The place after the first consonant that follows a vowel. */
    private static int region(String word, int from) {
        for (int i = from + 1; i < word.length(); i++) {
            if (VOWELS.indexOf(word.charAt(i)) < 0 && VOWELS.indexOf(word.charAt(i - 1)) >= 0) {
                return i + 1;
            }
        }
        return word.length();
    }

    private static List<String> sorted(String... endings) {
        return Arrays.stream(endings)
            .sorted(Comparator.comparingInt((String e) -> e.replace("+", "").length()).reversed()).toList();
    }
}
