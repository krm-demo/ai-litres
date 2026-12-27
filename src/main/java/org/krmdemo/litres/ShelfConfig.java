package org.krmdemo.litres;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * Who may open the closed shelf, and the heading of its page. It is a private file in the closed bucket; the shape is in
 * {@code infra/bookshelf.example.json}. An address that is not in it has no access.
 */
record ShelfConfig(Heading heading, Map<String, Person> people) {

    /** The heading in both languages of the page; the file may leave the English one out, then the other stands in both. */
    record Heading(String russian, String english) {

        String in(ShelfPages.Look look) {
            return look.russian() ? russian : english;
        }
    }

    /** {@code name} is what the other readers see at a downloaded book; {@code null} when the file has none. */
    record Person(Role role, String name) {
    }

    /** The owner also recommends books, clears the history and sees the hidden books. */
    enum Role {
        OWNER, READER
    }

    /** Reads the file; a mistake in it is an error, never an open door. */
    static ShelfConfig parse(String json) {
        try {
            Map<?, ?> file = LibraryApi.JSON.readValue(json, Map.class);
            if (!(file.get("heading") instanceof String heading) || !(file.get("people") instanceof List<?> list)) {
                throw new IllegalStateException("the configuration of the shelf needs heading and people");
            }
            Map<String, Person> people = new HashMap<>();
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> person) || !(person.get("email") instanceof String email)
                    || !(person.get("role") instanceof String role)) {
                    throw new IllegalStateException("everybody in the configuration of the shelf needs email and role");
                }
                people.put(mailbox(email), new Person(Role.valueOf(role.toUpperCase(Locale.ROOT)),
                    person.get("name") instanceof String name && !name.isBlank() ? name.strip() : null));
            }
            String english = file.get("heading_en") instanceof String en && !en.isBlank() ? en.strip() : heading;
            return new ShelfConfig(new Heading(heading, english), Map.copyOf(people));
        } catch (JsonProcessingException e) {
            // Without the cause: its message quotes the file, and the file has addresses.
            throw new IllegalStateException("the configuration of the shelf is not valid JSON");
        }
    }

    Optional<Role> role(String email) {
        return Optional.ofNullable(people.get(mailbox(email))).map(Person::role);
    }

    /** The name of a person on the list, or {@code null}. */
    String name(String email) {
        Person person = people.get(mailbox(email));
        return person == null ? null : person.name();
    }

    /** One spelling for one mailbox: letter case never matters, and Gmail ignores dots and everything after a plus. */
    private static String mailbox(String email) {
        String e = email.strip().toLowerCase(Locale.ROOT);
        int at = e.lastIndexOf('@');
        String host = e.substring(at + 1);
        if (at < 1 || !host.equals("gmail.com") && !host.equals("googlemail.com")) {
            return e;
        }
        return e.substring(0, at).replaceFirst("\\+.*", "").replace(".", "") + "@gmail.com";
    }
}
