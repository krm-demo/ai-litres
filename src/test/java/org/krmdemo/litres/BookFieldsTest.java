package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class BookFieldsTest {

    static void refused(String field, Object value) {
        Refusal r = assertThrows(Refusal.class, () -> BookFields.check(Map.of(field, value)), field + "=" + value);
        assertEquals(400, r.status());
    }

    @Test
    void wrongValuesAreRefused() {
        refused("colour", "red");
        refused("title", " ");
        refused("title", 5);
        refused("authors", "one author");
        refused("purchased_at", "2026-12-21");
        refused("date_written_at", "2026-13-01");
        refused("read_percent", 101);
        refused("read_percent", -1);
        refused("is_public", "true");
        refused("status", "lost");
        refused("url", "javascript:alert(1)");
        refused("url", "http://example.org/");
        refused("download_links", List.of("https://example.org/a.epub"));
        refused("id", "a/b");
        refused("id", "import");
    }

    @Test
    void linksWithALoginAreRefusedAndNotRepeated() {
        for (String link : List.of("https://example.org/d?file=1&sid=s3cret", "https://me:s3cret@example.org/")) {
            Refusal r = assertThrows(Refusal.class, () -> BookFields.check(Map.of("url", link)));
            assertFalse(r.getMessage().contains("s3cret"));
        }
    }

    @Test
    void anUnknownValueStaysUnknown() {
        Map<String, Object> in = new HashMap<>();
        in.put("isbn", null);
        assertNull(BookFields.check(in).get("isbn"));
        assertEquals("42", BookFields.check(Map.of("id", 42)).get("id"));
    }
}
