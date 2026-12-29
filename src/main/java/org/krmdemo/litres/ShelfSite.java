package org.krmdemo.litres;

import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.krmdemo.litres.LibraryApi.Request;
import org.krmdemo.litres.LibraryApi.Response;

import com.fasterxml.jackson.core.JsonProcessingException;

/**
 * HTTP of the closed shelf, independent of AWS: the sign-in with Google, the page, the downloads. Without a session of
 * somebody from the {@link ShelfConfig} every address answers with the sign-in page.
 */
final class ShelfSite {

    static final String TRY_AGAIN = "{{Вход не завершился. Попробуйте ещё раз.|The sign-in was not finished. Please try again.}}";

    private static final String CLOSED = "{{Закрытая полка|A closed shelf}}";
    private static final String WITH_GOOGLE = "{{Войти через Google|Sign in with Google}}";

    /** Lives while the visitor is at Google, and ties the answer of Google to this browser. */
    static final String SIGN_IN_COOKIE = "__Host-shelf-sign-in";
    private static final Duration SIGN_IN = Duration.ofMinutes(10);
    private static final int LONGEST_BROWSER = 500;
    private static final Pattern SKIN = Pattern.compile("light|dark|scientific|pulp");
    private static final Pattern NO_COMPUTER = Pattern.compile("android|iphone|ipad|ipod|mobile|tablet|kindle|silk");
    private static final Pattern TABLET = Pattern.compile("ipad|tablet|kindle|silk");
    private static final Pattern COMPUTER = Pattern.compile("windows|macintosh|linux|cros");

    /** What only the owner may do to a book. */
    private static final Pattern CHANGE = Pattern.compile("/(clear|recommend|unrecommend)/([^/]*)");

    /** The owner looks at the shelf on behalf of a reader, by the id of {@link ShelfSession#id}, or as {@code me} again. */
    private static final Pattern AS = Pattern.compile("/as/([^/]*)");
    /** Where the owner may stay when the eyes change. */
    private static final Set<String> STAY = Set.of("/", "/history", "/visits");
    private static final String NOT_ON_BEHALF = "{{Вы смотрите от имени читателя, поэтому книга не скачана и ничего не записано. Сам читатель её получит."
        + "|You are looking on behalf of a reader, so the book is not downloaded and nothing is recorded. The reader would get it.}}";

    /**
     * Somebody who signed in and is on the list.
     *
     * @param owner whether this visit has the rights of the owner; while the owner looks on behalf of a reader it has not
     * @param as    the mailbox of that reader, or {@code null}; only the owner ever has one
     */
    private record Visitor(ShelfSession.Session session, boolean owner, String as, ShelfConfig config) {

        /** Whose shelf this is. */
        String email() {
            return as == null ? session.account().email() : as;
        }
    }

    private final Shelf shelf;
    private final Supplier<ShelfConfig> config;
    private final Supplier<ShelfSecrets> secrets;
    private final GoogleSignIn google;
    private final Function<Shelf.BookFile, String> links;
    private final String site;
    private final Supplier<Instant> clock;
    private final ShelfPages pages = new ShelfPages();

    /**
     * @param config read on every request, so an address that is taken off the list loses its access at once
     * @param links  makes a short-lived link to a file of the closed bucket
     * @param site   {@code https://bookshelf.krm-demo.org}, without a slash at the end
     */
    ShelfSite(Shelf shelf, Supplier<ShelfConfig> config, Supplier<ShelfSecrets> secrets, GoogleSignIn google,
              Function<Shelf.BookFile, String> links, String site, Supplier<Instant> clock) {
        this.shelf = shelf;
        this.config = config;
        this.secrets = secrets;
        this.google = google;
        this.links = links;
        this.site = site;
        this.clock = clock;
    }

    /** Answers one request; whatever goes wrong becomes an answer too. */
    Response handle(Request r) {
        try {
            return answer(r, r.path());
        } catch (Refusal e) {
            return refused(r, e, null);
        } catch (RuntimeException e) {
            // Logged for CloudWatch, without the visitor; no exception here carries a secret or an address.
            System.err.println("ERROR " + r.method() + " " + r.path() + ": " + e);
            return message(r, 500, "{{Не получилось|This did not work}}",
                "{{Полка сейчас не отвечает. Попробуйте ещё раз чуть позже.|The shelf does not answer now. Please try again a little later.}}",
                "{{На полку|To the shelf}}", "/");
        }
    }

    private Response answer(Request r, String path) {
        if (path.equals("/login")) {
            only(r, "GET");
            String once = HexFormat.of().formatHex(random());
            return redirect(google.page(secrets.get(), once), ShelfSession.cookie(SIGN_IN_COOKIE, once, SIGN_IN));
        }
        if (path.equals("/callback")) {
            only(r, "GET");
            return callback(r);
        }
        if (path.equals("/logout")) {
            only(r, "GET");
            return redirect("/", ShelfSession.signOut());
        }
        Optional<Visitor> signedIn = visitor(r);
        if (signedIn.isEmpty()) {
            return message(r, 401, CLOSED, "{{Войдите, чтобы увидеть книги.|Sign in to see the books.}}", WITH_GOOGLE, "/login");
        }
        Visitor v = signedIn.get();
        try {
            return open(r, path, v);
        } catch (Refusal e) {
            return refused(r, e, v.as() == null ? null : viewer(v));
        }
    }

    /** The shelf itself, for somebody who may come in. */
    private Response open(Request r, String path, Visitor v) {
        Matcher as = AS.matcher(path);
        if (as.matches() && (v.owner() || v.as() != null)) {
            only(r, "GET");
            return lookAs(r, v, as.group(1));
        }
        if (path.equals("/")) {
            only(r, "GET");
            visited(r, v);
            return html(200, pages.list(look(r), v.config().heading(), viewer(v), device(r.headers()),
                shelf.contents(v.owner(), names(r, v)), v.owner() ? null : shelf.visits(v.config())));
        }
        if (path.startsWith("/download/file/")) {
            only(r, "GET");
            return redirect(links.apply(shelf.file(v.owner(), path.substring("/download/file/".length()))), null);
        }
        if (path.startsWith("/download/")) {
            only(r, "GET");
            if (!asked(r) || "cross-site".equals(r.headers().get("sec-fetch-site"))) {
                // Nobody pressed the button of the page, so nothing is given and nothing is marked.
                return redirect("/", null);
            }
            // The script of the page asks for the link itself: a second click must not break off the first download.
            boolean script = "application/json".equals(r.headers().get("accept"));
            String bookId = path.substring("/download/".length());
            if (v.as() != null) {
                // The reader took nothing, and in the name of the owner it would be the download of somebody who may not see this page.
                shelf.find(v.owner(), bookId);
                if (script) {
                    return new Response(409, headers("text/plain; charset=utf-8"), Pages.say(NOT_ON_BEHALF, look(r).russian()));
                }
                throw new Refusal(409, NOT_ON_BEHALF);
            }
            String link = links.apply(shelf.download(v.owner(), bookId, computer(r.headers()), from(r, v)));
            return script ? json(Map.of("link", link)) : redirect(link, null);
        }
        if (path.equals("/history")) {
            only(r, "GET");
            return html(200, pages.history(look(r), viewer(v), device(r.headers()), shelf.history(v.owner(), names(r, v)),
                shelf.contents(v.owner(), names(r, v))));
        }
        if (path.startsWith("/history/")) {
            only(r, "GET");
            return html(200, pages.history(look(r), viewer(v), device(r.headers()),
                shelf.history(v.owner(), path.substring("/history/".length()), names(r, v))));
        }
        if (path.equals("/visits")) {
            only(r, "GET");
            return html(200, pages.visits(look(r), viewer(v), device(r.headers()), shelf.visits(v.owner(), v.config(), names(r, v))));
        }
        Matcher change = CHANGE.matcher(path);
        if (change.matches()) {
            only(r, "POST");
            if (!site.equals(r.headers().get("origin"))) {
                throw new Refusal(403, "{{Это можно сделать только на самой полке.|This works only on the shelf itself.}}");
            }
            if (change.group(1).equals("clear")) {
                shelf.clear(v.owner(), change.group(2));
            } else {
                shelf.recommend(v.owner(), change.group(2), change.group(1).equals("recommend"));
            }
            return new Response(204, headers("text/plain; charset=utf-8"), "");
        }
        throw new Refusal(404, "{{Такой страницы нет.|There is no such page.}}");
    }

    /** Google sent the visitor back. */
    private Response callback(Request r) {
        String once = ShelfSession.read(r.headers(), SIGN_IN_COOKIE);
        String code = r.query().getOrDefault("code", "");
        if (once.isEmpty() || !once.equals(r.query().get("state")) || code.isEmpty()) {
            // Too late, cancelled at Google, or not started in this browser.
            return message(r, 400, CLOSED, TRY_AGAIN, WITH_GOOGLE, "/login");
        }
        ShelfSecrets s = secrets.get();
        ShelfSession.Account account = google.account(s, code, once);
        String email = account.email();
        if (config.get().role(email).isEmpty()) {
            return message(r, 403, "{{Доступа нет|No access}}", "{{Вы вошли как|You signed in as}} " + email
                + "{{, а этого адреса нет в списке читателей полки. Попробуйте другой аккаунт Google или попросите владельца полки "
                + "добавить этот адрес.|, and this address is not on the list of the readers. Try another account of Google, or ask the "
                + "owner of the shelf to add this address.}}", "{{Выбрать другой аккаунт|Choose another account}}", "/login");
        }
        return redirect("/", ShelfSession.signIn(account, s.cookieKey(), clock.get()));
    }

    private Optional<Visitor> visitor(Request r) {
        if (ShelfSession.read(r.headers(), ShelfSession.COOKIE).isEmpty()) {
            return Optional.empty();
        }
        return ShelfSession.session(r.headers(), secrets.get().cookieKey(), clock.get()).flatMap(session -> {
            ShelfConfig c = config.get();
            return c.role(session.account().email()).map(role -> {
                boolean owner = role == ShelfConfig.Role.OWNER;
                // Asked anew each time: somebody who is not the owner any more, or a reader who is not on the list any more, ends it.
                String as = owner && session.as() != null && c.role(session.as()).equals(Optional.of(ShelfConfig.Role.READER))
                    ? session.as() : null;
                return new Visitor(session, owner && as == null, as, c);
            });
        });
    }

    /** From now on the owner looks on behalf of this reader, or as the owner again. It is kept in the signed cookie of this browser. */
    private Response lookAs(Request r, Visitor v, String who) {
        if (!asked(r) || "cross-site".equals(r.headers().get("sec-fetch-site"))) {
            return redirect("/", null);
        }
        String key = secrets.get().cookieKey();
        String as = who.equals("me") ? null : v.config().people().entrySet().stream()
            .filter(p -> p.getValue().role() == ShelfConfig.Role.READER && ShelfSession.id(p.getKey(), key).equals(who)).map(Map.Entry::getKey)
            .findFirst().orElseThrow(() -> new Refusal(404, "{{Такого читателя нет.|There is no such reader.}}"));
        String to = r.query().getOrDefault("to", "/");
        return redirect(STAY.contains(to) ? to : "/", ShelfSession.as(v.session(), as, key, clock.get()));
    }

    /** What the pages say about who looks. Only the owner gets the other readers, and the way back from them. */
    private ShelfPages.Viewer viewer(Visitor v) {
        List<Map<String, String>> readers = !v.owner() ? List.of() : v.config().people().entrySet().stream()
            .filter(p -> p.getValue().role() == ShelfConfig.Role.READER)
            .map(p -> Map.of("id", ShelfSession.id(p.getKey(), secrets.get().cookieKey()), "email", p.getKey(),
                "name", p.getValue().name() == null ? "" : p.getValue().name()))
            .sorted(Comparator.comparing((Map<String, String> p) -> p.get(p.get("name").isEmpty() ? "email" : "name"),
                String.CASE_INSENSITIVE_ORDER)).toList();
        String name = v.as() == null ? null : v.config().name(v.as());
        return new ShelfPages.Viewer(v.email(), v.owner(), readers, v.as() == null ? null : v.session().account().email(),
            name == null ? v.as() : name);
    }

    /** The names at the visits and the downloads, with a mark at the one who looks, or on whose behalf the owner looks. */
    private static Function<String, String> names(Request r, Visitor v) {
        String mark = Pages.say(v.as() == null ? " {{(я)|(me)}}" : " {{(я от имени)|(me on behalf of)}}", look(r).russian());
        String own = ShelfConfig.mailbox(v.email());
        return email -> {
            String name = v.config().name(email);
            return !ShelfConfig.mailbox(email).equals(own) ? name
                : (name == null ? email : name) + mark;
        };
    }

    /** Whether somebody wants the answer now: a browser may also fetch a page ahead, in case it is opened later. */
    private static boolean asked(Request r) {
        return r.method().equals("GET") && !r.headers().getOrDefault("sec-purpose", "").contains("prefetch");
    }

    /**
     * Counts the list as opened by this reader. The script of the page also asks for the list, to bring it up to date: no visit.
     * Neither is it one when the owner looks on behalf of the reader.
     */
    private void visited(Request r, Visitor v) {
        if (v.as() != null || !asked(r) || !r.headers().getOrDefault("sec-fetch-dest", "document").equals("document")) {
            return;
        }
        try {
            shelf.visited(v.email(), r.headers().getOrDefault("user-agent", ""));
        } catch (RuntimeException e) {
            // A lost visit is no reason to keep the books back.
            System.err.println("ERROR a visit is not counted: " + e);
        }
    }

    /** What the history keeps about a download: who asks, and what the request says about the browser. */
    private static Map<String, String> from(Request r, Visitor v) {
        Map<String, String> from = new LinkedHashMap<>();
        from.put("email", v.session().account().email());
        from.put("googleId", v.session().account().googleId());
        // Written by our CloudFront (infra/bookshelf.yaml), whatever the browser sent under this name.
        from.put("ip", r.headers().get("x-viewer-ip"));
        String browser = r.headers().get("user-agent");
        from.put("userAgent", browser == null ? null : browser.substring(0, Math.min(browser.length(), LONGEST_BROWSER)));
        return from;
    }

    /**
     * Whether the browser says that it runs on a desktop or a laptop: from there the file goes to the Kindle. This is
     * approximate, an iPad may call itself a Mac.
     */
    static boolean computer(Map<String, String> headers) {
        String browser = headers.getOrDefault("user-agent", "").toLowerCase(Locale.ROOT);
        return !"?1".equals(headers.get("sec-ch-ua-mobile"))
            && !headers.getOrDefault("sec-ch-ua-platform", "").toLowerCase(Locale.ROOT).contains("android")
            && !NO_COMPUTER.matcher(browser).find() && COMPUTER.matcher(browser).find();
    }

    /** For the icon on the page: a tablet with Android is one that does not call itself mobile. */
    static ShelfPages.Device device(Map<String, String> headers) {
        String browser = headers.getOrDefault("user-agent", "");
        String lower = browser.toLowerCase(Locale.ROOT);
        boolean computer = computer(headers);
        boolean mobile = "?1".equals(headers.get("sec-ch-ua-mobile")) || lower.contains("mobile");
        return new ShelfPages.Device(computer, !computer && (TABLET.matcher(lower).find() || !mobile), Shelf.device(browser));
    }

    // -------------------------------------------------------------------------------------------------------- answers

    /** @param onBehalf the owner who looks on behalf of a reader, else {@code null} */
    private Response refused(Request r, Refusal e, ShelfPages.Viewer onBehalf) {
        return html(e.status(), pages.message(look(r), "{{Не получилось|This did not work}}", e.getMessage(), "{{На полку|To the shelf}}", "/",
            onBehalf));
    }

    private Response message(Request r, int status, String title, String text, String link, String href) {
        return html(status, pages.message(look(r), title, text, link, href, null));
    }

    private Response html(int status, String body) {
        Map<String, String> h = headers("text/html; charset=utf-8");
        h.put("content-security-policy", "default-src 'none'; style-src 'unsafe-inline'; font-src https://krm-demo.org; "
            + "img-src " + ShelfPages.LIBRARY + " data:; connect-src 'self' " + Pages.VISITS + "; script-src " + pages.scriptSource()
            + "; frame-src " + ShelfLinks.HOSTS + "; form-action 'none'; base-uri 'none'; frame-ancestors 'none'");
        return new Response(status, h, body);
    }

    private static Response json(Map<String, Object> answer) {
        try {
            return new Response(200, headers("application/json"), LibraryApi.JSON.writeValueAsString(answer));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Response redirect(String location, String cookie) {
        Map<String, String> h = headers("text/plain; charset=utf-8");
        h.put("location", location);
        if (cookie != null) {
            h.put("set-cookie", cookie);
        }
        return new Response(302, h, "");
    }

    /** Nothing is cached and nothing gets into a search engine. */
    private static Map<String, String> headers(String contentType) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("content-type", contentType);
        h.put("cache-control", "no-store");
        h.put("x-content-type-options", "nosniff");
        h.put("referrer-policy", "no-referrer");
        h.put("x-robots-tag", "noindex, nofollow");
        h.put("strict-transport-security", "max-age=31536000");
        return h;
    }

    /**
     * krm-demo.org keeps the chosen skin and language in cookies for all its subdomains. Until somebody chooses, the shelf
     * speaks Russian, whatever the browser asks for: its readers do.
     */
    private static ShelfPages.Look look(Request r) {
        Matcher skin = SKIN.matcher(ShelfSession.read(r.headers(), "skin"));
        return new ShelfPages.Look(skin.matches() ? skin.group() : null, !ShelfSession.read(r.headers(), "lang").equals("en"));
    }

    private static void only(Request r, String method) {
        if (!r.method().equals(method) && !(method.equals("GET") && r.method().equals("HEAD"))) {
            throw new Refusal(405, "{{Так эта страница не открывается.|This page does not open this way.}}");
        }
    }

    private static byte[] random() {
        byte[] bytes = new byte[32];
        // Made anew each time: one that is kept would be the same in every copy that starts from the snapshot.
        new SecureRandom().nextBytes(bytes);
        return bytes;
    }
}
