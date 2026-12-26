package org.krmdemo.litres;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The fields of an author and the check of every value that comes from outside. */
final class AuthorFields {

    /** All fields, in the order the API writes them. {@code null} stands for a year, which may be before our era. */
    static final Map<String, BookFields.Type> TYPES = types();

    private AuthorFields() {
    }

    private static Map<String, BookFields.Type> types() {
        Map<String, BookFields.Type> t = new LinkedHashMap<>();
        t.put("id", BookFields.Type.ID);
        t.put("name", BookFields.Type.TEXT);
        t.put("name_en", BookFields.Type.TEXT);
        t.put("names", BookFields.Type.TEXTS);
        t.put("born", null);
        t.put("died", null);
        t.put("about_ru", BookFields.Type.LONG_TEXT);
        t.put("about_en", BookFields.Type.LONG_TEXT);
        t.put("wikipedia_ru", BookFields.Type.LINK);
        t.put("wikipedia_en", BookFields.Type.LINK);
        t.put("wikidata", BookFields.Type.TEXT);
        t.put("photo", BookFields.Type.PICTURE);
        t.put("photo_cropped", BookFields.Type.FLAG);
        t.put("photo_by", BookFields.Type.TEXT);
        t.put("photo_license", BookFields.Type.TEXT);
        t.put("photo_license_url", BookFields.Type.LINK);
        t.put("photo_source", BookFields.Type.LINK);
        t.put("sources", BookFields.Type.TEXTS);
        t.put("written_on", BookFields.Type.DATE);
        t.put("written_by", BookFields.Type.TEXT);
        return t;
    }

    /** Checks one author; unknown ({@code null}) values are left out. */
    static Map<String, Object> check(Object input) {
        if (!(input instanceof Map<?, ?> m)) {
            throw new Refusal(400, "an author must be a JSON object");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        m.forEach((k, v) -> {
            String name = String.valueOf(k);
            if (!TYPES.containsKey(name)) {
                throw new Refusal(400, "unknown field: " + name);
            }
            if (v != null) {
                out.put(name, TYPES.get(name) == null ? (Object) BookFields.year(name, v)
                    : BookFields.value(name, TYPES.get(name), v));
            }
        });
        BookFields.id((String) out.get("id"));
        if (!out.containsKey("name") || !(out.get("names") instanceof List<?> names) || names.isEmpty()) {
            throw new Refusal(400, "an author needs id, name, and names as they stand on the books");
        }
        return out;
    }
}
