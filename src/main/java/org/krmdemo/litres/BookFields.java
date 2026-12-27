package org.krmdemo.litres;

import java.net.URI;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/** The fields of a book, their types, and the check of every value that comes from outside. */
public final class BookFields {

    enum Type { ID, TEXT, DATE, DATE_TIME, NUMBER, PERCENT, FLAG, TEXTS, LINK, DOWNLOADS, STATUS, FORMAT, LONG_TEXT, RATING, STARS,
        BASIS, PLACES, PERIODS, EVENTS, PEOPLE, KEYWORDS, SENT, PICTURE }

    static final Set<String> STATUSES = Set.of("unread", "reading", "finished", "abandoned");
    static final Set<String> FORMATS = Set.of("ebook", "audiobook", "paper");

    /** How a review and the places, periods and people of a book were found out. */
    static final Set<String> BASES = Set.of("full_text", "text_names", "description");

    private static final int MAX_TEXT = 2000;
    private static final int MAX_LONG_TEXT = 6000;
    private static final int MAX_LIST = 100;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,63}");
    /** Words that are paths of the API, so they cannot be ids. */
    private static final Set<String> NOT_IDS = Set.of("search", "import");
    /** Query parameters that carry a login: a stored link must work only with the reader's own sign-in. */
    private static final Pattern SECRET_PARAM = Pattern.compile(
        "(?i)(^|&)(sid|session|sessionid|session_id|token|access_token|auth|key|password|pwd)=");

    /** Where a picture is, without the width and ".webp" at the end: the kind, the id and the start of its SHA-256. */
    private static final Pattern PICTURE_PATH = Pattern.compile("/pictures/[a-z]+/[A-Za-z0-9][A-Za-z0-9._-]{0,63}/[0-9a-f]{12}");
    private static final int MAX_PIXELS = 20_000;

    /** All fields, in the order the API writes them. */
    static final Map<String, Type> TYPES = types();

    private BookFields() {
    }

    private static Map<String, Type> types() {
        Map<String, Type> t = new LinkedHashMap<>();
        t.put("id", Type.ID);
        t.put("litres_id", Type.NUMBER);
        t.put("title", Type.TEXT);
        t.put("title_alt", Type.TEXT);
        t.put("authors", Type.TEXTS);
        t.put("translators", Type.TEXTS);
        t.put("series", Type.TEXTS);
        t.put("genres", Type.TEXTS);
        t.put("language", Type.TEXT);
        t.put("format", Type.FORMAT);
        t.put("source", Type.TEXT);
        t.put("purchased_at", Type.DATE_TIME);
        t.put("date_written_at", Type.DATE);
        t.put("publication_date", Type.DATE);
        t.put("on_sale_at", Type.DATE_TIME);
        t.put("status", Type.STATUS);
        t.put("finished_on", Type.DATE);
        t.put("last_read_at", Type.DATE_TIME);
        t.put("read_percent", Type.PERCENT);
        t.put("is_finished", Type.FLAG);
        t.put("isbn", Type.TEXT);
        t.put("rightholder", Type.TEXT);
        t.put("length_raw", Type.NUMBER);
        t.put("art_type", Type.NUMBER);
        t.put("url", Type.LINK);
        t.put("download_links", Type.DOWNLOADS);
        t.put("cover", Type.PICTURE);
        t.put("rating_avg", Type.RATING);
        t.put("rating_count", Type.NUMBER);
        t.put("my_rating", Type.STARS);
        t.put("my_review", Type.LONG_TEXT);
        t.put("my_reviewed_at", Type.DATE_TIME);
        t.put("sent", Type.SENT);
        t.put("gist", Type.TEXT);
        t.put("setting", Type.TEXT);
        t.put("places", Type.PLACES);
        t.put("periods", Type.PERIODS);
        t.put("events", Type.EVENTS);
        t.put("people", Type.PEOPLE);
        t.put("keywords", Type.KEYWORDS);
        t.put("reader_words", Type.TEXTS);
        t.put("review_ru", Type.LONG_TEXT);
        t.put("review_en", Type.LONG_TEXT);
        t.put("index_basis", Type.BASIS);
        t.put("indexed_on", Type.DATE);
        t.put("indexed_by", Type.TEXT);
        t.put("description", Type.LONG_TEXT);
        t.put("recommended", Type.FLAG);
        t.put("is_public", Type.FLAG);
        return t;
    }

    /** Checks an id. */
    static String id(String id) {
        if (id == null || !ID.matcher(id).matches() || NOT_IDS.contains(id)) {
            throw new Refusal(400, "id must be 1-64 letters, digits, '.', '_' or '-', got: " + id);
        }
        return id;
    }

    /**
     * Checks the fields of one book from a request.
     *
     * @param input JSON object of the request
     * @return the same fields with checked values; a {@code null} value stays {@code null} ("unknown")
     */
    static Map<String, Object> check(Map<?, ?> input) {
        Map<String, Object> out = new LinkedHashMap<>();
        input.forEach((k, v) -> {
            String name = String.valueOf(k);
            Type type = TYPES.get(name);
            if (type == null) {
                throw new Refusal(400, "unknown field: " + name);
            }
            out.put(name, v == null ? null : value(name, type, v));
        });
        return out;
    }

    static Object value(String name, Type type, Object v) {
        return switch (type) {
            case ID -> id(v instanceof String || v instanceof Integer || v instanceof Long ? v.toString() : null);
            case TEXT -> text(name, v);
            case DATE -> {
                String s = text(name, v);
                try {
                    yield LocalDate.parse(s).toString();
                } catch (DateTimeException e) {
                    throw new Refusal(400, name + " must be a date like 2026-12-21, got: " + s);
                }
            }
            case DATE_TIME -> {
                String s = text(name, v);
                try {
                    LocalDateTime.parse(s);
                    yield s;
                } catch (DateTimeException e) {
                    throw new Refusal(400, name + " must be a date and time like 2026-12-21T18:30:00, got: " + s);
                }
            }
            case NUMBER -> number(name, v);
            case PERCENT -> {
                long n = number(name, v);
                if (n > 100) {
                    throw new Refusal(400, name + " must be from 0 to 100, got: " + n);
                }
                yield n;
            }
            case FLAG -> {
                if (v instanceof Boolean) {
                    yield v;
                }
                throw new Refusal(400, name + " must be true or false");
            }
            case TEXTS -> {
                List<Object> out = new ArrayList<>();
                for (Object o : list(name, v)) {
                    out.add(text(name, o));
                }
                yield out;
            }
            case LINK -> link(name, v);
            case DOWNLOADS -> {
                List<Object> out = new ArrayList<>();
                for (Object o : list(name, v)) {
                    if (!(o instanceof Map<?, ?> m) || !m.keySet().equals(Set.of("format", "url"))) {
                        throw new Refusal(400, name + " must be a list of {\"format\", \"url\"}");
                    }
                    Map<String, Object> link = new LinkedHashMap<>();
                    link.put("format", text(name, m.get("format")));
                    link.put("url", link(name, m.get("url")));
                    out.add(link);
                }
                yield out;
            }
            case STATUS -> oneOf(name, STATUSES, v);
            case FORMAT -> oneOf(name, FORMATS, v);
            case LONG_TEXT -> text(name, v, MAX_LONG_TEXT);
            case RATING -> {
                if (v instanceof Number n && n.doubleValue() >= 0 && n.doubleValue() <= 5) {
                    yield n.doubleValue();
                }
                throw new Refusal(400, name + " must be a number from 0 to 5");
            }
            case STARS -> {
                long n = number(name, v);
                if (n < 1 || n > 5) {
                    throw new Refusal(400, name + " must be from 1 to 5, got: " + n);
                }
                yield n;
            }
            case BASIS -> oneOf(name, BASES, v);
            case PLACES -> objects(name, v, Set.of("id", "names"),
                Map.of("id", Part.TEXT, "names", Part.TEXTS, "kind", Part.TEXT, "within", Part.TEXTS, "role", Part.TEXT));
            case PERIODS -> objects(name, v, Set.of("from", "to"),
                Map.of("from", Part.YEAR, "to", Part.YEAR, "approximate", Part.FLAG));
            case EVENTS -> objects(name, v, Set.of("id", "names"),
                Map.of("id", Part.TEXT, "names", Part.TEXTS, "kind", Part.TEXT, "from", Part.YEAR, "to", Part.YEAR,
                    "within", Part.TEXTS, "role", Part.TEXT));
            case PEOPLE -> objects(name, v, Set.of("name"),
                Map.of("name", Part.TEXT, "kind", Part.TEXT, "role", Part.TEXT));
            case KEYWORDS -> objects(name, v, Set.of("text"),
                Map.of("text", Part.TEXT, "en", Part.TEXT, "kind", Part.TEXT, "from", Part.YEAR, "to", Part.YEAR,
                    "places", Part.TEXTS));
            case SENT -> objects(name, v, Set.of("to", "date"),
                Map.of("to", Part.TEXT, "date", Part.DATE, "by", Part.TEXT));
            case PICTURE -> picture(name, v);
        };
    }

    /** A picture that scripts/pictures.py made in several widths; {@code width} and {@code height} are those of the original. */
    private static Map<String, Object> picture(String name, Object v) {
        if (!(v instanceof Map<?, ?> m) || !m.keySet().equals(Set.of("path", "widths", "width", "height"))) {
            throw new Refusal(400, name + " must be {\"path\", \"widths\", \"width\", \"height\"}");
        }
        String path = text(name + ".path", m.get("path"));
        if (!PICTURE_PATH.matcher(path).matches()) {
            throw new Refusal(400, name + ".path must be like /pictures/covers/101/0123456789ab");
        }
        List<Object> widths = new ArrayList<>();
        for (Object w : list(name + ".widths", m.get("widths"))) {
            widths.add(pixels(name + ".widths", w));
        }
        if (widths.isEmpty()) {
            throw new Refusal(400, name + ".widths must not be empty");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("path", path);
        out.put("widths", widths);
        out.put("width", pixels(name + ".width", m.get("width")));
        out.put("height", pixels(name + ".height", m.get("height")));
        return out;
    }

    private static long pixels(String name, Object v) {
        long n = number(name, v);
        if (n < 1 || n > MAX_PIXELS) {
            throw new Refusal(400, name + " must be from 1 to " + MAX_PIXELS + ", got: " + n);
        }
        return n;
    }

    /** The parts of a review by a reader; {@code litres.ru} shows them, only the name is replaced by a number. */
    private static final Map<String, Type> REVIEW = Map.of("reader", Type.NUMBER, "written", Type.NUMBER,
        "per_day", Type.NUMBER, "stars", Type.STARS, "date", Type.DATE, "likes", Type.NUMBER, "dislikes", Type.NUMBER,
        "source", Type.TEXT, "text", Type.LONG_TEXT);
    private static final int MAX_REVIEW = 40_000;

    /** Checks one review of a reader; unknown parts are left out. */
    static Map<String, Object> review(Object input) {
        if (!(input instanceof Map<?, ?> m) || !REVIEW.keySet().containsAll(m.keySet()) || m.get("text") == null) {
            throw new Refusal(400, "a review must be an object with text, out of " + REVIEW.keySet().stream().sorted().toList());
        }
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> {
            if (v != null) {
                String part = "reviews." + k;
                out.put(k.toString(), k.equals("text") ? text(part, v, MAX_REVIEW) : value(part, REVIEW.get(k), v));
            }
        });
        return out;
    }

    /** The parts of the objects in a list like {@code places}. */
    private enum Part { TEXT, TEXTS, YEAR, FLAG, DATE }

    private static List<Object> objects(String name, Object v, Set<String> required, Map<String, Part> parts) {
        List<Object> out = new ArrayList<>();
        for (Object o : list(name, v)) {
            if (!(o instanceof Map<?, ?> m) || !parts.keySet().containsAll(m.keySet()) || !m.keySet().containsAll(required)) {
                throw new Refusal(400, name + " must be a list of objects with "
                    + required.stream().sorted().toList() + " out of " + parts.keySet().stream().sorted().toList());
            }
            Map<String, Object> checked = new LinkedHashMap<>();
            m.forEach((k, x) -> {
                String part = name + "." + k;
                checked.put(k.toString(), switch (parts.get(k)) {
                    case TEXT -> text(part, x);
                    case TEXTS -> list(part, x).stream().map(t -> (Object) text(part, t)).toList();
                    case YEAR -> year(part, x);
                    case FLAG -> value(part, Type.FLAG, x);
                    case DATE -> value(part, Type.DATE, x);
                });
            });
            out.add(checked);
        }
        return out;
    }

    /** A year; negative is BCE. */
    static long year(String name, Object v) {
        if (v instanceof Integer n && Math.abs(n) <= 1_000_000) {
            return n;
        }
        throw new Refusal(400, name + " must be a year, negative for BCE");
    }

    private static String text(String name, Object v) {
        return text(name, v, MAX_TEXT);
    }

    private static String text(String name, Object v, int max) {
        if (v instanceof String s && !s.isBlank() && s.length() <= max) {
            return s.strip();
        }
        throw new Refusal(400, name + " must be text of 1 to " + max + " characters");
    }

    private static long number(String name, Object v) {
        if ((v instanceof Integer || v instanceof Long) && ((Number) v).longValue() >= 0) {
            return ((Number) v).longValue();
        }
        throw new Refusal(400, name + " must be a whole number, 0 or more");
    }

    private static List<?> list(String name, Object v) {
        if (v instanceof List<?> list && list.size() <= MAX_LIST) {
            return list;
        }
        throw new Refusal(400, name + " must be a list of at most " + MAX_LIST);
    }

    private static String oneOf(String name, Set<String> allowed, Object v) {
        if (v instanceof String s && allowed.contains(s)) {
            return s;
        }
        throw new Refusal(400, name + " must be one of " + allowed.stream().sorted().toList());
    }

    private static String link(String name, Object v) {
        String s = text(name, v);
        URI uri;
        try {
            uri = URI.create(s);
        } catch (IllegalArgumentException e) {
            throw new Refusal(400, name + " is not a valid link");
        }
        // The message never repeats the link: it may hold the very secret it is refused for.
        if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null) {
            throw new Refusal(400, name + " must start with https://");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null && SECRET_PARAM.matcher(uri.getRawQuery()).find()) {
            throw new Refusal(400, name + " must not contain a login or a session token");
        }
        return s;
    }
}
