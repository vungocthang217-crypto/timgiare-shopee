# timgiare.shope - Shopee Price Compare

MVP web so sánh tổng giá dự kiến của sản phẩm Shopee. Dự án chạy bằng Java 17 thuần, không cần Maven hay thư viện ngoài.

## Chạy dự án

Mở Command Prompt tại thư mục dự án và chạy:

```bat
run.bat
```

Sau đó mở `http://localhost:8080`.

Hoặc chạy thủ công:

```bat
javac -encoding UTF-8 -d out src\main\java\vn\pricecompare\App.java
java -cp out vn.pricecompare.App
```

## API hiện có

- `GET /api/health`: kiểm tra máy chủ.
- `GET /api/search?q=tai%20nghe`: tìm sản phẩm, tính tổng và xếp giá tăng dần.
- `POST /api/affiliate-link` với JSON `{"url":"https://shopee.vn/..."}`: làm sạch tracking cũ, ưu tiên tạo link ngắn chính thức bằng Shopee Open API và tự dùng `an_redir` khi API chưa sẵn sàng.
- `GET /api/affiliate/status`: trạng thái Open API đã lọc bí mật, số request thành công/lỗi và chế độ fallback.

Tổng dự kiến được tính theo công thức:

```text
giá sản phẩm + phí vận chuyển - ưu đãi
```

## Trạng thái dữ liệu

Phiên bản này dùng dữ liệu demo trong `DemoShopeeSource`. Không giả vờ đây là giá trực tiếp từ Shopee. Để đưa vào sử dụng thật, thay lớp này bằng nguồn dữ liệu được Shopee cho phép hoặc nguồn dữ liệu của đối tác.

## Lộ trình

1. Kết nối nguồn sản phẩm Shopee được cấp quyền.
2. Chuẩn hóa sản phẩm tương đồng theo thương hiệu, model và phân loại.
3. Bổ sung địa chỉ nhận hàng để ước tính phí vận chuyển.
4. Lưu lịch sử giá và cảnh báo giảm giá.
5. Thêm đăng nhập người dùng của Săn Giá.
6. Khi được Shopee cấp quyền dữ liệu, nối `productOfferV2` để lấy sản phẩm và hoa hồng ước tính thật.

Không thu thập hoặc lưu mật khẩu Shopee. Link thường vẫn hoạt động khi chưa có Affiliate; khi có quyền Affiliate, backend sẽ ưu tiên trả link theo dõi hoa hồng.

## Telegram bot và container Armbian

Dự án chạy Telegram bot công khai bằng long polling. TV box chỉ cần truy cập Internet ra ngoài; không cần tên miền, HTTPS công khai hay mở cổng cho Telegram. Mỗi người dùng đăng nhập bằng mật khẩu chung, sau đó chọn một trong hai chế độ AI:

- **API chung** (`/api_chung`): dùng Gemini API của chủ bot. Mỗi người có trần 100 câu trong cửa sổ trượt 24 giờ và cách nhau 15 giây; đồng thời tất cả người dùng cùng chia sẻ một kho chung 100 câu/24 giờ. Hạn mức nào hết trước sẽ chặn lượt tiếp theo.
- **API riêng**: người dùng thêm Gemini API key của họ bằng `/cap_nhat_api`, sau đó chọn `/api_rieng`. Mặc định `PERSONAL_GEMINI_DAILY_LIMIT=0`, nghĩa là bot không giới hạn số lượt nội bộ theo ngày nhưng vẫn cách hai câu ít nhất 5 giây. Người dùng gọi tới khi hết quota Gemini của chính key đó; nếu Gemini trả `429`, bot dừng và không chuyển sang API chung.

Với chế độ có giới hạn lớn hơn `0`, quota không đặt lại đồng loạt lúc 00:00. Mỗi lượt được hoàn lại đúng 24 giờ sau thời điểm đã dùng. `/skill` hiển thị quota cá nhân API chung, kho API chung toàn bot, lượt còn lại và thời điểm mở lại theo múi giờ Việt Nam. API riêng cấu hình `0` được hiển thị là không giới hạn lượt nội bộ.

Sau khi chọn chế độ, người dùng chỉ cần gõ câu hỏi như đang nhắn tin bình thường; không bắt buộc thêm `/ai`. Bot giữ ngữ cảnh ngắn trong RAM để hội thoại tự nhiên hơn. `/reset` xóa ngữ cảnh đó. Link Shopee luôn được nhận diện và xử lý cục bộ để tạo link Affiliate, không gửi nội dung link tới Gemini.

Luồng sử dụng trên Telegram:

1. Mở chat riêng với bot và gửi `/start`.
2. Gửi mật khẩu truy cập đã được quản trị viên cung cấp. Bot cố gắng xóa tin chứa mật khẩu ngay sau khi đọc.
3. Bấm `/skill` để xem rõ đang dùng API của ai, lượt còn lại và giờ mở lại, rồi chọn `/api_chung`, `/api_rieng`, `/cap_nhat_api` hoặc `/xoa_api` ngay trong mục này.
4. Gõ câu hỏi trực tiếp, gửi link Shopee để nhận link Affiliate, hoặc dùng `/tim_gia_re tên sản phẩm`.

`/tim_gia_re` tạo link tìm kiếm Shopee đã gắn Affiliate và yêu cầu Shopee sắp giá thấp → cao. Nếu không nhập tên ngay sau lệnh, bot sẽ hỏi ở tin nhắn kế tiếp; dùng `/huy` để hủy. Dự án không có Shopee API nên không đọc hoặc cam kết sản phẩm rẻ nhất theo tổng tiền thanh toán. Giá cuối còn phụ thuộc shop, phân loại, voucher và phí vận chuyển; cần kiểm tra uy tín shop và tổng tiền trước khi mua.

Các lệnh chính gồm `/skill`, `/tim_gia_re`, `/trang_thai`, `/dang_xuat`, `/reset`, `/help` và `/id`. `/che_do` cũ vẫn là bí danh của `/skill` để tương thích. Hệ thống lệnh và phản hồi đều bằng tiếng Việt.

Cấu hình chính trong `.env`:

- `SHOPEE_AFFILIATE_APP_ID`: AppID trong trang **API của tôi**; không dùng Affiliate ID để thay thế nếu cổng Shopee chưa cấp AppID.
- `SHOPEE_AFFILIATE_API_KEY`: API key bí mật (tài liệu xác thực gọi là `Secret`); chỉ lưu phía backend.
- `SHOPEE_AFFILIATE_API_URL`: giữ mặc định `https://open-api.affiliate.shopee.vn/graphql`.
- `TELEGRAM_BOT_TOKEN`: token do `@BotFather` cấp.
- `BOT_ACCESS_PASSWORD_SHA256`: SHA-256 dạng 64 ký tự hex của mật khẩu truy cập; không lưu mật khẩu thô.
- `BOT_ADMIN_USER_IDS`: Telegram **user ID** được bỏ qua bước nhập mật khẩu, nhiều ID cách nhau bằng dấu phẩy; có thể để trống.
- `GEMINI_API_KEY`: API chung của chủ bot; có thể để trống nếu chỉ cho phép người dùng dùng API riêng.
- `GEMINI_MODEL`: model Gemini, mặc định `gemini-3.5-flash`.
- `BOT_USERS_FILE`: dữ liệu đăng nhập, chế độ, quota và API riêng đã mã hóa; mặc định `/app/data/bot-users.enc`.
- `BOT_MASTER_KEY_FILE`: khóa AES chính tách biệt; mặc định `/app/secrets/bot-master.key`.
- `SHARED_GEMINI_DAILY_LIMIT`, `SHARED_GEMINI_MIN_INTERVAL_SECONDS`, `SHARED_GEMINI_GLOBAL_DAILY_LIMIT`: hạn mức API chung trong cửa sổ trượt 24 giờ; mặc định lần lượt là 100 lượt/người, 15 giây/lượt và một kho chung 100 lượt/toàn bot.
- `PERSONAL_GEMINI_DAILY_LIMIT`, `PERSONAL_GEMINI_MIN_INTERVAL_SECONDS`: mặc định lần lượt là `0` và 5 giây/lượt. Giá trị `0` nghĩa là không giới hạn số lượt nội bộ; nó không tắt giới hạn tốc độ hoặc quota Gemini của key.
- `GET /api/telegram/status`: kiểm tra trạng thái bot mà không làm lộ token/API key.

Tên biến `*_DAILY_LIMIT` được giữ để tương thích cấu hình cũ; chữ “daily” ở đây có nghĩa là 24 giờ trượt tính từ từng lượt, không phải ngày lịch.

Tạo giá trị băm trên Armbian, rồi chỉ chép phần 64 ký tự đầu vào `.env`:

```sh
printf %s 'MAT_KHAU_CUA_BAN' | sha256sum
```

Thay mật khẩu/bản băm sẽ làm các phiên cũ phải đăng nhập lại. Không ghi mật khẩu, bản băm thật, Telegram token hoặc Gemini key vào source code, `compose.yaml`, Docker image, Git hay gói ZIP.

Tạo API key mới theo [hướng dẫn Gemini API chính thức](https://ai.google.dev/gemini-api/docs/api-key). API key riêng chỉ được nhận trong chat riêng, được kiểm tra trước khi lưu và được mã hóa trên đĩa. Bot cố gắng xóa tin nhắn chứa key, nhưng Telegram vẫn là bên trung gian truyền tin; không gửi key trong nhóm. Dùng `/xoa_api` hoặc `/dang_xuat` để xóa key đã lưu. `/dang_xuat` xóa key, chế độ và phiên đăng nhập nhưng cố ý giữ dấu vết quota tối đa 24 giờ để không thể đăng xuất/đăng nhập nhằm đặt lại hạn mức.

Quota phụ thuộc đồng hồ hệ thống. Trường `clockSynchronized` tại `GET /api/telegram/status` phải là `true`. Nếu giờ Armbian bị chỉnh lùi đáng kể, bot tạm khóa gọi AI để bảo toàn quota; hãy bật NTP và chờ đồng hồ đồng bộ rồi thử lại. Việc tạo link Affiliate không dùng quota AI.

Hai thư mục `data/` và `secrets/` là volume bền vững. Cần sao lưu chúng cùng nhau để khôi phục; mất `bot-master.key` thì dữ liệu mã hóa cũ không thể đọc lại. Tuyệt đối không chia sẻ hoặc đóng gói thư mục `secrets/`.

Dockerfile và `compose.yaml` đã được chuẩn bị cho Java 17. Xem [ARMBIAN-TELEGRAM.md](ARMBIAN-TELEGRAM.md) để triển khai trên TV box S905X chạy Armbian ARM64.

### Chạy từ GitHub trên Ubuntu/Armbian

Sau khi đã cài Git, Docker Engine và Docker Compose plugin, chạy:

```sh
sudo timedatectl set-ntp true
git clone https://github.com/vungocthang217-crypto/timgiare-shopee.git
cd timgiare-shopee
sh scripts/check-armbian-device.sh
cp .env.example .env
nano .env
chmod 600 .env
sh scripts/deploy-armbian.sh
```

Điền token/API key mới và bản băm mật khẩu vào `.env`; không đưa mật khẩu thô vào file. Kiểm tra sau khi chạy:

```sh
docker compose ps
curl http://127.0.0.1:8080/api/health
curl http://127.0.0.1:8080/api/telegram/status
```

Trong lúc chưa có quyền truy cập dữ liệu, giao diện cung cấp nút **Xem kết quả thật trên Shopee** cho từng từ khóa và luôn gắn nhãn rõ dữ liệu so sánh demo.

## Affiliate và link ngắn Shopee Open API

Dự án đã được gắn Affiliate ID dự phòng `17331370024`. Mỗi link web có Sub ID dạng `timgiare-<click-id>-web-compare-v1`; link do Telegram bot tạo dùng nguồn `telegram-bot`. Dự án không nhận hoặc lưu mật khẩu, OTP hay cookie Shopee.

Khi có đủ `SHOPEE_AFFILIATE_APP_ID` và `SHOPEE_AFFILIATE_API_KEY`, backend ký request và gọi mutation `generateShortLink`. Kết quả hợp lệ là link ngắn do Shopee cấp, ví dụ `https://s.shopee.vn/3g24ZYB1Al`; **Công cụ Affiliate** trên web và Telegram sẽ dùng link này để chia sẻ. Các card dữ liệu demo và nút tìm kiếm vẫn dùng link `an_redir` để tránh tốn quota API. API key không được đưa xuống JavaScript, trả về JSON hay ghi vào log.

Nếu chưa được Shopee cấp quyền, thiếu một trong hai thông tin, API trả lỗi GraphQL/HTTP, timeout hoặc trả tên miền không hợp lệ, hệ thống không tự bịa mã ngắn. Nó tự quay về link Affiliate đầy đủ:

```text
https://s.shopee.vn/an_redir?origin_link=...&affiliate_id=...&sub_id=...
```

Ảnh tài khoản có `AppID: --` và `API key: --` nghĩa là chưa thể gọi thật. Xem được tài liệu API không đồng nghĩa đã có quyền; cần bấm **liên hệ với chúng tôi/Apply** trong cổng Affiliate và chờ Shopee duyệt. AppID của Open API không được suy đoán từ Affiliate ID `17331370024`.

Shopee hiện ghi giới hạn 8.000 request/giờ. Endpoint web dùng POST JSON, giới hạn 15 lần/phút mỗi IP và 60 lần/phút toàn web; đồng thời chỉ cho tối đa 1 request Open API và 1 request giải mã link ngắn chạy cùng lúc. Khi chạy Cloudflare Tunnel cục bộ, ứng dụng chỉ tin `CF-Connecting-IP` nếu kết nối trực tiếp đến từ loopback; người truy cập trực tiếp từ Internet không thể giả header này để né hạn mức. Open API còn được tự ghìm ở mức tối đa khoảng 7.200 request/giờ. Ứng dụng không retry mutation tự động; khi Open API bận, gặp giới hạn hoặc lỗi, nó trả link dài ngay để không làm gián đoạn. Chữ ký dùng Unix time theo giây, vì vậy Armbian phải bật NTP. Xem lỗi an toàn bằng `GET /api/affiliate/status`; `configured` chỉ nói đã điền cấu hình, còn `hasSucceeded` mới xác nhận đã từng tạo link ngắn thành công. Phản hồi này không chứa AppID hoặc API key.

Kiểm tra tích hợp Telegram + Gemini bằng máy chủ giả lập cục bộ, không cần token/API key thật:

```bat
javac -encoding UTF-8 -d out src\main\java\vn\pricecompare\App.java
javac -encoding UTF-8 -cp out -d out src\test\java\vn\pricecompare\ShopeeAffiliateClientTest.java
java -cp out vn.pricecompare.ShopeeAffiliateClientTest
javac -encoding UTF-8 -cp out -d out src\test\java\vn\pricecompare\TelegramIntegrationTest.java
java -cp out vn.pricecompare.TelegramIntegrationTest
```

Tại mục **Công cụ Affiliate**, dán link thuộc `shopee.vn`, `shope.ee` hoặc `vn.shp.ee` rồi nhấn **Tạo link**. Backend Java kiểm tra tên miền, mã hóa link gốc và tạo link mới. Có thể sao chép link kết quả để chia sẻ hoặc mở thử để xác nhận nó chuyển về đúng sản phẩm. Link đã có cùng Affiliate ID sẽ không bị bọc thêm lần nữa; link có Affiliate ID khác sẽ bị từ chối.

Với link chia sẻ mờ như `s.shopee.vn/<mã>`, `shope.ee/<mã>` hoặc `vn.shp.ee/...`, backend mở tối đa 5 bước chuyển hướng, chỉ chấp nhận HTTPS trên tên miền Shopee rồi lấy URL `shopee.vn` cuối. Cách này loại tracking Affiliate cũ trước khi tạo link mới. Nếu không xác minh được trang đích, hệ thống yêu cầu người dùng mở link và sao chép URL đầy đủ thay vì bọc hai lớp rồi tuyên bố sai về hoa hồng.

Chi tiết chính thức: [Authentication](https://affiliate.shopee.vn/open_api/document?type=authentication) và [Get Short Link](https://affiliate.shopee.vn/open_api/list?type=short_link).

Backend loại bỏ các tham số tracking cũ như `mmp_pid`, `uls_trackid` và `utm_*` trước khi tạo link mới. `sub_id` được tạo theo cấu trúc 5 phần: `sub-publisher-click-id-referral-source-custom1-custom2`, ví dụ `timgiare-a1b2c3d4-web-compare-v1`.
