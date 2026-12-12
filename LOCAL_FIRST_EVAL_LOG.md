# Nhật ký kiểm thử Notify Me local-first

Ngày 30/11/2026, giờ Việt Nam. Nguồn Android gốc là `Summit-NotifyMe-LiveUpdate-Default.zip` đính kèm. Worker lấy từ `Summit-Worker-V0.3.5.mjs` đính kèm để giữ tính tương thích triển khai.

## Các vòng thực hiện

| Vòng | Kết quả |
|---|---|
| 1 | Triển khai cache, hàng đợi SQLite, kiểm tra local và endpoint đồng bộ. Kotlin 2.4 báo lỗi suy kiểu mảng SQL chứa cả chuỗi và số nguyên. |
| 2 | Khai báo kiểu mảng SQL rõ ràng. Sáu bài kiểm tra local-first qua. Bài DEMO chạy trong sandbox thiếu quyền Android `POST_NOTIFICATIONS` nên DEMO đã trả về trước khi tạo thông báo. |
| 3 | Cấp quyền Android đúng điều kiện cho fixture. Giữ các kiểm tra thẻ DEMO, hai nút và nội dung mẫu. Tất cả test Android qua và build release thành công. |
| 4 | Tách trạng thái chẩn đoán theo phiên và bắt đầu ngân sách Instant Open lúc giao thông báo. Chạy lại thành công 14 test Android, gồm 7 test local-first, và build APK release. Xác nhận DEX giữ constructor của hai Worker Notify Me và Room. |

## Đối chiếu các tiêu chí

| Tiêu chí | Bằng chứng | Môi trường |
|---|---|---|
| 1. Cache sẵn, không có chap mới, 0 request | Bộ đếm transport bằng 0 qua bootstrap, đọc danh sách cũ và hàng đợi trống. Kiểm tra mã xác nhận Worker Android không gọi `/v1/check` hoặc `/v1/events`. | Robolectric và đọc mã |
| 2. Có chap mới, Live Update và đồng bộ | App gửi thẻ có yêu cầu promote và đúng hai nút trước khi gọi transport. Endpoint thực tiến mốc và tạo sự kiện D1. | Robolectric và workerd với D1 cục bộ |
| 3. Backend offline | Transport ném lỗi mạng sau khi thẻ đã được tạo. Hàng đợi còn nguyên khi mở lại SQLite. | Robolectric, mô phỏng lỗi mạng |
| 4. Backend trở lại | Lần gửi kế tiếp rút mục chờ ra khỏi hàng đợi. Workerd nhận gửi lại cùng mốc mà không thêm sự kiện. | Robolectric và workerd |
| 5. Chống trùng | Chạy lại cùng chap giữ một thông báo. Gửi đồng thời 9, 11, 10, 11 giữ mốc 11 và chỉ một sự kiện cho chap 11. | Robolectric và workerd |
| 6. Không cập nhật lùi | Đọc chap 9 với mốc 10 không tạo hàng chờ. Đồng bộ số nhỏ hơn hoặc bằng không làm lùi D1. | Robolectric và workerd |
| 7. Challenge hoặc lỗi đọc | Đầu ra challenge, lỗi và sai origin đều không tạo sự kiện. Chạy bộ trích xuất gốc trên DOM mẫu có challenge và danh sách rỗng. | Robolectric và Node với jsdom |
| 8. Khởi động lại | Đóng rồi mở lại tệp SQLite giữ mốc và mục đồng bộ. APK release giữ constructor các Worker để WorkManager khôi phục tác vụ. | Robolectric và kiểm tra DEX |
| 9. Tài khoản cũ | Nhập danh sách qua schema hiện dùng, giữ ID cũ và mốc local cao hơn D1. Các test migration D1 cũ chạy lại thành công. | Robolectric, SQLite và workerd |
| 10. Đăng xuất và đổi tài khoản | Tài khoản thứ hai không thấy danh sách, hàng đợi hoặc trạng thái phiên trước. Đổi lại cùng Google subject giữ dữ liệu. Backend từ chối ghi watch thuộc tài khoản khác. | Robolectric và workerd |
| 11. Nhiều nguồn | Giới hạn thời gian giả lập buộc chia 11 nguồn qua 4 lượt. Mọi nguồn đều được thử đọc kể cả khi gặp challenge. | Robolectric |
| 12. Live Update DEMO | Tệp DEMO và mã tạo thông báo khớp từng byte với ZIP gốc. Test gửi DEMO, xác minh hai nút và lưu đúng mục mẫu. | So sánh ZIP và Robolectric |

## Chạy lại

    gradle :app:assembleRelease :app:testDebugUnitTest
    gradle -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest

    node tools/notify-me-ai/auth-test.mjs
    node tools/notify-me-ai/test.mjs
    node tools/notify-me-ai/extractor-test.mjs
    npm install --prefix /tmp/summit-workerd-eval --no-audit --no-fund miniflare@4.20260730.0
    NODE_PATH=/tmp/summit-workerd-eval/node_modules node tools/notify-me-ai/workerd-test.mjs

    bash security-eval/run.sh
    python3 security-eval/PhaseOnePolicyTest.py
    python3 security-eval/PhaseTwoAPolicyTest.py

Gradle 9.7.0, Android SDK 37.0 và JDK 17 được dùng để build. Test Robolectric API 36 cần Java 21. Khi Gradle chạy bằng JDK 17, truyền thêm `-DnotifyLocalTestJava=/đường/dẫn/jdk21/bin/java` ở lệnh có init script. Các bài kiểm tra Worker chạy với Node 24 trong workspace.

Các bộ kiểm tra hiện có đã qua 12 nhóm Google Auth, 18 nhóm Worker tương thích, 3 nhóm trích xuất ban đầu và các kiểm tra bảo mật trong lệnh trên. Miniflare dùng workerd, D1 và HTMLRewriter cục bộ, với Google, website nguồn và AI fixture.

## Các phần cần kiểm tra trên điện thoại thật

Build và test cục bộ không đo việc Android/OEM thực sự hiện thẻ Live Update trên thanh trạng thái, thời điểm WorkManager đánh thức thiết bị đang ngủ, cách WebView của máy xử lý trang cụ thể hoặc trạng thái sau một lần khởi động lại điện thoại thật. Chưa chạy thử với Cloudflare production hay một buổi mất mạng thật giữa thiết bị và backend. Xem kịch bản kiểm tra thiết bị và trình tự triển khai trong `NOTIFY_ME_LOCAL_FIRST.md`.
