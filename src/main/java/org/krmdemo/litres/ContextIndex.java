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
import java.util.function.IntPredicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * The search by context: which books are about this, there and then? An inverted index of every word that describes a
 * book (its title and people, the places it plays in with the larger areas around them, events, reviews) plus the
 * years it describes. Built once from all books and kept in memory: a search takes well under a millisecond, fast
 * enough for every key press.
 *
 * <p>Every word of the query must be found, whichever part of the book it is in. A year ("1942"), years
 * ("1941-1945", "1970-е") and a century ("XIX век", "19th century") also match the time that a book describes.
 * For a longer description that no book has completely, {@link Query#closest} finds the books that have most of it.
 */
final class ContextIndex {

    /** Where a word was found and how much that tells, most telling first. */
    enum Field {
        TITLE(10, "title"), AUTHOR(9, "author"), SERIES(7, "series"), PLACE(6, "place"), PERSON(6, "character"),
        EVENT(6, "event"),         KEYWORD(5, "topic"), PERIOD(4, "period"), MINOR_PLACE(3, "place"), MINOR_PERSON(3, "character"),
        MINOR_EVENT(3, "event"), LARGER_EVENT(4, "event"),
        GENRE(3, "genre"), GIST(3, "summary"), AREA(2, "place"), EVENT_PERIOD(2, "period"), REVIEW(2, "review"), READERS(2, "readers' words"), DESCRIPTION(1, "description");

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

    /** One part of a query: a word, or years, or a number that may be either. {@code nature}: it follows a word like "river". */
    private record Part(String word, Years years, boolean nature) {
    }

    /** After one of these words a name like "Лена" means the river and not a heroine. */
    private static final Set<String> NATURE = Set.of("река", "горы", "гора", "море", "озеро", "river", "mountains", "sea", "lake").stream()
        .map(Stem::of).collect(Collectors.toUnmodifiableSet());
    /** Where a name of nature may be found then. */
    private static final Set<Field> NOT_PEOPLE = EnumSet.of(Field.TITLE, Field.SERIES, Field.PLACE, Field.MINOR_PLACE, Field.AREA,
        Field.EVENT, Field.MINOR_EVENT, Field.GIST, Field.REVIEW);

    private static final float SAME = 1f;
    private static final Set<Field> ANYWHERE = EnumSet.allOf(Field.class);
    private static final float SAME_STEM = 0.85f;
    private static final float STARTED = 0.6f;
    private static final float TYPO = 0.2f;

    /** Words that say nothing about a book; a query of nothing else is taken literally. */
    private static final Set<String> STOP = Set.of("в", "во", "на", "и", "с", "со", "о", "об", "про", "из", "за", "по",
        "у", "к", "от", "до", "для", "при", "год", "году", "года", "годы", "гг", "г", "книга", "книги", "the", "of", "in",
        "on", "a", "an", "and", "about", "to", "from", "book", "books", "year", "years");

    /**
     * More words of a question that say nothing about a book: "which book did I read where..." Left out only when the closest
     * books are looked for, because a title may have them.
     */
    private static final Set<String> ASKING = Set.of("какой", "какая", "какое", "какие", "какую", "каких", "который", "которая",
        "которой", "которые", "которую", "что", "чтобы", "кто", "где", "когда", "как", "там", "тут", "это", "эта", "эту", "этой", "этот",
        "я", "мы", "ты", "вы", "он", "она", "они", "мне", "меня", "мной", "тебе", "вам", "его", "ее", "их", "мой", "моя", "мою", "моей",
        "моих", "мои", "свой", "своя", "свою", "своим", "своей", "своего", "есть", "был", "была", "были", "быть", "не", "ни", "ли", "но", "а",
        "же", "бы", "то", "со", "ко", "под", "над", "между", "или", "еще", "уже", "очень", "книгу", "книге", "книг", "книжка", "книжку",
        "роман", "романа", "романе", "историю", "история", "читал", "читала", "прочитал", "найди", "найти", "посоветуй", "порекомендуй",
        "порекомендуешь", "посоветуешь", "нибудь", "which", "what", "who", "where", "when", "how", "is", "are", "was", "were", "do", "does",
        "did", "have", "has", "i", "me", "my", "you", "your", "he", "she", "his", "her", "their", "they", "it", "its", "that", "this", "there",
        "with", "for", "by", "at", "or", "not", "some", "any", "find", "read", "recommend", "novel", "story", "please");
    /** The closest books have at least this share of what the query tells, and of what the best of them has. */
    private static final double ENOUGH = 0.4;
    private static final double NEAR_THE_BEST = 0.6;
    private static final int MAX_PARTS = 24;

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
    private final Set<String> nature;

    private ContextIndex(Builder b) {
        size = b.years.size();
        years = b.years;
        nature = b.nature;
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
        private final Set<String> nature = new HashSet<>();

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

        /** Tells that this is the name of a river, mountains, a sea or a lake. */
        Builder nature(String name) {
            TextMatch.words(name).forEach(w -> nature.add(Stem.of(w)));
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

        /** Whether this is a description rather than a few words that must all be there. */
        boolean isLong() {
            return parts.size() > 2;
        }

        /** The books that have the most of the query; only the {@code visible} ones are looked at. */
        Closest closest(IntPredicate visible) {
            return ContextIndex.this.closest(parts, visible);
        }
    }

    /** {@code all} tells that these books have every telling word, {@code typos} that some were forgiven. */
    record Closest(Result result, boolean all, boolean typos) {
    }

    /**
     * Compares books by how much of the query they have. A rare word tells more than a common one, and a word that no book
     * has tells nothing. Books far behind the best one are left out.
     */
    private Closest closest(List<Part> query, IntPredicate visible) {
        List<Part> parts = query.stream().filter(p -> p.word() == null || !ASKING.contains(p.word())).limit(MAX_PARTS).toList();
        float[] scores = new float[size];
        double[] has = new double[size];
        int[] count = new int[size];
        List<Set<Field>> fields = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            fields.add(EnumSet.noneOf(Field.class));
        }
        double all = 0;
        int known = 0;
        boolean typos = false;
        for (Part p : parts) {
            float[] best = new float[size];
            Field[] where = new Field[size];
            int books = find(p, best, where, false, visible);
            if (books == 0 && p.word() != null) {
                books = find(p, best, where, true, visible);
                typos |= books > 0;
            }
            if (books == 0) {
                continue;
            }
            double tells = Math.log(1 + (double) size / books);
            all += tells;
            known++;
            for (int i = 0; i < size; i++) {
                if (best[i] > 0) {
                    has[i] += tells;
                    count[i]++;
                    scores[i] += (float) (tells * (0.4 + 0.06 * best[i]));
                    fields.get(i).add(where[i]);
                }
            }
        }
        double top = Arrays.stream(has).max().orElse(0);
        boolean complete = known == parts.size() && Arrays.stream(count).anyMatch(n -> n == parts.size() && n > 0);
        for (int i = 0; i < size; i++) {
            if (complete ? count[i] < known : count[i] < Math.min(2, parts.size()) || has[i] < Math.max(all * ENOUGH, top * NEAR_THE_BEST)) {
                scores[i] = 0;
            }
        }
        return new Closest(new Result(scores, fields), complete, typos);
    }

    /** Looks for one part in the visible books and counts those that have it. */
    private int find(Part p, float[] best, Field[] where, boolean typos, IntPredicate visible) {
        if (p.word() != null) {
            word(p.word(), best, where, typos, p.nature() && nature.contains(Stem.of(p.word())) ? NOT_PEOPLE : ANYWHERE);
        }
        if (p.years() != null) {
            time(p.years(), best, where);
        }
        int books = 0;
        for (int i = 0; i < size; i++) {
            if (best[i] > 0 && visible.test(i)) {
                books++;
            } else {
                best[i] = 0;
            }
        }
        return books;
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
            find(p, best, where, typos, i -> true);
            for (int i = 0; i < size; i++) {
                total[i] = best[i] == 0 || total[i] == 0 ? 0 : total[i] + best[i];
                if (where[i] != null) {
                    fields.get(i).add(where[i]);
                }
            }
        }
        return new Result(total, fields);
    }

    private void word(String q, float[] best, Field[] where, boolean typos, Set<Field> in) {
        int at = Arrays.binarySearch(words, q);
        int first = at >= 0 ? at : -at - 1;
        if (at >= 0) {
            add(at, SAME, best, where, in);
        }
        boolean number = Character.isDigit(q.charAt(0));
        if (number) {
            return;     // volume 6 is not volume 61
        }
        for (int i : stems.getOrDefault(Stem.of(q), new int[0])) {
            add(i, SAME_STEM, best, where, in);
        }
        if (q.length() >= 2) {
            for (int i = first; i < words.length && words[i].startsWith(q); i++) {
                add(i, STARTED, best, where, in);
            }
        }
        if (typos) {
            List<String> one = List.of(q);
            for (int i = 0; i < words.length; i++) {
                if (TextMatch.score(one, List.of(words[i])) >= TextMatch.SIMILAR) {
                    add(i, TYPO, best, where, in);
                }
            }
        }
    }

    private void add(int word, float quality, float[] best, Field[] where, Set<Field> in) {
        for (int posting : postings[word]) {
            int book = posting >> Builder.FIELD_BITS;
            Field f = Field.values()[posting & (1 << Builder.FIELD_BITS) - 1];
            if (in.contains(f)) {
                better(book, f.weight * quality, f, best, where);
            }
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
                out.add(new Part(null, y, false));
                m.appendReplacement(rest, " ");
            }
        }
        m.appendTail(rest);
        List<String> words = TextMatch.words(rest.toString());
        List<String> telling = words.stream().filter(w -> !STOP.contains(w)).toList();
        String before = "";
        for (String w : telling.isEmpty() && out.isEmpty() ? words : telling) {
            Integer year = YEAR.matcher(w).matches() ? Integer.valueOf(w) : null;
            out.add(new Part(w, year == null ? null : new Years(year, year), NATURE.contains(Stem.of(before))));
            before = w;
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
