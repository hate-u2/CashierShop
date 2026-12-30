package dev.hateu2.cashiershop;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Supplier;
import java.util.stream.Collectors;

public final class WebServer {
    private final HttpServer server;
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Accounts accounts;
    private final Orders orders;
    private final Supplier<List<Listing>> listings;
    private final boolean secureCookie, behindProxy;

    private final Supplier<List<StorePage>> pages;
    private final Reviews reviews;
    private final Sales sales;
    private final Discord discord;

    private final Supplier<List<CompanyPage>> companies;
    private final Features features;

    /** keystore == null means plain http. */
    public WebServer(String bind, int port, Path keystore, String password,
                     String assetsUrl, Supplier<List<Listing>> listings,
                     Accounts accounts, boolean secureCookie, boolean behindProxy, Orders orders,
                     Supplier<List<StorePage>> pages, Reviews reviews, Sales sales, Discord discord,
                     Supplier<List<CompanyPage>> companies, Features features) throws Exception {
        this.companies = companies;
        this.features = features;
        this.pages = pages;
        this.reviews = reviews;
        this.sales = sales;
        this.discord = discord;
        this.orders = orders;
        this.listings = listings;
        this.accounts = accounts;
        this.secureCookie = secureCookie;
        this.behindProxy = behindProxy;
        InetSocketAddress address = new InetSocketAddress(bind, port);
        if (keystore == null) {
            server = HttpServer.create(address, 0);
        } else {
            KeyStore store = KeyStore.getInstance("PKCS12");
            try (InputStream in = Files.newInputStream(keystore)) {
                store.load(in, password.toCharArray());
            }
            KeyManagerFactory keys = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keys.init(store, password.toCharArray());
            SSLContext ssl = SSLContext.getInstance("TLS");
            ssl.init(keys.getKeyManagers(), null, null);
            HttpsServer https = HttpsServer.create(address, 0);
            https.setHttpsConfigurator(new HttpsConfigurator(ssl));
            server = https;
        }

        byte[] page;
        try (InputStream in = WebServer.class.getResourceAsStream("/web/index.html")) {
            if (in == null) throw new IOException("web/index.html is missing from the jar");
            page = new String(in.readAllBytes(), StandardCharsets.UTF_8)
                    .replace("__ASSETS__", assetsUrl)
                    .getBytes(StandardCharsets.UTF_8);
        }

        server.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            if (path.equals("/")) {
                send(ex, 200, "text/html; charset=utf-8", page);
            } else if (path.equals("/api/listings")) {
                String json = listings.get().stream()
                        .map(l -> l.withStock(Math.max(0, l.stock() - orders.reserved(l.id(), l.amount()))))
                        .map(Listing::json)
                        .collect(Collectors.joining(",", "[", "]"));
                send(ex, 200, "application/json; charset=utf-8", json.getBytes(StandardCharsets.UTF_8));
            } else if (path.startsWith("/api/")) {
                try {
                    api(ex, path);
                } catch (Exception e) {
                    e.printStackTrace();
                    reply(ex, 500, "error", "Server error");
                }
            } else {
                send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
            }
        });
        server.setExecutor(pool);
        server.start();
    }

    private void api(HttpExchange ex, String path) throws IOException {
        String session = cookie(ex);
        UUID user = accounts.user(session);
        switch (path) {
            case "/api/me" -> {
                Accounts.Player p = user == null ? null : accounts.player(user);
                json(ex, p == null ? "{}" : "{\"mc\":" + q(p.name()) + ",\"skin\":" + q(p.skin())
                        + ",\"uuid\":" + q(user.toString()) + ",\"spent\":" + q(accounts.spent(user)) + "}");
                return;
            }
            case "/api/orders" -> {
                json(ex, user == null ? "[]" : orders.json(user));
                return;
            }
            case "/api/stores" -> {
                json(ex, pages.get().stream().map(s -> {
                    List<Reviews.Review> r = reviews.of(s.id());
                    double stars = r.stream().mapToInt(Reviews.Review::stars).average().orElse(0);
                    return s.json(Math.round(stars * 10) / 10.0, r.size());
                }).collect(Collectors.joining(",", "[", "]")));
                return;
            }
            case "/api/companies" -> {
                json(ex, companies.get().stream().map(c -> {
                    var r = reviews.of("c-" + c.id());
                    double stars = r.stream().mapToInt(Reviews.Review::stars).average().orElse(0);
                    return "{\"id\":" + q(c.id()) + ",\"name\":" + q(c.name()) + ",\"stars\":" + Math.round(stars * 10) / 10.0
                            + ",\"ratings\":" + r.size() + ",\"canRate\":" + canRate(user, c) + "}";
                }).collect(Collectors.joining(",", "[", "]")));
                return;
            }
            case "/api/leaderboard" -> {
                json(ex, "{\"text\":" + q(Features.leaderboard(sales)) + "}");
                return;
            }
            case "/api/history" -> {
                json(ex, user == null ? "[]" : salesJson(sales.find(
                        s -> s.buyer().equals(user) || s.seller().equals(user), 200), user));
                return;
            }
            case "/api/store" -> {
                String query = ex.getRequestURI().getQuery();
                String id = query != null && query.startsWith("id=") ? query.substring(3) : "";
                StorePage page = page(id);
                if (page == null) {
                    reply(ex, 404, "error", "That store does not exist");
                    return;
                }
                String list = reviews.of(id).stream().map(r -> {
                    Accounts.Player p = accounts.player(r.author());
                    return "{\"name\":" + q(p == null ? "?" : p.name()) + ",\"mine\":" + r.author().equals(user)
                            + ",\"stars\":" + r.stars() + ",\"text\":" + q(r.text()) + ",\"time\":" + r.time() + "}";
                }).collect(Collectors.joining(",", "[", "]"));
                boolean canReview = user != null && !user.equals(page.owner()) && sales.bought(user, id);
                json(ex, "{\"reviews\":" + list + ",\"canReview\":" + canReview + ",\"sales\":"
                        + salesJson(sales.find(s -> s.store().equals(id), 200), user) + "}");
                return;
            }
            default -> { }
        }
        // Other websites cannot set this header, which blocks cross-site requests.
        if (!ex.getRequestMethod().equals("POST") || !"1".equals(ex.getRequestHeaders().getFirst("X-Shop"))) {
            reply(ex, 405, "error", "Not allowed");
            return;
        }
        String ip = ex.getRemoteAddress().getAddress().getHostAddress();
        String forwarded = ex.getRequestHeaders().getFirst("X-Forwarded-For");
        if (behindProxy && forwarded != null) ip = forwarded.substring(forwarded.lastIndexOf(',') + 1).trim();
        Map<String, String> form = form(ex);

        switch (path) {
            case "/api/login/start" -> {
                String name = form.getOrDefault("name", "").strip();
                Accounts.Player p = accounts.byName(name);
                if (!accounts.allow("start" + ip, 8, 600_000)) reply(ex, 429, "error", "Too many tries, wait 10 minutes");
                else if (p == null) reply(ex, 404, "error", "Join the server once first, then try again");
                else if (!accounts.allow("dm" + p.uuid(), 3, 600_000)) reply(ex, 429, "error", "Too many codes, wait 10 minutes");
                else {
                    String code = accounts.newCode(p.uuid());
                    switch (discord.send(p.uuid(), "Your shop website login code is **" + code
                            + "**. It works for 5 minutes. If you did not ask for it, ignore this and share it with nobody.")) {
                        case SENT -> reply(ex, 200, "ok", "1");
                        case NOT_LINKED -> reply(ex, 409, "error", "Link your Discord first: type /discord link in game");
                        case UNAVAILABLE -> reply(ex, 503, "error", "Discord is not reachable right now");
                    }
                }
            }
            case "/api/login/verify" -> {
                Accounts.Player p = accounts.byName(form.getOrDefault("name", "").strip());
                if (!accounts.allow("verify" + ip, 20, 600_000)) {
                    reply(ex, 429, "error", "Too many tries, wait 10 minutes");
                    return;
                }
                String token = p == null ? null : accounts.login(p.uuid(), form.getOrDefault("code", "").strip());
                if (token == null) reply(ex, 401, "error", "Wrong or expired code");
                else {
                    setCookie(ex, token, 86400);
                    reply(ex, 200, "ok", "1");
                }
            }
            case "/api/logout" -> {
                accounts.logout(session);
                setCookie(ex, "", 0);
                reply(ex, 200, "ok", "1");
            }
            case "/api/buy" -> {
                Listing listing = listings.get().stream()
                        .filter(l -> l.id().equals(form.get("shop"))).findFirst().orElse(null);
                if (user == null) reply(ex, 401, "error", "Log in first");
                else if (listing == null || !listing.offer().equals(form.get("offer"))) {
                    reply(ex, 409, "error", "That offer changed, look again");
                } else if (listing.buying()) {
                    reply(ex, 409, "error", "That is a buy order, visit the shop to sell to it");
                } else {
                    String qty = form.getOrDefault("qty", "1");
                    String error = orders.place(user, listing, qty.matches("\\d{1,3}") ? Integer.parseInt(qty) : 0,
                            "1".equals(form.get("delivery")), discount(user, listing, form.getOrDefault("coupon", "")));
                    if (error != null) reply(ex, 409, "error", error);
                    else reply(ex, 200, "ok", "1");
                }
            }
            case "/api/cancel" -> {
                if (user != null && orders.cancel(user, form.getOrDefault("id", ""))) reply(ex, 200, "ok", "1");
                else reply(ex, 404, "error", "No open order with that number");
            }
            case "/api/wish" -> {
                String shop = form.getOrDefault("shop", "");
                if (user == null) reply(ex, 401, "error", "Log in first");
                else if (listings.get().stream().noneMatch(l -> l.id().equals(shop))) reply(ex, 404, "error", "That offer is gone");
                else {
                    features.wish(shop, user);
                    reply(ex, 200, "ok", "1");
                }
            }
            case "/api/rate" -> {
                CompanyPage c = companies.get().stream().filter(x -> x.id().equals(form.get("company"))).findFirst().orElse(null);
                String stars = form.getOrDefault("stars", "");
                if (c == null || !canRate(user, c)) reply(ex, 403, "error", "You can rate a company after it delivered to you");
                else if (!accounts.allow("rate" + user, 10, 600_000)) reply(ex, 429, "error", "Too many ratings, wait 10 minutes");
                else {
                    String error = reviews.put("c-" + c.id(), user, stars.matches("[1-5]") ? Integer.parseInt(stars) : 0,
                            "", System.currentTimeMillis());
                    if (error != null) reply(ex, 400, "error", error);
                    else reply(ex, 200, "ok", "1");
                }
            }
            case "/api/review" -> {
                String id = form.getOrDefault("store", "");
                StorePage page = page(id);
                if (user == null) reply(ex, 401, "error", "Log in first");
                else if (page == null || user.equals(page.owner()) || !sales.bought(user, id)) {
                    reply(ex, 403, "error", "You can review a store after you collected an order from it");
                } else if (!accounts.allow("review" + user, 10, 600_000)) {
                    reply(ex, 429, "error", "Too many reviews, wait 10 minutes");
                } else {
                    String stars = form.getOrDefault("stars", "");
                    String error = reviews.put(id, user, stars.matches("[1-5]") ? Integer.parseInt(stars) : 0,
                            form.getOrDefault("text", ""), System.currentTimeMillis());
                    if (error != null) reply(ex, 400, "error", error);
                    else reply(ex, 200, "ok", "1");
                }
            }
            default -> reply(ex, 404, "error", "Not found");
        }
    }

    private boolean canRate(UUID user, CompanyPage c) {
        return user != null && !user.equals(c.owner()) && !sales.find(s -> s.buyer().equals(user)
                && s.delivery().startsWith("delivered by " + c.name() + " in "), 1).isEmpty();
    }

    /** The better of the running sale and a matching coupon. */
    private int discount(UUID user, Listing l, String code) {
        int sale = System.currentTimeMillis() < l.saleEnds() ? l.sale() : 0;
        if (code.isBlank() || l.coupon().isEmpty() || !accounts.allow("coupon" + user, 30, 600_000)) return sale;
        return code.strip().equalsIgnoreCase(l.coupon()) ? Math.max(sale, l.couponOff()) : sale;
    }

    private StorePage page(String id) {
        return pages.get().stream().filter(s -> s.id().equals(id)).findFirst().orElse(null);
    }

    /** Buyer names are only shown to the two people in the trade. */
    private static String salesJson(List<Sales.Sale> list, UUID viewer) {
        return list.stream().map(s -> {
            boolean mine = s.buyer().equals(viewer), sold = s.seller().equals(viewer);
            return "{\"time\":" + s.time() + ",\"order\":" + q(s.order()) + ",\"store\":" + q(s.store())
                    + ",\"storeName\":" + q(s.storeName()) + ",\"summary\":" + q(s.summary())
                    + ",\"delivery\":" + q(mine || sold ? s.delivery() : "")
                    + ",\"buyer\":" + q(mine || sold ? s.buyerName() : "")
                    + ",\"kind\":" + q(sold ? "Sold" : mine ? "Bought" : "") + "}";
        }).collect(Collectors.joining(",", "[", "]"));
    }

    private static String q(String s) { return Listing.quote(s); }

    private static void json(HttpExchange ex, String body) throws IOException {
        send(ex, 200, "application/json; charset=utf-8", body.getBytes(StandardCharsets.UTF_8));
    }

    private static Map<String, String> form(HttpExchange ex) throws IOException {
        String body = new String(ex.getRequestBody().readNBytes(4096), StandardCharsets.UTF_8);
        Map<String, String> map = new HashMap<>();
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq < 0) continue;
            try {
                map.put(pair.substring(0, eq), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
            } catch (IllegalArgumentException ignored) { }
        }
        return map;
    }

    private static String cookie(HttpExchange ex) {
        for (String header : ex.getRequestHeaders().getOrDefault("Cookie", List.of())) {
            for (String part : header.split(";")) {
                if (part.trim().startsWith("session=")) return part.trim().substring(8);
            }
        }
        return null;
    }

    private void setCookie(HttpExchange ex, String value, int age) {
        ex.getResponseHeaders().add("Set-Cookie", "session=" + value + "; Path=/; HttpOnly; SameSite=Strict; Max-Age="
                + age + (secureCookie ? "; Secure" : ""));
    }

    private static void reply(HttpExchange ex, int code, String key, String value) throws IOException {
        String json = "{" + Listing.quote(key) + ":" + Listing.quote(value) + "}";
        send(ex, code, "application/json", json.getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        try (ex) {
            ex.getResponseHeaders().set("Content-Type", type);
            ex.getResponseHeaders().set("Cache-Control", "no-store");
            ex.sendResponseHeaders(code, body.length);
            ex.getResponseBody().write(body);
        }
    }

    /** Makes a localhost certificate with the keytool that ships with Java. */
    public static void selfSigned(Path file, String password) throws Exception {
        if (Files.exists(file)) return;
        String keytool = Path.of(System.getProperty("java.home"), "bin", "keytool").toString();
        Process p = new ProcessBuilder(keytool, "-genkeypair", "-keystore", file.toString(),
                "-storetype", "PKCS12", "-storepass", password, "-alias", "shop",
                "-keyalg", "RSA", "-keysize", "2048", "-validity", "825",
                "-dname", "CN=localhost", "-ext", "SAN=dns:localhost,ip:127.0.0.1")
                .inheritIO().start();
        if (p.waitFor() != 0) throw new IOException("keytool could not create the certificate");
    }

    public void stop() {
        server.stop(0);
        pool.shutdownNow();
    }
}
