package vn.pricecompare;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.StringJoiner;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Pattern;

public final class ShopeeAffiliateClientTest {
    private static final long FIXED_TIMESTAMP = 1_752_640_123L;
    private static final String APP_ID = "app-test";
    private static final String API_KEY = "secret-test";
    private static final String ORIGIN_URL = "https://shopee.vn/product/123/456";
    private static final List<String> FIVE_SUB_IDS = List.of("s1", "s2", "s3", "s4", "s5");

    private ShopeeAffiliateClientTest() {
    }

    public static void main(String[] args) throws Exception {
        AtomicReference<ResponseSpec> response = new AtomicReference<>(new ResponseSpec(200,
                "{\"data\":{\"generateShortLink\":{\"shortLink\":\"https://s.shopee.vn/AbC123\"}}}"));
        List<CapturedRequest> requests = new ArrayList<>();
        HttpServer fakeShopee = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        fakeShopee.createContext("/graphql", exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            requests.add(new CapturedRequest(exchange.getRequestMethod(),
                    exchange.getRequestHeaders().getFirst("Authorization"),
                    exchange.getRequestHeaders().getFirst("Content-Type"), body));
            ResponseSpec selected = response.get();
            respond(exchange, selected.status(), selected.body());
        });
        fakeShopee.start();

        try {
            String endpoint = "http://127.0.0.1:" + fakeShopee.getAddress().getPort() + "/graphql";
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(2))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            App.ShopeeAffiliateClient client = new App.ShopeeAffiliateClient(
                    APP_ID, API_KEY, endpoint, httpClient, () -> FIXED_TIMESTAMP);

            verifySuccessfulRequestAndSignature(client, requests);
            verifyGraphQlErrorIsRejected(client, response);
            verifyHttpErrorIsRejected(client, response);
            verifyUntrustedShortLinkIsRejected(client, response);
            verifyStatusRedactsCredentials(client, response);
            verifyUnconfiguredClientIsDisabled(endpoint, httpClient);
            verifyShortLinkResolver();
            verifyAffiliateRequestLimiter();
            verifyTrustedProxyClientIds();
            verifySubprocessAffiliateEndpoint(response, endpoint);
            verifySubprocessFallbackEndpoint(endpoint);
        } finally {
            fakeShopee.stop(0);
        }

        System.out.println("ShopeeAffiliateClientTest: OK");
    }

    private static void verifySuccessfulRequestAndSignature(App.ShopeeAffiliateClient client,
                                                             List<CapturedRequest> requests)
            throws Exception {
        assertTrue(client.isEnabled(), "client with both credentials must be enabled");
        String shortLink = client.generateShortLink(ORIGIN_URL, FIVE_SUB_IDS);
        assertEquals("https://s.shopee.vn/AbC123", shortLink,
                "official short link must be returned unchanged");
        assertEquals(1, requests.size(), "success case must issue one HTTP request");

        CapturedRequest request = requests.get(0);
        String expectedPayload = "{\"query\":\"mutation{generateShortLink(input:{" +
                "originUrl:\\\"https://shopee.vn/product/123/456\\\"," +
                "subIds:[\\\"s1\\\",\\\"s2\\\",\\\"s3\\\",\\\"s4\\\",\\\"s5\\\"]})" +
                "{shortLink}}\"}";
        String expectedSignature = sha256Hex(APP_ID + FIXED_TIMESTAMP + expectedPayload + API_KEY);
        String expectedAuthorization = "SHA256 Credential=" + APP_ID +
                ", Timestamp=" + FIXED_TIMESTAMP + ", Signature=" + expectedSignature;

        assertEquals("POST", request.method(), "Open API request must use POST");
        assertEquals(expectedPayload, request.body(),
                "signature must be calculated from the exact payload sent on the wire");
        assertEquals(expectedAuthorization, request.authorization(),
                "Authorization must contain the exact SHA256 signature");
        assertTrue(request.contentType() != null
                        && request.contentType().toLowerCase(Locale.ROOT).startsWith("application/json"),
                "Open API request must use JSON content type");
    }

    private static void verifyGraphQlErrorIsRejected(App.ShopeeAffiliateClient client,
                                                       AtomicReference<ResponseSpec> response) {
        response.set(new ResponseSpec(200,
                "{\"errors\":[{\"message\":\"permission denied\"}],\"data\":null}"));
        App.ShopeeAffiliateException exception = expectShopeeException(
                () -> client.generateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "GraphQL errors must not be accepted as a short link");
        assertEquals(200, exception.statusCode, "GraphQL error must retain HTTP status");
    }

    private static void verifyHttpErrorIsRejected(App.ShopeeAffiliateClient client,
                                                    AtomicReference<ResponseSpec> response) {
        response.set(new ResponseSpec(503, "{\"error\":\"temporarily unavailable\"}"));
        App.ShopeeAffiliateException exception = expectShopeeException(
                () -> client.generateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "non-2xx HTTP response must be rejected");
        assertEquals(503, exception.statusCode, "HTTP error status must be preserved");
    }

    private static void verifyUntrustedShortLinkIsRejected(App.ShopeeAffiliateClient client,
                                                             AtomicReference<ResponseSpec> response) {
        response.set(new ResponseSpec(200,
                "{\"data\":{\"generateShortLink\":{\"shortLink\":" +
                        "\"https://s.shopee.vn.evil.example/steal\"}}}"));
        App.ShopeeAffiliateException exception = expectShopeeException(
                () -> client.generateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "lookalike non-Shopee host must be rejected");
        assertEquals(200, exception.statusCode,
                "invalid short link response must retain successful HTTP status for diagnostics");
    }

    private static void verifyStatusRedactsCredentials(App.ShopeeAffiliateClient client,
                                                         AtomicReference<ResponseSpec> response) {
        response.set(new ResponseSpec(200,
                "{\"errors\":[{\"message\":\"Invalid Credential " + APP_ID + " " + API_KEY
                        + "\",\"extensions\":{\"code\":10020}}],\"data\":null}"));
        assertEquals(null, client.tryGenerateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "safe API must fall back when Shopee returns a GraphQL error");
        String status = client.statusJson();
        assertTrue(status.contains("10020"),
                "safe status must retain the useful Shopee error code");
        assertTrue(!status.contains(APP_ID) && !status.contains(API_KEY),
                "safe status must redact AppID and API key even if Shopee echoes them");
    }

    private static void verifyUnconfiguredClientIsDisabled(String endpoint, HttpClient httpClient) {
        App.ShopeeAffiliateClient unconfigured = new App.ShopeeAffiliateClient(
                "", "", endpoint, httpClient, () -> FIXED_TIMESTAMP);
        assertTrue(!unconfigured.isEnabled(), "blank credentials must disable Open API calls");
        assertEquals(null, unconfigured.tryGenerateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "disabled client must return null from the safe API");
        App.ShopeeAffiliateException exception = expectShopeeException(
                () -> unconfigured.generateShortLink(ORIGIN_URL, FIVE_SUB_IDS),
                "strict API must reject use without credentials");
        assertEquals(0, exception.statusCode,
                "configuration failure must not pretend an HTTP request was made");
    }

    private static void verifyShortLinkResolver() {
        String destination = "https://shopee.vn/product/88/99?utm_source=old";
        String wrapped = "https://s.shopee.vn/an_redir?origin_link="
                + URLEncoder.encode(destination, StandardCharsets.UTF_8)
                + "&affiliate_id=someone-else";
        AtomicReference<URI> fetched = new AtomicReference<>();
        App.ShopeeLinkResolver resolver = new App.ShopeeLinkResolver(uri -> {
            fetched.set(uri);
            return new App.ShopeeLinkResolver.RedirectResponse(302, wrapped);
        });
        URI resolved = resolver.resolve(URI.create("https://vn.shp.ee/a/TestCode"));
        assertEquals("vn.shp.ee", fetched.get().getHost(),
                "resolver must open only the submitted official short host");
        assertEquals(destination, resolved.toString(),
                "resolver must unwrap affiliate redirects to the canonical Shopee destination");

        App.ShopeeLinkResolver unsafeResolver = new App.ShopeeLinkResolver(uri ->
                new App.ShopeeLinkResolver.RedirectResponse(302,
                        "https://s.shopee.vn.evil.example/steal"));
        try {
            unsafeResolver.resolve(URI.create("https://shope.ee/TestCode"));
            throw new AssertionError("resolver must reject redirect hosts outside Shopee");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage().contains("Shopee"),
                    "unsafe redirect must fail with a safe Shopee-specific message");
        }
    }

    private static void verifyAffiliateRequestLimiter() {
        AtomicLong clock = new AtomicLong(1_000L);
        App.AffiliateRequestLimiter limiter = new App.AffiliateRequestLimiter(
                2, 3, 60_000L, clock::get);
        assertTrue(limiter.allow("client-a"), "first client request must be allowed");
        assertTrue(limiter.allow("client-a"), "second client request must be allowed");
        assertTrue(!limiter.allow("client-a"), "per-client limit must reject excess requests");
        assertTrue(limiter.allow("client-b"), "another client may use the remaining global slot");
        assertTrue(!limiter.allow("client-c"), "global limit must reject excess requests");
        clock.addAndGet(60_001L);
        assertTrue(limiter.allow("client-a"), "limits must reset after the fixed window");
    }

    private static void verifyTrustedProxyClientIds() throws Exception {
        InetAddress external = InetAddress.getByName("203.0.113.10");
        assertEquals("direct:203.0.113.10",
                App.affiliateClientId(external, "198.51.100.22"),
                "direct Internet clients must not spoof CF-Connecting-IP");

        InetAddress loopback = InetAddress.getByName("127.0.0.1");
        assertEquals("cloudflare:198.51.100.22",
                App.affiliateClientId(loopback, "198.051.100.022"),
                "trusted loopback Cloudflare Tunnel must use the real visitor IP");
        assertEquals("direct:127.0.0.1",
                App.affiliateClientId(loopback, "not-an-ip, 198.51.100.22"),
                "invalid forwarded headers must fall back to the direct peer");
    }

    private static void verifySubprocessAffiliateEndpoint(AtomicReference<ResponseSpec> response,
                                                           String fakeApiEndpoint)
            throws Exception {
        response.set(new ResponseSpec(200,
                "{\"data\":{\"generateShortLink\":{\"shortLink\":\"https://s.shopee.vn/AbC123\"}}}"));
        Path project = Path.of("").toAbsolutePath().normalize();
        Path tempDirectory = Files.createTempDirectory("shopee-affiliate-process-");
        Path offsetFile = tempDirectory.resolve("telegram-offset.txt");
        Path usersFile = tempDirectory.resolve("bot-users.enc");
        Path masterKeyFile = tempDirectory.resolve("bot-master.key");
        Process app = null;
        try {
            int appPort = freePort();
            app = appProcess(project, appPort, fakeApiEndpoint, true,
                    offsetFile, usersFile, masterKeyFile).start();
            String body = callAffiliateEndpoint(app, appPort);
            assertTrue(body.contains("\"affiliateUrl\":\"https://s.shopee.vn/AbC123\""),
                    "web endpoint must expose the official short link as affiliateUrl");
            assertTrue(body.contains("\"shortUrl\":\"https://s.shopee.vn/AbC123\""),
                    "web endpoint must expose the official short link as shortUrl");
            String status = getEndpoint(appPort, "/api/affiliate/status");
            assertTrue(status.contains("\"configured\":true")
                            && status.contains("\"successes\":1"),
                    "safe status endpoint must report configured Open API and success count");
            assertTrue(!status.contains(APP_ID) && !status.contains(API_KEY),
                    "safe status endpoint must not expose AppID or API key");
            assertEquals(405, getAffiliateStatusCode(appPort),
                    "legacy GET affiliate endpoint must be rejected to reduce cross-site abuse");
        } finally {
            stop(app);
            deleteTemporaryFiles(offsetFile, usersFile, masterKeyFile);
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static void verifySubprocessFallbackEndpoint(String fakeApiEndpoint)
            throws Exception {
        Path project = Path.of("").toAbsolutePath().normalize();
        Path tempDirectory = Files.createTempDirectory("shopee-affiliate-fallback-");
        Path offsetFile = tempDirectory.resolve("telegram-offset.txt");
        Path usersFile = tempDirectory.resolve("bot-users.enc");
        Path masterKeyFile = tempDirectory.resolve("bot-master.key");
        Process app = null;
        try {
            int appPort = freePort();
            app = appProcess(project, appPort, fakeApiEndpoint, false,
                    offsetFile, usersFile, masterKeyFile).start();
            String body = callAffiliateEndpoint(app, appPort);
            assertTrue(body.contains("\"affiliateUrl\":\"https://s.shopee.vn/an_redir?"),
                    "web endpoint must return an_redir when Open API is not configured");
            assertTrue(body.contains("\"shortUrl\":null"),
                    "fallback response must never invent a Shopee short link");
        } finally {
            stop(app);
            deleteTemporaryFiles(offsetFile, usersFile, masterKeyFile);
            Files.deleteIfExists(tempDirectory);
        }
    }

    private static ProcessBuilder appProcess(Path project, int appPort, String fakeApiEndpoint,
                                              boolean configureShopee,
                                              Path offsetFile, Path usersFile,
                                              Path masterKeyFile) {
        String executableName = System.getProperty("os.name", "")
                .toLowerCase(Locale.ROOT).contains("win") ? "java.exe" : "java";
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", executableName)
                .toString();
        ProcessBuilder builder = new ProcessBuilder(javaExecutable, "-cp",
                absoluteClassPath(), "vn.pricecompare.App");
        builder.directory(project.toFile());
        builder.environment().put("PORT", Integer.toString(appPort));
        builder.environment().put("SHOPEE_AFFILIATE_APP_ID", configureShopee ? APP_ID : "");
        builder.environment().put("SHOPEE_AFFILIATE_API_KEY", configureShopee ? API_KEY : "");
        builder.environment().put("SHOPEE_AFFILIATE_API_URL", fakeApiEndpoint);
        builder.environment().put("TELEGRAM_BOT_TOKEN", "");
        builder.environment().put("TELEGRAM_OFFSET_FILE", offsetFile.toString());
        builder.environment().put("BOT_USERS_FILE", usersFile.toString());
        builder.environment().put("BOT_MASTER_KEY_FILE", masterKeyFile.toString());
        builder.environment().put("GEMINI_API_KEY", "");
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        return builder;
    }

    private static String absoluteClassPath() {
        StringJoiner result = new StringJoiner(File.pathSeparator);
        for (String entry : System.getProperty("java.class.path")
                .split(Pattern.quote(File.pathSeparator))) {
            result.add(Path.of(entry).toAbsolutePath().normalize().toString());
        }
        return result.toString();
    }

    private static String callAffiliateEndpoint(Process app, int port) throws Exception {
        String destination = "https://shopee.vn/product/987/654?keep=1";
        URI endpoint = URI.create("http://127.0.0.1:" + port + "/api/affiliate-link");
        String requestBody = "{\"url\":\"" + destination + "\"}";
        HttpClient client = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(1)).build();
        for (int attempt = 0; attempt < 60; attempt++) {
            if (!app.isAlive()) {
                throw new AssertionError("application subprocess exited before serving HTTP");
            }
            try {
                HttpResponse<String> response = client.send(HttpRequest.newBuilder(endpoint)
                                .timeout(Duration.ofSeconds(2))
                                .header("Content-Type", "application/json")
                                .POST(HttpRequest.BodyPublishers.ofString(
                                        requestBody, StandardCharsets.UTF_8)).build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() == 200) return response.body();
                throw new AssertionError("affiliate endpoint returned HTTP " +
                        response.statusCode() + ": " + response.body());
            } catch (IOException ignored) {
                // The child JVM can still be starting and binding its HTTP port.
            }
            Thread.sleep(100);
        }
        throw new AssertionError("application subprocess did not start its HTTP endpoint");
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static String getEndpoint(int port, String path) throws Exception {
        HttpResponse<String> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                        .timeout(Duration.ofSeconds(2)).GET().build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
        assertEquals(200, response.statusCode(), "status endpoint must return HTTP 200");
        return response.body();
    }

    private static int getAffiliateStatusCode(int port) throws Exception {
        HttpResponse<Void> response = HttpClient.newHttpClient().send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                                + "/api/affiliate-link?url=https%3A%2F%2Fshopee.vn%2Fproduct%2F1%2F2"))
                        .timeout(Duration.ofSeconds(2)).GET().build(),
                HttpResponse.BodyHandlers.discarding());
        return response.statusCode();
    }

    private static void stop(Process process) throws InterruptedException {
        if (process == null || !process.isAlive()) return;
        process.destroy();
        if (!process.waitFor(6, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            process.waitFor(6, TimeUnit.SECONDS);
        }
    }

    private static void deleteTemporaryFiles(Path... files) throws IOException {
        for (Path file : files) {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        }
    }

    private static App.ShopeeAffiliateException expectShopeeException(ThrowingAction action,
                                                                       String message) {
        try {
            action.run();
        } catch (App.ShopeeAffiliateException exception) {
            return exception;
        } catch (Exception exception) {
            throw new AssertionError(message + ": wrong exception " + exception, exception);
        }
        throw new AssertionError(message + ": no exception was thrown");
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(digest.length * 2);
        for (byte item : digest) {
            hex.append(String.format(Locale.ROOT, "%02x", item & 0xff));
        }
        return hex.toString();
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void assertEquals(Object expected, Object actual, String message) {
        if (expected == null ? actual != null : !expected.equals(actual)) {
            throw new AssertionError(message + " (expected=" + expected + ", actual=" + actual + ")");
        }
    }

    private static void assertTrue(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private record CapturedRequest(String method, String authorization, String contentType,
                                   String body) {
    }

    private record ResponseSpec(int status, String body) {
    }

    @FunctionalInterface
    private interface ThrowingAction {
        void run() throws Exception;
    }
}
