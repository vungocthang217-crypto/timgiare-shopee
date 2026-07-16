package vn.pricecompare;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

public final class TelegramIntegrationTest {
    private static final long USER_A = 111;
    private static final long USER_RACE = 333;
    private static final String OWNER_KEY = "owner-test-key-abcdefghijklmnopqrstuvwxyz";
    private static final String PERSONAL_KEY = "personal-test-key-abcdefghijklmnopqrstuvwxyz";
    private static final String RACE_KEY = "race-test-key-abcdefghijklmnopqrstuvwxyz";

    private TelegramIntegrationTest() {
    }

    public static void main(String[] args) throws Exception {
        Path project = Path.of("").toAbsolutePath().normalize();
        Path offsetFile = project.resolve("data/test-public-offset.txt");
        Path usersFile = project.resolve("data/test-public-users.enc");
        Path masterKeyFile = project.resolve("secrets/test-public-master.key");
        deleteTestFiles(offsetFile, usersFile, masterKeyFile);
        verifyUserStoreFailsClosedOnWriteError(project);
        verifyLogoutCannotRestorePersonalKey(project);
        verifyLegacyQuotaMigration(project);
        verifyRolling24HourQuota(project);

        List<String> sentForms = Collections.synchronizedList(new ArrayList<>());
        List<String> deletedForms = Collections.synchronizedList(new ArrayList<>());
        List<String> commandForms = Collections.synchronizedList(new ArrayList<>());
        List<GeminiCall> geminiCalls = Collections.synchronizedList(new ArrayList<>());
        AtomicBoolean initialDelivered = new AtomicBoolean();
        AtomicBoolean personalQuestionReady = new AtomicBoolean();
        AtomicBoolean personalQuestionDelivered = new AtomicBoolean();
        AtomicBoolean raceValidationStarted = new AtomicBoolean();
        AtomicBoolean raceValidationFinished = new AtomicBoolean();
        AtomicBoolean raceLogoutDelivered = new AtomicBoolean();
        AtomicBoolean normalPersonalReplyObserved = new AtomicBoolean();
        AtomicBoolean switchSharedDelivered = new AtomicBoolean();
        AtomicBoolean switchPersonalDelivered = new AtomicBoolean();
        AtomicBoolean slowQuestionDelivered = new AtomicBoolean();
        AtomicBoolean slowAiStarted = new AtomicBoolean();
        AtomicBoolean slowAiFinished = new AtomicBoolean();
        AtomicBoolean resetDelivered = new AtomicBoolean();
        AtomicBoolean ownerTransientFailureSent = new AtomicBoolean();
        AtomicBoolean restartPhase = new AtomicBoolean();
        AtomicBoolean restartQuestionDelivered = new AtomicBoolean();
        AtomicBoolean tamperPhase = new AtomicBoolean();
        AtomicBoolean tamperQuestionDelivered = new AtomicBoolean();

        HttpServer fakeApi = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        ExecutorService fakeApiExecutor = Executors.newCachedThreadPool(runnable -> {
            Thread thread = new Thread(runnable, "fake-telegram-gemini");
            thread.setDaemon(true);
            return thread;
        });
        fakeApi.setExecutor(fakeApiExecutor);
        fakeApi.createContext("/bottest-token/setMyCommands", exchange -> {
            commandForms.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, "{\"ok\":true,\"result\":true}");
        });
        fakeApi.createContext("/bottest-token/getUpdates", exchange -> {
            exchange.getRequestBody().readAllBytes();
            if (initialDelivered.compareAndSet(false, true)) {
                respond(exchange, initialUpdates());
            } else if (raceValidationStarted.get()
                    && raceLogoutDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(116, 15, USER_RACE, "/dang_xuat"));
            } else if (personalQuestionReady.get() && raceLogoutDelivered.get()
                    && personalQuestionDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(117, 16, USER_A,
                        "Tư vấn chuột không dây cho phòng trọ"));
            } else if (normalPersonalReplyObserved.get()
                    && switchSharedDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(118, 17, USER_A, "/api_chung"));
            } else if (switchSharedDelivered.get()
                    && switchPersonalDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(119, 18, USER_A, "/api_rieng"));
            } else if (switchPersonalDelivered.get()
                    && slowQuestionDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(120, 19, USER_A,
                        "Phản hồi chậm này phải bị hủy"));
            } else if (slowAiStarted.get() && resetDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(121, 20, USER_A, "/reset"));
            } else if (restartPhase.get() && restartQuestionDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(122, 22, USER_A,
                        "Sau khi khởi động lại, tư vấn tiếp cho tôi"));
            } else if (tamperPhase.get() && tamperQuestionDelivered.compareAndSet(false, true)) {
                respond(exchange, oneUpdate(123, 23, USER_A,
                        "Tin này không được gọi Gemini vì kho đã hỏng"));
            } else {
                sleep(80);
                respond(exchange, "{\"ok\":true,\"result\":[]}");
            }
        });
        fakeApi.createContext("/bottest-token/sendMessage", exchange -> {
            String form = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            sentForms.add(form);
            Map<String, String> decoded = decodeForm(form);
            if (decoded.getOrDefault("text", "").contains("Thêm API Gemini riêng thành công")) {
                personalQuestionReady.set(true);
            }
            if ("111".equals(decoded.get("chat_id"))
                    && decoded.getOrDefault("text", "").contains("Trả lời bằng API riêng.")) {
                normalPersonalReplyObserved.set(true);
            }
            if ("777".equals(decoded.get("chat_id"))) {
                respond(exchange, "{\"ok\":false,\"error_code\":403," +
                        "\"description\":\"Forbidden: bot was blocked by the user\"}");
            } else {
                respond(exchange, "{\"ok\":true,\"result\":{\"message_id\":500}}");
            }
        });
        fakeApi.createContext("/bottest-token/deleteMessage", exchange -> {
            deletedForms.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            respond(exchange, "{\"ok\":true,\"result\":true}");
        });
        fakeApi.createContext("/v1beta/models/gemini-test:generateContent", exchange -> {
            String key = exchange.getRequestHeaders().getFirst("x-goog-api-key");
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            geminiCalls.add(new GeminiCall(key, body));
            if (OWNER_KEY.equals(key) && body.contains("Tư vấn bàn phím nhỏ gọn")
                    && ownerTransientFailureSent.compareAndSet(false, true)) {
                respond(exchange, 503, "{\"error\":{\"message\":\"temporary\"}}");
                return;
            }
            if (RACE_KEY.equals(key) && body.contains("Chỉ trả lời đúng một từ")) {
                raceValidationStarted.set(true);
                sleep(1_000);
                raceValidationFinished.set(true);
            }
            if (PERSONAL_KEY.equals(key) && body.contains("Phản hồi chậm này phải bị hủy")) {
                slowAiStarted.set(true);
                sleep(1_000);
                slowAiFinished.set(true);
            }
            String answer = body.contains("Phản hồi chậm này phải bị hủy")
                    ? "PHẢN HỒI CŨ KHÔNG ĐƯỢC GỬI"
                    : body.contains("Chỉ trả lời đúng một từ")
                    ? "Được"
                    : OWNER_KEY.equals(key) ? "Trả lời bằng API chung."
                    : "Trả lời bằng API riêng.";
            respond(exchange, "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":[{" +
                    "\"text\":" + quote(answer) + "}]}}]}");
        });
        fakeApi.start();

        int appPort = freePort();
        ProcessBuilder builder = appProcess(project, appPort, fakeApi.getAddress().getPort(),
                offsetFile, usersFile, masterKeyFile);
        Process app = builder.start();
        HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
        try {
            waitUntil(() -> containsMessage(sentForms, "Trả lời bằng API riêng."), 30_000,
                    "Bot chưa hoàn thành luồng đăng nhập và hai chế độ API");
            waitUntil(() -> raceValidationFinished.get()
                            && getStatus(client, appPort).contains("\"apiValidationActive\":0"),
                    10_000, "Validation chậm chưa kết thúc sau đăng xuất");
            waitUntil(() -> slowAiFinished.get()
                            && getStatus(client, appPort).contains("\"aiActive\":0"),
                    10_000, "Câu AI chậm chưa kết thúc sau /reset");

            String status = getStatus(client, appPort);
            require(status.contains("\"publicMode\":true"), "Bot chưa ở chế độ công khai");
            require(status.contains("\"authRequired\":true"), "Bot chưa yêu cầu đăng nhập");
            require(status.contains("\"userStoreReady\":true"), "Kho người dùng chưa sẵn sàng");
            require(status.contains("\"registeredUsers\":1"), "Sai số người đã đăng nhập");
            require(status.contains("\"personalApiUsers\":1"), "API riêng chưa được lưu");
            require(status.contains("\"updatesDropped\":1"), "Poison update 403 chưa được bỏ qua");

            require(containsMessage(sentForms, "Đăng nhập thành công"), "Không có thông báo đăng nhập tiếng Việt");
            require(containsMessage(sentForms, "🧠 SKILL AI"), "Thiếu mục /skill quản lý API");
            require(containsMessage(sentForms, "Đang dùng:"), "/skill không ghi rõ API đang dùng");
            require(containsMessage(sentForms, "Thay đổi nguồn API tại đây"),
                    "/skill không chứa nơi thay đổi API");
            require(containsMessage(sentForms, "/cap_nhat_api"),
                    "/skill thiếu lựa chọn cập nhật API riêng");
            String registeredCommands = firstRegisteredCommands(commandForms);
            require(registeredCommands.contains("\"command\":\"skill\""),
                    "Menu Telegram chưa đăng ký /skill");
            require(registeredCommands.contains("\"command\":\"tim_gia_re\""),
                    "Menu Telegram chưa đăng ký /tim_gia_re");
            require(!registeredCommands.contains("\"command\":\"api_chung\""),
                    "Lựa chọn đổi API chưa được gom về /skill");
            require(containsMessage(sentForms, "Mật khẩu không đúng"), "Sai mật khẩu chưa bị từ chối");
            require(containsMessage(sentForms, "hết hạn mức API chung"), "Quota API chung chưa hoạt động");
            require(containsMessageForChat(sentForms, USER_A,
                            "✅ Thêm API Gemini riêng thành công"),
                    "Bot chưa xác nhận rõ khi API riêng được kiểm tra và lưu thành công");
            require(containsMessageForChat(sentForms, USER_A,
                            "Đã chuyển sang API Gemini riêng đã lưu của bạn"),
                    "/skill không chuyển lại được API riêng đã lưu");
            require(containsMessage(sentForms, "Link tiếp thị liên kết đã gắn Affiliate ID của bạn"),
                    "Link Shopee không hoạt động");
            require(containsMessageForChat(sentForms, USER_A,
                            "TÌM SẢN PHẨM TƯƠNG TỰ GIÁ THẤP"),
                    "Kỹ năng /tim_gia_re chưa hoạt động");
            require(containsMessageForChat(sentForms, USER_A,
                            "Mở Shopee với yêu cầu sắp xếp giá thấp → cao"),
                    "Kết quả tìm tương tự chưa sắp xếp giá");
            require(containsMessageForChat(sentForms, USER_RACE,
                            "Đã đăng xuất và xóa API key riêng"),
                    "Lệnh đăng xuất không chạy trong lúc validation chậm");
            require(!containsMessageForChat(sentForms, USER_RACE,
                            "Thêm API Gemini riêng thành công"),
                    "Validation cũ đã phục hồi API key sau đăng xuất");
            require(containsMessageForChat(sentForms, USER_A,
                            "Đã xóa lịch sử trò chuyện Gemini và hủy các phản hồi AI cũ"),
                    "/reset chưa hủy phiên hội thoại cũ");
            require(!containsMessage(sentForms, "PHẢN HỒI CŨ KHÔNG ĐƯỢC GỬI"),
                    "Phản hồi AI cũ vẫn được gửi sau /reset");

            long ownerCalls = countGeminiCalls(geminiCalls, OWNER_KEY);
            long personalCalls = countGeminiCalls(geminiCalls, PERSONAL_KEY);
            require(ownerCalls == 2, "API chung không thử lại đúng một lần sau lỗi 503: " + ownerCalls);
            require(personalCalls >= 2, "API riêng chưa được kiểm tra và dùng để chat");
            require(noGeminiBodyContains(geminiCalls, PERSONAL_KEY, RACE_KEY, "test-pass"),
                    "Secret bị đưa vào body Gemini");
            require(sentForms.stream().noneMatch(form -> {
                String text = decodeForm(form).getOrDefault("text", "");
                return text.contains(PERSONAL_KEY) || text.contains(RACE_KEY)
                        || text.contains("test-pass") || text.contains(OWNER_KEY);
            }), "Bot đã gửi ngược secret ra Telegram");
            require(deletedMessageIds(deletedForms).containsAll(
                            List.of("2", "3", "8", "9", "12", "14")),
                    "Bot chưa cố xóa đủ tin chứa mật khẩu/API key");

            require(Files.isRegularFile(usersFile), "Thiếu file người dùng mã hóa");
            require(Files.isRegularFile(masterKeyFile), "Thiếu master key tách riêng");
            String encryptedState = Files.readString(usersFile, StandardCharsets.UTF_8);
            require(!encryptedState.contains(PERSONAL_KEY) && !encryptedState.contains(RACE_KEY)
                            && !encryptedState.contains("test-pass")
                            && !encryptedState.contains(OWNER_KEY),
                    "File trạng thái chứa secret dạng rõ");

            int callsBeforeRestart = geminiCalls.size();
            int repliesBeforeRestart = countMessages(sentForms, "Trả lời bằng API riêng.");
            stop(app);
            restartPhase.set(true);
            app = builder.start();
            waitUntil(() -> geminiCalls.size() > callsBeforeRestart
                            && countMessages(sentForms, "Trả lời bằng API riêng.") > repliesBeforeRestart,
                    30_000, "Restart không nhớ API riêng");
            String restartStatus = getStatus(client, appPort);
            require(restartStatus.contains("\"registeredUsers\":1"), "Restart quên phiên đăng nhập");
            require(restartStatus.contains("\"personalApiUsers\":1"), "Restart quên API riêng");
            require(lastGeminiCall(geminiCalls).key().equals(PERSONAL_KEY),
                    "Restart không dùng API riêng mới nhất");

            stop(app);
            String corrupted = Files.readString(usersFile, StandardCharsets.UTF_8);
            require(corrupted.startsWith("v2:"), "Kho trạng thái chưa được nâng lên schema v2");
            String statePrefix = corrupted.substring(0, 3);
            byte[] encryptedPacket = Base64.getDecoder().decode(corrupted.substring(3));
            encryptedPacket[encryptedPacket.length / 2] ^= 0x01;
            String tampered = statePrefix + Base64.getEncoder().encodeToString(encryptedPacket);
            Files.writeString(usersFile, tampered, StandardCharsets.UTF_8);
            int callsBeforeTamper = geminiCalls.size();
            tamperPhase.set(true);
            app = builder.start();
            waitUntil(() -> containsMessage(sentForms, "Kho người dùng đang bị khóa an toàn"),
                    15_000, "Kho bị sửa không fail-closed");
            String tamperStatus = getStatus(client, appPort);
            require(tamperStatus.contains("\"userStoreReady\":false"), "Status không báo kho bị khóa");
            require(geminiCalls.size() == callsBeforeTamper, "Kho hỏng vẫn gọi Gemini");
            require(Files.readString(usersFile, StandardCharsets.UTF_8).equals(tampered),
                    "Bot đã tự ghi đè file mã hóa bị hỏng");

            System.out.println("Public Telegram + Gemini integration test: PASS");
        } finally {
            stop(app);
            fakeApi.stop(0);
            fakeApiExecutor.shutdownNow();
            deleteTestFiles(offsetFile, usersFile, masterKeyFile);
        }
    }

    private static ProcessBuilder appProcess(Path project, int appPort, int fakePort,
                                             Path offsetFile, Path usersFile, Path masterKeyFile)
            throws Exception {
        String javaExecutable = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        ProcessBuilder builder = new ProcessBuilder(javaExecutable, "-cp",
                project.resolve("out").toString(), "vn.pricecompare.App");
        builder.directory(project.toFile());
        Map<String, String> env = builder.environment();
        env.put("PORT", Integer.toString(appPort));
        env.put("TELEGRAM_BOT_TOKEN", "test-token");
        env.put("TELEGRAM_API_BASE_URL", "http://127.0.0.1:" + fakePort);
        env.put("TELEGRAM_OFFSET_FILE", offsetFile.toString());
        env.put("TELEGRAM_ALLOWED_CHAT_IDS", "");
        env.put("BOT_ADMIN_USER_IDS", "");
        env.put("BOT_ACCESS_PASSWORD_SHA256", sha256Hex("test-pass"));
        env.put("BOT_USERS_FILE", usersFile.toString());
        env.put("BOT_MASTER_KEY_FILE", masterKeyFile.toString());
        env.put("GEMINI_API_KEY", OWNER_KEY);
        env.put("GEMINI_MODEL", "gemini-test");
        env.put("GEMINI_API_BASE_URL", "http://127.0.0.1:" + fakePort);
        env.put("SHARED_GEMINI_DAILY_LIMIT", "1");
        env.put("SHARED_GEMINI_MIN_INTERVAL_SECONDS", "0");
        env.put("SHARED_GEMINI_GLOBAL_DAILY_LIMIT", "10");
        env.put("PERSONAL_GEMINI_DAILY_LIMIT", "5");
        env.put("PERSONAL_GEMINI_MIN_INTERVAL_SECONDS", "0");
        builder.redirectErrorStream(true);
        builder.redirectOutput(ProcessBuilder.Redirect.INHERIT);
        return builder;
    }

    private static String initialUpdates() {
        return "{\"ok\":true,\"result\":[" +
                update(99, 1, 777, "/start") + "," +
                update(100, 2, USER_A, "/start") + "," +
                update(101, 2, USER_A, "sai-mat-khau") + "," +
                update(102, 3, USER_A, "test-pass") + "," +
                update(103, 4, USER_A, "/api_chung") + "," +
                update(104, 5, USER_A, "Tư vấn bàn phím nhỏ gọn") + "," +
                update(105, 6, USER_A, "Câu thứ hai phải bị giới hạn") + "," +
                update(106, 7, USER_A, "/api_rieng") + "," +
                update(107, 8, USER_A, PERSONAL_KEY) + "," +
                update(108, 9, 222, "Tôi chưa đăng nhập") + "," +
                update(109, 10, USER_A, "https://shopee.vn/product/123/456.") + "," +
                update(110, 11, USER_RACE, "/start") + "," +
                update(111, 12, USER_RACE, "test-pass") + "," +
                update(112, 13, USER_RACE, "/api_rieng") + "," +
                update(113, 14, USER_RACE, RACE_KEY) + "," +
                update(114, 21, USER_A, "/skill") + "," +
                update(115, 24, USER_A, "/tim_gia_re chuột gaming") + "]}";
    }

    private static String oneUpdate(long updateId, long messageId, long userId, String text) {
        return "{\"ok\":true,\"result\":[" + update(updateId, messageId, userId, text) + "]}";
    }

    private static String update(long updateId, long messageId, long userId, String text) {
        return "{\"update_id\":" + updateId + ",\"message\":{\"message_id\":" + messageId +
                ",\"chat\":{\"id\":" + userId + ",\"type\":\"private\"}," +
                "\"from\":{\"id\":" + userId + ",\"is_bot\":false},\"text\":" + quote(text) + "}}";
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\n", "\\n") + "\"";
    }

    private static boolean containsMessage(List<String> forms, String text) {
        synchronized (forms) {
            return forms.stream().map(TelegramIntegrationTest::decodeForm)
                    .map(values -> values.getOrDefault("text", ""))
                    .anyMatch(message -> message.contains(text));
        }
    }

    private static String firstRegisteredCommands(List<String> forms) {
        synchronized (forms) {
            if (forms.isEmpty()) return "";
            return decodeForm(forms.get(0)).getOrDefault("commands", "");
        }
    }

    private static boolean containsMessageForChat(List<String> forms, long chatId, String text) {
        synchronized (forms) {
            String expectedChat = Long.toString(chatId);
            return forms.stream().map(TelegramIntegrationTest::decodeForm)
                    .anyMatch(values -> expectedChat.equals(values.get("chat_id"))
                            && values.getOrDefault("text", "").contains(text));
        }
    }

    private static int countMessages(List<String> forms, String text) {
        synchronized (forms) {
            return (int) forms.stream().map(TelegramIntegrationTest::decodeForm)
                    .map(values -> values.getOrDefault("text", ""))
                    .filter(message -> message.contains(text)).count();
        }
    }

    private static long countGeminiCalls(List<GeminiCall> calls, String key) {
        synchronized (calls) {
            return calls.stream().filter(call -> key.equals(call.key())).count();
        }
    }

    private static boolean noGeminiBodyContains(List<GeminiCall> calls, String... secrets) {
        synchronized (calls) {
            return calls.stream().allMatch(call -> {
                for (String secret : secrets) {
                    if (call.body().contains(secret)) return false;
                }
                return true;
            });
        }
    }

    private static GeminiCall lastGeminiCall(List<GeminiCall> calls) {
        synchronized (calls) {
            return calls.get(calls.size() - 1);
        }
    }

    private static List<String> deletedMessageIds(List<String> forms) {
        synchronized (forms) {
            return forms.stream().map(TelegramIntegrationTest::decodeForm)
                    .map(values -> values.getOrDefault("message_id", "")).toList();
        }
    }

    private static String getStatus(HttpClient client, int port) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + port + "/api/telegram/status");
        for (int attempt = 0; attempt < 50; attempt++) {
            try {
                HttpResponse<String> response = client.send(HttpRequest.newBuilder(uri)
                                .timeout(Duration.ofSeconds(2)).GET().build(),
                        HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
                if (response.statusCode() == 200) return response.body();
            } catch (IOException ignored) {
                // Ứng dụng có thể đang khởi động.
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Không đọc được trạng thái bot");
    }

    private static void waitUntil(Check check, long timeoutMillis, String message) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMillis;
        while (System.currentTimeMillis() < deadline) {
            if (check.ok()) return;
            Thread.sleep(100);
        }
        throw new AssertionError(message);
    }

    private static int freePort() throws IOException {
        try (ServerSocket socket = new ServerSocket(0)) {
            return socket.getLocalPort();
        }
    }

    private static Map<String, String> decodeForm(String raw) {
        Map<String, String> values = new LinkedHashMap<>();
        if (raw == null) return values;
        for (String part : raw.split("&")) {
            String[] pair = part.split("=", 2);
            String key = URLDecoder.decode(pair[0], StandardCharsets.UTF_8);
            String value = pair.length == 2 ? URLDecoder.decode(pair[1], StandardCharsets.UTF_8) : "";
            values.put(key, value);
        }
        return values;
    }

    private static void respond(HttpExchange exchange, String body) throws IOException {
        respond(exchange, 200, body);
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private static void stop(Process process) throws InterruptedException {
        if (process == null || !process.isAlive()) return;
        process.destroy();
        if (!process.waitFor(6, TimeUnit.SECONDS)) process.destroyForcibly();
    }

    private static void deleteTestFiles(Path... files) throws IOException {
        for (Path file : files) {
            Files.deleteIfExists(file);
            Files.deleteIfExists(file.resolveSibling(file.getFileName() + ".tmp"));
        }
    }

    private static void verifyUserStoreFailsClosedOnWriteError(Path project) throws Exception {
        Path usersFile = project.resolve("data/test-write-failure-users.enc");
        Path masterKeyFile = project.resolve("secrets/test-write-failure-master.key");
        Path blockingTempDirectory = usersFile.resolveSibling(usersFile.getFileName() + ".tmp");
        deleteTestFiles(usersFile, masterKeyFile);
        Files.createDirectories(blockingTempDirectory);
        try {
            App.UserStore store = new App.UserStore(usersFile, masterKeyFile);
            require(store.isReady(), "Kho test chưa sẵn sàng trước lỗi ghi");
            require(!store.authorize(999, "auth-version"), "Lỗi ghi đĩa vẫn báo đăng nhập thành công");
            require(!store.isReady(), "Lỗi ghi đĩa không khóa kho người dùng");
            require(!store.isAuthorized(999, "auth-version"),
                    "Trạng thái RAM đã vượt cổng đăng nhập sau lỗi ghi");
            require(store.registeredUsers() == 0, "Kho lỗi vẫn giữ dữ liệu nhạy cảm trong RAM");
        } finally {
            Files.deleteIfExists(blockingTempDirectory);
            deleteTestFiles(usersFile, masterKeyFile);
        }
    }

    private static void verifyLogoutCannotRestorePersonalKey(Path project) throws Exception {
        Path usersFile = project.resolve("data/test-logout-race-users.enc");
        Path masterKeyFile = project.resolve("secrets/test-logout-race-master.key");
        deleteTestFiles(usersFile, masterKeyFile);
        try {
            App.UserStore store = new App.UserStore(usersFile, masterKeyFile);
            require(store.authorize(888, "auth-version"), "Không tạo được phiên test race");
            App.UsagePolicy policy = new App.UsagePolicy(3, 0);
            App.QuotaDecision first = store.acquireQuota(
                    888, App.ApiMode.SHARED, policy, 2);
            require(first.allowed(), "Không đặt được quota trước khi đăng xuất");
            require(store.logout(888), "Không đăng xuất được phiên test race");
            require(!store.setPersonalApiKey(888, PERSONAL_KEY, "auth-version"),
                    "Worker cũ đã tạo lại profile sau đăng xuất");
            require(store.registeredUsers() == 0 && store.personalApiUsers() == 0,
                    "Đăng xuất vẫn để lại profile hoặc API key");

            require(store.authorize(888, "auth-version"),
                    "Không đăng nhập lại được sau logout");
            require(store.usage(888, App.ApiMode.SHARED, policy).used() == 1,
                    "Đăng xuất đã xóa quota và cho phép lách hạn mức");
            App.QuotaDecision second = store.acquireQuota(
                    888, App.ApiMode.SHARED, policy, 2);
            require(second.allowed(), "Không đặt được quota thứ hai");
            require(store.logout(888), "Không đăng xuất được lần hai");
            store.refundQuota(888, App.ApiMode.SHARED, second.reservedAtMillis());

            require(store.authorize(888, "auth-version"),
                    "Không đăng nhập lại được để kiểm tra refund");
            App.QuotaDecision afterRefund = store.acquireQuota(
                    888, App.ApiMode.SHARED, policy, 2);
            require(afterRefund.allowed(),
                    "Refund sau logout không trả lại slot quota chung");
            require(store.logout(888), "Không đăng xuất được sau test refund");
            require(store.registeredUsers() == 0 && store.personalApiUsers() == 0,
                    "Phiên test logout cuối không sạch");
        } finally {
            deleteTestFiles(usersFile, masterKeyFile);
        }
    }

    private static void verifyLegacyQuotaMigration(Path project) throws Exception {
        Path usersFile = project.resolve("data/test-v1-migration-users.enc");
        Path masterKeyFile = project.resolve("secrets/test-v1-migration-master.key");
        Path legacyBackup = usersFile.resolveSibling(usersFile.getFileName() + ".v1.bak");
        deleteTestFiles(usersFile, masterKeyFile, legacyBackup);
        long now = 1_800_000_000_000L;
        String authVersion = "legacy-auth";
        String apiKey = "legacy-personal-key-abcdefghijklmnopqrstuvwxyz";
        byte[] key = new byte[32];
        byte[] iv = new byte[12];
        for (int index = 0; index < key.length; index++) key[index] = (byte) (index + 1);
        for (int index = 0; index < iv.length; index++) iv[index] = (byte) (index + 11);
        String plaintext = "global\t2027-01-15\t1\n" +
                "user\t555\t1\t" + authVersion + "\tPERSONAL\t" +
                Base64.getEncoder().encodeToString(apiKey.getBytes(StandardCharsets.UTF_8)) +
                "\t2027-01-15\t1\t2\t" + (now - TimeUnit.HOURS.toMillis(1)) +
                "\t" + (now - TimeUnit.HOURS.toMillis(2)) + "\n";

        Files.createDirectories(usersFile.getParent());
        Files.createDirectories(masterKeyFile.getParent());
        Files.writeString(masterKeyFile, Base64.getEncoder().encodeToString(key),
                StandardCharsets.UTF_8);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"),
                new GCMParameterSpec(128, iv));
        cipher.updateAAD("timgiare-bot-users-v1".getBytes(StandardCharsets.UTF_8));
        byte[] ciphertext = cipher.doFinal(plaintext.getBytes(StandardCharsets.UTF_8));
        byte[] packet = new byte[iv.length + ciphertext.length];
        System.arraycopy(iv, 0, packet, 0, iv.length);
        System.arraycopy(ciphertext, 0, packet, iv.length, ciphertext.length);
        Files.writeString(usersFile, "v1:" + Base64.getEncoder().encodeToString(packet),
                StandardCharsets.UTF_8);

        try {
            AtomicLong clock = new AtomicLong(now);
            App.UserStore migrated = new App.UserStore(usersFile, masterKeyFile, clock::get);
            require(migrated.isReady() && migrated.isAuthorized(555, authVersion),
                    "Migration v1 không giữ được phiên người dùng");
            require(apiKey.equals(migrated.personalApiKey(555)),
                    "Migration v1 làm mất API key riêng");
            require(migrated.usage(555, App.ApiMode.SHARED,
                            new App.UsagePolicy(10, 0)).used() == 1,
                    "Migration v1 làm mất quota API chung");
            require(migrated.usage(555, App.ApiMode.PERSONAL,
                            new App.UsagePolicy(10, 0)).used() == 2,
                    "Migration v1 làm mất quota API riêng");
            require(Files.readString(usersFile, StandardCharsets.UTF_8).startsWith("v2:"),
                    "Migration v1 chưa ghi schema v2");
            require(!Files.exists(legacyBackup),
                    "Backup migration vẫn giữ API key cũ sau khi v2 đã được xác minh");

            App.UserStore restarted = new App.UserStore(usersFile, masterKeyFile, clock::get);
            require(restarted.isReady() && restarted.usage(555, App.ApiMode.PERSONAL,
                            new App.UsagePolicy(10, 0)).used() == 2,
                    "Schema v2 sau migration không đọc lại được");
            require(restarted.clearPersonalApiKey(555)
                            && restarted.personalApiKey(555).isBlank()
                            && !Files.exists(legacyBackup),
                    "Xóa API riêng vẫn để lại key trong backup migration");
        } finally {
            deleteTestFiles(usersFile, masterKeyFile, legacyBackup);
        }
    }

    private static void verifyRolling24HourQuota(Path project) throws Exception {
        Path usersFile = project.resolve("data/test-rolling-quota-users.enc");
        Path masterKeyFile = project.resolve("secrets/test-rolling-quota-master.key");
        deleteTestFiles(usersFile, masterKeyFile);
        long start = 1_800_000_000_000L;
        long oneHour = TimeUnit.HOURS.toMillis(1);
        long oneDay = TimeUnit.DAYS.toMillis(1);
        AtomicLong clock = new AtomicLong(start);
        App.UsagePolicy policy = new App.UsagePolicy(2, 0);

        try {
            App.UserStore store = new App.UserStore(usersFile, masterKeyFile, clock::get);
            require(store.authorize(7777, "auth-version"),
                    "Không tạo được người dùng cho test quota rolling");
            require(store.setMode(7777, App.ApiMode.SHARED, "auth-version"),
                    "Không chọn được API chung cho test quota rolling");

            App.QuotaDecision first = store.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(first.allowed() && first.remaining() == 1,
                    "Lượt đầu của quota rolling không hợp lệ");
            require(first.resetAtMillis() == start + oneDay,
                    "Giờ hoàn lại lượt đầu không đúng 24 giờ");

            clock.addAndGet(oneHour);
            App.QuotaDecision second = store.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(second.allowed() && second.remaining() == 0,
                    "Lượt thứ hai của quota rolling không hợp lệ");
            require(second.resetAtMillis() == start + oneDay,
                    "Quota phải mở lại theo lượt cũ nhất");

            clock.set(start + oneDay - 1);
            App.QuotaDecision exhausted = store.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(exhausted.status() == App.QuotaStatus.USER_DAILY_LIMIT,
                    "Quota chưa chặn trước đủ 24 giờ");
            require(exhausted.resetAtMillis() == start + oneDay,
                    "Thông báo hết quota không trả đúng giờ mở lại");

            App.UserStore restarted = new App.UserStore(usersFile, masterKeyFile, clock::get);
            App.UsageSnapshot restored = restarted.usage(
                    7777, App.ApiMode.SHARED, policy);
            require(restored.used() == 2 && restored.remaining() == 0,
                    "Quota rolling không được giữ sau khi khởi động lại");
            require(restored.resetAtMillis() == start + oneDay,
                    "Giờ mở lại bị thay đổi sau khi khởi động lại");

            clock.set(start + oneDay);
            App.QuotaDecision afterWindow = restarted.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(afterWindow.allowed() && afterWindow.remaining() == 0,
                    "Lượt cũ chưa được hoàn lại đúng mốc 24 giờ");
            require(afterWindow.resetAtMillis() == start + oneHour + oneDay,
                    "Giờ mở lượt kế tiếp không theo timestamp còn lại cũ nhất");

            restarted.refundQuota(7777, App.ApiMode.SHARED,
                    afterWindow.reservedAtMillis());
            App.UsageSnapshot refunded = restarted.usage(
                    7777, App.ApiMode.SHARED, policy);
            require(refunded.used() == 1 && refunded.remaining() == 1,
                    "Hoàn quota không xóa đúng lượt đã đặt chỗ");

            clock.set(start);
            App.QuotaDecision rolledBackClock = restarted.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(rolledBackClock.status() == App.QuotaStatus.CLOCK_UNSYNCED,
                    "Clock lùi chưa khóa quota an toàn");
            require(restarted.usage(7777, App.ApiMode.SHARED, policy).used() == 1,
                    "Clock lùi đã xóa lịch sử quota trong RAM");

            App.UserStore restartedBeforeNtp = new App.UserStore(
                    usersFile, masterKeyFile, clock::get);
            require(restartedBeforeNtp.isReady() && !restartedBeforeNtp.isClockSynchronized(),
                    "Khởi động trước NTP không giữ store ở trạng thái chờ đồng bộ");
            require(restartedBeforeNtp.usage(
                    7777, App.ApiMode.SHARED, policy).used() == 1,
                    "Khởi động trước NTP đã làm mất quota đã lưu");

            clock.set(start + oneDay + oneHour);
            App.QuotaDecision afterNtp = restartedBeforeNtp.acquireQuota(
                    7777, App.ApiMode.SHARED, policy, 10);
            require(afterNtp.allowed() && restartedBeforeNtp.isClockSynchronized(),
                    "Quota không tự hoạt động lại sau khi NTP đồng bộ");

            App.UsagePolicy unlimitedPersonal = new App.UsagePolicy(0, 0);
            for (int attempt = 0; attempt < 5; attempt++) {
                clock.incrementAndGet();
                require(restartedBeforeNtp.acquireQuota(
                                7777, App.ApiMode.PERSONAL, unlimitedPersonal, 10).allowed(),
                        "API riêng không giới hạn nội bộ lại bị chặn");
            }
            App.UsageSnapshot unlimitedUsage = restartedBeforeNtp.usage(
                    7777, App.ApiMode.PERSONAL, unlimitedPersonal);
            require(unlimitedUsage.limit() == 0 && unlimitedUsage.remaining() == -1,
                    "Trạng thái API riêng chưa thể hiện không giới hạn nội bộ");
        } finally {
            deleteTestFiles(usersFile, masterKeyFile);
        }
    }

    private static String sha256Hex(String value) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256")
                .digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder();
        for (byte current : digest) result.append(String.format("%02x", current & 0xff));
        return result.toString();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    @FunctionalInterface
    interface Check {
        boolean ok() throws Exception;
    }

    record GeminiCall(String key, String body) {
    }
}
