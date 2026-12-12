# Summit Notify Me local-first

## Luồng vận hành

- WorkManager giữ lịch kiểm tra khoảng một giờ. Đọc nền dùng WebView và bộ trích xuất hiện có cho mọi mục theo dõi trong danh sách của tài khoản. Những nguồn lâu chưa được thử có ưu tiên cao nhất, kể cả nguồn gặp lỗi. Mỗi lượt xử lý tối đa ba WebView đồng thời và dừng nhận nhóm mới sau khoảng bảy phút để phù hợp với giới hạn của tác vụ Android. Các nguồn còn lại được ưu tiên ở lượt sau.
- SQLite trên thiết bị lưu danh sách, selector, mốc chương/tập và hàng đợi theo Google subject. Phiên đăng nhập hiện hành vẫn được kiểm tra trước khi chạy công việc hoặc đọc dữ liệu. Dữ liệu nằm trong thư mục dành cho tệp không sao lưu của ứng dụng. Khi đăng xuất, tác vụ và thông báo của phiên bị hủy. Đăng nhập lại cùng tài khoản có thể dùng lại dữ liệu trên thiết bị. Tài khoản khác có vùng dữ liệu riêng.
- Lần đầu dùng bản mới với một tài khoản, app tải danh sách hiện có từ `GET /v1/watches`. Có thể làm ngay bằng nút **Đồng bộ danh sách**. Thêm, xóa và đồng bộ thủ công cập nhật cả D1 và danh sách trên thiết bị. Đồng bộ thủ công lấy thay đổi danh sách từ thiết bị khác. Mốc đã thấy trên máy được giữ nếu phản hồi D1 cũ hơn.
- Khi số chương/tập tăng, một giao dịch SQLite cập nhật mốc và tạo mục chờ thông báo lẫn mục chờ đồng bộ. App gọi đường gửi Live Update mặc định đã có, bao gồm Instant Open nếu được bật, trước khi xếp việc đồng bộ. Trình quản lý thông báo Android vẫn quyết định quảng bá thẻ lên thanh trạng thái. ID thông báo ổn định theo mục theo dõi và số phát hành.
- Lượt đọc đã có danh sách trên máy chỉ làm việc với website nguồn. Nếu không phát hiện nội dung mới và hàng đợi đã trống, toàn bộ lượt đó tạo **0 request đến Summit Cloud**. Công việc đồng bộ riêng chỉ gửi các cập nhật còn chờ. Chương cũ, nguồn challenge, lỗi tải và danh sách rỗng chỉ cập nhật kết quả kiểm tra trên máy.
- Khi backend không liên lạc được, Live Update vẫn sử dụng kết quả đọc trên máy nếu website nguồn còn truy cập được. Công việc đồng bộ dùng backoff của WorkManager. Mất kết nối sau khi D1 đã nhận một bản cập nhật có thể dẫn đến gửi lại cùng dữ liệu. Worker giữ mốc cao nhất và ghi tối đa một sự kiện cho cùng lần tiến mốc. Nếu backend từ chối do dữ liệu hoặc allowlist, cập nhật đó được giữ và hiển thị trong Following. Sau khi sửa cấu hình, bấm **Đồng bộ danh sách** để đưa chúng về hàng đợi thử lại.
- Đăng ký ban đầu tiếp tục dùng Google Auth, quy tắc HTTPS, allowlist, AI, vé ký số và xác minh HTML công khai đang có. Việc xác minh này thuộc bước đăng ký. Lượt kiểm tra định kỳ và endpoint đồng bộ chương không dùng AI hay lấy HTML nguồn.

## Cloudflare Worker và D1

Deploy tệp `tools/notify-me-ai/worker.mjs`. Phiên bản trả về ở `GET /` là `0.4.0-local-first`. Mã dùng Worker V0.3.5 bồ gửi làm nền để giữ xử lý nguồn và giao thức cũ trong thời gian cập nhật.

1. Sao lưu hoặc xác nhận D1 Time Travel theo quy trình của bồ. Trên staging, dùng D1 có schema giống production và giữ nguyên tên các binding hiện tại, gồm `DB`, `AI` và `AUTH_LIMIT`. Giữ `GOOGLE_CLIENT_ID`, `BETA_TOKEN` và `ALLOWED_HOSTS` đang sử dụng. Giữ nguyên secret đang ký các phiên hiện hành.
2. D1 đang chạy V0.3.5 không cần migration mới. Endpoint dùng lại `notify_watches_v2`, `notify_events_v2` và bảng phiên Google `summit_sessions`. Với D1 tạo mới, chạy theo thứ tự `tools/notify-me-ai/schema.sql`, `migration-v2.sql`, `migration-unified-auth.sql`. Giữ các bảng, watch ID và tùy chọn schema đang có trên production.
3. Deploy Worker trước app. Xác nhận phiên bản ở `GET /`, xác thực Google, kiểm tra danh sách cũ và thử đăng ký mới trên staging. Sau đó cài app bằng cùng khóa ký của bản đang dùng, đăng nhập và đồng bộ danh sách lần đầu. Dùng **Kiểm tra nền ngay** hoặc **Thử sau 1 phút** để kiểm tra trên thiết bị.
4. Khi thiết bị chạy bản mới đã tải danh sách, tạo thông báo từ một chap mới và đẩy mốc lên D1, đặt `ENABLE_NOTIFY_CRON=false` và xóa Cron Trigger của Summit Notify Me. Có thể chuyển sớm trên staging. Trên production, chờ đến khi các thiết bị còn cần lịch Cron đã nâng cấp hoặc bồ chấp nhận việc chúng mất lịch quét server. Endpoint `/v1/check` và `/v1/events` vẫn hỗ trợ bản cũ trong giai đoạn chuyển tiếp. App local-first không gọi hai endpoint này.
5. Nếu cần quay lại bản cũ, hãy quay app về trước hoặc giữ Worker 0.4.0 cho đến khi tất cả app local-first đã ngừng gửi hàng đợi. Worker cũ thiếu `/v1/sync-release`, nên app mới sẽ giữ dữ liệu chờ để thử lại. Bật lại Cron Trigger nếu cần phục hồi quét server cho app cũ.

### Hợp đồng đồng bộ

`POST /v1/sync-release` dùng bearer token Google Auth của Summit và thân JSON chứa `id`, `label`, `url`. Worker xác minh watch thuộc tài khoản, link cùng origin và đúng loại chương/tập. D1 cập nhật mốc và thêm sự kiện trong cùng batch giao dịch khi số mới cao hơn mốc hiện tại. Chương bằng hoặc thấp hơn được xác nhận để app có thể bỏ mục đã xử lý khỏi hàng đợi. Bản cũ có thể đọc các sự kiện đó qua giao thức tương thích.

## Kiểm tra trên điện thoại

1. Cài APK ký bằng khóa đang dùng, cập nhật Worker và đồng bộ danh sách cũ một lần. Bảo đảm cấp quyền thông báo cho Summit.
2. Dùng trang truyện mẫu có hai phiên bản chap, đăng ký ở chap hiện tại rồi tăng chap trên cùng URL. Tắt truy cập đến **backend Summit** trên môi trường staging hoặc bằng cấu hình mạng giới hạn theo host, vẫn cho điện thoại mở trang truyện. Bấm **Thử sau 1 phút**. Thẻ chap mới cần xuất hiện trên thiết bị, với **Xem ngay** và **Xem sau** như trong bản gốc.
3. Mở lại truy cập backend. Xác nhận D1 lên đúng mốc và chỉ có một sự kiện. Chạy lại với chap cũ để xác nhận app bỏ qua. Sau đó đối chiếu log request của backend khi số chap giữ nguyên và hàng đợi rỗng.
4. Kiểm tra thêm sau khi khởi động lại điện thoại và khi chuyển tài khoản Google. Để đánh giá việc lên thanh trạng thái, đối chiếu với **Test Live Update (DEMO)** và trạng thái quảng bá của hệ thống trên chính thiết bị đó.

Mỗi thiết bị phát hiện độc lập. Nếu hai thiết bị cùng offline và cùng thấy chap mới thì cả hai có thể báo trên thiết bị của mình. D1 chỉ tiến mốc và tạo một sự kiện cho lần cập nhật đó. Giữa thời điểm Android hiển thị thẻ và SQLite đánh dấu đã gửi, tác vụ phục hồi dùng lại cùng ID thông báo. Kiểm thử crash đúng khoảng này trên thiết bị thật chưa thực hiện.
