# Triển khai timgiare.shope và Telegram bot trên Armbian

Telegram bot chạy bằng **long polling**: container chủ động kết nối ra Telegram. Không cần tên miền, chứng chỉ HTTPS, tunnel hay chuyển tiếp cổng từ Internet vào TV box.

## 1. Kiểm tra TV box S905X

- Khởi động thử Armbian từ thẻ SD/USB trước khi cài vào bộ nhớ trong.
- Device tree/DTB phải đúng bo mạch TV box; không chọn DTB chỉ dựa vào tên chip S905X.
- Container hiện tại cần Armbian 64-bit với kiến trúc `aarch64` hoặc `arm64`.
- Cần Docker Engine, Docker Compose plugin và kết nối Internet ra `api.telegram.org` qua HTTPS (cổng 443).

Tải dự án từ GitHub vào box, sau đó chạy:

```sh
git clone https://github.com/vungocthang217-crypto/timgiare-shopee.git
cd timgiare-shopee
sh scripts/check-armbian-device.sh
```

Chỉ tiếp tục nếu mục kiến trúc hiển thị `aarch64` hoặc `arm64`.

## 2. Cấu hình bot công khai

Tạo bot với `@BotFather`, lấy token mới rồi tạo file cấu hình:

```sh
cp .env.example .env
nano .env
chmod 600 .env
```

Không lưu mật khẩu truy cập dạng thô. Tạo SHA-256 và chép 64 ký tự hex kết quả vào `BOT_ACCESS_PASSWORD_SHA256`:

```sh
printf %s 'MAT_KHAU_CUA_BAN' | sha256sum
```

Cấu hình tối thiểu:

```dotenv
APP_PORT=8080
TELEGRAM_BOT_TOKEN=replace-with-token-from-botfather
BOT_ACCESS_PASSWORD_SHA256=replace-with-64-character-sha256-hex
BOT_ADMIN_USER_IDS=

SHOPEE_AFFILIATE_APP_ID=
SHOPEE_AFFILIATE_API_KEY=
SHOPEE_AFFILIATE_API_URL=https://open-api.affiliate.shopee.vn/graphql

GEMINI_API_KEY=
GEMINI_MODEL=gemini-3.5-flash

BOT_USERS_FILE=/app/data/bot-users.enc
BOT_MASTER_KEY_FILE=/app/secrets/bot-master.key

SHARED_GEMINI_DAILY_LIMIT=100
SHARED_GEMINI_MIN_INTERVAL_SECONDS=15
SHARED_GEMINI_GLOBAL_DAILY_LIMIT=100
PERSONAL_GEMINI_DAILY_LIMIT=0
PERSONAL_GEMINI_MIN_INTERVAL_SECONDS=5
```

`BOT_ADMIN_USER_IDS` là Telegram user ID của quản trị viên được bỏ qua bước nhập mật khẩu, không phải ID nhóm. Có thể để trống; nếu có nhiều ID thì ngăn cách bằng dấu phẩy. Không dùng danh sách Chat ID làm hàng rào truy cập nữa: mọi người có thể mở bot, nhưng phải đăng nhập đúng mật khẩu.

`GEMINI_API_KEY` là API chung của chủ bot. Để trống thì bot vẫn tạo link Affiliate và người dùng vẫn có thể chọn API riêng; chỉ chế độ API chung không trả lời AI. Tạo key theo [hướng dẫn Gemini API chính thức](https://ai.google.dev/gemini-api/docs/api-key).

Hai biến Shopee chỉ được điền khi trang **API của tôi** đã hiện AppID và API key thật. Nếu trang vẫn hiện `--`, cứ để trống: bot dùng link Affiliate đầy đủ `an_redir` và tự chuyển sang link `s.shopee.vn/<mã>` sau khi được cấp quyền rồi cấu hình lại. AppID Open API không được tự thay bằng Affiliate ID; API key/Secret chỉ nằm trong `.env`, không gửi qua chat. Đồng hồ phải bật NTP vì chữ ký dùng Unix time theo giây. Shopee hiện ghi giới hạn 8.000 request/giờ; khi API lỗi hoặc hết hạn mức, ứng dụng không retry mà trả link dài. Web còn giới hạn 15 lượt/phút mỗi IP và 60 lượt/phút toàn hệ thống để chống spam; `CF-Connecting-IP` chỉ được tin khi Cloudflare Tunnel kết nối vào app qua loopback.

Hai nhóm hạn mức mặc định:

- API chung: mỗi người có trần 100 câu trong cửa sổ trượt 24 giờ và cách nhau 15 giây; toàn bộ người dùng cùng chia sẻ một kho chung 100 câu/24 giờ. Hạn mức nào hết trước sẽ chặn lượt tiếp theo.
- API riêng: `0` nghĩa là bot không giới hạn số lượt nội bộ theo ngày, nhưng vẫn cách nhau 5 giây; quota và chi phí Google thuộc tài khoản của người dùng.

Có thể chỉnh các con số trong `.env`. Các tên `*_DAILY_LIMIT` được giữ để tương thích. Với giới hạn lớn hơn `0`, quota không đặt lại lúc 00:00: mỗi lượt được hoàn lại đúng 24 giờ sau khi dùng. `/skill` hiển thị riêng quota cá nhân API chung và kho API chung toàn bot, kèm lượt còn lại cùng giờ mở lại theo giờ Việt Nam. API riêng mặc định `0` sẽ dùng tới quota Gemini của key; khi Gemini trả `429`, bot dừng và không tự dùng API chung thay thế.

## 3. Dữ liệu và bí mật

`compose.yaml` gắn hai volume bền vững:

- `./data:/app/data`: chứa trạng thái người dùng đã mã hóa.
- `./secrets:/app/secrets`: chứa khóa AES chính do ứng dụng tự tạo ở lần chạy đầu.

API key riêng, phiên đăng nhập, chế độ và quota được lưu trong `bot-users.enc`. Khóa giải mã nằm riêng tại `bot-master.key`. Ứng dụng dừng an toàn nếu dữ liệu/khóa bị hỏng hoặc không khớp, thay vì ghi đè dữ liệu cũ. `/dang_xuat` xóa API key, chế độ và phiên đăng nhập nhưng giữ dấu vết quota tối đa 24 giờ để ngăn đặt lại hạn mức bằng cách đăng nhập lại.

Phải sao lưu `data/` và `secrets/` cùng nhau. Mất `bot-master.key` thì không thể đọc lại dữ liệu mã hóa. File sao lưu chứa cả hai thư mục có khả năng giải mã API key riêng, vì vậy phải giữ ngoại tuyến và giới hạn quyền truy cập. Không đưa `.env`, `data/` hoặc `secrets/` vào Git, file ZIP chia sẻ hay Docker image.

Telegram vẫn là bên trung gian khi người dùng gửi mật khẩu/API key. Bot chỉ nhận bí mật trong chat riêng và cố gắng xóa tin nhắn ngay sau khi đọc, nhưng người dùng không nên gửi chúng trong nhóm.

## 4. Chạy container

```sh
sh scripts/deploy-armbian.sh
```

Script sẽ kiểm tra token, bản băm mật khẩu, tạo `data/` và `secrets/`, chỉnh quyền volume rồi build/chạy container.

Kiểm tra web và bot:

```sh
curl http://127.0.0.1:8080/api/health
curl http://127.0.0.1:8080/api/telegram/status
curl http://127.0.0.1:8080/api/affiliate/status
docker compose logs --tail=100 timgiare
```

Kiểm tra đồng hồ/NTP trước khi dùng AI:

```sh
timedatectl status
sudo timedatectl set-ntp true
```

Trong kết quả status của bot, `clockSynchronized` phải là `true`. Nếu đồng hồ Armbian bị lùi đáng kể so với mốc đã lưu, bot tạm khóa gọi AI để bảo toàn quota. Hãy để NTP đồng bộ lại rồi thử tiếp; không xóa `data/` hoặc sửa thời gian thủ công để vượt hạn mức.

Luồng thử trên Telegram:

1. Mở chat riêng với bot và gửi `/start`.
2. Gửi mật khẩu truy cập.
3. Bấm `/skill` để xem đang dùng API của ai, lượt còn lại và giờ mở lại. Chọn `/api_chung`, `/api_rieng`, `/cap_nhat_api` hoặc `/xoa_api` ngay trong mục này.
4. Gõ câu hỏi trực tiếp như hội thoại bình thường; không bắt buộc dùng `/ai`.
5. Gửi link sản phẩm Shopee để nhận link ngắn chính thức; nếu Open API chưa được cấp quyền thì nhận link Affiliate đầy đủ dùng trực tiếp.
6. Gửi `/tim_gia_re chuột không dây` để nhận link tìm kiếm Shopee sắp giá thấp → cao đã gắn Affiliate. Có thể gửi riêng `/tim_gia_re` rồi nhập tên ở tin nhắn kế tiếp; dùng `/huy` để hủy.

Dùng `/skill` để xem và đổi nguồn API, `/trang_thai` để xem quota, `/reset` để xóa ngữ cảnh AI trong RAM và `/dang_xuat` để xóa hồ sơ riêng. `/che_do` cũ vẫn hoạt động như bí danh của `/skill`. Menu lệnh và phản hồi đều bằng tiếng Việt.

`/tim_gia_re` không gọi Shopee API và không đọc giá thanh toán cuối. Lệnh chỉ tạo link tìm kiếm có yêu cầu sắp xếp giá thấp → cao; kết quả thực tế và tổng tiền còn phụ thuộc shop, phân loại, voucher và phí vận chuyển. Hãy kiểm tra uy tín shop và tổng tiền trước khi mua.

## 5. Vận hành

Xem log:

```sh
docker compose logs -f timgiare
```

Khởi động lại:

```sh
docker compose restart timgiare
```

Cập nhật sau khi thay code hoặc cấu hình image:

```sh
sh scripts/deploy-armbian.sh
```

Đổi `BOT_ACCESS_PASSWORD_SHA256` sẽ buộc các phiên cũ đăng nhập lại. Không xóa volume `secrets` khi chỉ cập nhật image.

## 6. Xuất image nén cho ARM64

Nên build trực tiếp trên Armbian ARM64 để image khớp kiến trúc thiết bị:

```sh
sh scripts/export-container.sh
```

Kết quả:

```text
dist/timgiare-shopee-1.1.0.tar.gz
```

Nạp image đã nén:

```sh
gzip -dc dist/timgiare-shopee-1.1.0.tar.gz | docker load
```

File image xuất ra không chứa `.env`, trạng thái người dùng hoặc khóa chính. Phải cấu hình lại các file/volume đó trên thiết bị đích. Không build image x86_64 rồi chép thẳng sang ARM64; nếu build trên máy khác, phải dùng Docker Buildx với `--platform linux/arm64`.
