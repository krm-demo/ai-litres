package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * The pages of the closed shelf, in Russian or in English. Every text stands in the templates in both languages, as
 * <code>{{Скачать|Download}}</code>. The pages look like those of the library.
 */
final class ShelfPages {

    /** What the reader chose here or on krm-demo.org: the skin, or {@code null}, and the language. */
    record Look(String skin, boolean russian) {
    }

    /** The public site: the covers and the pages of the books are there. */
    static final String LIBRARY = "https://books.krm-demo.org";

    /** What every page of the shelf runs. */
    private static final String COMMON = Pages.resource("common.js");
    private static final Comparator<Map<String, Object>> LAST_MARK = Comparator.comparing(b -> (String) b.get("markedAt"));

    /** The templates in one language. */
    private record Words(String list, String history, String visits, String message, String script, String historyScript,
                         String visitsScript, When when, Pages.Format format) {

        Words(boolean russian) {
            this(template("shelf", russian), template("shelf-history", russian), template("shelf-visits", russian),
                template("shelf-message", russian), scripts("shelf", russian), scripts("shelf-history", russian),
                scripts("shelf-visits", russian), new When(russian), new Pages.Format(russian));
        }
    }

    /** Days and times for the templates. The script of the page puts the time of the reader in place of the one of New York. */
    static final class When {

        private final DateTimeFormatter day;
        private final DateTimeFormatter time;

        When(boolean russian) {
            day = DateTimeFormatter.ofPattern(russian ? "dd.MM.yyyy" : "MMM d, yyyy", Locale.US);
            time = DateTimeFormatter.ofPattern(russian ? "dd.MM.yyyy, HH:mm" : "MMM d, yyyy, h:mm a", Locale.US)
                .withZone(ZoneId.of("America/New_York"));
        }

        /** @param date {@code 2026-12-27}, also with a time behind it */
        public String day(String date) {
            return day.format(LocalDate.parse(date.substring(0, 10)));
        }

        public String time(String instant) {
            return time.format(Instant.parse(instant));
        }
    }

    private final Words russian = new Words(true);
    private final Words english = new Words(false);

    private Words words(Look look) {
        return look.russian() ? russian : english;
    }

    /**
     * Who looks at a page.
     *
     * @param email   whose shelf it is
     * @param owner   whether the page is that of the owner
     * @param readers for the owner: on whose behalf the shelf can be looked at, each with {@code id}, {@code name} and {@code email}
     * @param me      the address of the owner who looks on behalf of a reader, else {@code null}
     * @param as      the name of that reader, or {@code null}
     */
    record Viewer(String email, boolean owner, List<Map<String, String>> readers, String me, String as) {
    }

    /** What the browser says about itself; {@code name} is in plain words, or {@code null}. */
    record Device(boolean computer, boolean tablet, String name) {
    }

    /**
     * The page with the books.
     *
     * @param visits for the last lines, without those of the owner; {@code null}: the script asks the shared counter
     */
    String list(Look look, ShelfConfig.Heading heading, Viewer viewer, Device device, Shelf.Contents contents, Map<String, Object> visits) {
        Map<String, Object> vars = new HashMap<>();
        frame(vars, look, viewer, "/", device);
        vars.put("heading", heading.in(look));
        vars.put("books", contents.books());
        List<Map<String, Object>> recommended = recommended(contents);
        long missing = recommended.stream().filter(b -> !(boolean) b.get("downloaded")).count();
        vars.put("missing", missing);
        // Nothing to download, and the last downloads are not in the list any more.
        vars.put("calm", missing == 0 && !recommended.isEmpty() && recommended.stream().noneMatch(b -> (boolean) b.get("recent")));
        vars.put("last", contents.books().stream().filter(b -> b.get("markedAt") != null).max(LAST_MARK).orElse(null));
        vars.put("sent", lastSent(recommended));
        vars.put("files", contents.files());
        vars.put("library", LIBRARY);
        vars.put("counted", visits == null ? null : json(visits));
        return render(words(look).list(), look, vars).replace("/*SCRIPT*/", words(look).script());
    }

    /** For the help in the menu. */
    private static void help(Map<String, Object> vars, Device device) {
        vars.put("computer", device.computer());
        vars.put("tablet", device.tablet());
        vars.put("device", device.name());
    }

    private static List<Map<String, Object>> recommended(Shelf.Contents contents) {
        return contents.books().stream().filter(b -> (boolean) b.get("recommended")).toList();
    }

    /** The day when the last of these books was sent by email, or {@code null}. */
    private static String lastSent(List<Map<String, Object>> books) {
        return books.stream().map(b -> (String) b.get("sent")).filter(Objects::nonNull).max(Comparator.naturalOrder()).orElse(null);
    }

    /** The downloads of the whole shelf, book by book. */
    String history(Look look, Viewer viewer, Device device, List<Map<String, Object>> books, Shelf.Contents contents) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("one", false);
        vars.put("books", books);
        vars.put("empty", books.isEmpty());
        vars.put("all", contents.books().size());
        vars.put("recommended", recommended(contents).size());
        vars.put("mailed", contents.books().stream().filter(b -> b.get("sent") != null).count());
        vars.put("sent", lastSent(contents.books()));
        return historyPage(look, viewer, device, vars);
    }

    /** The downloads of one book. */
    String history(Look look, Viewer viewer, Device device, Map<String, Object> book) {
        return historyPage(look, viewer, device, new HashMap<>(Map.of("one", true, "books", List.of(book),
            "empty", ((List<?>) book.get("downloads")).isEmpty())));
    }

    /** Who opened the shelf and how often. The script of the page draws it, also with what the shared counter knows. */
    String visits(Look look, Viewer viewer, Device device, Map<String, Object> visits) {
        Map<String, Object> vars = new HashMap<>();
        frame(vars, look, viewer, "/visits", device);
        vars.put("since", visits.get("since"));
        vars.put("visits", json(visits));
        return render(words(look).visits(), look, vars).replace("/*SCRIPT*/", words(look).visitsScript());
    }

    private static String json(Map<String, Object> value) {
        try {
            return LibraryApi.JSON.writeValueAsString(value);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * What every page of somebody who signed in needs.
     *
     * @param page where the owner stays when looking on behalf of somebody begins or ends
     */
    private void frame(Map<String, Object> vars, Look look, Viewer viewer, String page, Device device) {
        help(vars, device);
        onBehalf(vars, viewer, page);
        vars.put("skin", look.skin());
        vars.put("when", words(look).when());
        vars.put("email", viewer.email());
        vars.put("owner", viewer.owner());
        vars.put("readers", viewer.readers());
    }

    /** For the bar that says on whose behalf the owner looks. */
    private static void onBehalf(Map<String, Object> vars, Viewer viewer, String page) {
        vars.put("me", viewer.me());
        vars.put("as", viewer.as());
        vars.put("page", page);
    }

    private String historyPage(Look look, Viewer viewer, Device device, Map<String, Object> vars) {
        frame(vars, look, viewer, "/history", device);
        return render(words(look).history(), look, vars).replace("/*SCRIPT*/", words(look).historyScript());
    }

    /**
     * A page with one message and one way on, each text in both languages; it names no book and not the heading of the shelf.
     *
     * @param viewer the owner who looks on behalf of a reader, else {@code null}
     */
    String message(Look look, String title, String text, String link, String href, Viewer viewer) {
        Map<String, Object> vars = new HashMap<>();
        if (viewer != null) {
            onBehalf(vars, viewer, "/");
        }
        vars.put("skin", look.skin());
        vars.put("title", Pages.say(title, look.russian()));
        vars.put("message", Pages.say(text, look.russian()));
        vars.put("link", Pages.say(link, look.russian()));
        vars.put("href", href);
        return render(words(look).message(), look, vars);
    }

    /** The scripts that a page of the shelf may run, for the Content-Security-Policy: its own and that of the visit counter. */
    String scriptSource() {
        return Stream.of(COMMON, russian.script(), english.script(), russian.historyScript(), english.historyScript(),
                russian.visitsScript(), english.visitsScript())
            .map(Pages::source).collect(Collectors.joining(" ")) + " " + Pages.VISITS + "/visits.js";
    }

    /** The scripts come last: a template engine must not read them. */
    private String render(String template, Look look, Map<String, Object> vars) {
        return Pages.render(template, Caller.ANONYMOUS, words(look).format(), vars).replace("/*COMMON*/", COMMON);
    }

    private static String scripts(String name, boolean russian) {
        return Pages.say(Pages.resource("shelf-common.js") + Pages.resource(name + ".js"), russian);
    }

    private static String template(String name, boolean russian) {
        // The icon travels inside the page: without a session no address answers with anything but the sign-in.
        String icon = Base64.getEncoder().encodeToString(Pages.resource("icon.svg").getBytes(StandardCharsets.UTF_8));
        return Pages.say(Pages.resource(name + ".html").replace("<!--HEADER-->", Pages.resource("shelf-header.html"))
                .replace("<!--READER-->", Pages.resource("reader.svg"))
                .replace("<!--WHO-->", Pages.resource("shelf-who.html"))
                .replace("<!--CLEAR-->", Pages.resource("shelf-clear.html"))
                .replace("<!--BUILD-->", Pages.build(Pages.BUILD, Pages.UPDATED)), russian)
            .replace("/*ICON*/", icon)
            .replace("/*STYLE*/", Pages.resource("head.css") + Pages.resource("frame.css") + Pages.resource("style.css")
                + Pages.resource("list.css") + Pages.resource("shelf.css"));
    }
}
