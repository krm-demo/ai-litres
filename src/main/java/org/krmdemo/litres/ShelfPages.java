package org.krmdemo.litres;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/** The pages of the closed shelf, in Russian: its readers are. They look like those of the library, without its links. */
final class ShelfPages {

    /** The public site: the covers and the pages of the books are there. */
    static final String LIBRARY = "https://books.krm-demo.org";

    private final String list = template("shelf");
    private final String history = template("shelf-history");
    private final String message = template("shelf-message");
    private final String script = Pages.resource("build.js") + Pages.resource("shelf.js");

    /** {@code skin} is the one chosen on krm-demo.org, or {@code null}; {@code computer} is false for a phone. */
    String list(String skin, String heading, String email, boolean owner, boolean computer, Shelf.Contents contents) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("skin", skin);
        vars.put("heading", heading);
        vars.put("email", email);
        vars.put("owner", owner);
        vars.put("computer", computer);
        vars.put("parts", contents.parts());
        List<Map<String, Object>> recommended = Stream.of(0, 1).flatMap(p -> contents.parts().get(p).stream()).toList();
        vars.put("recommended", recommended.size());
        vars.put("missing", recommended.stream().filter(b -> !(boolean) b.get("downloaded")).count());
        vars.put("all", contents.parts().stream().mapToInt(List::size).sum());
        vars.put("files", contents.files());
        vars.put("library", LIBRARY);
        return Pages.render(list, Caller.ANONYMOUS, vars).replace("/*SCRIPT*/", script);
    }

    /** The downloads of one book, for the owner only. */
    String history(String skin, String email, Map<String, Object> book) {
        Map<String, Object> vars = new HashMap<>(book);
        vars.put("skin", skin);
        vars.put("email", email);
        return Pages.render(history, Caller.ANONYMOUS, vars);
    }

    /** A page with one message and one way on; it names no book and not the heading of the shelf. */
    String message(String skin, String title, String text, String link, String href) {
        Map<String, Object> vars = new HashMap<>();
        vars.put("skin", skin);
        vars.put("title", title);
        vars.put("message", text);
        vars.put("link", link);
        vars.put("href", href);
        return Pages.render(message, Caller.ANONYMOUS, vars);
    }

    /** The scripts that a page of the shelf may run, for the Content-Security-Policy: its own and that of the visit counter. */
    String scriptSource() {
        return Pages.source(script) + " " + Pages.VISITS + "/visits.js";
    }

    private static String template(String name) {
        // The icon travels inside the page: without a session no address answers with anything but the sign-in.
        String icon = Base64.getEncoder().encodeToString(Pages.resource("icon.svg").getBytes(StandardCharsets.UTF_8));
        return Pages.resource(name + ".html").replace("/*ICON*/", icon).replace("<!--HEADER-->", Pages.resource("shelf-header.html"))
            .replace("<!--BUILD-->", Pages.build("Сборка №", "сайт обновлён"))
            .replace("/*STYLE*/", Pages.resource("head.css") + Pages.resource("frame.css") + Pages.resource("style.css")
                + Pages.resource("list.css") + Pages.resource("shelf.css"));
    }
}
