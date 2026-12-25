package org.krmdemo.litres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.JsonNode;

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
    void theApprovedYearsAreValidAndEachHasASource() throws Exception {
        Set<Object> ids = new HashSet<>();
        for (JsonNode b : LibraryApi.JSON.readTree(new File("library/original-years.json"))) {
            String title = b.get("title").asText();
            assertTrue(ids.add(b.get("litres_id").asLong()), title);
            assertTrue(b.get("source").asText().startsWith("https://"), title);
            BookFields.check(Map.of("date_written_at", b.get("date_written_at").asText()));
        }
        assertFalse(ids.isEmpty());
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
