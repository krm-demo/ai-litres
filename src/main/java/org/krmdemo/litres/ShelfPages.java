package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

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

    /** The templates in one language. */
    private record Words(String list, String history, String message, String script, When when, Pages.Format format) {

        Words(boolean russian) {
            this(template("shelf", russian), template("shelf-history", russian), template("shelf-message", russian),
                Pages.say(Pages.resource("shelf.js"), russian), new When(russian), new Pages.Format(russian));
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

    /** What the browser says about itself; {@code name} is in plain words, or {@code null}. */
    record Device(boolean computer, boolean tablet, String name) {
    }

    /** The page with the books. */
    String list(Look look, String heading, String email, boolean owner, Device device, Shelf.Contents contents) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("skin", look.skin());
        vars.put("when", words(look).when());
        vars.put("heading", heading);
        vars.put("email", email);
        vars.put("owner", owner);
        vars.put("computer", device.computer());
        vars.put("tablet", device.tablet());
        vars.put("device", device.name());
        vars.put("books", contents.books());
        List<Map<String, Object>> recommended = contents.books().stream().filter(b -> (boolean) b.get("recommended")).toList();
        vars.put("recommended", recommended.size());
        vars.put("missing", recommended.stream().filter(b -> !(boolean) b.get("downloaded")).count());
        vars.put("all", contents.books().size());
        vars.put("files", contents.files());
        vars.put("library", LIBRARY);
        return render(words(look).list(), look, vars).replace("/*SCRIPT*/", words(look).script());
    }

    /** The downloads of one book, for the owner only. */
    String history(Look look, String email, Map<String, Object> book) {
        Map<String, Object> vars = new HashMap<>(book);
        vars.put("skin", look.skin());
        vars.put("when", words(look).when());
        vars.put("email", email);
        return render(words(look).history(), look, vars);
    }

    /** A page with one message and one way on, each text in both languages; it names no book and not the heading of the shelf. */
    String message(Look look, String title, String text, String link, String href) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("skin", look.skin());
        vars.put("title", Pages.say(title, look.russian()));
        vars.put("message", Pages.say(text, look.russian()));
        vars.put("link", Pages.say(link, look.russian()));
        vars.put("href", href);
        return render(words(look).message(), look, vars);
    }

    /** The scripts that a page of the shelf may run, for the Content-Security-Policy: its own and that of the visit counter. */
    String scriptSource() {
        return Pages.source(COMMON) + " " + Pages.source(russian.script()) + " " + Pages.source(english.script())
            + " " + Pages.VISITS + "/visits.js";
    }

    /** The scripts come last: a template engine must not read them. */
    private String render(String template, Look look, Map<String, Object> vars) {
        return Pages.render(template, Caller.ANONYMOUS, words(look).format(), vars).replace("/*COMMON*/", COMMON);
    }

    private static String template(String name, boolean russian) {
        // The icon travels inside the page: without a session no address answers with anything but the sign-in.
        String icon = Base64.getEncoder().encodeToString(Pages.resource("icon.svg").getBytes(StandardCharsets.UTF_8));
        return Pages.say(Pages.resource(name + ".html").replace("<!--HEADER-->", Pages.resource("shelf-header.html"))
                .replace("<!--BUILD-->", Pages.build(Pages.BUILD, Pages.UPDATED)), russian)
            .replace("/*ICON*/", icon)
            .replace("/*STYLE*/", Pages.resource("head.css") + Pages.resource("frame.css") + Pages.resource("style.css")
                + Pages.resource("list.css") + Pages.resource("shelf.css"));
    }
}
