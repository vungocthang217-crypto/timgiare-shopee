package vn.pricecompare;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermission;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class App {
    private static final String AFFILIATE_ID = "17331370024";
    private static final boolean WEB_ENABLED = Boolean.parseBoolean(env("WEB_ENABLED", "true"));
    private static final String BIND_ADDRESS = env("BIND_ADDRESS", "0.0.0.0");
    private static final String SHOPEE_AFFILIATE_APP_ID = env("SHOPEE_AFFILIATE_APP_ID", "");
    private static final String SHOPEE_AFFILIATE_API_KEY = env("SHOPEE_AFFILIATE_API_KEY", "");
    private static final String SHOPEE_AFFILIATE_API_URL = env(
            "SHOPEE_AFFILIATE_API_URL", "https://open-api.affiliate.shopee.vn/graphql");
    private static final String SHOPEE_BROWSER_SHORTENER_SCRIPT = env(
            "SHOPEE_BROWSER_SHORTENER_SCRIPT", "");
    private static final String SHOPEE_BROWSER_PRODUCT_SCRIPT = env(
            "SHOPEE_BROWSER_PRODUCT_SCRIPT", "");
    private static final String SHOPEE_BROWSER_COMMISSION_SCRIPT = env(
            "SHOPEE_BROWSER_COMMISSION_SCRIPT", "");
    private static final String TELEGRAM_BOT_TOKEN = env("TELEGRAM_BOT_TOKEN", "");
    private static final String TELEGRAM_ALLOWED_CHAT_IDS = env("TELEGRAM_ALLOWED_CHAT_IDS", "");
    private static final byte[] BOT_ACCESS_PASSWORD_DIGEST = loadAccessPasswordDigest();
    private static final String BOT_ADMIN_USER_IDS = env("BOT_ADMIN_USER_IDS", "");
    private static final String TELEGRAM_API_BASE_URL = env("TELEGRAM_API_BASE_URL", "https://api.telegram.org");
    private static final Path TELEGRAM_OFFSET_FILE = Path.of(
            env("TELEGRAM_OFFSET_FILE", "data/telegram-offset.txt")).toAbsolutePath().normalize();
    private static final String GEMINI_API_KEY = env("GEMINI_API_KEY", "");
    private static final String GEMINI_MODEL = env("GEMINI_MODEL", "gemini-3.5-flash");
    private static final String GEMINI_API_BASE_URL = env(
            "GEMINI_API_BASE_URL", "https://generativelanguage.googleapis.com");
    private static final Path BOT_USERS_FILE = Path.of(
            env("BOT_USERS_FILE", "data/bot-users.enc")).toAbsolutePath().normalize();
    private static final Path BOT_MASTER_KEY_FILE = Path.of(
            env("BOT_MASTER_KEY_FILE", "secrets/bot-master.key")).toAbsolutePath().normalize();
    private static final UsagePolicy SHARED_USAGE_POLICY = new UsagePolicy(
            envInt("SHARED_GEMINI_DAILY_LIMIT", 100),
            envInt("SHARED_GEMINI_MIN_INTERVAL_SECONDS", 15));
    private static final UsagePolicy PERSONAL_USAGE_POLICY = new UsagePolicy(
            envInt("PERSONAL_GEMINI_DAILY_LIMIT", 0),
            envInt("PERSONAL_GEMINI_MIN_INTERVAL_SECONDS", 5));
    private static final int SHARED_GEMINI_GLOBAL_DAILY_LIMIT = envInt(
            "SHARED_GEMINI_GLOBAL_DAILY_LIMIT", 100);
    private static final int AFFILIATE_WEB_PER_CLIENT_LIMIT_PER_MINUTE = 15;
    private static final int AFFILIATE_WEB_GLOBAL_LIMIT_PER_MINUTE = 60;
    private static final Pattern SHOPEE_URL_PATTERN = Pattern.compile(
            "https://(?:(?:[a-z0-9-]+\\.)*shopee\\.vn|shope\\.ee|vn\\.shp\\.ee)" +
                    "(?=[/\\s<>?#]|$)(?:[/\\?#][^\\s<>]*)?",
            Pattern.CASE_INSENSITIVE);
    private static final Path PUBLIC_DIR = Path.of("public").toAbsolutePath().normalize();
    private static final ProductSource PRODUCT_SOURCE = new DemoShopeeSource();
    private static final AffiliateRequestLimiter AFFILIATE_REQUEST_LIMITER =
            new AffiliateRequestLimiter(AFFILIATE_WEB_PER_CLIENT_LIMIT_PER_MINUTE,
                    AFFILIATE_WEB_GLOBAL_LIMIT_PER_MINUTE, TimeUnit.MINUTES.toMillis(1),
                    System::currentTimeMillis);
    private static final GeminiClient GEMINI_CLIENT = new GeminiClient(
            GEMINI_API_KEY, GEMINI_MODEL, GEMINI_API_BASE_URL);
    private static final ShopeeLinkResolver SHOPEE_LINK_RESOLVER = new ShopeeLinkResolver();
    private static final ShopeeAffiliateClient SHOPEE_AFFILIATE_CLIENT =
            new ShopeeAffiliateClient(SHOPEE_AFFILIATE_APP_ID, SHOPEE_AFFILIATE_API_KEY,
                    SHOPEE_AFFILIATE_API_URL);
    private static final BrowserShortLinkClient SHOPEE_BROWSER_SHORTENER =
            new BrowserShortLinkClient(SHOPEE_BROWSER_SHORTENER_SCRIPT);
    private static final BrowserProductInfoClient SHOPEE_BROWSER_PRODUCT_INFO =
            new BrowserProductInfoClient(SHOPEE_BROWSER_PRODUCT_SCRIPT);
    private static final BrowserCommissionClient SHOPEE_BROWSER_COMMISSION =
            new BrowserCommissionClient(SHOPEE_BROWSER_COMMISSION_SCRIPT);
    private static final Object SHOPEE_BROWSER_WORKFLOW_LOCK = new Object();
    private static final BrowserSessionKeeper SHOPEE_BROWSER_SESSION_KEEPER =
            new BrowserSessionKeeper("scripts/shopee-session-keepalive.mjs",
                    envInt("SHOPEE_SESSION_KEEPALIVE_MINUTES", 10));
    private static final UserStore USER_STORE = new UserStore(BOT_USERS_FILE, BOT_MASTER_KEY_FILE);
    private static final TelegramBot TELEGRAM_BOT = new TelegramBot(
            TELEGRAM_BOT_TOKEN, TELEGRAM_ALLOWED_CHAT_IDS, TELEGRAM_API_BASE_URL,
            TELEGRAM_OFFSET_FILE, GEMINI_CLIENT, BOT_ACCESS_PASSWORD_DIGEST, BOT_ADMIN_USER_IDS,
            USER_STORE, SHARED_USAGE_POLICY, PERSONAL_USAGE_POLICY,
            SHARED_GEMINI_GLOBAL_DAILY_LIMIT);

    private App() {
    }

    public static void main(String[] args) throws IOException {
        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(BIND_ADDRESS, port), 0);
        if (WEB_ENABLED) {
            server.createContext("/api/search", App::search);
            server.createContext("/api/affiliate-link", App::affiliateLink);
            server.createContext("/", App::staticFile);
        } else {
            server.createContext("/", exchange -> json(exchange, 404,
                    "{\"message\":\"Che do Telegram-only\"}"));
        }
        server.createContext("/api/affiliate/status", App::affiliateStatus);
        server.createContext("/api/health", exchange -> json(exchange, 200, "{\"status\":\"ok\"}"));
        server.createContext("/api/telegram/status", App::telegramStatus);
        int serverThreads = WEB_ENABLED ? Math.max(4, Runtime.getRuntime().availableProcessors()) : 2;
        ExecutorService serverExecutor = Executors.newFixedThreadPool(serverThreads);
        server.setExecutor(serverExecutor);
        server.start();
        TELEGRAM_BOT.start();
        SHOPEE_BROWSER_SESSION_KEEPER.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop(1);
            TELEGRAM_BOT.stopAndWait(5_000);
            SHOPEE_BROWSER_SESSION_KEEPER.stop();
            serverExecutor.shutdown();
            try {
                if (!serverExecutor.awaitTermination(3, TimeUnit.SECONDS)) {
                    serverExecutor.shutdownNow();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                serverExecutor.shutdownNow();
            }
        }, "app-shutdown"));
        System.out.printf("Che do: %s; health tai http://%s:%d/api/health%n",
                WEB_ENABLED ? "web + Telegram" : "Telegram-only", BIND_ADDRESS, port);
        System.out.printf("Telegram bot: %s%n", TELEGRAM_BOT.isEnabled() ? "đã bật" : "chưa cấu hình token");
        System.out.printf("Shopee Affiliate Open API: %s%n",
                SHOPEE_AFFILIATE_CLIENT.isEnabled()
                        ? "đã cấu hình; quyền sẽ được xác nhận khi tạo link"
                        : "chưa có đủ AppID/API key; dùng link an_redir");
    }

    private static void search(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            json(exchange, 405, "{\"message\":\"Chi ho tro GET\"}");
            return;
        }

        String query = queryParams(exchange).getOrDefault("q", "").trim();
        if (query.length() < 2) {
            json(exchange, 400, "{\"message\":\"Nhap it nhat 2 ky tu de tim kiem\"}");
            return;
        }

        List<Product> products = new ArrayList<>(PRODUCT_SOURCE.search(query));
        products.sort(Comparator.comparingLong(Product::totalPrice)
                .thenComparing(Comparator.comparingDouble(Product::rating).reversed()));

        StringBuilder body = new StringBuilder("{\"query\":\"")
                .append(escape(query)).append("\",\"dataMode\":\"demo\",\"products\":[");
        for (int index = 0; index < products.size(); index++) {
            if (index > 0) body.append(',');
            body.append(products.get(index).toJson(index == 0));
        }
        body.append("]}");
        json(exchange, 200, body.toString());
    }

    private static void affiliateLink(HttpExchange exchange) throws IOException {
        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "POST");
            json(exchange, 405, "{\"message\":\"Chỉ hỗ trợ POST JSON\"}");
            return;
        }
        InetAddress directAddress = exchange.getRemoteAddress().getAddress();
        String clientAddress = affiliateClientId(directAddress,
                exchange.getRequestHeaders().getFirst("CF-Connecting-IP"));
        if (!AFFILIATE_REQUEST_LIMITER.allow(clientAddress)) {
            json(exchange, 429,
                    "{\"message\":\"Bạn tạo link quá nhanh. Hãy chờ khoảng một phút rồi thử lại\"}");
            return;
        }

        String contentType = valueOrEmpty(exchange.getRequestHeaders().getFirst("Content-Type"))
                .toLowerCase(Locale.ROOT);
        if (!contentType.startsWith("application/json")) {
            json(exchange, 415, "{\"message\":\"Content-Type phải là application/json\"}");
            return;
        }
        byte[] requestBytes = exchange.getRequestBody().readNBytes(16_385);
        if (requestBytes.length > 16_384) {
            json(exchange, 413, "{\"message\":\"Dữ liệu yêu cầu quá lớn\"}");
            return;
        }
        String originalUrl;
        try {
            Object parsed = MiniJson.parse(new String(requestBytes, StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?> body) || !(body.get("url") instanceof String url)) {
                throw new IllegalArgumentException("Thiếu trường url");
            }
            originalUrl = url.trim();
        } catch (IllegalArgumentException exception) {
            json(exchange, 400, "{\"message\":\"JSON không hợp lệ hoặc thiếu trường url\"}");
            return;
        }
        try {
            json(exchange, 200, generateAffiliateLink(originalUrl, "web").toJson());
        } catch (IllegalArgumentException exception) {
            json(exchange, 422, "{\"message\":\"" + escape(exception.getMessage()) + "\"}");
        }
    }

    private static void affiliateStatus(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            exchange.getResponseHeaders().set("Allow", "GET");
            json(exchange, 405, "{\"message\":\"Chỉ hỗ trợ GET\"}");
            return;
        }
        String openApiStatus = SHOPEE_AFFILIATE_CLIENT.statusJson();
        String combinedStatus = openApiStatus.substring(0, openApiStatus.length() - 1)
                + "," + SHOPEE_BROWSER_SHORTENER.statusFieldsJson() + "}";
        json(exchange, 200, combinedStatus);
    }

    private static void telegramStatus(HttpExchange exchange) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod())) {
            json(exchange, 405, "{\"message\":\"Chi ho tro GET\"}");
            return;
        }
        json(exchange, 200, TELEGRAM_BOT.statusJson());
    }

    static AffiliateResult generateAffiliateLink(String originalUrl, String channel) {
        if (originalUrl == null || originalUrl.isBlank()) {
            throw new IllegalArgumentException("Hãy dán link sản phẩm Shopee");
        }
        if (originalUrl.length() > 4_096) {
            throw new IllegalArgumentException("Link Shopee quá dài");
        }

        URI uri = requireShopeeUrl(originalUrl.trim());
        if (isOpaqueShopeeShortUrl(uri)) {
            uri = SHOPEE_LINK_RESOLVER.resolve(uri);
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        String rawQuery = uri.getRawQuery() == null ? "" : uri.getRawQuery();
        boolean affiliateRedirect = host.equals("s.shopee.vn") && "/an_redir".equals(uri.getPath());
        List<String> affiliateIds = queryValues(rawQuery, "affiliate_id");
        String cleanDestination;
        String fallbackAffiliateUrl;
        String subId;
        List<String> subIds;
        boolean alreadyAffiliate = false;
        if (affiliateRedirect) {
            if (affiliateIds.size() != 1) {
                throw new IllegalArgumentException("Link Affiliate không hợp lệ. Hãy dán link sản phẩm gốc");
            }
            if (!AFFILIATE_ID.equals(affiliateIds.get(0))) {
                throw new IllegalArgumentException("Link này đã gắn Affiliate ID khác. Hãy dán link sản phẩm gốc");
            }
            List<String> destinations = queryValues(rawQuery, "origin_link");
            if (destinations.size() != 1 || destinations.get(0).isBlank()) {
                throw new IllegalArgumentException("Link Affiliate thiếu link sản phẩm gốc");
            }
            URI destination = requireShopeeUrl(destinations.get(0));
            if (isOpaqueShopeeShortUrl(destination)) {
                destination = SHOPEE_LINK_RESOLVER.resolve(destination);
            }
            String destinationHost = valueOrEmpty(destination.getHost()).toLowerCase(Locale.ROOT);
            if (destinationHost.equals("s.shopee.vn") && "/an_redir".equals(destination.getPath())) {
                throw new IllegalArgumentException("Link Affiliate bị lồng nhau. Hãy dán link sản phẩm gốc");
            }
            cleanDestination = stripOldTracking(destination);
            List<String> existingSubIds = queryValues(rawQuery, "sub_id");
            subId = existingSubIds.size() == 1 ? existingSubIds.get(0) : "";
            if (subId.isBlank()) {
                subIds = buildSubIds(channel);
                subId = String.join("-", subIds);
            } else {
                subIds = List.of(subId);
            }
            fallbackAffiliateUrl = originalUrl;
            alreadyAffiliate = true;
        } else {
            cleanDestination = stripOldTracking(uri);
            subIds = buildSubIds(channel);
            subId = String.join("-", subIds);
            String encodedDestination = encode(cleanDestination);
            fallbackAffiliateUrl = "https://s.shopee.vn/an_redir?origin_link=" + encodedDestination
                    + "&affiliate_id=" + AFFILIATE_ID + "&sub_id=" + encode(subId);
        }

        String generatedShortUrl = SHOPEE_AFFILIATE_CLIENT.tryGenerateShortLink(
                cleanDestination, subIds);
        ProductInfo productInfo;
        CommissionInfo commissionInfo;
        synchronized (SHOPEE_BROWSER_WORKFLOW_LOCK) {
            if (generatedShortUrl == null) {
                generatedShortUrl = SHOPEE_BROWSER_SHORTENER.tryGenerateShortLink(cleanDestination);
            }
            productInfo = SHOPEE_BROWSER_PRODUCT_INFO.tryRead(cleanDestination);
            commissionInfo = productInfo == null ? null
                    : SHOPEE_BROWSER_COMMISSION.tryRead(cleanDestination, productInfo);
        }
        String shortUrl = generatedShortUrl;
        String shareUrl = shortUrl == null ? fallbackAffiliateUrl : shortUrl;
        return new AffiliateResult(originalUrl, cleanDestination, shareUrl, shortUrl, subId,
                alreadyAffiliate, productInfo, commissionInfo);
    }

    private static List<String> buildSubIds(String channel) {
        String clickId = UUID.randomUUID().toString().substring(0, 8);
        return switch (channel) {
            case "telegram" -> List.of("timgiare", clickId, "telegram", "bot", "v1");
            case "telegram-similar-cheapest" ->
                    List.of("timgiare", clickId, "telegram", "giare", "v1");
            default -> List.of("timgiare", clickId, "web", "compare", "v1");
        };
    }

    private static String stripOldTracking(URI uri) {
        String rawQuery = uri.getRawQuery();
        if (rawQuery == null || rawQuery.isBlank()) return uri.toString();

        List<String> kept = new ArrayList<>();
        for (String part : rawQuery.split("&")) {
            String rawKey = part.split("=", 2)[0];
            String key = decode(rawKey).toLowerCase(Locale.ROOT);
            if (key.equals("mmp_pid") || key.equals("uls_trackid") || key.equals("affiliate_id")
                    || key.equals("sub_id") || key.equals("origin_link")
                    || key.equals("gads_t_sig") || key.startsWith("utm_")) continue;
            kept.add(part);
        }

        StringBuilder clean = new StringBuilder(uri.getScheme()).append("://")
                .append(uri.getRawAuthority()).append(uri.getRawPath());
        if (!kept.isEmpty()) clean.append('?').append(String.join("&", kept));
        if (uri.getRawFragment() != null) clean.append('#').append(uri.getRawFragment());
        return clean.toString();
    }

    private static List<String> queryValues(String rawQuery, String expectedKey) {
        List<String> values = new ArrayList<>();
        for (String part : rawQuery.split("&")) {
            String[] pair = part.split("=", 2);
            if (decode(pair[0]).equals(expectedKey)) {
                values.add(pair.length == 2 ? decode(pair[1]) : "");
            }
        }
        return values;
    }

    private static URI requireShopeeUrl(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("Link Shopee không hợp lệ");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
        boolean shopeeHost = host.equals("shopee.vn") || host.endsWith(".shopee.vn")
                || host.equals("shope.ee") || host.equals("vn.shp.ee");
        if (!"https".equalsIgnoreCase(uri.getScheme()) || !shopeeHost
                || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)) {
            throw new IllegalArgumentException("Link phải bắt đầu bằng https:// và thuộc Shopee");
        }
        return uri;
    }

    private static boolean isOpaqueShopeeShortUrl(URI uri) {
        String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
        if (host.equals("shope.ee") || host.equals("vn.shp.ee")) return true;
        return host.equals("s.shopee.vn") && !"/an_redir".equals(uri.getPath());
    }

    static String affiliateClientId(InetAddress directAddress, String cloudflareAddress) {
        String direct = directAddress == null ? "unknown" : directAddress.getHostAddress();
        if (directAddress == null || !directAddress.isLoopbackAddress()) {
            return "direct:" + direct;
        }
        String forwarded = normalizeIpLiteral(cloudflareAddress);
        return forwarded.isBlank() ? "direct:" + direct : "cloudflare:" + forwarded;
    }

    private static String normalizeIpLiteral(String value) {
        String candidate = value == null ? "" : value.trim();
        if (candidate.isBlank() || candidate.length() > 45) return "";
        if (candidate.matches("[0-9]{1,3}(?:\\.[0-9]{1,3}){3}")) {
            String[] parts = candidate.split("\\.");
            StringBuilder normalized = new StringBuilder();
            for (String part : parts) {
                int octet;
                try {
                    octet = Integer.parseInt(part);
                } catch (NumberFormatException exception) {
                    return "";
                }
                if (octet < 0 || octet > 255) return "";
                if (!normalized.isEmpty()) normalized.append('.');
                normalized.append(octet);
            }
            return normalized.toString();
        }
        if (!candidate.contains(":") || !candidate.matches("[0-9A-Fa-f:.]+")) return "";
        try {
            InetAddress parsed = InetAddress.getByName(candidate);
            if (parsed.getAddress().length != 16) return "";
            return parsed.getHostAddress().split("%", 2)[0].toLowerCase(Locale.ROOT);
        } catch (IOException exception) {
            return "";
        }
    }

    private static Map<String, String> queryParams(HttpExchange exchange) {
        Map<String, String> params = new LinkedHashMap<>();
        String raw = exchange.getRequestURI().getRawQuery();
        if (raw == null || raw.isBlank()) return params;
        for (String part : raw.split("&")) {
            String[] pair = part.split("=", 2);
            params.put(decode(pair[0]), pair.length == 2 ? decode(pair[1]) : "");
        }
        return params;
    }

    private static String decode(String value) {
        return URLDecoder.decode(value, StandardCharsets.UTF_8);
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String formEncode(String value) {
        return URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static String valueOrEmpty(String value) {
        return value == null ? "" : value;
    }

    private static String env(String name, String fallback) {
        return System.getenv().getOrDefault(name, fallback).trim();
    }

    private static int envInt(String name, int fallback) {
        String configured = env(name, Integer.toString(fallback));
        try {
            int value = Integer.parseInt(configured);
            return value >= 0 ? value : fallback;
        } catch (NumberFormatException exception) {
            return fallback;
        }
    }

    private static byte[] loadAccessPasswordDigest() {
        String configuredHash = System.getenv().getOrDefault("BOT_ACCESS_PASSWORD_SHA256", "").trim();
        if (!configuredHash.isEmpty()) {
            if (!configuredHash.matches("(?i)[0-9a-f]{64}")) {
                throw new IllegalArgumentException(
                        "BOT_ACCESS_PASSWORD_SHA256 phải có đúng 64 ký tự hex");
            }
            byte[] digest = new byte[32];
            for (int index = 0; index < digest.length; index++) {
                digest[index] = (byte) Integer.parseInt(
                        configuredHash.substring(index * 2, index * 2 + 2), 16);
            }
            return digest;
        }
        String password = System.getenv().getOrDefault("BOT_ACCESS_PASSWORD", "");
        if (password.isBlank()) return new byte[0];
        try {
            return MessageDigest.getInstance("SHA-256")
                    .digest(password.getBytes(StandardCharsets.UTF_8));
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("JVM không hỗ trợ SHA-256", exception);
        }
    }

    private static void staticFile(HttpExchange exchange) throws IOException {
        String requested = exchange.getRequestURI().getPath();
        if (requested.equals("/")) requested = "/index.html";
        Path file = PUBLIC_DIR.resolve(requested.substring(1)).normalize();
        if (!file.startsWith(PUBLIC_DIR) || !Files.isRegularFile(file)) {
            text(exchange, 404, "Không tìm thấy trang");
            return;
        }
        String contentType = switch (extension(file)) {
            case "html" -> "text/html; charset=utf-8";
            case "css" -> "text/css; charset=utf-8";
            case "js" -> "text/javascript; charset=utf-8";
            case "svg" -> "image/svg+xml";
            default -> "application/octet-stream";
        };
        byte[] bytes = Files.readAllBytes(file);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.getResponseHeaders().set("Cache-Control", "no-store, max-age=0");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String extension(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        return dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    private static void json(HttpExchange exchange, int status, String body) throws IOException {
        respond(exchange, status, "application/json; charset=utf-8", body);
    }

    private static void text(HttpExchange exchange, int status, String body) throws IOException {
        respond(exchange, status, "text/plain; charset=utf-8", body);
    }

    private static void respond(HttpExchange exchange, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", contentType);
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static String escape(String value) {
        String quoted = jsonString(value);
        return quoted.substring(1, quoted.length() - 1);
    }

    private static String jsonString(String value) {
        StringBuilder json = new StringBuilder(value.length() + 16).append('"');
        for (int index = 0; index < value.length(); index++) {
            char current = value.charAt(index);
            switch (current) {
                case '"' -> json.append("\\\"");
                case '\\' -> json.append("\\\\");
                case '\b' -> json.append("\\b");
                case '\f' -> json.append("\\f");
                case '\n' -> json.append("\\n");
                case '\r' -> json.append("\\r");
                case '\t' -> json.append("\\t");
                default -> {
                    if (current < 0x20) {
                        json.append(String.format(Locale.ROOT, "\\u%04x", (int) current));
                    } else {
                        json.append(current);
                    }
                }
            }
        }
        return json.append('"').toString();
    }

    private static String sha256Hex(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte item : digest) {
                hex.append(String.format(Locale.ROOT, "%02x", item & 0xff));
            }
            return hex.toString();
        } catch (GeneralSecurityException exception) {
            throw new IllegalStateException("JVM không hỗ trợ SHA-256", exception);
        }
    }

    private static String trimTrailingPunctuation(String url) {
        String trimmed = url;
        while (!trimmed.isEmpty()) {
            char last = trimmed.charAt(trimmed.length() - 1);
            if (".,;:!?)]}'\"".indexOf(last) < 0) break;
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }

    record ProductInfo(String name, long minPriceAmount, long maxPriceAmount,
                       String displayPrice, String currency, boolean inStock) {}

    record CommissionInfo(double ratePercent, long minEstimatedAmount,
                          long maxEstimatedAmount, String displayEstimatedAmount) {}

    record AffiliateResult(String originalUrl, String destinationUrl, String affiliateUrl,
                           String shortUrl, String subId, boolean alreadyAffiliate,
                           ProductInfo productInfo, CommissionInfo commissionInfo) {
        String toJson() {
            return "{" +
                    "\"originalUrl\":\"" + escape(originalUrl) + "\"," +
                    "\"destinationUrl\":\"" + escape(destinationUrl) + "\"," +
                    "\"affiliateUrl\":\"" + escape(affiliateUrl) + "\"," +
                    "\"shortUrl\":" + (shortUrl == null ? "null" : jsonString(shortUrl)) + "," +
                    "\"affiliateId\":\"" + AFFILIATE_ID + "\"," +
                    "\"subId\":\"" + escape(subId) + "\"," +
                    "\"alreadyAffiliate\":" + alreadyAffiliate + "," +
                    "\"productName\":" + (productInfo == null ? "null"
                            : jsonString(productInfo.name())) + "," +
                    "\"displayPrice\":" + (productInfo == null ? "null"
                            : jsonString(productInfo.displayPrice())) + "," +
                    "\"inStock\":" + (productInfo == null ? "null" : productInfo.inStock()) + "," +
                    "\"commissionRatePercent\":" + (commissionInfo == null ? "null"
                            : Double.toString(commissionInfo.ratePercent())) + "," +
                    "\"estimatedCommission\":" + (commissionInfo == null ? "null"
                            : jsonString(commissionInfo.displayEstimatedAmount())) +
                    "}";
        }
    }

    static final class ShopeeAffiliateClient {
        private static final URI DEFAULT_ENDPOINT =
                URI.create("https://open-api.affiliate.shopee.vn/graphql");
        private static final long MIN_REQUEST_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
        private static final int MAX_CONCURRENT_REQUESTS = 1;

        private final String appId;
        private final String apiKey;
        private final URI endpoint;
        private final HttpClient httpClient;
        private final LongSupplier epochSeconds;
        private final String configurationError;
        private final Semaphore requestSlots = new Semaphore(MAX_CONCURRENT_REQUESTS);
        private final Object rateLock = new Object();
        private final AtomicLong requests = new AtomicLong();
        private final AtomicLong successes = new AtomicLong();
        private long nextRequestAtNanos;
        private volatile String lastError = "";
        private volatile long lastErrorAt;
        private volatile long lastSuccessAt;

        ShopeeAffiliateClient(String appId, String apiKey, String apiUrl) {
            this(appId, apiKey, apiUrl, HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build(), () -> Instant.now().getEpochSecond());
        }

        ShopeeAffiliateClient(String appId, String apiKey, String apiUrl,
                              HttpClient httpClient, LongSupplier epochSeconds) {
            this.appId = appId == null ? "" : appId.trim();
            this.apiKey = apiKey == null ? "" : apiKey.trim();
            this.httpClient = httpClient;
            this.epochSeconds = epochSeconds;

            URI selectedEndpoint = DEFAULT_ENDPOINT;
            String problem = "";
            try {
                selectedEndpoint = parseEndpoint(apiUrl);
                boolean onlyOneCredential = this.appId.isBlank() != this.apiKey.isBlank();
                if (onlyOneCredential) {
                    throw new IllegalArgumentException("Thiếu AppID hoặc API key Shopee Affiliate");
                }
                if (!this.appId.isBlank() && !this.appId.matches("[A-Za-z0-9._-]{1,128}")) {
                    throw new IllegalArgumentException("SHOPEE_AFFILIATE_APP_ID không hợp lệ");
                }
            } catch (IllegalArgumentException exception) {
                problem = exception.getMessage();
            }
            this.endpoint = selectedEndpoint;
            this.configurationError = problem;
        }

        boolean isEnabled() {
            return !appId.isBlank() && !apiKey.isBlank() && configurationError.isBlank();
        }

        String lastError() {
            return configurationError.isBlank() ? lastError : configurationError;
        }

        String statusJson() {
            return "{" +
                    "\"configured\":" + isEnabled() + "," +
                    "\"mode\":\"" + (isEnabled() ? "shopee-open-api" : "an-redir-fallback") + "\"," +
                    "\"requests\":" + requests.get() + "," +
                    "\"successes\":" + successes.get() + "," +
                    "\"hasSucceeded\":" + (successes.get() > 0) + "," +
                    "\"lastSuccessAt\":" + lastSuccessAt + "," +
                    "\"lastErrorAt\":" + lastErrorAt + "," +
                    "\"lastError\":" + jsonString(lastError()) + "," +
                    "\"localMaxRequestsPerHour\":7200," +
                    "\"maxConcurrentRequests\":" + MAX_CONCURRENT_REQUESTS +
                    ",\"webPerClientRequestsPerMinute\":"
                    + AFFILIATE_WEB_PER_CLIENT_LIMIT_PER_MINUTE +
                    ",\"webGlobalRequestsPerMinute\":"
                    + AFFILIATE_WEB_GLOBAL_LIMIT_PER_MINUTE +
                    "}";
        }

        String tryGenerateShortLink(String originUrl, List<String> subIds) {
            if (!isEnabled()) return null;
            if (!requestSlots.tryAcquire()) {
                setLastError("Đang có quá nhiều yêu cầu tạo link ngắn; đã dùng link đầy đủ");
                return null;
            }
            try {
                synchronized (rateLock) {
                    long now = System.nanoTime();
                    if (now < nextRequestAtNanos) {
                        setLastError("Giới hạn tốc độ nội bộ; đã dùng link đầy đủ");
                        return null;
                    }
                    nextRequestAtNanos = now + MIN_REQUEST_INTERVAL_NANOS;
                }
                requests.incrementAndGet();
                String shortLink = generateShortLink(originUrl, subIds);
                lastError = "";
                lastErrorAt = 0;
                lastSuccessAt = System.currentTimeMillis();
                successes.incrementAndGet();
                return shortLink;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                setLastError("Yêu cầu tạo link ngắn bị gián đoạn");
                return null;
            } catch (IOException | ShopeeAffiliateException | IllegalArgumentException exception) {
                setLastError(safeError(exception));
                return null;
            } finally {
                requestSlots.release();
            }
        }

        String generateShortLink(String originUrl, List<String> subIds)
                throws IOException, InterruptedException, ShopeeAffiliateException {
            if (!isEnabled()) {
                throw new ShopeeAffiliateException(0,
                        lastError().isBlank() ? "Shopee Affiliate Open API chưa được cấu hình" : lastError());
            }
            URI destination = requireShopeeUrl(originUrl);
            if (originUrl.length() > 4_096) {
                throw new IllegalArgumentException("Link Shopee quá dài");
            }
            List<String> normalizedSubIds = normalizeSubIds(subIds);
            String query = buildShortLinkMutation(destination.toString(), normalizedSubIds);
            String payload = "{\"query\":" + jsonString(query) + "}";
            long timestamp = epochSeconds.getAsLong();
            if (timestamp <= 0) {
                throw new IllegalArgumentException("Đồng hồ hệ thống không hợp lệ");
            }
            String signature = sha256Hex(appId + timestamp + payload + apiKey);
            String authorization = "SHA256 Credential=" + appId + ", Timestamp=" + timestamp
                    + ", Signature=" + signature;
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(10))
                    .header("Authorization", authorization)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            Map<String, Object> responseBody;
            try {
                responseBody = asObject(MiniJson.parse(response.body()));
            } catch (IllegalArgumentException exception) {
                throw new ShopeeAffiliateException(response.statusCode(),
                        "Shopee Open API trả về JSON không hợp lệ");
            }
            if (responseBody == null) {
                throw new ShopeeAffiliateException(response.statusCode(),
                        "Shopee Open API trả về JSON không hợp lệ");
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new ShopeeAffiliateException(response.statusCode(),
                        "Shopee Open API HTTP " + response.statusCode());
            }
            Object errors = responseBody.get("errors");
            if (errors instanceof List<?> errorList && !errorList.isEmpty()) {
                throw new ShopeeAffiliateException(200, graphQlErrorMessage(errorList.get(0)));
            }
            Map<String, Object> data = asObject(responseBody.get("data"));
            Map<String, Object> generated = data == null
                    ? null : asObject(data.get("generateShortLink"));
            String shortLink = generated == null ? null : asString(generated.get("shortLink"));
            return requireOfficialShortLink(shortLink);
        }

        private static List<String> normalizeSubIds(List<String> subIds) {
            if (subIds == null || subIds.isEmpty() || subIds.size() > 5) {
                throw new IllegalArgumentException("Shopee cho phép từ 1 đến 5 Sub ID");
            }
            List<String> normalized = new ArrayList<>(subIds.size());
            for (String item : subIds) {
                String value = item == null ? "" : item.strip();
                if (value.isBlank() || value.length() > 100) {
                    throw new IllegalArgumentException("Sub ID không hợp lệ");
                }
                normalized.add(value);
            }
            return List.copyOf(normalized);
        }

        private static String buildShortLinkMutation(String originUrl, List<String> subIds) {
            StringBuilder query = new StringBuilder(
                    "mutation{generateShortLink(input:{originUrl:")
                    .append(jsonString(originUrl)).append(",subIds:[");
            for (int index = 0; index < subIds.size(); index++) {
                if (index > 0) query.append(',');
                query.append(jsonString(subIds.get(index)));
            }
            return query.append("]}){shortLink}}").toString();
        }

        private static String requireOfficialShortLink(String value)
                throws ShopeeAffiliateException {
            if (value == null || value.isBlank() || value.length() > 2_048) {
                throw new ShopeeAffiliateException(200,
                        "Shopee Open API không trả về link ngắn");
            }
            URI uri;
            try {
                uri = URI.create(value.strip());
            } catch (IllegalArgumentException exception) {
                throw new ShopeeAffiliateException(200,
                        "Shopee Open API trả về link ngắn không hợp lệ");
            }
            String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
            boolean officialHost = host.equals("s.shopee.vn") || host.equals("shope.ee")
                    || host.equals("vn.shp.ee");
            if (!"https".equalsIgnoreCase(uri.getScheme()) || !officialHost
                    || uri.getRawUserInfo() != null || (uri.getPort() != -1 && uri.getPort() != 443)
                    || uri.getPath() == null || uri.getPath().length() <= 1
                    || "/an_redir".equals(uri.getPath())) {
                throw new ShopeeAffiliateException(200,
                        "Shopee Open API trả về link ngoài tên miền rút gọn chính thức");
            }
            return uri.toString();
        }

        private static URI parseEndpoint(String configured) {
            String value = configured == null || configured.isBlank()
                    ? DEFAULT_ENDPOINT.toString() : configured.trim();
            URI uri;
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("SHOPEE_AFFILIATE_API_URL không hợp lệ");
            }
            String scheme = valueOrEmpty(uri.getScheme()).toLowerCase(Locale.ROOT);
            String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
            boolean loopback = host.equals("localhost") || host.equals("127.0.0.1")
                    || host.equals("::1");
            if (host.isBlank() || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || uri.getRawUserInfo() != null
                    || !(scheme.equals("https") || (scheme.equals("http") && loopback))) {
                throw new IllegalArgumentException(
                        "SHOPEE_AFFILIATE_API_URL phải là HTTPS hoặc HTTP loopback");
            }
            return uri;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> asObject(Object value) {
            return value instanceof Map<?, ?> ? (Map<String, Object>) value : null;
        }

        private static String asString(Object value) {
            return value instanceof String text ? text : null;
        }

        private static String graphQlErrorMessage(Object value) {
            Map<String, Object> error = asObject(value);
            if (error == null) return "Shopee Open API từ chối tạo link ngắn";
            Map<String, Object> extensions = asObject(error.get("extensions"));
            Object rawCode = extensions == null ? null : extensions.get("code");
            String code = rawCode instanceof String || rawCode instanceof Number
                    ? rawCode.toString() : "";
            String message = valueOrEmpty(asString(error.get("message"))).strip();
            String detail = "Shopee Open API" + (code.isBlank() ? "" : " " + code)
                    + (message.isBlank() ? ": từ chối tạo link ngắn" : ": " + message);
            return detail.length() > 240 ? detail.substring(0, 240) : detail;
        }

        private void setLastError(String message) {
            lastError = message == null ? "" : message;
            lastErrorAt = System.currentTimeMillis();
        }

        private String safeError(Exception exception) {
            String message = exception.getMessage();
            if (message == null || message.isBlank()) message = exception.getClass().getSimpleName();
            if (!apiKey.isBlank()) message = message.replace(apiKey, "***");
            if (!appId.isBlank()) message = message.replace(appId, "***");
            return message.length() > 300 ? message.substring(0, 300) : message;
        }
    }

    static final class ShopeeAffiliateException extends Exception {
        final int statusCode;

        ShopeeAffiliateException(int statusCode, String message) {
            super(message == null ? "" : message);
            this.statusCode = statusCode;
        }
    }

    static final class BrowserSessionKeeper {
        private final Path script;
        private final long intervalMillis;
        private volatile boolean running;
        private Thread worker;

        BrowserSessionKeeper(String configuredScript, int intervalMinutes) {
            Path selected;
            try {
                selected = Path.of(configuredScript).toAbsolutePath().normalize();
            } catch (IllegalArgumentException exception) {
                selected = null;
            }
            this.script = selected != null && Files.isRegularFile(selected) ? selected : null;
            this.intervalMillis = TimeUnit.MINUTES.toMillis(Math.max(2, intervalMinutes));
        }

        synchronized void start() {
            if (running || script == null) return;
            running = true;
            worker = new Thread(this::runLoop, "shopee-session-keepalive");
            worker.setDaemon(true);
            worker.start();
        }

        synchronized void stop() {
            running = false;
            if (worker != null) worker.interrupt();
        }

        private void runLoop() {
            while (running) {
                try {
                    Thread.sleep(intervalMillis);
                    if (!running) return;
                    synchronized (SHOPEE_BROWSER_WORKFLOW_LOCK) {
                        ProcessBuilder builder = new ProcessBuilder("node", script.toString());
                        builder.directory(PUBLIC_DIR.getParent().toFile());
                        builder.redirectErrorStream(true);
                        Process process = builder.start();
                        if (!process.waitFor(25, TimeUnit.SECONDS)) process.destroyForcibly();
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                } catch (IOException ignored) {
                    // Edge có thể chưa mở; thử lại ở chu kỳ kế tiếp.
                }
            }
        }
    }

    static final class BrowserShortLinkClient {
        private static final Pattern SHORT_LINK_PATTERN = Pattern.compile(
                "https://s\\.shopee\\.vn/[A-Za-z0-9]+");
        private final Path script;
        private final String configurationError;
        private final Semaphore requestSlot = new Semaphore(1);
        private volatile String lastError = "";

        BrowserShortLinkClient(String configuredScript) {
            Path selected = null;
            String problem = "";
            if (configuredScript != null && !configuredScript.isBlank()) {
                try {
                    selected = Path.of(configuredScript).toAbsolutePath().normalize();
                    if (!Files.isRegularFile(selected)) {
                        problem = "Không tìm thấy công cụ Custom Link cục bộ";
                    }
                } catch (IllegalArgumentException exception) {
                    problem = "Đường dẫn công cụ Custom Link không hợp lệ";
                }
            }
            this.script = selected;
            this.configurationError = problem;
        }

        boolean isEnabled() {
            return script != null && configurationError.isBlank();
        }

        String statusFieldsJson() {
            String effectiveError = configurationError.isBlank() ? lastError : configurationError;
            return "\"browserConfigured\":" + isEnabled() + "," +
                    "\"browserLastError\":" + jsonString(effectiveError);
        }

        String tryGenerateShortLink(String originUrl) {
            if (!isEnabled() || !requestSlot.tryAcquire()) return null;
            try {
                requireShopeeUrl(originUrl);
                ProcessBuilder builder = new ProcessBuilder("node", script.toString());
                builder.directory(PUBLIC_DIR.getParent().toFile());
                builder.redirectErrorStream(true);
                builder.environment().put("SHOPEE_PRODUCT_URL", originUrl);
                Process process = builder.start();
                if (!process.waitFor(30, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    lastError = "Custom Link Shopee quá thời gian chờ";
                    return null;
                }
                String output = new String(process.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
                Matcher matcher = SHORT_LINK_PATTERN.matcher(output);
                if (process.exitValue() != 0 || !matcher.find()) {
                    lastError = "Custom Link Shopee chưa tạo được link ngắn";
                    return null;
                }
                lastError = "";
                return matcher.group();
            } catch (IOException exception) {
                lastError = "Không chạy được công cụ Custom Link cục bộ";
                return null;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                lastError = "Tạo Custom Link bị gián đoạn";
                return null;
            } catch (IllegalArgumentException exception) {
                lastError = exception.getMessage();
                return null;
            } finally {
                requestSlot.release();
            }
        }
    }

    static final class BrowserProductInfoClient {
        private final Path script;
        private final String configurationError;
        private final Semaphore requestSlot = new Semaphore(1);

        BrowserProductInfoClient(String configuredScript) {
            Path selected = null;
            String problem = "";
            if (configuredScript != null && !configuredScript.isBlank()) {
                try {
                    selected = Path.of(configuredScript).toAbsolutePath().normalize();
                    if (!Files.isRegularFile(selected)) {
                        problem = "Không tìm thấy công cụ đọc giá sản phẩm cục bộ";
                    }
                } catch (IllegalArgumentException exception) {
                    problem = "Đường dẫn công cụ đọc giá không hợp lệ";
                }
            }
            this.script = selected;
            this.configurationError = problem;
        }

        boolean isEnabled() {
            return script != null && configurationError.isBlank();
        }

        ProductInfo tryRead(String originUrl) {
            if (!isEnabled() || !isProductDetailUrl(originUrl) || !requestSlot.tryAcquire()) {
                return null;
            }
            try {
                ProcessBuilder builder = new ProcessBuilder("node", script.toString());
                builder.directory(PUBLIC_DIR.getParent().toFile());
                builder.redirectErrorStream(true);
                builder.environment().put("SHOPEE_PRODUCT_URL", originUrl);
                Process process = builder.start();
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return null;
                }
                String output = new String(process.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8).strip();
                if (process.exitValue() != 0 || output.isBlank() || "null".equals(output)) {
                    return null;
                }
                Object parsed = MiniJson.parse(output);
                if (!(parsed instanceof Map<?, ?> raw)) return null;
                String name = raw.get("name") instanceof String text ? text.strip() : "";
                String displayPrice = raw.get("displayPrice") instanceof String text
                        ? text.strip() : "";
                String currency = raw.get("currency") instanceof String text ? text.strip() : "";
                String availability = raw.get("availability") instanceof String text
                        ? text.strip() : "";
                long minPriceAmount = raw.get("lowPrice") instanceof Number number
                        ? Math.round(number.doubleValue()) : -1;
                long maxPriceAmount = raw.get("highPrice") instanceof Number number
                        ? Math.round(number.doubleValue()) : minPriceAmount;
                if (displayPrice.isBlank() || minPriceAmount < 0
                        || maxPriceAmount < minPriceAmount) return null;
                if (name.length() > 300) name = name.substring(0, 300).stripTrailing();
                return new ProductInfo(name, minPriceAmount, maxPriceAmount, displayPrice, currency,
                        availability.endsWith("/InStock") || availability.equals("InStock"));
            } catch (IOException | IllegalArgumentException exception) {
                return null;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return null;
            } finally {
                requestSlot.release();
            }
        }

        private static boolean isProductDetailUrl(String value) {
            try {
                URI uri = requireShopeeUrl(value);
                return valueOrEmpty(uri.getHost()).equalsIgnoreCase("shopee.vn")
                        && valueOrEmpty(uri.getPath()).matches(".*-i\\.\\d+\\.\\d+/?$");
            } catch (IllegalArgumentException exception) {
                return false;
            }
        }
    }

    static final class BrowserCommissionClient {
        private final Path script;
        private final String configurationError;
        private final Semaphore requestSlot = new Semaphore(1);

        BrowserCommissionClient(String configuredScript) {
            Path selected = null;
            String problem = "";
            if (configuredScript != null && !configuredScript.isBlank()) {
                try {
                    selected = Path.of(configuredScript).toAbsolutePath().normalize();
                    if (!Files.isRegularFile(selected)) {
                        problem = "Không tìm thấy công cụ đọc hoa hồng cục bộ";
                    }
                } catch (IllegalArgumentException exception) {
                    problem = "Đường dẫn công cụ đọc hoa hồng không hợp lệ";
                }
            }
            this.script = selected;
            this.configurationError = problem;
        }

        boolean isEnabled() {
            return script != null && configurationError.isBlank();
        }

        CommissionInfo tryRead(String originUrl, ProductInfo productInfo) {
            if (!isEnabled() || productInfo == null || !requestSlot.tryAcquire()) return null;
            try {
                ProcessBuilder builder = new ProcessBuilder("node", script.toString());
                builder.directory(PUBLIC_DIR.getParent().toFile());
                builder.redirectErrorStream(true);
                builder.environment().put("SHOPEE_PRODUCT_URL", originUrl);
                builder.environment().put("SHOPEE_PRODUCT_QUERY", productInfo.name());
                Process process = builder.start();
                if (!process.waitFor(20, TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                    return null;
                }
                String output = new String(process.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8).strip();
                if (process.exitValue() != 0 || output.isBlank() || "null".equals(output)) {
                    return null;
                }
                Object parsed = MiniJson.parse(output);
                if (!(parsed instanceof Map<?, ?> raw)) return null;
                if (Boolean.FALSE.equals(raw.get("found"))) {
                    return new CommissionInfo(0, 0, 0, "0₫");
                }
                double rate = raw.get("ratePercent") instanceof Number number
                        ? number.doubleValue() : -1;
                if (!Double.isFinite(rate) || rate < 0 || rate > 100) return null;
                long minEstimated = Math.round(productInfo.minPriceAmount() * rate / 100.0);
                long maxEstimated = Math.round(productInfo.maxPriceAmount() * rate / 100.0);
                String displayEstimated = minEstimated == maxEstimated
                        ? formatVnd(minEstimated)
                        : formatVnd(minEstimated) + " – " + formatVnd(maxEstimated);
                return new CommissionInfo(rate, minEstimated, maxEstimated, displayEstimated);
            } catch (IOException | IllegalArgumentException exception) {
                return null;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return null;
            } finally {
                requestSlot.release();
            }
        }

        private static String formatVnd(long amount) {
            return String.format(Locale.US, "%,d", amount).replace(',', '.') + "₫";
        }
    }

    static final class ShopeeLinkResolver {
        private static final int MAX_REDIRECTS = 5;
        private static final long MIN_REQUEST_INTERVAL_NANOS = TimeUnit.MILLISECONDS.toNanos(500);
        private final RedirectFetcher redirectFetcher;
        private final Semaphore requestSlots = new Semaphore(1);
        private final Object rateLock = new Object();
        private long nextRequestAtNanos;

        ShopeeLinkResolver() {
            this(defaultRedirectFetcher());
        }

        ShopeeLinkResolver(RedirectFetcher redirectFetcher) {
            this.redirectFetcher = redirectFetcher;
        }

        private static RedirectFetcher defaultRedirectFetcher() {
            HttpClient httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(3))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            return uri -> {
                HttpRequest request = HttpRequest.newBuilder(uri)
                        .timeout(Duration.ofSeconds(4))
                        .header("User-Agent", "timgiare-shope-affiliate/1.0")
                        .GET()
                        .build();
                HttpResponse<Void> response = httpClient.send(request,
                        HttpResponse.BodyHandlers.discarding());
                return new RedirectResponse(response.statusCode(),
                        response.headers().firstValue("Location").orElse(""));
            };
        }

        URI resolve(URI shortUrl) {
            if (!requestSlots.tryAcquire()) {
                throw new IllegalArgumentException(
                        "Đang có quá nhiều link chia sẻ cần mở. Hãy thử lại sau");
            }
            try {
                synchronized (rateLock) {
                    long now = System.nanoTime();
                    if (now < nextRequestAtNanos) {
                        throw new IllegalArgumentException(
                                "Bạn mở link chia sẻ quá nhanh. Hãy chờ một chút rồi thử lại");
                    }
                    nextRequestAtNanos = now + MIN_REQUEST_INTERVAL_NANOS;
                }
                return resolveRedirects(shortUrl);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                throw new IllegalArgumentException(
                        "Việc mở link chia sẻ Shopee bị gián đoạn. Hãy thử lại");
            } catch (IOException exception) {
                throw new IllegalArgumentException(
                        "Không mở được link chia sẻ Shopee. Hãy mở link rồi sao chép URL shopee.vn đầy đủ");
            } finally {
                requestSlots.release();
            }
        }

        private URI resolveRedirects(URI start) throws IOException, InterruptedException {
            URI current = requireShopeeUrl(start.toString());
            Set<String> visited = new HashSet<>();
            for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
                current = requireShopeeUrl(current.toString());
                String host = valueOrEmpty(current.getHost()).toLowerCase(Locale.ROOT);
                if (isCanonicalShopeeHost(host)) return current;

                if (host.equals("s.shopee.vn") && "/an_redir".equals(current.getPath())) {
                    List<String> destinations = queryValues(valueOrEmpty(current.getRawQuery()),
                            "origin_link");
                    if (destinations.size() != 1 || destinations.get(0).isBlank()) {
                        throw new IllegalArgumentException("Link chuyển hướng Shopee thiếu trang đích");
                    }
                    current = requireShopeeUrl(destinations.get(0));
                    continue;
                }

                if (!isOpaqueShopeeShortUrl(current) || !visited.add(current.toString())) {
                    throw new IllegalArgumentException("Chuỗi chuyển hướng Shopee không hợp lệ");
                }
                RedirectResponse response = redirectFetcher.fetch(current);
                int status = response.statusCode();
                if (status != 301 && status != 302 && status != 303
                        && status != 307 && status != 308) {
                    throw new IllegalArgumentException(
                            "Link chia sẻ Shopee không trả về trang đích hợp lệ");
                }
                String location = response.location();
                if (location == null || location.isBlank()) {
                    throw new IllegalArgumentException(
                            "Link chia sẻ Shopee thiếu địa chỉ chuyển hướng");
                }
                try {
                    current = current.resolve(location);
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("Địa chỉ chuyển hướng Shopee không hợp lệ");
                }
            }
            throw new IllegalArgumentException("Link chia sẻ Shopee chuyển hướng quá nhiều lần");
        }

        private static boolean isCanonicalShopeeHost(String host) {
            return (host.equals("shopee.vn") || host.endsWith(".shopee.vn"))
                    && !host.equals("s.shopee.vn");
        }

        @FunctionalInterface
        interface RedirectFetcher {
            RedirectResponse fetch(URI uri) throws IOException, InterruptedException;
        }

        record RedirectResponse(int statusCode, String location) {
        }
    }

    static final class AffiliateRequestLimiter {
        private final int perClientLimit;
        private final int globalLimit;
        private final long windowMillis;
        private final LongSupplier clock;
        private final Map<String, RequestWindow> clients =
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<String, RequestWindow> eldest) {
                        return size() > 2_000;
                    }
                };
        private long globalWindowStartedAt;
        private int globalCount;

        AffiliateRequestLimiter(int perClientLimit, int globalLimit, long windowMillis,
                                LongSupplier clock) {
            this.perClientLimit = perClientLimit;
            this.globalLimit = globalLimit;
            this.windowMillis = windowMillis;
            this.clock = clock;
        }

        synchronized boolean allow(String clientId) {
            long now = clock.getAsLong();
            if (globalWindowStartedAt == 0 || now < globalWindowStartedAt
                    || now - globalWindowStartedAt >= windowMillis) {
                globalWindowStartedAt = now;
                globalCount = 0;
            }
            if (globalCount >= globalLimit) return false;

            String key = clientId == null || clientId.isBlank() ? "unknown" : clientId;
            RequestWindow client = clients.get(key);
            if (client == null || now < client.startedAt
                    || now - client.startedAt >= windowMillis) {
                client = new RequestWindow(now);
                clients.put(key, client);
            }
            if (client.count >= perClientLimit) return false;
            client.count++;
            globalCount++;
            return true;
        }

        static final class RequestWindow {
            final long startedAt;
            int count;

            RequestWindow(long startedAt) {
                this.startedAt = startedAt;
            }
        }
    }

    enum ApiMode {
        UNSET,
        SHARED,
        PERSONAL
    }

    enum QuotaStatus {
        ALLOWED,
        WAIT,
        USER_DAILY_LIMIT,
        GLOBAL_DAILY_LIMIT,
        CLOCK_UNSYNCED,
        STORE_UNAVAILABLE
    }

    record UsagePolicy(int dailyLimit, int minIntervalSeconds) {
    }

    record QuotaDecision(QuotaStatus status, int remaining, long retryAfterSeconds,
                         long resetAtMillis, long reservedAtMillis) {
        boolean allowed() {
            return status == QuotaStatus.ALLOWED;
        }
    }

    record UsageSnapshot(int used, int limit, int remaining, long resetAtMillis) {
    }

    static final class UserProfile {
        boolean authorized;
        String authVersion = "";
        ApiMode mode = ApiMode.UNSET;
        String personalApiKey = "";
        final ArrayDeque<Long> sharedUsage = new ArrayDeque<>();
        final ArrayDeque<Long> personalUsage = new ArrayDeque<>();
    }

    static final class UserStore {
        private static final String V1_FILE_PREFIX = "v1:";
        private static final String V2_FILE_PREFIX = "v2:";
        private static final byte[] V1_AAD = "timgiare-bot-users-v1".getBytes(StandardCharsets.UTF_8);
        private static final byte[] V2_AAD = "timgiare-bot-users-v2".getBytes(StandardCharsets.UTF_8);
        private static final int KEY_BYTES = 32;
        private static final int IV_BYTES = 12;
        private static final long USAGE_WINDOW_MILLIS = TimeUnit.DAYS.toMillis(1);
        private static final long CLOCK_ROLLBACK_TOLERANCE_MILLIS = TimeUnit.MINUTES.toMillis(2);
        private static final int MAX_PERSISTED_USAGE_TIMESTAMPS = 10_000;

        private final Path usersFile;
        private final Path masterKeyFile;
        private final LongSupplier clock;
        private final SecretKeySpec encryptionKey;
        private final SecureRandom random = new SecureRandom();
        private final Map<Long, UserProfile> users = new LinkedHashMap<>();
        private boolean persistenceReady;
        private final ArrayDeque<Long> globalSharedUsage = new ArrayDeque<>();
        private long clockWatermarkMillis;
        private String lastError = "";

        UserStore(Path usersFile, Path masterKeyFile) {
            this(usersFile, masterKeyFile, System::currentTimeMillis);
        }

        UserStore(Path usersFile, Path masterKeyFile, LongSupplier clock) {
            this.usersFile = usersFile;
            this.masterKeyFile = masterKeyFile;
            this.clock = clock;
            SecretKeySpec loadedKey;
            boolean ready = true;
            try {
                loadedKey = loadOrCreateMasterKey();
            } catch (IOException exception) {
                byte[] temporaryKey = new byte[KEY_BYTES];
                random.nextBytes(temporaryKey);
                loadedKey = new SecretKeySpec(temporaryKey, "AES");
                ready = false;
                lastError = "Không thể mở khóa kho người dùng";
            }
            this.encryptionKey = loadedKey;
            this.persistenceReady = ready;
            if (ready) loadUsers();
        }

        synchronized boolean isReady() {
            return persistenceReady;
        }

        synchronized String safeStatusError() {
            return lastError;
        }

        synchronized boolean isClockSynchronized() {
            long now = clock.getAsLong();
            return clockWatermarkMillis == 0
                    || now + CLOCK_ROLLBACK_TOLERANCE_MILLIS >= clockWatermarkMillis;
        }

        synchronized int registeredUsers() {
            return (int) users.values().stream().filter(profile -> profile.authorized).count();
        }

        synchronized int personalApiUsers() {
            return (int) users.values().stream()
                    .filter(profile -> !profile.personalApiKey.isBlank()).count();
        }

        synchronized boolean isAuthorized(long userId, String authVersion) {
            UserProfile profile = users.get(userId);
            return persistenceReady && profile != null && profile.authorized
                    && MessageDigest.isEqual(profile.authVersion.getBytes(StandardCharsets.UTF_8),
                    authVersion.getBytes(StandardCharsets.UTF_8));
        }

        synchronized boolean authorize(long userId, String authVersion) {
            if (!persistenceReady) return false;
            UserProfile profile = users.computeIfAbsent(userId, ignored -> new UserProfile());
            profile.authorized = true;
            profile.authVersion = authVersion;
            return saveUsers();
        }

        synchronized boolean logout(long userId) {
            if (!persistenceReady) return false;
            UserProfile profile = users.get(userId);
            if (profile == null) return true;
            profile.authorized = false;
            profile.authVersion = "";
            profile.mode = ApiMode.UNSET;
            profile.personalApiKey = "";
            return saveUsers();
        }

        synchronized ApiMode mode(long userId) {
            UserProfile profile = users.get(userId);
            return profile == null ? ApiMode.UNSET : profile.mode;
        }

        synchronized boolean setMode(long userId, ApiMode mode, String authVersion) {
            if (!persistenceReady) return false;
            UserProfile profile = users.get(userId);
            if (!hasCurrentAuthorization(profile, authVersion)) return false;
            profile.mode = mode;
            return saveUsers();
        }

        synchronized String personalApiKey(long userId) {
            UserProfile profile = users.get(userId);
            return profile == null ? "" : profile.personalApiKey;
        }

        synchronized boolean setPersonalApiKey(long userId, String apiKey, String authVersion) {
            if (!persistenceReady) return false;
            UserProfile profile = users.get(userId);
            if (!hasCurrentAuthorization(profile, authVersion)) return false;
            profile.personalApiKey = apiKey;
            profile.mode = ApiMode.PERSONAL;
            return saveUsers();
        }

        synchronized boolean clearPersonalApiKey(long userId) {
            if (!persistenceReady) return false;
            UserProfile profile = users.get(userId);
            if (profile == null) return true;
            profile.personalApiKey = "";
            if (profile.mode == ApiMode.PERSONAL) profile.mode = ApiMode.UNSET;
            return saveUsers();
        }

        synchronized QuotaDecision acquireQuota(long userId, ApiMode mode, UsagePolicy policy,
                                                  int globalSharedLimit) {
            if (!persistenceReady) {
                return new QuotaDecision(QuotaStatus.STORE_UNAVAILABLE, 0, 0, 0, 0);
            }
            UserProfile profile = users.get(userId);
            if (profile == null || !profile.authorized) {
                return new QuotaDecision(QuotaStatus.STORE_UNAVAILABLE, 0, 0, 0, 0);
            }
            long rawNow = clock.getAsLong();
            if (clockWatermarkMillis > 0
                    && rawNow + CLOCK_ROLLBACK_TOLERANCE_MILLIS < clockWatermarkMillis) {
                return new QuotaDecision(QuotaStatus.CLOCK_UNSYNCED, 0,
                        secondsUntil(rawNow, clockWatermarkMillis), clockWatermarkMillis, 0);
            }
            long now = observeClock(rawNow);
            pruneExpiredUsage(profile, now);
            ArrayDeque<Long> userUsage = usageQueue(profile, mode);
            int used = userUsage.size();
            boolean internallyLimited = policy.dailyLimit() > 0;
            boolean userLimitReached = internallyLimited && used >= policy.dailyLimit();
            long userResetAt = userLimitReached
                    ? resetAtForLimit(userUsage, policy.dailyLimit()) : nextResetAt(userUsage);
            boolean globalLimitReached = mode == ApiMode.SHARED && globalSharedLimit >= 0
                    && globalSharedUsage.size() >= globalSharedLimit;
            long globalResetAt = globalLimitReached
                    ? resetAtForLimit(globalSharedUsage, globalSharedLimit) : 0;
            if (userLimitReached && (!globalLimitReached || userResetAt >= globalResetAt)) {
                return new QuotaDecision(QuotaStatus.USER_DAILY_LIMIT, 0,
                        secondsUntil(now, userResetAt), userResetAt, 0);
            }
            if (globalLimitReached) {
                return new QuotaDecision(QuotaStatus.GLOBAL_DAILY_LIMIT, 0,
                        secondsUntil(now, globalResetAt), globalResetAt, 0);
            }

            long previous = userUsage.isEmpty() ? 0 : userUsage.peekLast();
            long intervalMillis = policy.minIntervalSeconds() * 1_000L;
            if (intervalMillis > 0 && previous > 0 && now - previous < intervalMillis) {
                long wait = Math.max(1, (intervalMillis - (now - previous) + 999) / 1_000L);
                return new QuotaDecision(QuotaStatus.WAIT,
                        internallyLimited ? Math.max(0, policy.dailyLimit() - used) : -1,
                        wait, userResetAt, 0);
            }

            if (!internallyLimited) userUsage.clear();
            userUsage.addLast(now);
            if (mode == ApiMode.SHARED) globalSharedUsage.addLast(now);
            used = userUsage.size();
            if (!saveUsers()) {
                return new QuotaDecision(QuotaStatus.STORE_UNAVAILABLE, 0, 0, 0, 0);
            }
            return new QuotaDecision(QuotaStatus.ALLOWED,
                    internallyLimited ? Math.max(0, policy.dailyLimit() - used) : -1,
                    0, internallyLimited ? nextResetAt(userUsage) : 0, now);
        }

        synchronized UsageSnapshot usage(long userId, ApiMode mode, UsagePolicy policy) {
            UserProfile profile = users.get(userId);
            if (profile == null) {
                return new UsageSnapshot(0, policy.dailyLimit(),
                        policy.dailyLimit() == 0 ? -1 : policy.dailyLimit(), 0);
            }
            pruneExpiredUsage(profile, maintenanceNow());
            ArrayDeque<Long> usage = usageQueue(profile, mode);
            int used = usage.size();
            if (policy.dailyLimit() == 0) {
                return new UsageSnapshot(used, 0, -1, 0);
            }
            long resetAt = used >= policy.dailyLimit()
                    ? resetAtForLimit(usage, policy.dailyLimit()) : nextResetAt(usage);
            return new UsageSnapshot(used, policy.dailyLimit(),
                    Math.max(0, policy.dailyLimit() - used), resetAt);
        }

        synchronized UsageSnapshot globalSharedUsage(int limit) {
            pruneQueue(globalSharedUsage, maintenanceNow());
            int used = globalSharedUsage.size();
            long resetAt = used >= limit
                    ? resetAtForLimit(globalSharedUsage, limit) : nextResetAt(globalSharedUsage);
            return new UsageSnapshot(used, limit, Math.max(0, limit - used),
                    resetAt);
        }

        synchronized void refundQuota(long userId, ApiMode mode, long reservedAtMillis) {
            if (!persistenceReady) return;
            UserProfile profile = users.get(userId);
            if (profile == null || reservedAtMillis <= 0) return;
            usageQueue(profile, mode).removeLastOccurrence(reservedAtMillis);
            if (mode == ApiMode.SHARED) {
                globalSharedUsage.removeLastOccurrence(reservedAtMillis);
            }
            saveUsers();
        }

        private void pruneExpiredUsage(UserProfile profile, long now) {
            pruneQueue(profile.sharedUsage, now);
            pruneQueue(profile.personalUsage, now);
            pruneQueue(globalSharedUsage, now);
        }

        private static void pruneQueue(ArrayDeque<Long> usage, long now) {
            long cutoff = now - USAGE_WINDOW_MILLIS;
            while (!usage.isEmpty()) {
                long timestamp = usage.peekFirst();
                if (timestamp > now || timestamp > cutoff) break;
                usage.removeFirst();
            }
        }

        private long maintenanceNow() {
            return observeClock(clock.getAsLong());
        }

        private long observeClock(long rawNow) {
            if (rawNow > clockWatermarkMillis) clockWatermarkMillis = rawNow;
            return Math.max(rawNow, clockWatermarkMillis);
        }

        private static ArrayDeque<Long> usageQueue(UserProfile profile, ApiMode mode) {
            return mode == ApiMode.SHARED ? profile.sharedUsage : profile.personalUsage;
        }

        private static long nextResetAt(ArrayDeque<Long> usage) {
            return usage.isEmpty() ? 0 : usage.peekFirst() + USAGE_WINDOW_MILLIS;
        }

        private static long resetAtForLimit(ArrayDeque<Long> usage, int limit) {
            if (usage.isEmpty() || limit <= 0) return 0;
            int targetIndex = Math.max(0, usage.size() - limit);
            int index = 0;
            for (long timestamp : usage) {
                if (index++ == targetIndex) return timestamp + USAGE_WINDOW_MILLIS;
            }
            return nextResetAt(usage);
        }

        private static long secondsUntil(long now, long target) {
            return target <= now ? 0 : Math.max(1, (target - now + 999) / 1_000L);
        }

        private SecretKeySpec loadOrCreateMasterKey() throws IOException {
            if (Files.isRegularFile(masterKeyFile)) {
                try {
                    byte[] decoded = Base64.getDecoder().decode(
                            Files.readString(masterKeyFile, StandardCharsets.UTF_8).trim());
                    if (decoded.length != KEY_BYTES) throw new IOException("Sai độ dài master key");
                    return new SecretKeySpec(decoded, "AES");
                } catch (IllegalArgumentException exception) {
                    throw new IOException("Master key không hợp lệ", exception);
                }
            }
            if (Files.exists(usersFile)) {
                throw new IOException("Thiếu master key của kho người dùng");
            }
            byte[] key = new byte[KEY_BYTES];
            random.nextBytes(key);
            writeAtomically(masterKeyFile, Base64.getEncoder().encodeToString(key));
            restrictFile(masterKeyFile);
            return new SecretKeySpec(key, "AES");
        }

        private synchronized void loadUsers() {
            if (!Files.isRegularFile(usersFile)) return;
            try {
                String encrypted = Files.readString(usersFile, StandardCharsets.UTF_8).trim();
                boolean legacy = encrypted.startsWith(V1_FILE_PREFIX);
                String prefix = legacy ? V1_FILE_PREFIX : V2_FILE_PREFIX;
                byte[] aad = legacy ? V1_AAD : V2_AAD;
                if (!legacy && !encrypted.startsWith(V2_FILE_PREFIX)) {
                    throw new IOException("Sai định dạng kho người dùng");
                }
                byte[] packet = Base64.getDecoder().decode(encrypted.substring(prefix.length()));
                if (packet.length <= IV_BYTES) throw new IOException("Kho người dùng bị thiếu dữ liệu");
                byte[] iv = java.util.Arrays.copyOfRange(packet, 0, IV_BYTES);
                byte[] ciphertext = java.util.Arrays.copyOfRange(packet, IV_BYTES, packet.length);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(128, iv));
                cipher.updateAAD(aad);
                String plaintext = new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
                if (legacy) {
                    parseLegacyPlaintext(plaintext);
                    backupLegacyStore();
                    if (!saveUsers()) return;
                    verifySavedV2Store();
                    deleteLegacyBackup();
                } else {
                    boolean needsClockUpgrade = parseV2Plaintext(plaintext);
                    if (needsClockUpgrade && !saveUsers()) return;
                    deleteLegacyBackup();
                }
            } catch (IOException | GeneralSecurityException | IllegalArgumentException exception) {
                users.clear();
                globalSharedUsage.clear();
                persistenceReady = false;
                lastError = "Kho người dùng bị lỗi hoặc sai khóa; bot đã khóa an toàn";
            }
        }

        private void backupLegacyStore() throws IOException {
            Path backup = legacyBackupPath();
            Files.copy(usersFile, backup, StandardCopyOption.REPLACE_EXISTING);
            restrictFile(backup);
        }

        private Path legacyBackupPath() {
            return usersFile.resolveSibling(usersFile.getFileName() + ".v1.bak");
        }

        private void deleteLegacyBackup() throws IOException {
            Files.deleteIfExists(legacyBackupPath());
        }

        private void verifySavedV2Store() throws IOException, GeneralSecurityException {
            String encrypted = Files.readString(usersFile, StandardCharsets.UTF_8).trim();
            if (!encrypted.startsWith(V2_FILE_PREFIX)) {
                throw new IOException("Không xác minh được schema v2 sau migration");
            }
            byte[] packet;
            try {
                packet = Base64.getDecoder().decode(encrypted.substring(V2_FILE_PREFIX.length()));
            } catch (IllegalArgumentException exception) {
                throw new IOException("Không giải mã được envelope v2 sau migration", exception);
            }
            if (packet.length <= IV_BYTES) {
                throw new IOException("Envelope v2 sau migration bị thiếu dữ liệu");
            }
            byte[] iv = java.util.Arrays.copyOfRange(packet, 0, IV_BYTES);
            byte[] ciphertext = java.util.Arrays.copyOfRange(packet, IV_BYTES, packet.length);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, encryptionKey, new GCMParameterSpec(128, iv));
            cipher.updateAAD(V2_AAD);
            String plaintext = new String(cipher.doFinal(ciphertext), StandardCharsets.UTF_8);
            if (!plaintext.startsWith("schema\t2\nclock\t")) {
                throw new IOException("Nội dung v2 sau migration không hợp lệ");
            }
        }

        private void parseLegacyPlaintext(String plaintext) throws IOException {
            int legacyGlobalCount = 0;
            long migrationNow = clock.getAsLong();
            long latestLegacyTimestamp = 0;
            boolean globalSeen = false;
            users.clear();
            globalSharedUsage.clear();
            for (String line : plaintext.split("\\R")) {
                if (line.isBlank()) continue;
                String[] values = line.split("\\t", -1);
                if (values[0].equals("global") && values.length == 3) {
                    if (globalSeen) throw new IOException("Bản ghi global v1 bị trùng");
                    legacyGlobalCount = parseNonNegativeInt(values[2]);
                    globalSeen = true;
                    continue;
                }
                if (!values[0].equals("user") || values.length != 11) {
                    throw new IOException("Bản ghi kho người dùng v1 không hợp lệ");
                }
                try {
                    long userId = Long.parseLong(values[1]);
                    if (users.containsKey(userId)) {
                        throw new IOException("Bản ghi người dùng v1 bị trùng");
                    }
                    UserProfile profile = new UserProfile();
                    profile.authorized = "1".equals(values[2]);
                    profile.authVersion = values[3];
                    profile.mode = ApiMode.valueOf(values[4]);
                    profile.personalApiKey = values[5].isBlank() ? ""
                            : new String(Base64.getDecoder().decode(values[5]), StandardCharsets.UTF_8);
                    int sharedCount = parseNonNegativeInt(values[7]);
                    int personalCount = parseNonNegativeInt(values[8]);
                    long sharedLastUsedAt = parseNonNegativeLong(values[9]);
                    long personalLastUsedAt = parseNonNegativeLong(values[10]);
                    latestLegacyTimestamp = Math.max(latestLegacyTimestamp,
                            Math.max(sharedLastUsedAt, personalLastUsedAt));
                    addLegacyUsage(profile.sharedUsage, sharedCount,
                            sharedLastUsedAt, migrationNow);
                    addLegacyUsage(profile.personalUsage, personalCount,
                            personalLastUsedAt, migrationNow);
                    users.put(userId, profile);
                } catch (IllegalArgumentException exception) {
                    throw new IOException("Bản ghi người dùng v1 không hợp lệ", exception);
                }
            }
            if (!globalSeen) throw new IOException("Thiếu bản ghi global v1");
            clockWatermarkMillis = Math.max(migrationNow, latestLegacyTimestamp);
            long globalAnchor = users.values().stream()
                    .filter(profile -> !profile.sharedUsage.isEmpty())
                    .mapToLong(profile -> profile.sharedUsage.peekLast())
                    .max().orElse(0);
            if (globalAnchor > 0) {
                addRepeatedUsage(globalSharedUsage, legacyGlobalCount, globalAnchor);
            }
            pruneAllUsage(clockWatermarkMillis);
        }

        private boolean parseV2Plaintext(String plaintext) throws IOException {
            users.clear();
            globalSharedUsage.clear();
            clockWatermarkMillis = 0;
            boolean schemaSeen = false;
            boolean clockSeen = false;
            boolean globalSeen = false;
            for (String line : plaintext.split("\\R")) {
                if (line.isBlank()) continue;
                String[] values = line.split("\\t", -1);
                if (values[0].equals("schema") && values.length == 2 && values[1].equals("2")) {
                    if (schemaSeen) throw new IOException("Schema kho người dùng v2 bị trùng");
                    schemaSeen = true;
                    continue;
                }
                if (values[0].equals("clock") && values.length == 2) {
                    if (clockSeen) throw new IOException("Clock kho người dùng v2 bị trùng");
                    clockWatermarkMillis = parsePositiveLong(values[1]);
                    clockSeen = true;
                    continue;
                }
                if (values[0].equals("global") && values.length == 2) {
                    if (globalSeen) throw new IOException("Bản ghi global v2 bị trùng");
                    parseUsageList(values[1], globalSharedUsage);
                    globalSeen = true;
                    continue;
                }
                if (!values[0].equals("user") || values.length != 8) {
                    throw new IOException("Bản ghi kho người dùng v2 không hợp lệ");
                }
                try {
                    long userId = Long.parseLong(values[1]);
                    if (users.containsKey(userId)) {
                        throw new IOException("Bản ghi người dùng v2 bị trùng");
                    }
                    UserProfile profile = new UserProfile();
                    profile.authorized = "1".equals(values[2]);
                    profile.authVersion = values[3];
                    profile.mode = ApiMode.valueOf(values[4]);
                    profile.personalApiKey = values[5].isBlank() ? ""
                            : new String(Base64.getDecoder().decode(values[5]), StandardCharsets.UTF_8);
                    parseUsageList(values[6], profile.sharedUsage);
                    parseUsageList(values[7], profile.personalUsage);
                    users.put(userId, profile);
                } catch (IllegalArgumentException exception) {
                    throw new IOException("Bản ghi người dùng v2 không hợp lệ", exception);
                }
            }
            if (!schemaSeen) throw new IOException("Thiếu schema kho người dùng v2");
            if (!globalSeen) throw new IOException("Thiếu bản ghi global v2");
            clockWatermarkMillis = Math.max(clockWatermarkMillis, latestUsageTimestamp());
            observeClock(clock.getAsLong());
            pruneAllUsage(clockWatermarkMillis);
            return !clockSeen;
        }

        private void pruneAllUsage(long now) {
            for (UserProfile profile : users.values()) {
                pruneQueue(profile.sharedUsage, now);
                pruneQueue(profile.personalUsage, now);
            }
            pruneQueue(globalSharedUsage, now);
            users.entrySet().removeIf(entry -> {
                UserProfile profile = entry.getValue();
                return !profile.authorized && profile.personalApiKey.isBlank()
                        && profile.sharedUsage.isEmpty() && profile.personalUsage.isEmpty();
            });
        }

        private long latestUsageTimestamp() {
            long latest = globalSharedUsage.isEmpty() ? 0 : globalSharedUsage.peekLast();
            for (UserProfile profile : users.values()) {
                if (!profile.sharedUsage.isEmpty()) {
                    latest = Math.max(latest, profile.sharedUsage.peekLast());
                }
                if (!profile.personalUsage.isEmpty()) {
                    latest = Math.max(latest, profile.personalUsage.peekLast());
                }
            }
            return latest;
        }

        private static void addLegacyUsage(ArrayDeque<Long> target, int count,
                                           long lastUsedAt, long migrationNow) {
            if (count <= 0 || lastUsedAt <= 0) return;
            if (lastUsedAt <= migrationNow - USAGE_WINDOW_MILLIS) return;
            addRepeatedUsage(target, count, lastUsedAt);
        }

        private static void addRepeatedUsage(ArrayDeque<Long> target, int count, long timestamp) {
            int safeCount = Math.min(count, MAX_PERSISTED_USAGE_TIMESTAMPS);
            for (int index = 0; index < safeCount; index++) target.addLast(timestamp);
        }

        private static void parseUsageList(String encoded, ArrayDeque<Long> target)
                throws IOException {
            if (encoded.isBlank()) return;
            String[] timestamps = encoded.split(",", -1);
            if (timestamps.length > MAX_PERSISTED_USAGE_TIMESTAMPS) {
                throw new IOException("Quá nhiều bản ghi hạn mức");
            }
            long previous = 0;
            for (String value : timestamps) {
                long timestamp;
                try {
                    timestamp = Long.parseLong(value);
                } catch (NumberFormatException exception) {
                    throw new IOException("Timestamp hạn mức không hợp lệ", exception);
                }
                if (timestamp <= 0 || (previous > 0 && timestamp < previous)) {
                    throw new IOException("Thứ tự timestamp hạn mức không hợp lệ");
                }
                target.addLast(timestamp);
                previous = timestamp;
            }
        }

        private synchronized boolean saveUsers() {
            if (!persistenceReady) return false;
            try {
                pruneAllUsage(maintenanceNow());
                StringBuilder plaintext = new StringBuilder("schema\t2\n")
                        .append("clock\t").append(clockWatermarkMillis).append('\n')
                        .append("global\t").append(encodeUsage(globalSharedUsage)).append('\n');
                for (Map.Entry<Long, UserProfile> entry : users.entrySet()) {
                    UserProfile profile = entry.getValue();
                    String encodedApiKey = profile.personalApiKey.isBlank() ? ""
                            : Base64.getEncoder().encodeToString(
                            profile.personalApiKey.getBytes(StandardCharsets.UTF_8));
                    plaintext.append("user\t").append(entry.getKey()).append('\t')
                            .append(profile.authorized ? '1' : '0').append('\t')
                            .append(profile.authVersion).append('\t')
                            .append(profile.mode.name()).append('\t')
                            .append(encodedApiKey).append('\t')
                            .append(encodeUsage(profile.sharedUsage)).append('\t')
                            .append(encodeUsage(profile.personalUsage)).append('\n');
                }
                byte[] iv = new byte[IV_BYTES];
                random.nextBytes(iv);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.ENCRYPT_MODE, encryptionKey, new GCMParameterSpec(128, iv));
                cipher.updateAAD(V2_AAD);
                byte[] ciphertext = cipher.doFinal(
                        plaintext.toString().getBytes(StandardCharsets.UTF_8));
                byte[] packet = new byte[iv.length + ciphertext.length];
                System.arraycopy(iv, 0, packet, 0, iv.length);
                System.arraycopy(ciphertext, 0, packet, iv.length, ciphertext.length);
                writeAtomically(usersFile,
                        V2_FILE_PREFIX + Base64.getEncoder().encodeToString(packet));
                restrictFile(usersFile);
                lastError = "";
                return true;
            } catch (IOException | GeneralSecurityException exception) {
                users.clear();
                globalSharedUsage.clear();
                persistenceReady = false;
                lastError = "Không thể lưu kho người dùng; bot đã khóa an toàn";
                return false;
            }
        }

        private static String encodeUsage(ArrayDeque<Long> usage) {
            StringBuilder encoded = new StringBuilder();
            for (long timestamp : usage) {
                if (!encoded.isEmpty()) encoded.append(',');
                encoded.append(timestamp);
            }
            return encoded.toString();
        }

        private static boolean hasCurrentAuthorization(UserProfile profile, String authVersion) {
            return profile != null && profile.authorized
                    && MessageDigest.isEqual(profile.authVersion.getBytes(StandardCharsets.UTF_8),
                    authVersion.getBytes(StandardCharsets.UTF_8));
        }

        private static void writeAtomically(Path target, String content) throws IOException {
            Path parent = target.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temporary = target.resolveSibling(target.getFileName() + ".tmp");
            Files.writeString(temporary, content, StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        private static void restrictFile(Path path) {
            try {
                Files.setPosixFilePermissions(path, EnumSet.of(
                        PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            } catch (IOException | UnsupportedOperationException ignored) {
                // Windows không hỗ trợ POSIX; quyền thư mục và container vẫn được áp dụng.
            }
        }

        private static int parseNonNegativeInt(String value) throws IOException {
            try {
                int parsed = Integer.parseInt(value);
                if (parsed < 0) throw new IOException("Số đếm hạn mức không hợp lệ");
                return parsed;
            } catch (NumberFormatException exception) {
                throw new IOException("Số đếm hạn mức không hợp lệ", exception);
            }
        }

        private static long parseNonNegativeLong(String value) throws IOException {
            try {
                long parsed = Long.parseLong(value);
                if (parsed < 0) throw new IOException("Timestamp hạn mức không hợp lệ");
                return parsed;
            } catch (NumberFormatException exception) {
                throw new IOException("Timestamp hạn mức không hợp lệ", exception);
            }
        }

        private static long parsePositiveLong(String value) throws IOException {
            long parsed = parseNonNegativeLong(value);
            if (parsed == 0) throw new IOException("Clock watermark không hợp lệ");
            return parsed;
        }

    }

    static final class GeminiClient {
        private static final int MAX_USER_CHARACTERS = 2_000;
        private static final int MAX_REPLY_CHARACTERS = 3_800;
        private static final int MAX_HISTORY_TURNS = 8;
        private static final int MAX_CHAT_HISTORIES = 100;
        private static final String SYSTEM_INSTRUCTION = "Bạn là trợ lý mua sắm của timgiare.shope trên Telegram. " +
                "Hãy trả lời bằng tiếng Việt, rõ ràng và ngắn gọn. Hỗ trợ giải thích sản phẩm, so sánh lựa chọn " +
                "và hướng dẫn sử dụng bot. Không được bịa giá Shopee theo thời gian thực hoặc cam kết đơn hàng " +
                "chắc chắn có hoa hồng. Khi cần tạo link hoa hồng, hãy bảo người dùng gửi nguyên link Shopee. " +
                "Không tự yêu cầu mật khẩu, OTP, cookie, token hay API key trong cuộc trò chuyện. " +
                "API key riêng chỉ được cấu hình qua luồng bảo mật do bot điều khiển.";

        private final String apiKey;
        private final String model;
        private final URI apiBase;
        private final HttpClient httpClient;
        private final String configurationError;
        private final AtomicLong requests = new AtomicLong();
        private final Map<ConversationKey, ArrayDeque<ChatTurn>> histories =
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(
                            Map.Entry<ConversationKey, ArrayDeque<ChatTurn>> eldest) {
                        return size() > MAX_CHAT_HISTORIES;
                    }
                };
        private volatile long lastSuccessAt;
        private volatile String lastError = "";

        GeminiClient(String apiKey, String model, String apiBaseUrl) {
            this.apiKey = apiKey == null ? "" : apiKey.trim();
            String selectedModel = model == null || model.isBlank() ? "gemini-3.5-flash" : model.trim();
            URI selectedBase = URI.create("https://generativelanguage.googleapis.com");
            String problem = "";
            try {
                if (!selectedModel.matches("[A-Za-z0-9._-]{1,100}")) {
                    throw new IllegalArgumentException("GEMINI_MODEL không hợp lệ");
                }
                selectedBase = parseApiBase(apiBaseUrl);
            } catch (IllegalArgumentException exception) {
                problem = exception.getMessage();
            }
            this.model = selectedModel;
            this.apiBase = selectedBase;
            this.configurationError = problem;
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
        }

        boolean isEnabled() {
            return !apiKey.isBlank() && configurationError.isBlank();
        }

        boolean isClientConfigured() {
            return configurationError.isBlank();
        }

        boolean isUsable(String selectedApiKey) {
            return selectedApiKey != null && !selectedApiKey.isBlank() && configurationError.isBlank();
        }

        String sharedApiKey() {
            return apiKey;
        }

        String statusFieldsJson(boolean chatEnabled) {
            String effectiveError = !configurationError.isBlank() ? configurationError : lastError;
            return "\"geminiConfigured\":" + isEnabled() + "," +
                    "\"geminiEnabled\":" + chatEnabled + "," +
                    "\"geminiModel\":\"" + escape(model) + "\"," +
                    "\"geminiRequests\":" + requests.get() + "," +
                    "\"geminiLastSuccessAt\":" + lastSuccessAt + "," +
                    "\"geminiLastError\":\"" + escape(effectiveError) + "\"";
        }

        String chat(ConversationKey conversation, String userText, String selectedApiKey,
                    Object sessionLock, BooleanSupplier sessionIsCurrent)
                throws IOException, InterruptedException, GeminiException {
            if (!isUsable(selectedApiKey)) {
                throw new GeminiException(0, "Gemini chưa được cấu hình");
            }
            String prompt = userText == null ? "" : userText.strip();
            if (prompt.isBlank()) throw new GeminiException(0, "Câu hỏi rỗng");
            if (prompt.length() > MAX_USER_CHARACTERS) {
                prompt = prompt.substring(0, MAX_USER_CHARACTERS);
            }

            List<ChatTurn> context = historySnapshot(conversation);
            String reply = generate(selectedApiKey, context, prompt);
            synchronized (sessionLock) {
                if (sessionIsCurrent.getAsBoolean()) remember(conversation, prompt, reply);
            }
            return reply;
        }

        boolean validateApiKey(String selectedApiKey)
                throws IOException, InterruptedException, GeminiException {
            if (!isUsable(selectedApiKey)) return false;
            String reply = generate(selectedApiKey, List.of(),
                    "Chỉ trả lời đúng một từ tiếng Việt: Được");
            return !reply.isBlank();
        }

        private String generate(String selectedApiKey, List<ChatTurn> context, String prompt)
                throws IOException, InterruptedException, GeminiException {
            String requestBody = buildRequest(context, prompt);
            URI endpoint = URI.create(apiBase + "/v1beta/models/" + model + ":generateContent");
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(Duration.ofSeconds(35))
                    .header("Content-Type", "application/json; charset=utf-8")
                    .header("x-goog-api-key", selectedApiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> response = null;
            for (int attempt = 0; attempt < 2; attempt++) {
                requests.incrementAndGet();
                try {
                    response = httpClient.send(request,
                            HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                } catch (IOException exception) {
                    if (attempt == 0) {
                        Thread.sleep(750);
                        continue;
                    }
                    setLastError("Không kết nối được Gemini", selectedApiKey);
                    throw exception;
                }
                if (attempt == 0 && retryableStatus(response.statusCode())) {
                    Thread.sleep(750);
                    continue;
                }
                break;
            }
            if (response == null) throw new IOException("Không nhận được phản hồi Gemini");

            Map<String, Object> payload;
            try {
                payload = asObject(MiniJson.parse(response.body()));
            } catch (IllegalArgumentException exception) {
                setLastError("Gemini trả về JSON không hợp lệ", selectedApiKey);
                throw new GeminiException(response.statusCode(), lastError);
            }
            if (payload == null) {
                setLastError("Gemini trả về JSON không hợp lệ", selectedApiKey);
                throw new GeminiException(response.statusCode(), lastError);
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                setLastError("Gemini HTTP " + response.statusCode(), selectedApiKey);
                throw new GeminiException(response.statusCode(), lastError);
            }

            String reply = extractReply(payload).strip();
            if (reply.isBlank()) {
                setLastError("Gemini không trả về nội dung; có thể câu hỏi bị bộ lọc chặn",
                        selectedApiKey);
                throw new GeminiException(200, lastError);
            }
            if (reply.length() > MAX_REPLY_CHARACTERS) {
                reply = reply.substring(0, MAX_REPLY_CHARACTERS).stripTrailing() + "…";
            }

            lastSuccessAt = System.currentTimeMillis();
            lastError = "";
            return reply;
        }

        private static boolean retryableStatus(int statusCode) {
            return statusCode == 429 || statusCode == 500 || statusCode == 502
                    || statusCode == 503 || statusCode == 504;
        }

        synchronized void clearHistories(long senderId) {
            histories.keySet().removeIf(key -> key.senderId() == senderId);
        }

        private synchronized List<ChatTurn> historySnapshot(ConversationKey conversation) {
            ArrayDeque<ChatTurn> history = histories.get(conversation);
            return history == null ? List.of() : new ArrayList<>(history);
        }

        private synchronized void remember(ConversationKey conversation, String prompt, String reply) {
            ArrayDeque<ChatTurn> history = histories.computeIfAbsent(conversation,
                    ignored -> new ArrayDeque<>());
            history.addLast(new ChatTurn("user", prompt));
            history.addLast(new ChatTurn("model", reply));
            while (history.size() > MAX_HISTORY_TURNS) history.removeFirst();
        }

        private String buildRequest(List<ChatTurn> context, String prompt) {
            StringBuilder body = new StringBuilder("{\"system_instruction\":{\"parts\":[{\"text\":")
                    .append(jsonString(SYSTEM_INSTRUCTION))
                    .append("}]},\"contents\":[");
            boolean needsComma = false;
            for (ChatTurn turn : context) {
                if (needsComma) body.append(',');
                body.append("{\"role\":").append(jsonString(turn.role()))
                        .append(",\"parts\":[{\"text\":").append(jsonString(turn.text()))
                        .append("}]}");
                needsComma = true;
            }
            if (needsComma) body.append(',');
            body.append("{\"role\":\"user\",\"parts\":[{\"text\":")
                    .append(jsonString(prompt))
                    .append("}]}],\"generationConfig\":{\"temperature\":0.5,\"maxOutputTokens\":700},")
                    .append("\"store\":false}");
            return body.toString();
        }

        private static String extractReply(Map<String, Object> payload) {
            List<Object> candidates = asList(payload.get("candidates"));
            if (candidates == null || candidates.isEmpty()) return "";
            Map<String, Object> candidate = asObject(candidates.get(0));
            if (candidate == null) return "";
            Map<String, Object> content = asObject(candidate.get("content"));
            if (content == null) return "";
            List<Object> parts = asList(content.get("parts"));
            if (parts == null) return "";
            StringBuilder reply = new StringBuilder();
            for (Object item : parts) {
                Map<String, Object> part = asObject(item);
                if (part == null || Boolean.TRUE.equals(part.get("thought"))) continue;
                String text = asString(part.get("text"));
                if (text != null) reply.append(text);
            }
            return reply.toString();
        }

        private void setLastError(String error, String selectedApiKey) {
            String safe = error == null ? "" : error;
            if (!apiKey.isBlank()) safe = safe.replace(apiKey, "***");
            if (selectedApiKey != null && !selectedApiKey.isBlank()) {
                safe = safe.replace(selectedApiKey, "***");
            }
            lastError = safe.length() > 300 ? safe.substring(0, 300) : safe;
        }

        private static URI parseApiBase(String configured) {
            String value = configured == null || configured.isBlank()
                    ? "https://generativelanguage.googleapis.com" : configured.trim();
            while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
            URI uri;
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("GEMINI_API_BASE_URL không hợp lệ");
            }
            String scheme = valueOrEmpty(uri.getScheme()).toLowerCase(Locale.ROOT);
            String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
            boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1");
            if (host.isBlank() || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !(scheme.equals("https") || (scheme.equals("http") && loopback))) {
                throw new IllegalArgumentException("GEMINI_API_BASE_URL phải là HTTPS hoặc HTTP loopback");
            }
            return uri;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> asObject(Object value) {
            return value instanceof Map<?, ?> ? (Map<String, Object>) value : null;
        }

        @SuppressWarnings("unchecked")
        private static List<Object> asList(Object value) {
            return value instanceof List<?> ? (List<Object>) value : null;
        }

        private static String asString(Object value) {
            return value instanceof String string ? string : null;
        }
    }

    record ChatTurn(String role, String text) {
    }

    record ConversationKey(long chatId, long senderId, long sessionVersion) {
    }

    static final class GeminiException extends Exception {
        private static final long serialVersionUID = 1L;
        final int statusCode;

        GeminiException(int statusCode, String message) {
            super(message == null ? "" : message);
            this.statusCode = statusCode;
        }
    }

    static final class TelegramBot {
        private static final int POLL_TIMEOUT_SECONDS = 25;
        private static final int MAX_BACKOFF_SECONDS = 30;
        private static final ZoneId VIETNAM_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
        private static final DateTimeFormatter RESET_TIME_FORMAT = DateTimeFormatter
                .ofPattern("HH:mm:ss 'ngày' dd/MM/yyyy", Locale.forLanguageTag("vi-VN"))
                .withZone(VIETNAM_ZONE);
        private static final int MAX_LOGIN_FAILURES = 5;
        private static final long LOGIN_WINDOW_MILLIS = 10 * 60_000L;
        private static final long LOGIN_BLOCK_MILLIS = 10 * 60_000L;
        private static final long API_VALIDATION_COOLDOWN_MILLIS = 60_000L;

        private final String token;
        private final Set<Long> allowedChatIds;
        private final Set<Long> adminUserIds;
        private final URI apiBase;
        private final Path offsetFile;
        private final GeminiClient gemini;
        private final UserStore userStore;
        private final UsagePolicy sharedPolicy;
        private final UsagePolicy personalPolicy;
        private final int globalSharedDailyLimit;
        private final byte[] passwordDigest;
        private final String authVersion;
        private final boolean publicPasswordMode;
        private final HttpClient httpClient;
        private final ThreadPoolExecutor aiExecutor;
        private final ThreadPoolExecutor apiValidationExecutor;
        private final Object apiConfigLock = new Object();
        private final Object sessionLock = new Object();
        private final Map<Long, Long> userSessionVersions = new ConcurrentHashMap<>();
        private final Set<Long> awaitingApiKeyUsers = ConcurrentHashMap.newKeySet();
        private final Set<Long> awaitingCheapestSearchUsers = ConcurrentHashMap.newKeySet();
        private final Set<Long> validatingApiKeyUsers = ConcurrentHashMap.newKeySet();
        private final Map<Long, Long> apiConfigVersions = new ConcurrentHashMap<>();
        private final AtomicLong apiConfigSequence = new AtomicLong();
        private final Map<Long, LoginAttempt> loginAttempts =
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Long, LoginAttempt> eldest) {
                        return size() > 1_000;
                    }
                };
        private final Map<Long, Long> lastApiValidationAttempts =
                new LinkedHashMap<>(16, 0.75f, true) {
                    @Override
                    protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
                        return size() > 1_000;
                    }
                };
        private final AtomicLong updatesProcessed = new AtomicLong();
        private final AtomicLong updatesDropped = new AtomicLong();
        private final String configurationError;
        private volatile boolean running;
        private volatile Thread worker;
        private volatile long nextOffset;
        private volatile long lastUpdateAt;
        private volatile long lastSuccessfulPollAt;
        private volatile String lastError = "";

        TelegramBot(String token, String allowedChatIds, String apiBaseUrl,
                    Path offsetFile, GeminiClient gemini, byte[] accessPasswordDigest,
                    String adminUserIds, UserStore userStore, UsagePolicy sharedPolicy,
                    UsagePolicy personalPolicy, int globalSharedDailyLimit) {
            this.token = token == null ? "" : token.trim();
            this.offsetFile = offsetFile;
            this.gemini = gemini;
            this.userStore = userStore;
            this.sharedPolicy = sharedPolicy;
            this.personalPolicy = personalPolicy;
            this.globalSharedDailyLimit = globalSharedDailyLimit;
            this.passwordDigest = accessPasswordDigest == null
                    ? new byte[0] : accessPasswordDigest.clone();
            this.authVersion = this.passwordDigest.length == 0
                    ? "" : toHex(this.passwordDigest).substring(0, 16);
            this.publicPasswordMode = this.passwordDigest.length > 0;

            Set<Long> parsedChatIds = Set.of();
            Set<Long> parsedAdminIds = Set.of();
            URI parsedApiBase = URI.create("https://api.telegram.org");
            String problem = "";
            try {
                parsedChatIds = parseAllowedChatIds(allowedChatIds);
                parsedAdminIds = parseIdSet(adminUserIds, "BOT_ADMIN_USER_IDS");
                parsedApiBase = parseApiBase(apiBaseUrl);
            } catch (IllegalArgumentException exception) {
                problem = exception.getMessage();
            }
            this.allowedChatIds = parsedChatIds;
            this.adminUserIds = parsedAdminIds;
            this.apiBase = parsedApiBase;
            this.configurationError = problem;
            this.httpClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(10))
                    .followRedirects(HttpClient.Redirect.NEVER)
                    .build();
            this.aiExecutor = new ThreadPoolExecutor(2, 2, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(20), runnable -> {
                Thread thread = new Thread(runnable, "telegram-ai-worker");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
            this.apiValidationExecutor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                    new ArrayBlockingQueue<>(5), runnable -> {
                Thread thread = new Thread(runnable, "telegram-api-validation");
                thread.setDaemon(true);
                return thread;
            }, new ThreadPoolExecutor.AbortPolicy());
        }

        boolean isEnabled() {
            return !token.isBlank() && configurationError.isBlank();
        }

        synchronized void start() {
            if (!isEnabled() || running) {
                if (!configurationError.isBlank()) lastError = configurationError;
                return;
            }
            nextOffset = loadOffset();
            running = true;
            worker = new Thread(this::runLoop, "telegram-long-poll");
            worker.setDaemon(true);
            worker.start();
        }

        synchronized void stop() {
            running = false;
            Thread currentWorker = worker;
            if (currentWorker != null) currentWorker.interrupt();
            aiExecutor.shutdown();
            apiValidationExecutor.shutdown();
        }

        void stopAndWait(long timeoutMillis) {
            Thread currentWorker;
            synchronized (this) {
                stop();
                currentWorker = worker;
            }
            try {
                if (currentWorker != null && currentWorker != Thread.currentThread()) {
                    currentWorker.join(timeoutMillis);
                }
                if (!aiExecutor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)) {
                    aiExecutor.shutdownNow();
                }
                if (!apiValidationExecutor.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)) {
                    apiValidationExecutor.shutdownNow();
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                aiExecutor.shutdownNow();
                apiValidationExecutor.shutdownNow();
            }
        }

        String statusJson() {
            String effectiveError = !configurationError.isBlank() ? configurationError : lastError;
            return "{" +
                    "\"enabled\":" + isEnabled() + "," +
                    "\"running\":" + running + "," +
                    "\"publicMode\":" + publicPasswordMode + "," +
                    "\"authRequired\":" + publicPasswordMode + "," +
                    "\"restricted\":" + (!publicPasswordMode && !allowedChatIds.isEmpty()) + "," +
                    "\"userStoreReady\":" + userStore.isReady() + "," +
                    "\"clockSynchronized\":" + userStore.isClockSynchronized() + "," +
                    "\"registeredUsers\":" + userStore.registeredUsers() + "," +
                    "\"personalApiUsers\":" + userStore.personalApiUsers() + "," +
                    "\"aiQueueSize\":" + aiExecutor.getQueue().size() + "," +
                    "\"aiActive\":" + aiExecutor.getActiveCount() + "," +
                    "\"apiValidationQueueSize\":" + apiValidationExecutor.getQueue().size() + "," +
                    "\"apiValidationActive\":" + apiValidationExecutor.getActiveCount() + "," +
                    "\"updatesProcessed\":" + updatesProcessed.get() + "," +
                    "\"updatesDropped\":" + updatesDropped.get() + "," +
                    "\"nextOffset\":" + nextOffset + "," +
                    "\"lastUpdateAt\":" + lastUpdateAt + "," +
                    "\"lastSuccessfulPollAt\":" + lastSuccessfulPollAt + "," +
                    "\"lastError\":\"" + escape(effectiveError) + "\"," +
                    gemini.statusFieldsJson(isGeminiChatEnabled()) +
                    "}";
        }

        private void runLoop() {
            try {
                configureVietnameseCommands();
            } catch (TelegramApiException exception) {
                lastError = "Không thể cập nhật menu lệnh tiếng Việt";
                if (exception.errorCode == 401) {
                    running = false;
                    return;
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                running = false;
                return;
            } catch (IOException exception) {
                lastError = "Không thể cập nhật menu lệnh tiếng Việt";
            }
            int backoffSeconds = 2;
            while (running) {
                try {
                    pollOnce();
                    lastSuccessfulPollAt = System.currentTimeMillis();
                    lastError = "";
                    backoffSeconds = 2;
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    break;
                } catch (TelegramApiException exception) {
                    lastError = apiErrorMessage(exception);
                    System.err.println("Telegram bot: " + lastError);
                    if (exception.errorCode == 401) {
                        running = false;
                        break;
                    }
                    int waitSeconds = exception.retryAfterSeconds > 0
                            ? Math.min(exception.retryAfterSeconds, 60)
                            : backoffSeconds;
                    if (!pause(waitSeconds)) break;
                    backoffSeconds = Math.min(backoffSeconds * 2, MAX_BACKOFF_SECONDS);
                } catch (Exception exception) {
                    lastError = safeError(exception);
                    System.err.println("Telegram bot: " + lastError);
                    if (!pause(backoffSeconds)) break;
                    backoffSeconds = Math.min(backoffSeconds * 2, MAX_BACKOFF_SECONDS);
                }
            }
            running = false;
        }

        private void configureVietnameseCommands()
                throws IOException, InterruptedException, TelegramApiException {
            String commands = "[" +
                    "{\"command\":\"start\",\"description\":\"Bắt đầu sử dụng bot\"}," +
                    "{\"command\":\"help\",\"description\":\"Xem hướng dẫn tiếng Việt\"}," +
                    "{\"command\":\"dang_nhap\",\"description\":\"Đăng nhập bằng mật khẩu\"}," +
                    "{\"command\":\"skill\",\"description\":\"Xem và thay đổi nguồn API AI\"}," +
                    "{\"command\":\"tim_gia_re\",\"description\":\"Tìm sản phẩm tương tự giá thấp\"}," +
                    "{\"command\":\"trang_thai\",\"description\":\"Xem chế độ và hạn mức\"}," +
                    "{\"command\":\"reset\",\"description\":\"Xóa ngữ cảnh trò chuyện AI\"}," +
                    "{\"command\":\"dang_xuat\",\"description\":\"Đăng xuất và xóa dữ liệu riêng\"}," +
                    "{\"command\":\"id\",\"description\":\"Xem User ID và Chat ID\"}]";
            callApi("setMyCommands", "commands=" + formEncode(commands), Duration.ofSeconds(20));
        }

        private void pollOnce() throws IOException, InterruptedException, TelegramApiException {
            String form = "offset=" + nextOffset +
                    "&timeout=" + POLL_TIMEOUT_SECONDS +
                    "&limit=20&allowed_updates=" + formEncode("[\"message\"]");
            Map<String, Object> response = callApi("getUpdates", form,
                    Duration.ofSeconds(POLL_TIMEOUT_SECONDS + 15L));
            List<Object> updates = asList(response.get("result"));
            if (updates == null) throw new IOException("Telegram tra ve result khong hop le");

            for (Object item : updates) {
                Map<String, Object> update = asObject(item);
                if (update == null) continue;
                Long updateId = asLong(update.get("update_id"));
                if (updateId == null || updateId < nextOffset) continue;

                try {
                    handleUpdate(update);
                    completeUpdate(updateId, false);
                } catch (TelegramApiException exception) {
                    if (exception.errorCode != 400 && exception.errorCode != 403) throw exception;
                    System.err.println("Telegram bot: bo qua mot update loi vinh vien ("
                            + exception.errorCode + ")");
                    completeUpdate(updateId, true);
                }
            }
        }

        private void completeUpdate(long updateId, boolean dropped) throws IOException {
            nextOffset = updateId == Long.MAX_VALUE ? Long.MAX_VALUE : updateId + 1;
            persistOffset(nextOffset);
            if (dropped) {
                updatesDropped.incrementAndGet();
            } else {
                updatesProcessed.incrementAndGet();
            }
            lastUpdateAt = System.currentTimeMillis();
        }

        private void handleUpdate(Map<String, Object> update)
                throws IOException, InterruptedException, TelegramApiException {
            Map<String, Object> message = asObject(update.get("message"));
            if (message == null) return;
            Map<String, Object> chat = asObject(message.get("chat"));
            if (chat == null) return;
            Long chatId = asLong(chat.get("id"));
            if (chatId == null) return;
            Map<String, Object> sender = asObject(message.get("from"));
            Long senderId = sender == null ? null : asLong(sender.get("id"));
            if (senderId == null || Boolean.TRUE.equals(sender.get("is_bot"))) return;
            if (!publicPasswordMode && !allowedChatIds.isEmpty() && !allowedChatIds.contains(chatId)) return;
            ConversationKey conversation = new ConversationKey(
                    chatId, senderId, currentSessionVersion(senderId));
            String chatType = valueOrEmpty(asString(chat.get("type")));
            boolean privateChat = "private".equals(chatType);
            Long messageId = asLong(message.get("message_id"));

            String messageText = asString(message.get("text"));
            if (messageText == null) messageText = asString(message.get("caption"));
            if (messageText == null || messageText.isBlank()) return;

            String normalizedCommand = firstCommand(messageText);
            if ("/start".equals(normalizedCommand) || "/help".equals(normalizedCommand)) {
                sendMessage(chatId, helpText(isAuthorizedUser(senderId), privateChat));
                return;
            }
            if ("/id".equals(normalizedCommand)) {
                sendMessage(chatId, "User ID của bạn: " + senderId + "\nChat ID hiện tại: " + chatId);
                return;
            }

            if (publicPasswordMode) {
                if (!userStore.isReady()) {
                    sendMessage(chatId, "Kho người dùng đang bị khóa an toàn. Chủ bot cần kiểm tra file dữ liệu.");
                    return;
                }
                if (adminUserIds.contains(senderId)
                        && !userStore.isAuthorized(senderId, authVersion)) {
                    synchronized (apiConfigLock) {
                        if (!userStore.isAuthorized(senderId, authVersion)
                                && !userStore.authorize(senderId, authVersion)) {
                            sendMessage(chatId, "Không thể tạo phiên quản trị an toàn trên thiết bị.");
                            return;
                        }
                    }
                }
                if (!isAuthorizedUser(senderId)) {
                    handleLogin(chatId, senderId, messageId, messageText, normalizedCommand, privateChat);
                    return;
                }
                if (!privateChat && awaitingApiKeyUsers.contains(senderId)) {
                    if (messageId != null && validApiKeyFormat(messageText.trim())) {
                        deleteMessageBestEffort(chatId, messageId);
                    }
                    sendMessage(chatId, "Hãy gửi API key trong cuộc trò chuyện riêng với bot, không gửi trong nhóm.");
                    return;
                }
                if (privateChat && awaitingApiKeyUsers.contains(senderId)) {
                    if ("/huy".equals(normalizedCommand)) {
                        awaitingApiKeyUsers.remove(senderId);
                        sendMessage(chatId, "Đã hủy cập nhật API key riêng.");
                    } else if (normalizedCommand.isBlank()) {
                        awaitingApiKeyUsers.remove(senderId);
                        if (messageId != null) deleteMessageBestEffort(chatId, messageId);
                        submitApiKeyValidation(chatId, senderId, messageText.trim());
                    } else {
                        sendMessage(chatId, "Hãy gửi API key ở tin nhắn tiếp theo hoặc dùng /huy để hủy.");
                    }
                    return;
                }
                if (awaitingCheapestSearchUsers.contains(senderId)) {
                    if ("/huy".equals(normalizedCommand)) {
                        awaitingCheapestSearchUsers.remove(senderId);
                        sendMessage(chatId, "Đã hủy tìm sản phẩm giá rẻ.");
                    } else if (normalizedCommand.isBlank()) {
                        awaitingCheapestSearchUsers.remove(senderId);
                        sendCheapestSearch(chatId, messageText);
                    } else {
                        sendMessage(chatId, "Hãy gửi tên sản phẩm hoặc dùng /huy để hủy.");
                    }
                    return;
                }
                if (matchesPassword(messageText)) {
                    if (messageId != null) deleteMessageBestEffort(chatId, messageId);
                    sendMessage(chatId, "Không cần gửi lại mật khẩu. Dùng /skill để xem hoặc đổi nguồn API.");
                    return;
                }
                String savedPersonalKey = userStore.personalApiKey(senderId);
                if (!savedPersonalKey.isBlank() && messageText.contains(savedPersonalKey)) {
                    if (messageId != null) deleteMessageBestEffort(chatId, messageId);
                    sendMessage(chatId, "Tin nhắn có chứa API key riêng nên bot đã chặn, không gửi sang Gemini.");
                    return;
                }
            }

            if ("/dang_nhap".equals(normalizedCommand)) {
                sendMessage(chatId, isAuthorizedUser(senderId)
                        ? "Bạn đã đăng nhập. Dùng /skill để xem hoặc đổi nguồn API."
                        : loginPrompt(privateChat));
                return;
            }
            if ("/skill".equals(normalizedCommand) || "/che_do".equals(normalizedCommand)) {
                sendMessage(chatId, skillMenu(senderId));
                return;
            }
            if ("/tim_gia_re".equals(normalizedCommand)) {
                String productQuery = commandPayload(messageText);
                if (productQuery.isBlank()) {
                    awaitingCheapestSearchUsers.add(senderId);
                    sendMessage(chatId, "Gửi tên sản phẩm cần tìm ở tin nhắn tiếp theo. " +
                            "Ví dụ: chuột không dây silent. Dùng /huy để hủy.");
                } else {
                    awaitingCheapestSearchUsers.remove(senderId);
                    sendCheapestSearch(chatId, productQuery);
                }
                return;
            }
            if ("/api_chung".equals(normalizedCommand)) {
                if (!gemini.isEnabled()) {
                    sendMessage(chatId, "API Gemini chung của chủ bot hiện chưa hoạt động.");
                    return;
                }
                awaitingApiKeyUsers.remove(senderId);
                awaitingCheapestSearchUsers.remove(senderId);
                boolean modeSaved = true;
                if (publicPasswordMode) {
                    synchronized (apiConfigLock) {
                        cancelApiValidationLocked(senderId);
                        modeSaved = userStore.setMode(senderId, ApiMode.SHARED, authVersion);
                        if (modeSaved) invalidateUserSession(senderId);
                    }
                }
                if (!modeSaved) {
                    sendMessage(chatId, "Không thể lưu lựa chọn. Hãy thử lại sau.");
                    return;
                }
                sendMessage(chatId, "✅ Đã chuyển sang API chung của chủ bot.\n\n"
                        + skillMenu(senderId));
                return;
            }
            if ("/api_rieng".equals(normalizedCommand)
                    || "/cap_nhat_api".equals(normalizedCommand)) {
                if (!publicPasswordMode) {
                    sendMessage(chatId, "Chế độ API riêng chỉ hoạt động khi chủ bot đã bật đăng nhập bằng mật khẩu.");
                    return;
                }
                if (!privateChat) {
                    if (messageId != null && !commandPayload(messageText).isBlank()) {
                        deleteMessageBestEffort(chatId, messageId);
                    }
                    sendMessage(chatId, "Vì an toàn, hãy mở chat riêng với bot để cập nhật API key.");
                    return;
                }
                String suppliedKey = commandPayload(messageText);
                if (!suppliedKey.isBlank()) {
                    if (messageId != null) deleteMessageBestEffort(chatId, messageId);
                    submitApiKeyValidation(chatId, senderId, suppliedKey);
                } else if ("/api_rieng".equals(normalizedCommand)
                        && !userStore.personalApiKey(senderId).isBlank()) {
                    boolean modeSaved;
                    synchronized (apiConfigLock) {
                        cancelApiValidationLocked(senderId);
                        modeSaved = userStore.setMode(senderId, ApiMode.PERSONAL, authVersion);
                        if (modeSaved) invalidateUserSession(senderId);
                    }
                    if (!modeSaved) {
                        sendMessage(chatId, "Không thể chuyển sang API riêng lúc này.");
                        return;
                    }
                    sendMessage(chatId, "✅ Đã chuyển sang API Gemini riêng đã lưu của bạn.\n\n"
                            + skillMenu(senderId));
                } else {
                    awaitingApiKeyUsers.add(senderId);
                    sendMessage(chatId, "Gửi API key Gemini riêng mới ở tin nhắn tiếp theo. Bot sẽ cố xóa tin chứa key " +
                            "sau khi nhận. Key được mã hóa trên thiết bị, nhưng vẫn đi qua Telegram và Gemini. " +
                            "Dùng /huy để hủy.");
                }
                return;
            }
            if ("/xoa_api".equals(normalizedCommand)) {
                awaitingApiKeyUsers.remove(senderId);
                boolean keyCleared = true;
                if (publicPasswordMode) {
                    synchronized (apiConfigLock) {
                        cancelApiValidationLocked(senderId);
                        keyCleared = userStore.clearPersonalApiKey(senderId);
                        if (keyCleared) invalidateUserSession(senderId);
                    }
                }
                if (!keyCleared) {
                    sendMessage(chatId, "Không thể xóa API key lúc này.");
                    return;
                }
                sendMessage(chatId, "Đã xóa API key riêng.\n\n" + skillMenu(senderId));
                return;
            }
            if ("/trang_thai".equals(normalizedCommand)) {
                sendMessage(chatId, userStatus(senderId));
                return;
            }
            if ("/dang_xuat".equals(normalizedCommand)) {
                if (!publicPasswordMode) {
                    sendMessage(chatId, "Bot hiện chạy theo danh sách cho phép, không dùng phiên đăng nhập.");
                    return;
                }
                awaitingApiKeyUsers.remove(senderId);
                awaitingCheapestSearchUsers.remove(senderId);
                boolean loggedOut;
                synchronized (apiConfigLock) {
                    cancelApiValidationLocked(senderId);
                    loggedOut = userStore.logout(senderId);
                    if (loggedOut) invalidateUserSession(senderId);
                }
                if (!loggedOut) {
                    sendMessage(chatId, "Không thể đăng xuất an toàn lúc này; kho người dùng đã bị khóa.");
                    return;
                }
                sendMessage(chatId, "Đã đăng xuất và xóa API key riêng của bạn khỏi thiết bị. " +
                        "Lịch sử hạn mức được giữ tối đa 24 giờ để chống lạm dụng.");
                return;
            }
            if ("/reset".equals(normalizedCommand)) {
                invalidateUserSession(senderId);
                sendMessage(chatId, "Đã xóa lịch sử trò chuyện Gemini và hủy các phản hồi AI cũ.");
                return;
            }
            if ("/ai".equals(normalizedCommand)) {
                String prompt = commandPayload(messageText);
                if (prompt.isBlank()) {
                    sendMessage(chatId, "Hãy nhập câu hỏi sau lệnh /ai. Ví dụ: /ai tư vấn chuột không dây");
                } else {
                    submitGemini(chatId, senderId, conversation, prompt);
                }
                return;
            }

            Matcher matcher = SHOPEE_URL_PATTERN.matcher(messageText);
            if (!matcher.find()) {
                if (!normalizedCommand.isBlank()) {
                    sendMessage(chatId, "Lệnh chưa được hỗ trợ. Dùng /help để xem hướng dẫn tiếng Việt.");
                } else {
                    submitGemini(chatId, senderId, conversation, messageText);
                }
                return;
            }

            String shopeeUrl = trimTrailingPunctuation(matcher.group());
            try {
                AffiliateResult result = generateAffiliateLink(shopeeUrl, "telegram");
                String heading = result.alreadyAffiliate()
                        ? "✅ Link này đã gắn đúng Affiliate ID của bạn:"
                        : "✅ Link tiếp thị liên kết đã gắn Affiliate ID của bạn:";
                StringBuilder replyBuilder = new StringBuilder(heading);
                if (result.productInfo() != null) {
                    replyBuilder.append("\n\n🛍 ").append(result.productInfo().name())
                            .append("\n💰 Giá hiện tại: ").append(result.productInfo().displayPrice());
                    if (result.productInfo().inStock()) {
                        replyBuilder.append("\n📦 Trạng thái: Còn hàng");
                    }
                }
                if (result.commissionInfo() != null) {
                    double rate = result.commissionInfo().ratePercent();
                    String rateText = rate == Math.rint(rate)
                            ? Long.toString(Math.round(rate))
                            : Double.toString(rate).replace('.', ',');
                    replyBuilder.append("\n💸 Hoa hồng ước tính: ")
                            .append(result.commissionInfo().displayEstimatedAmount());
                    if (rate > 0) {
                        replyBuilder.append(" (").append(rateText).append("%)");
                    }
                    replyBuilder
                            .append("\nℹ️ Thực nhận phụ thuộc đơn hợp lệ và chính sách Shopee.");
                }
                replyBuilder.append("\n\n🔗 ").append(result.affiliateUrl());
                String reply = replyBuilder.toString();
                if (reply.length() > 4000) {
                    reply = "Link quá dài để gửi qua Telegram. Hãy mở link Shopee, sao chép link chia sẻ ngắn rồi gửi lại.";
                }
                sendMessageWithCopyButton(chatId, reply, result.affiliateUrl());
            } catch (IllegalArgumentException exception) {
                sendMessage(chatId, "⚠️ " + exception.getMessage());
            }
        }

        private void sendCheapestSearch(long chatId, String input)
                throws IOException, InterruptedException, TelegramApiException {
            try {
                String keyword = cheapestSearchKeyword(input);
                String shopeeSearchUrl = "https://shopee.vn/search?keyword=" + formEncode(keyword)
                        + "&sortBy=price&order=asc";
                AffiliateResult result = generateAffiliateLink(shopeeSearchUrl,
                        "telegram-similar-cheapest");
                String reply = "🔎 TÌM SẢN PHẨM TƯƠNG TỰ GIÁ THẤP\n\n" +
                        "Từ khóa: " + keyword + "\n" +
                        "Mở Shopee với yêu cầu sắp xếp giá thấp → cao:\n" + result.affiliateUrl() + "\n\n" +
                        "Giá cuối cùng còn phụ thuộc voucher và phí vận chuyển. " +
                        "Hãy ưu tiên shop uy tín, đánh giá tốt và kiểm tra tổng tiền trước khi mua. " +
                        "Việc ghi nhận hoa hồng còn phụ thuộc tracking và chính sách Shopee.";
                sendMessageWithCopyButton(chatId, reply, result.affiliateUrl());
            } catch (IllegalArgumentException exception) {
                sendMessage(chatId, "⚠️ " + exception.getMessage());
            }
        }

        private static String cheapestSearchKeyword(String input) {
            String value = input == null ? "" : input.strip();
            if (value.isBlank()) throw new IllegalArgumentException("Hãy nhập tên sản phẩm cần tìm");

            Matcher urlMatcher = SHOPEE_URL_PATTERN.matcher(value);
            if (urlMatcher.find() && urlMatcher.start() == 0) {
                String matchedUrl = trimTrailingPunctuation(urlMatcher.group());
                URI uri = requireShopeeUrl(matchedUrl);
                List<String> keywords = queryValues(valueOrEmpty(uri.getRawQuery()), "keyword");
                if (!keywords.isEmpty() && !keywords.get(0).isBlank()) {
                    value = keywords.get(0);
                } else {
                    String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
                    if (host.endsWith("s.shopee.vn") || host.endsWith("shope.ee")) {
                        throw new IllegalArgumentException(
                                "Link rút gọn không có tên sản phẩm. Hãy gửi tên sản phẩm để tìm tương tự.");
                    }
                    String path = valueOrEmpty(uri.getPath());
                    String segment = path.substring(path.lastIndexOf('/') + 1);
                    int itemMarker = segment.toLowerCase(Locale.ROOT).lastIndexOf("-i.");
                    if (itemMarker > 0) segment = segment.substring(0, itemMarker);
                    segment = segment.replace('-', ' ').replace('_', ' ').strip();
                    if (segment.isBlank() || segment.matches("\\d+")) {
                        throw new IllegalArgumentException(
                                "Không đọc được tên từ link này. Hãy gửi tên sản phẩm để tìm tương tự.");
                    }
                    value = segment;
                }
            }

            value = value.replaceAll("\\s+", " ").strip();
            if (value.length() < 2) throw new IllegalArgumentException("Tên sản phẩm quá ngắn");
            if (value.length() > 120) value = value.substring(0, 120).stripTrailing();
            if (value.chars().anyMatch(Character::isISOControl)) {
                throw new IllegalArgumentException("Tên sản phẩm chứa ký tự không hợp lệ");
            }
            return value;
        }

        private void handleLogin(long chatId, long userId, Long messageId, String text,
                                 String command, boolean privateChat)
                throws IOException, InterruptedException, TelegramApiException {
            if (!privateChat) {
                if (messageId != null && matchesPassword(text.strip())) {
                    deleteMessageBestEffort(chatId, messageId);
                }
                sendMessage(chatId, "Để bảo mật, hãy mở chat riêng với bot rồi gửi mật khẩu tại đó.");
                return;
            }
            if ("/dang_nhap".equals(command) || !command.isBlank()) {
                sendMessage(chatId, loginPrompt(true));
                return;
            }
            if (messageId != null) deleteMessageBestEffort(chatId, messageId);
            PasswordResult result = checkPassword(userId, text.strip());
            if (result == PasswordResult.SUCCESS) {
                if (!userStore.authorize(userId, authVersion)) {
                    sendMessage(chatId, "Không thể lưu phiên đăng nhập. Chủ bot cần kiểm tra kho dữ liệu.");
                    return;
                }
                sendMessage(chatId, "Đăng nhập thành công.\n\n" + skillMenu(userId));
            } else if (result == PasswordResult.BLOCKED) {
                sendMessage(chatId, "Bạn đã nhập sai quá nhiều lần. Hãy thử lại sau 10 phút.");
            } else {
                sendMessage(chatId, "Mật khẩu không đúng. Hãy thử lại trong chat riêng.");
            }
        }

        private void submitApiKeyValidation(long chatId, long userId, String candidateKey)
                throws IOException, InterruptedException, TelegramApiException {
            if (!validApiKeyFormat(candidateKey)) {
                sendMessage(chatId, "API key không đúng định dạng. Hãy dùng /cap_nhat_api để nhập lại.");
                return;
            }
            long now = System.currentTimeMillis();
            synchronized (lastApiValidationAttempts) {
                long previous = lastApiValidationAttempts.getOrDefault(userId, 0L);
                if (now - previous < API_VALIDATION_COOLDOWN_MILLIS) {
                    long waitSeconds = Math.max(1,
                            (API_VALIDATION_COOLDOWN_MILLIS - (now - previous) + 999) / 1_000L);
                    sendMessage(chatId, "Hãy đợi " + waitSeconds + " giây trước khi kiểm tra API key khác.");
                    return;
                }
                lastApiValidationAttempts.put(userId, now);
            }

            long configVersion;
            synchronized (apiConfigLock) {
                if (!validatingApiKeyUsers.add(userId)) {
                    configVersion = -1;
                } else {
                    configVersion = apiConfigSequence.incrementAndGet();
                    apiConfigVersions.put(userId, configVersion);
                }
            }
            if (configVersion < 0) {
                sendMessage(chatId, "Bot đang kiểm tra API key trước đó của bạn. Vui lòng chờ.");
                return;
            }
            try {
                apiValidationExecutor.execute(() -> {
                    try {
                        if (!gemini.validateApiKey(candidateKey)) {
                            safeSendForValidation(chatId, userId, configVersion,
                                    "API key Gemini không hợp lệ.");
                            return;
                        }
                        boolean stored;
                        synchronized (apiConfigLock) {
                            if (!isCurrentApiValidationLocked(userId, configVersion)
                                    || !isAuthorizedUser(userId)) return;
                            stored = userStore.setPersonalApiKey(
                                    userId, candidateKey, authVersion);
                            if (stored) invalidateUserSession(userId);
                        }
                        if (!stored) {
                            safeSendForValidation(chatId, userId, configVersion,
                                    "API key hợp lệ nhưng không thể lưu an toàn trên thiết bị.");
                            return;
                        }
                        safeSendForValidation(chatId, userId, configVersion,
                                "✅ Thêm API Gemini riêng thành công.\n" +
                                        "Đã kiểm tra key và lưu bằng mã hóa trên thiết bị. " +
                                        personalQuotaDescription() + "\n" +
                                        "Hiện đang dùng: API Gemini riêng của bạn. Dùng /skill để thay đổi.");
                    } catch (GeminiException exception) {
                        safeSendForValidation(chatId, userId, configVersion,
                                "API key Gemini không sử dụng được. Hãy kiểm tra quyền và hạn mức của key.");
                    } catch (IOException exception) {
                        safeSendForValidation(chatId, userId, configVersion,
                                "Chưa kết nối được Gemini để kiểm tra API key. Hãy thử lại sau.");
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    } finally {
                        synchronized (apiConfigLock) {
                            if (apiConfigVersions.remove(userId, configVersion)) {
                                validatingApiKeyUsers.remove(userId);
                            }
                        }
                    }
                });
            } catch (RejectedExecutionException exception) {
                synchronized (apiConfigLock) {
                    if (apiConfigVersions.remove(userId, configVersion)) {
                        validatingApiKeyUsers.remove(userId);
                    }
                }
                sendMessage(chatId, "Bot đang bận. Hãy thử cập nhật API key sau ít phút.");
            }
        }

        private void cancelApiValidationLocked(long userId) {
            apiConfigVersions.remove(userId);
            validatingApiKeyUsers.remove(userId);
        }

        private boolean isCurrentApiValidationLocked(long userId, long configVersion) {
            Long current = apiConfigVersions.get(userId);
            return current != null && current == configVersion;
        }

        private void safeSendForValidation(long chatId, long userId, long configVersion,
                                           String message) {
            synchronized (apiConfigLock) {
                if (isCurrentApiValidationLocked(userId, configVersion)) {
                    safeSend(chatId, message);
                }
            }
        }

        private void submitGemini(long chatId, long userId,
                                  ConversationKey conversation, String prompt)
                throws IOException, InterruptedException, TelegramApiException {
            if (validatingApiKeyUsers.contains(userId)) {
                sendMessage(chatId, "Bot đang kiểm tra API key riêng của bạn. Vui lòng chờ.");
                return;
            }
            if (!isGeminiChatEnabled()) {
                sendMessage(chatId, "Trò chuyện AI chưa được bật an toàn. Chủ bot cần cấu hình mật khẩu " +
                        "hoặc danh sách chat cho phép.");
                return;
            }
            ApiMode mode = publicPasswordMode ? userStore.mode(userId) : ApiMode.SHARED;
            if (mode == ApiMode.UNSET) {
                sendMessage(chatId, skillMenu(userId));
                return;
            }
            String selectedApiKey = mode == ApiMode.PERSONAL
                    ? userStore.personalApiKey(userId) : gemini.sharedApiKey();
            if (!gemini.isUsable(selectedApiKey)) {
                sendMessage(chatId, mode == ApiMode.PERSONAL
                        ? "API key riêng chưa có hoặc không dùng được. Dùng /cap_nhat_api để cập nhật."
                        : "API Gemini chung hiện chưa hoạt động.");
                return;
            }
            if (aiExecutor.getQueue().remainingCapacity() == 0 && aiExecutor.getActiveCount() >= 2) {
                sendMessage(chatId, "Bot AI đang bận. Link Shopee vẫn dùng bình thường; hãy hỏi lại sau.");
                return;
            }

            UsagePolicy policy = mode == ApiMode.SHARED ? sharedPolicy : personalPolicy;
            long reservedAtMillis = 0;
            if (publicPasswordMode) {
                QuotaDecision quota = userStore.acquireQuota(userId, mode, policy,
                        globalSharedDailyLimit);
                if (!quota.allowed()) {
                    sendMessage(chatId, quotaMessage(quota, mode));
                    return;
                }
                reservedAtMillis = quota.reservedAtMillis();
            }
            long reservation = reservedAtMillis;

            try {
                aiExecutor.execute(() -> {
                    if (!isCurrentSession(conversation)
                            || (publicPasswordMode && !isAuthorizedUser(userId))) {
                        if (publicPasswordMode) userStore.refundQuota(userId, mode, reservation);
                        return;
                    }
                    try {
                        String reply = gemini.chat(conversation, prompt, selectedApiKey,
                                sessionLock, () -> isCurrentSessionLocked(conversation));
                        safeSendForSession(chatId, conversation, reply);
                    } catch (GeminiException exception) {
                        if (mode == ApiMode.PERSONAL && (exception.statusCode == 400
                                || exception.statusCode == 401 || exception.statusCode == 403)) {
                            safeSendForSession(chatId, conversation,
                                    "API key riêng không còn sử dụng được. Bot không tự chuyển sang API chung; " +
                                            "hãy dùng /cap_nhat_api để cập nhật.");
                        } else if (exception.statusCode == 429) {
                            safeSendForSession(chatId, conversation,
                                    mode == ApiMode.PERSONAL
                                            ? "API Gemini riêng của bạn đã hết hạn mức. Bot dừng tại đây và " +
                                            "không tự chuyển sang API chung; hãy chờ Gemini cấp lại quota."
                                            : "API Gemini chung đang hết hạn mức tạm thời. Hãy thử lại sau.");
                        } else {
                            safeSendForSession(chatId, conversation,
                                    "Gemini đang tạm lỗi. Link Shopee vẫn hoạt động bình thường.");
                        }
                    } catch (IOException exception) {
                        safeSendForSession(chatId, conversation,
                                "Chưa kết nối được Gemini. Hãy thử lại sau.");
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                    }
                });
            } catch (RejectedExecutionException exception) {
                if (publicPasswordMode) userStore.refundQuota(userId, mode, reservation);
                sendMessage(chatId, "Bot AI đang bận. Hãy thử lại sau.");
            }
        }

        private long currentSessionVersion(long userId) {
            synchronized (sessionLock) {
                return userSessionVersions.getOrDefault(userId, 0L);
            }
        }

        private boolean isCurrentSession(ConversationKey conversation) {
            synchronized (sessionLock) {
                return isCurrentSessionLocked(conversation);
            }
        }

        private boolean isCurrentSessionLocked(ConversationKey conversation) {
            return userSessionVersions.getOrDefault(conversation.senderId(), 0L)
                    == conversation.sessionVersion();
        }

        private void invalidateUserSession(long userId) {
            synchronized (sessionLock) {
                userSessionVersions.merge(userId, 1L,
                        (current, increment) -> current == Long.MAX_VALUE ? 0L : current + increment);
                gemini.clearHistories(userId);
            }
        }

        private void safeSendForSession(long chatId, ConversationKey conversation, String message) {
            synchronized (sessionLock) {
                if (isCurrentSessionLocked(conversation)) safeSend(chatId, message);
            }
        }

        private void safeSend(long chatId, String message) {
            try {
                sendMessage(chatId, message);
            } catch (IOException | TelegramApiException exception) {
                lastError = "Không gửi được một phản hồi Telegram";
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }

        private String helpText(boolean authorized, boolean privateChat) {
            if (publicPasswordMode && !authorized) return loginPrompt(privateChat);
            return "Bot timgiare.shope dùng tiếng Việt.\n\n" +
                    "• Gửi link Shopee để tạo link hoa hồng.\n" +
                    "• Gửi câu hỏi thường để trò chuyện với Gemini.\n" +
                    "• /tim_gia_re — tìm sản phẩm tương tự, sắp giá thấp đến cao.\n" +
                    "• /skill — xem API đang dùng và thay đổi tại một chỗ.\n" +
                    "• /trang_thai — xem chế độ và hạn mức.\n" +
                    "• /reset — xóa ngữ cảnh AI trong RAM.\n" +
                    "• /xoa_api — xóa API key riêng.\n" +
                    "• /dang_xuat — đăng xuất và xóa dữ liệu riêng.";
        }

        private String loginPrompt(boolean privateChat) {
            if (!publicPasswordMode) return helpText(true, privateChat);
            if (!privateChat) return "Hãy mở chat riêng với bot để đăng nhập.";
            return "Bot dành cho người có mật khẩu. Hãy gửi mật khẩu ở một tin nhắn riêng. " +
                    "Bot sẽ cố xóa tin đó sau khi kiểm tra.";
        }

        private String skillMenu(long userId) {
            ApiMode mode = publicPasswordMode ? userStore.mode(userId) : ApiMode.SHARED;
            String currentOwner = switch (mode) {
                case SHARED -> "API chung của chủ bot";
                case PERSONAL -> "API Gemini riêng của bạn";
                case UNSET -> "Chưa chọn API";
            };
            boolean hasPersonalApi = publicPasswordMode
                    && !userStore.personalApiKey(userId).isBlank();
            String personalState = hasPersonalApi ? "Đã lưu an toàn" : "Chưa có";
            UsageSnapshot sharedUsage = userStore.usage(userId, ApiMode.SHARED, sharedPolicy);
            UsageSnapshot personalUsage = userStore.usage(userId, ApiMode.PERSONAL, personalPolicy);
            UsageSnapshot sharedPoolUsage = userStore.globalSharedUsage(globalSharedDailyLimit);
            String clockWarning = userStore.isClockSynchronized() ? "" :
                    "\n\n⚠️ Giờ hệ thống chưa đồng bộ; gọi AI đang tạm khóa để bảo toàn quota.";

            return "🧠 SKILL AI\n\n" +
                    "Đang dùng: " + currentOwner + "\n" +
                    "API riêng của bạn: " + personalState + "\n\n" +
                    "Hạn mức nội bộ của bot:\n" +
                    usageLine("API chung", sharedUsage) + "\n" +
                    usageLine("Kho API chung toàn bot", sharedPoolUsage) + "\n" +
                    usageLine("API riêng", personalUsage) + "\n\n" +
                    "Kỹ năng mua sắm:\n" +
                    "• /tim_gia_re — nhập tên sản phẩm, nhận kết quả Shopee sắp giá thấp → cao.\n\n" +
                    "Thay đổi nguồn API tại đây:\n" +
                    "• /api_chung — dùng API của chủ bot (" + sharedPolicy.dailyLimit()
                    + " lượt/24 giờ, " + sharedPolicy.minIntervalSeconds() + " giây/lượt).\n" +
                    "• /api_rieng — dùng API riêng đã lưu; nếu chưa có, bot sẽ yêu cầu nhập key.\n" +
                    "• /cap_nhat_api — thêm hoặc thay API key riêng.\n" +
                    "• /xoa_api — xóa API key riêng đã lưu.\n\n" +
                    "Bot không hiển thị lại API key. Hạn mức API chung ở trên là giới hạn nội bộ, " +
                    "không phải quota của Google/Gemini." +
                    clockWarning;
        }

        private String userStatus(long userId) {
            ApiMode mode = publicPasswordMode ? userStore.mode(userId) : ApiMode.SHARED;
            if (mode == ApiMode.UNSET) return "Bạn chưa chọn chế độ API.\n\n" + skillMenu(userId);
            UsagePolicy policy = mode == ApiMode.SHARED ? sharedPolicy : personalPolicy;
            UsageSnapshot usage = userStore.usage(userId, mode, policy);
            String label = mode == ApiMode.SHARED ? "API chung" : "API riêng";
            String poolStatus = mode == ApiMode.SHARED
                    ? "\n" + usageLine("Kho API chung toàn bot",
                    userStore.globalSharedUsage(globalSharedDailyLimit)) : "";
            return "Chế độ: " + label + "\n" + usageLine(label, usage) + poolStatus;
        }

        private String quotaMessage(QuotaDecision quota, ApiMode mode) {
            return switch (quota.status()) {
                case WAIT -> "Hãy đợi " + quota.retryAfterSeconds() + " giây trước khi hỏi tiếp.";
                case USER_DAILY_LIMIT -> "Bạn đã dùng hết hạn mức "
                        + (mode == ApiMode.SHARED ? "API chung" : "API riêng")
                        + " trong 24 giờ. " + nextUseText(quota.resetAtMillis());
                case GLOBAL_DAILY_LIMIT -> "API chung của bot đã hết hạn mức toàn hệ thống trong 24 giờ. "
                        + nextUseText(quota.resetAtMillis()) + " Bạn có thể dùng /api_rieng.";
                case CLOCK_UNSYNCED -> "Giờ hệ thống trên thiết bị chưa đồng bộ nên bot tạm khóa gọi AI " +
                        "để không làm mất hạn mức. Hãy chờ Armbian đồng bộ NTP rồi thử lại.";
                case STORE_UNAVAILABLE -> "Kho người dùng đang bị khóa an toàn; chưa thể dùng AI.";
                default -> "Chưa thể gọi Gemini lúc này.";
            };
        }

        private String usageLine(String label, UsageSnapshot usage) {
            if (usage.limit() == 0) {
                if (!"API riêng".equals(label)) {
                    return "• " + label + ": đã tắt trong cấu hình (0 lượt).";
                }
                return "• " + label + ": bot không giới hạn lượt trong ngày; " +
                        "dùng đến khi quota Gemini của API key riêng hết.";
            }
            String result = "• " + label + ": còn " + usage.remaining() + "/" + usage.limit()
                    + " lượt trong 24 giờ.";
            if (usage.resetAtMillis() <= 0) return result + " Chu kỳ bắt đầu khi dùng lượt đầu tiên.";
            if (usage.remaining() == 0) return result + " " + nextUseText(usage.resetAtMillis());
            return result + " Lượt cũ nhất được hoàn lại lúc "
                    + formatVietnamTime(usage.resetAtMillis()) + ".";
        }

        private String personalQuotaDescription() {
            if (personalPolicy.dailyLimit() == 0) {
                return "Bot không giới hạn lượt theo ngày cho API riêng; khi quota Gemini của key hết " +
                        "thì bot dừng, không chuyển sang API chung. Tối thiểu " +
                        personalPolicy.minIntervalSeconds() + " giây giữa hai câu.";
            }
            return "Hạn mức nội bộ: " + personalPolicy.dailyLimit() +
                    " lượt/24 giờ, tối thiểu " + personalPolicy.minIntervalSeconds() +
                    " giây giữa hai câu.";
        }

        private String nextUseText(long resetAtMillis) {
            if (resetAtMillis <= 0) return "Chưa xác định được giờ dùng lại từ cấu hình hiện tại.";
            long remainingSeconds = Math.max(0,
                    (resetAtMillis - System.currentTimeMillis() + 999) / 1_000L);
            long hours = remainingSeconds / 3_600;
            long minutes = (remainingSeconds % 3_600) / 60;
            long seconds = remainingSeconds % 60;
            return "Dùng lại lúc " + formatVietnamTime(resetAtMillis) + " (còn "
                    + hours + " giờ " + minutes + " phút " + seconds + " giây).";
        }

        private static String formatVietnamTime(long epochMillis) {
            return RESET_TIME_FORMAT.format(Instant.ofEpochMilli(epochMillis)) + " giờ Việt Nam";
        }

        private boolean isAuthorizedUser(long userId) {
            if (!publicPasswordMode) return true;
            return adminUserIds.contains(userId) || userStore.isAuthorized(userId, authVersion);
        }

        private boolean isGeminiChatEnabled() {
            return gemini.isClientConfigured()
                    && (publicPasswordMode || (!allowedChatIds.isEmpty() && gemini.isEnabled()));
        }

        private boolean matchesPassword(String candidate) {
            if (!publicPasswordMode) return false;
            return MessageDigest.isEqual(passwordDigest, sha256(candidate));
        }

        private PasswordResult checkPassword(long userId, String candidate) {
            long now = System.currentTimeMillis();
            LoginAttempt attempt = loginAttempts.computeIfAbsent(userId, ignored -> new LoginAttempt(now));
            if (attempt.blockedUntil > now) return PasswordResult.BLOCKED;
            if (matchesPassword(candidate)) {
                loginAttempts.remove(userId);
                return PasswordResult.SUCCESS;
            }
            if (now - attempt.windowStartedAt > LOGIN_WINDOW_MILLIS) {
                attempt.windowStartedAt = now;
                attempt.failures = 0;
            }
            attempt.failures++;
            if (attempt.failures >= MAX_LOGIN_FAILURES) {
                attempt.blockedUntil = now + LOGIN_BLOCK_MILLIS;
                return PasswordResult.BLOCKED;
            }
            return PasswordResult.WRONG;
        }

        private void deleteMessageBestEffort(long chatId, long messageId) {
            try {
                callApi("deleteMessage", "chat_id=" + chatId + "&message_id=" + messageId,
                        Duration.ofSeconds(10));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException | TelegramApiException ignored) {
                // Xóa bí mật là best-effort; vẫn chặn không cho bí mật đi tiếp tới Gemini.
            }
        }

        private static boolean validApiKeyFormat(String value) {
            if (value == null || value.length() < 20 || value.length() > 256) return false;
            return value.chars().noneMatch(character -> Character.isWhitespace(character)
                    || Character.isISOControl(character));
        }

        private void sendMessage(long chatId, String message)
                throws IOException, InterruptedException, TelegramApiException {
            String form = "chat_id=" + chatId + "&text=" + formEncode(message)
                    + "&disable_web_page_preview=true";
            callApi("sendMessage", form, Duration.ofSeconds(20));
        }

        private void sendMessageWithCopyButton(long chatId, String message, String copyText)
                throws IOException, InterruptedException, TelegramApiException {
            if (copyText == null || copyText.isBlank() || copyText.length() > 256) {
                sendMessage(chatId, message);
                return;
            }
            String replyMarkup = "{\"inline_keyboard\":[[{\"text\":\"📋 Sao chép link\"," +
                    "\"copy_text\":{\"text\":" + jsonString(copyText) + "}}]]}";
            String form = "chat_id=" + chatId + "&text=" + formEncode(message)
                    + "&disable_web_page_preview=true&reply_markup=" + formEncode(replyMarkup);
            try {
                callApi("sendMessage", form, Duration.ofSeconds(20));
            } catch (TelegramApiException exception) {
                if (exception.errorCode != 400) throw exception;
                sendMessage(chatId, message);
            }
        }

        private Map<String, Object> callApi(String method, String form, Duration timeout)
                throws IOException, InterruptedException, TelegramApiException {
            URI endpoint = URI.create(apiBase.toString() + "/bot" + token + "/" + method);
            HttpRequest request = HttpRequest.newBuilder(endpoint)
                    .timeout(timeout)
                    .header("Content-Type", "application/x-www-form-urlencoded; charset=utf-8")
                    .POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
                    .build();
            HttpResponse<String> httpResponse = httpClient.send(request,
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));

            Map<String, Object> response;
            try {
                response = asObject(MiniJson.parse(httpResponse.body()));
            } catch (IllegalArgumentException exception) {
                throw new IOException("Telegram tra ve JSON khong hop le");
            }
            if (response == null) throw new IOException("Telegram tra ve JSON khong hop le");

            if (!Boolean.TRUE.equals(response.get("ok"))) {
                int errorCode = intValue(response.get("error_code"), httpResponse.statusCode());
                String description = valueOrEmpty(asString(response.get("description")));
                int retryAfter = 0;
                Map<String, Object> parameters = asObject(response.get("parameters"));
                if (parameters != null) retryAfter = intValue(parameters.get("retry_after"), 0);
                throw new TelegramApiException(errorCode, description, retryAfter);
            }
            if (httpResponse.statusCode() < 200 || httpResponse.statusCode() >= 300) {
                throw new TelegramApiException(httpResponse.statusCode(), "HTTP khong thanh cong", 0);
            }
            return response;
        }

        private long loadOffset() {
            if (!Files.isRegularFile(offsetFile)) return 0;
            try {
                String saved = Files.readString(offsetFile, StandardCharsets.UTF_8).trim();
                return saved.isEmpty() ? 0 : Math.max(0, Long.parseLong(saved));
            } catch (IOException | NumberFormatException exception) {
                lastError = "Khong doc duoc Telegram offset; tam bat dau tu 0";
                return 0;
            }
        }

        private void persistOffset(long offset) throws IOException {
            Path parent = offsetFile.getParent();
            if (parent != null) Files.createDirectories(parent);
            Path temporary = offsetFile.resolveSibling(offsetFile.getFileName() + ".tmp");
            Files.writeString(temporary, Long.toString(offset), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE);
            try {
                Files.move(temporary, offsetFile, StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, offsetFile, StandardCopyOption.REPLACE_EXISTING);
            }
        }

        private boolean pause(int seconds) {
            try {
                Thread.sleep(Math.max(1, seconds) * 1_000L);
                return running;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                return false;
            }
        }

        private String safeError(Exception exception) {
            String message = exception.getMessage();
            if (message == null || message.isBlank()) message = exception.getClass().getSimpleName();
            if (!token.isBlank()) message = message.replace(token, "***");
            if (message.length() > 300) message = message.substring(0, 300);
            return message;
        }

        private String apiErrorMessage(TelegramApiException exception) {
            if (exception.errorCode == 409) {
                return "Telegram 409: dang co webhook hoac mot tien trinh khac cung doc bot";
            }
            if (exception.errorCode == 401) {
                return "Telegram 401: token khong hop le; hay tao token moi bang BotFather";
            }
            String detail = exception.getMessage().isBlank() ? "loi khong ro" : exception.getMessage();
            if (!token.isBlank()) detail = detail.replace(token, "***");
            return "Telegram " + exception.errorCode + ": " + detail;
        }

        private static String firstCommand(String text) {
            String stripped = text.strip();
            if (!stripped.startsWith("/")) return "";
            String first = stripped.split("\\s+", 2)[0].toLowerCase(Locale.ROOT);
            int botName = first.indexOf('@');
            return botName > 0 ? first.substring(0, botName) : first;
        }

        private static String commandPayload(String text) {
            String[] parts = text.strip().split("\\s+", 2);
            return parts.length == 2 ? parts[1].trim() : "";
        }

        private static Set<Long> parseAllowedChatIds(String configured) {
            return parseIdSet(configured, "TELEGRAM_ALLOWED_CHAT_IDS");
        }

        private static Set<Long> parseIdSet(String configured, String variableName) {
            if (configured == null || configured.isBlank()) return Set.of();
            Set<Long> ids = new HashSet<>();
            for (String item : configured.split(",")) {
                String value = item.trim();
                if (value.isEmpty()) continue;
                try {
                    ids.add(Long.parseLong(value));
                } catch (NumberFormatException exception) {
                    throw new IllegalArgumentException(variableName + " không hợp lệ");
                }
            }
            if (ids.isEmpty()) {
                throw new IllegalArgumentException(variableName + " không hợp lệ");
            }
            return Set.copyOf(ids);
        }

        private static byte[] sha256(String value) {
            try {
                return MessageDigest.getInstance("SHA-256")
                        .digest(value.getBytes(StandardCharsets.UTF_8));
            } catch (GeneralSecurityException exception) {
                throw new IllegalStateException("JVM không hỗ trợ SHA-256", exception);
            }
        }

        private static String toHex(byte[] bytes) {
            StringBuilder result = new StringBuilder(bytes.length * 2);
            for (byte value : bytes) result.append(String.format(Locale.ROOT, "%02x", value & 0xff));
            return result.toString();
        }

        enum PasswordResult {
            SUCCESS,
            WRONG,
            BLOCKED
        }

        static final class LoginAttempt {
            int failures;
            long windowStartedAt;
            long blockedUntil;

            LoginAttempt(long windowStartedAt) {
                this.windowStartedAt = windowStartedAt;
            }
        }

        private static URI parseApiBase(String configured) {
            String value = configured == null || configured.isBlank()
                    ? "https://api.telegram.org" : configured.trim();
            while (value.endsWith("/")) value = value.substring(0, value.length() - 1);
            URI uri;
            try {
                uri = URI.create(value);
            } catch (IllegalArgumentException exception) {
                throw new IllegalArgumentException("TELEGRAM_API_BASE_URL khong hop le");
            }
            String scheme = valueOrEmpty(uri.getScheme()).toLowerCase(Locale.ROOT);
            String host = valueOrEmpty(uri.getHost()).toLowerCase(Locale.ROOT);
            boolean loopback = host.equals("localhost") || host.equals("127.0.0.1") || host.equals("::1");
            if (host.isBlank() || uri.getRawQuery() != null || uri.getRawFragment() != null
                    || !(scheme.equals("https") || (scheme.equals("http") && loopback))) {
                throw new IllegalArgumentException("TELEGRAM_API_BASE_URL phai la HTTPS hoac HTTP loopback");
            }
            return uri;
        }

        @SuppressWarnings("unchecked")
        private static Map<String, Object> asObject(Object value) {
            return value instanceof Map<?, ?> ? (Map<String, Object>) value : null;
        }

        @SuppressWarnings("unchecked")
        private static List<Object> asList(Object value) {
            return value instanceof List<?> ? (List<Object>) value : null;
        }

        private static String asString(Object value) {
            return value instanceof String string ? string : null;
        }

        private static Long asLong(Object value) {
            return value instanceof Number number ? number.longValue() : null;
        }

        private static int intValue(Object value, int fallback) {
            return value instanceof Number number ? number.intValue() : fallback;
        }
    }

    static final class TelegramApiException extends Exception {
        private static final long serialVersionUID = 1L;
        final int errorCode;
        final int retryAfterSeconds;

        TelegramApiException(int errorCode, String message, int retryAfterSeconds) {
            super(message == null ? "" : message);
            this.errorCode = errorCode;
            this.retryAfterSeconds = retryAfterSeconds;
        }
    }

    static final class MiniJson {
        private final String input;
        private int index;

        private MiniJson(String input) {
            this.input = input;
        }

        static Object parse(String input) {
            if (input == null) throw new IllegalArgumentException("JSON rong");
            MiniJson parser = new MiniJson(input);
            Object value = parser.readValue();
            parser.skipWhitespace();
            if (parser.index != input.length()) throw parser.error("Du lieu thua");
            return value;
        }

        private Object readValue() {
            skipWhitespace();
            if (index >= input.length()) throw error("Thieu gia tri");
            return switch (input.charAt(index)) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't' -> readLiteral("true", Boolean.TRUE);
                case 'f' -> readLiteral("false", Boolean.FALSE);
                case 'n' -> readLiteral("null", null);
                default -> readNumber();
            };
        }

        private Map<String, Object> readObject() {
            expect('{');
            Map<String, Object> result = new LinkedHashMap<>();
            skipWhitespace();
            if (consume('}')) return result;
            while (true) {
                skipWhitespace();
                if (index >= input.length() || input.charAt(index) != '"') {
                    throw error("Khoa JSON khong hop le");
                }
                String key = readString();
                skipWhitespace();
                expect(':');
                result.put(key, readValue());
                skipWhitespace();
                if (consume('}')) return result;
                expect(',');
            }
        }

        private List<Object> readArray() {
            expect('[');
            List<Object> result = new ArrayList<>();
            skipWhitespace();
            if (consume(']')) return result;
            while (true) {
                result.add(readValue());
                skipWhitespace();
                if (consume(']')) return result;
                expect(',');
            }
        }

        private String readString() {
            expect('"');
            StringBuilder result = new StringBuilder();
            while (index < input.length()) {
                char current = input.charAt(index++);
                if (current == '"') return result.toString();
                if (current < 0x20) throw error("Ky tu dieu khien trong chuoi JSON");
                if (current != '\\') {
                    result.append(current);
                    continue;
                }
                if (index >= input.length()) throw error("Escape JSON bi thieu");
                char escaped = input.charAt(index++);
                switch (escaped) {
                    case '"', '\\', '/' -> result.append(escaped);
                    case 'b' -> result.append('\b');
                    case 'f' -> result.append('\f');
                    case 'n' -> result.append('\n');
                    case 'r' -> result.append('\r');
                    case 't' -> result.append('\t');
                    case 'u' -> result.append(readUnicode());
                    default -> throw error("Escape JSON khong hop le");
                }
            }
            throw error("Chuoi JSON chua dong");
        }

        private char readUnicode() {
            if (index + 4 > input.length()) throw error("Unicode escape bi thieu");
            int value = 0;
            for (int count = 0; count < 4; count++) {
                int digit = Character.digit(input.charAt(index++), 16);
                if (digit < 0) throw error("Unicode escape khong hop le");
                value = (value << 4) + digit;
            }
            return (char) value;
        }

        private Object readNumber() {
            int start = index;
            if (consume('-') && index >= input.length()) throw error("So JSON khong hop le");
            if (consume('0')) {
                if (index < input.length() && Character.isDigit(input.charAt(index))) {
                    throw error("So JSON co so 0 thua");
                }
            } else {
                if (index >= input.length() || !Character.isDigit(input.charAt(index))) {
                    throw error("So JSON khong hop le");
                }
                while (index < input.length() && Character.isDigit(input.charAt(index))) index++;
            }
            boolean decimal = false;
            if (consume('.')) {
                decimal = true;
                if (index >= input.length() || !Character.isDigit(input.charAt(index))) {
                    throw error("Phan thap phan khong hop le");
                }
                while (index < input.length() && Character.isDigit(input.charAt(index))) index++;
            }
            if (index < input.length() && (input.charAt(index) == 'e' || input.charAt(index) == 'E')) {
                decimal = true;
                index++;
                if (index < input.length() && (input.charAt(index) == '+' || input.charAt(index) == '-')) index++;
                if (index >= input.length() || !Character.isDigit(input.charAt(index))) {
                    throw error("So mu JSON khong hop le");
                }
                while (index < input.length() && Character.isDigit(input.charAt(index))) index++;
            }
            String raw = input.substring(start, index);
            try {
                if (decimal) return Double.parseDouble(raw);
                return Long.parseLong(raw);
            } catch (NumberFormatException exception) {
                throw error("So JSON nam ngoai pham vi");
            }
        }

        private Object readLiteral(String literal, Object value) {
            if (!input.startsWith(literal, index)) throw error("Literal JSON khong hop le");
            index += literal.length();
            return value;
        }

        private void skipWhitespace() {
            while (index < input.length() && Character.isWhitespace(input.charAt(index))) index++;
        }

        private boolean consume(char expected) {
            if (index < input.length() && input.charAt(index) == expected) {
                index++;
                return true;
            }
            return false;
        }

        private void expect(char expected) {
            if (!consume(expected)) throw error("Thieu ky tu " + expected);
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + " tai vi tri " + index);
        }
    }

    interface ProductSource {
        List<Product> search(String query);
    }

    record Product(String id, String name, String shop, long price, long shippingFee,
                   long discount, double rating, int sold, boolean mall, String image,
                   String productUrl) {
        long totalPrice() {
            return Math.max(0, price + shippingFee - discount);
        }

        String toJson(boolean cheapest) {
            return "{" +
                    "\"id\":\"" + escape(id) + "\"," +
                    "\"name\":\"" + escape(name) + "\"," +
                    "\"shop\":\"" + escape(shop) + "\"," +
                    "\"price\":" + price + "," +
                    "\"shippingFee\":" + shippingFee + "," +
                    "\"discount\":" + discount + "," +
                    "\"totalPrice\":" + totalPrice() + "," +
                    "\"rating\":" + rating + "," +
                    "\"sold\":" + sold + "," +
                    "\"mall\":" + mall + "," +
                    "\"cheapest\":" + cheapest + "," +
                    "\"image\":\"" + escape(image) + "\"," +
                    "\"productUrl\":\"" + escape(productUrl) + "\"," +
                    "\"affiliateUrl\":null" +
                    "}";
        }
    }

    static final class DemoShopeeSource implements ProductSource {
        private final List<Product> catalogue = List.of(
                product("p01", "Tai nghe Bluetooth Pro 5 chống ồn", "Tech Home", 289_000, 15_000, 30_000, 4.8, 12400, true, "headphones"),
                product("p02", "Tai nghe Bluetooth Pro 5 pin 30 giờ", "Góc Công Nghệ", 255_000, 30_000, 10_000, 4.7, 8900, false, "headphones"),
                product("p03", "Tai nghe không dây Bluetooth Pro 5", "Audio Store", 269_000, 0, 5_000, 4.9, 5100, true, "headphones"),
                product("p04", "Sạc dự phòng 20000mAh sạc nhanh 22.5W", "Power Mall", 429_000, 0, 45_000, 4.9, 22100, true, "powerbank"),
                product("p05", "Pin sạc dự phòng 20000mAh chính hãng", "Mobile Plus", 389_000, 20_000, 15_000, 4.8, 9600, false, "powerbank"),
                product("p06", "Chuột không dây silent Bluetooth", "Office Lab", 179_000, 15_000, 20_000, 4.8, 7600, true, "mouse"),
                product("p07", "Chuột Bluetooth không dây pin sạc", "Phụ Kiện 365", 149_000, 25_000, 5_000, 4.6, 15200, false, "mouse"),
                product("p08", "Bàn phím cơ không dây RGB 3 mode", "Keycap House", 649_000, 0, 50_000, 4.9, 4300, true, "keyboard")
        );

        @Override
        public List<Product> search(String query) {
            String normalizedQuery = normalize(query);
            List<String> terms = List.of(normalizedQuery.split("\\s+"));
            List<Product> matches = catalogue.stream()
                    .filter(product -> {
                        String searchable = normalize(product.name() + " " + product.shop());
                        return terms.stream().anyMatch(searchable::contains);
                    })
                    .toList();
            return matches.isEmpty() ? catalogue.subList(0, 3) : matches;
        }

        private static Product product(String id, String name, String shop, long price,
                                       long shipping, long discount, double rating, int sold,
                                       boolean mall, String imageKey) {
            String image = "https://placehold.co/640x480/f7f7f5/ee4d2d?text=" + imageKey;
            return new Product(id, name, shop, price, shipping, discount, rating, sold, mall,
                    image, "https://shopee.vn/search?keyword=" + imageKey);
        }

        private static String normalize(String input) {
            String plain = Normalizer.normalize(input, Normalizer.Form.NFD)
                    .replaceAll("\\p{M}", "")
                    .toLowerCase(Locale.ROOT);
            return plain.replace('đ', 'd');
        }
    }
}
