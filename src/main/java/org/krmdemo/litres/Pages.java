package org.krmdemo.litres;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

import org.krmdemo.thtool.ThymeleafTool;

/** The HTML pages: th-tool templates from {@code resources/pages}. {@code th:text} escapes every value of a book. */
final class Pages {

    private final String list = template("list");
    private final String book = template("book");
    private final String stats = template("stats");
    private final String error = template("error");
    private final String login = template("login");
    private final String loginScript = resource("login.js");
    private final String docs = template("docs");
    private final String docsScript = resource("docs.js");
    private final String openapi = resource("/openapi.yaml");

    String list(Caller caller, Map<String, String> query, Library.Page page) {
        Map<String, Object> vars = new LinkedHashMap<>();
        Map<String, String> q = new LinkedHashMap<>();
        for (String name : new String[] {"q", "author", "genre", "series", "year", "status"}) {
            q.put(name, query.getOrDefault(name, ""));
        }
        vars.put("query", q);
        vars.put("books", page.books());
        vars.put("total", page.total());
        vars.put("similar", !page.exact());
        vars.put("from", page.offset() + 1);
        vars.put("to", page.offset() + page.books().size());
        vars.put("previous", page.offset() == 0 ? null : link(query, Math.max(0, page.offset() - page.limit())));
        vars.put("next", page.offset() + page.books().size() >= page.total() ? null
            : link(query, page.offset() + page.limit()));
        return render(list, caller, vars);
    }

    String book(Caller caller, Map<String, Object> fields) {
        return render(book, caller, Map.of("b", fields));
    }

    String stats(Caller caller, Map<String, Object> numbers) {
        return render(stats, caller, Map.of("s", numbers));
    }

    String error(int status, String message) {
        return render(error, Caller.ANONYMOUS, Map.of("status", status, "message", message));
    }

    String login() {
        return render(login, Caller.ANONYMOUS, Map.of()).replace("/*SCRIPT*/", loginScript);
    }

    /** The page to read and try the API: Swagger UI over {@link #openapi()}. */
    String docs(Caller caller) {
        return render(docs, caller, Map.of()).replace("/*SCRIPT*/", docsScript);
    }

    /** The OpenAPI description of the REST API. */
    String openapi() {
        return openapi;
    }

    /** The script of the sign-in page as a source for the Content-Security-Policy: this script and no other. */
    String loginScriptSource() {
        return source(loginScript);
    }

    String docsScriptSource() {
        return source(docsScript);
    }

    private static String source(String script) {
        return "'sha256-" + Base64.getEncoder().encodeToString(OwnerKey.hash(script)) + "'";
    }

    private static String render(String template, Caller caller, Map<String, Object> vars) {
        // A tool holds the variables of one page, so every page gets its own.
        return new ThymeleafTool(ctx -> {
            ctx.setVariable("owner", caller == Caller.OWNER);
            vars.forEach(ctx::setVariable);
        }).processTemplateContent(template);
    }

    private static String link(Map<String, String> query, int offset) {
        Map<String, String> q = new TreeMap<>(query);
        q.put("offset", Integer.toString(offset));
        StringBuilder out = new StringBuilder("/");
        q.forEach((k, v) -> out.append(out.length() == 1 ? '?' : '&').append(k).append('=')
            .append(URLEncoder.encode(v, StandardCharsets.UTF_8)));
        return out.toString();
    }

    private static String template(String name) {
        // The page /docs takes only the frame: the rest would restyle the buttons and fields of Swagger UI.
        return resource(name + ".html").replace("/*STYLE*/", "/*FRAME*/\n" + resource("style.css"))
            .replace("/*FRAME*/", resource("frame.css"));
    }

    private static String resource(String name) {
        String path = name.startsWith("/") ? name : "/pages/" + name;
        try (InputStream in = Pages.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new IllegalStateException("missing resource " + path);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
