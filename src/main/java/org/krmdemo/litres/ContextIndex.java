package org.krmdemo.litres;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The search by context: which books are about this, there and then? An inverted index of every word that describes a
 * book (its title and people, the places it plays in with the larger areas around them, events, reviews) plus the
 * years it describes. Built once from all books and kept in memory: a search takes well under a millisecond, fast
 * enough for every key press.
 *
 * <p>Every word of the query must be found, whichever part of the book it is in. A year ("1942"), years
 * ("1941-1945", "1970-е") and a century ("XIX век", "19th century") also match the time that a book describes.
 */
final class ContextIndex {

    /** Where a word was found and how much that tells, most telling first. */
    enum Field {
        TITLE(10, "title"), AUTHOR(9, "author"), SERIES(7, "series"), PLACE(6, "place"), PERSON(6, "character"),
        EVENT(6, "event"),         KEYWORD(5, "topic"), PERIOD(4, "period"), MINOR_PLACE(3, "place"), MINOR_PERSON(3, "character"),
        MINOR_EVENT(3, "event"), LARGER_EVENT(4, "event"),
        GENRE(3, "genre"), GIST(3, "summary"), AREA(2, "place"), EVENT_PERIOD(2, "period"), REVIEW(2, "review"), DESCRIPTION(1, "description");

        final float weight;
        final String label;

        Field(float weight, String label) {
            this.weight = weight;
            this.label = label;
        }
    }

    /** Years, both ends included; negative years are BCE. */
    record Years(int from, int to) {

        boolean overlaps(Years other) {
            return from <= other.to && to >= other.from;
        }
    }

    /** Years of a book: those it describes, or those of an event it touches. */
    private record Dated(Years years, Field field) {
    }

    /** The answer: scores by the number of the book, 0 for a book that does not match, and where the words were found. */
    record Result(float[] scores, List<Set<Field>> fields) {

        /** The parts of a book that matched, in words; none if a list shows them anyway. */
        List<String> found(int book) {
            return EnumSet.of(Field.TITLE, Field.AUTHOR).containsAll(fields.get(book)) ? List.of() : fields.get(book).stream().map(f -> f.label).distinct().toList();
        }
    }

    /** One part of a query: a word, or years, or a number that may be either. */
    private record Part(String word, Years years) {
    }

    private static final float SAME = 1f;
    private static final float SAME_STEM = 0.85f;
    private static final float STARTED = 0.6f;
    private static final float TYPO = 0.2f;

    /** Words that say nothing about a book; a query of nothing else is taken literally. */
    private static final Set<String> STOP = Set.of("в", "во", "на", "и", "с", "со", "о", "об", "про", "из", "за", "по",
        "у", "к", "от", "до", "для", "при", "год", "году", "года", "годы", "гг", "г", "книга", "книги", "the", "of", "in",
        "on", "a", "an", "and", "about", "to", "from", "book", "books", "year", "years");

    private static final String DASH = "\\s*[-–—]\\s*";
    private static final Pattern TIME = Pattern.compile(
        "(?<![\\p{L}\\p{N}])(?:(?<from>\\d{3,4})" + DASH + "(?<to>\\d{3,4})"
            + "|(?<decade>\\d{3}0)(?:" + DASH + "?(?:е|х|ые|ых)|s)"
            + "|(?<century>[ivx]{1,5}|\\d{1,2})(?:" + DASH + "?(?:й|ый|ий|го|ом|м))?\\s*(?:век|века|веке|в\\.)"
            + "|(?<english>\\d{1,2})(?:st|nd|rd|th)\\s+century)(?![\\p{L}\\p{N}])");
    private static final Pattern YEAR = Pattern.compile("[1-9]\\d{2,3}");

    private final int size;
    /** All words in order, so that those with one start are neighbours; {@code postings[i]} tells where words[i] is. */
    private final String[] words;
    private final int[][] postings;
    private final Map<String, int[]> stems = new HashMap<>();
    private final List<List<Dated>> years;

    private ContextIndex(Builder b) {
        size = b.years.size();
        years = b.years;
        words = b.words.keySet().toArray(String[]::new);
        postings = new int[words.length][];
        Map<String, List<Integer>> byStem = new HashMap<>();
        for (int i = 0; i < words.length; i++) {
            postings[i] = b.words.get(words[i]).stream().mapToInt(Integer::intValue).toArray();
            byStem.computeIfAbsent(Stem.of(words[i]), k -> new ArrayList<>()).add(i);
        }
        byStem.forEach((k, v) -> stems.put(k, v.stream().mapToInt(Integer::intValue).toArray()));
    }

    /** Collects the books one after another; their numbers are 0, 1, 2... */
    static final class Builder {

        private static final int FIELD_BITS = 5;

        private final TreeMap<String, Set<Integer>> words = new TreeMap<>();
        private final List<List<Dated>> years = new ArrayList<>();

        /** Starts the next book. */
        Builder book() {
            years.add(new ArrayList<>());
            return this;
        }

        Builder text(Field field, String text) {
            int posting = (years.size() - 1) << FIELD_BITS | field.ordinal();
            for (String w : TextMatch.words(text)) {
                words.computeIfAbsent(w, k -> new HashSet<>()).add(posting);
            }
            return this;
        }

        Builder years(Field field, int from, int to) {
            years.getLast().add(new Dated(new Years(Math.min(from, to), Math.max(from, to)), field));
            return this;
        }

        ContextIndex build() {
            return new ContextIndex(this);
        }
    }

    /** Takes a query apart; one that holds no words is refused. */
    Query query(String text) {
        List<Part> parts = parts(text);
        if (parts.isEmpty()) {
            throw new Refusal(400, "nothing to search for in: " + text);
        }
        return new Query(parts);
    }

    /** A query, ready to be searched as it is written or with typos forgiven. */
    final class Query {

        private final List<Part> parts;

        private Query(List<Part> parts) {
            this.parts = parts;
        }

        Result search(boolean typos) {
            return ContextIndex.this.search(parts, typos);
        }
    }

    private Result search(List<Part> parts, boolean typos) {
        float[] total = new float[size];
        Arrays.fill(total, 1f);
        List<Set<Field>> fields = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            fields.add(EnumSet.noneOf(Field.class));
        }
        for (Part p : parts) {
            float[] best = new float[size];
            Field[] where = new Field[size];
            if (p.word() != null) {
                word(p.word(), best, where, typos);
            }
            if (p.years() != null) {
                time(p.years(), best, where);
            }
            for (int i = 0; i < size; i++) {
                total[i] = best[i] == 0 || total[i] == 0 ? 0 : total[i] + best[i];
                if (where[i] != null) {
                    fields.get(i).add(where[i]);
                }
            }
        }
        return new Result(total, fields);
    }

    private void word(String q, float[] best, Field[] where, boolean typos) {
        int at = Arrays.binarySearch(words, q);
        int first = at >= 0 ? at : -at - 1;
        if (at >= 0) {
            add(at, SAME, best, where);
        }
        boolean number = Character.isDigit(q.charAt(0));
        if (number) {
            return;     // volume 6 is not volume 61
        }
        for (int i : stems.getOrDefault(Stem.of(q), new int[0])) {
            add(i, SAME_STEM, best, where);
        }
        if (q.length() >= 2) {
            for (int i = first; i < words.length && words[i].startsWith(q); i++) {
                add(i, STARTED, best, where);
            }
        }
        if (typos) {
            List<String> one = List.of(q);
            for (int i = 0; i < words.length; i++) {
                if (TextMatch.score(one, List.of(words[i])) >= TextMatch.SIMILAR) {
                    add(i, TYPO, best, where);
                }
            }
        }
    }

    private void add(int word, float quality, float[] best, Field[] where) {
        for (int posting : postings[word]) {
            int book = posting >> Builder.FIELD_BITS;
            Field f = Field.values()[posting & (1 << Builder.FIELD_BITS) - 1];
            better(book, f.weight * quality, f, best, where);
        }
    }

    /** A book about those very years is a better answer than one that covers centuries. */
    private void time(Years asked, float[] best, Field[] where) {
        for (int i = 0; i < size; i++) {
            for (Dated d : years.get(i)) {
                Years y = d.years();
                if (y.overlaps(asked)) {
                    double wider = Math.max(0, (y.to() - y.from()) - (asked.to() - asked.from()));
                    better(i, (float) (d.field().weight / (1 + wider / 50)), d.field(), best, where);
                }
            }
        }
    }

    private static void better(int book, float score, Field f, float[] best, Field[] where) {
        if (score > best[book]) {
            best[book] = score;
            where[book] = f;
        }
    }

    private static List<Part> parts(String query) {
        List<Part> out = new ArrayList<>();
        StringBuilder rest = new StringBuilder();
        Matcher m = TIME.matcher(query.toLowerCase(Locale.ROOT).replace('ё', 'е'));
        while (m.find()) {
            Years y = years(m);
            if (y != null) {
                out.add(new Part(null, y));
                m.appendReplacement(rest, " ");
            }
        }
        m.appendTail(rest);
        List<String> words = TextMatch.words(rest.toString());
        List<String> telling = words.stream().filter(w -> !STOP.contains(w)).toList();
        for (String w : telling.isEmpty() && out.isEmpty() ? words : telling) {
            Integer year = YEAR.matcher(w).matches() ? Integer.valueOf(w) : null;
            out.add(new Part(w, year == null ? null : new Years(year, year)));
        }
        return out;
    }

    private static Years years(Matcher m) {
        if (m.group("from") != null) {
            int a = Integer.parseInt(m.group("from"));
            int b = Integer.parseInt(m.group("to"));
            return new Years(Math.min(a, b), Math.max(a, b));
        }
        if (m.group("decade") != null) {
            int a = Integer.parseInt(m.group("decade"));
            return new Years(a, a + 9);
        }
        String c = m.group("century") != null ? m.group("century") : m.group("english");
        int century = Character.isDigit(c.charAt(0)) ? Integer.parseInt(c) : roman(c);
        return century < 1 || century > 30 ? null : new Years(century * 100 - 99, century * 100);
    }

    private static int roman(String s) {
        int sum = 0;
        for (int i = 0; i < s.length(); i++) {
            int v = digit(s.charAt(i));
            sum += i + 1 < s.length() && v < digit(s.charAt(i + 1)) ? -v : v;
        }
        return sum;
    }

    private static int digit(char c) {
        return c == 'i' ? 1 : c == 'v' ? 5 : 10;
    }
}
