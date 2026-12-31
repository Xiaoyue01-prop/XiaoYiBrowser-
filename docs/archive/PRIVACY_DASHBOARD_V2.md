# Summit — Privacy Dashboard V2

Nền tảng là Summit Elastic Scroll Physics V1.

- Bảo mật hiển thị tên thương mại khi có thông tin từ hãng, dự phòng bằng model. Phiên bản phần mềm dùng phiên bản có trong firmware hoặc Android thực tế. WebView lấy từ gói hiện hành. Đã ẩn hai dòng trạng thái khóa API.
- Quyền website liệt kê origin hiện tại và toàn bộ origin đã lưu. Chạm thẻ để đổi độc lập Máy ảnh, Microphone và Vị trí bằng SegmentedControl trong submenu kính của sheet. Lưu ngay và loại bỏ bản ghi khi cả ba trở về Hỏi lại. Phiên riêng tư chỉ hỏi từng lần, không hiển thị kho thường.
- Kho quyền dùng RecordCipher AES-256-GCM và khóa dữ liệu riêng được bọc bằng SecurityEnvelope với Android Keystore. Chuyển đổi trong một giao dịch SharedPreferences sau khi kiểm tra giải mã. Media cũ được phép chuyển về Hỏi lại, bị chặn chuyển thành chặn cả hai. Bảo toàn vị trí hợp lệ. Các subdomain, giao thức và cổng khác nhau có quyền riêng.
- WebView nhận phần giao giữa tài nguyên yêu cầu, quyết định website và quyền Android. Thay đổi quyền vô hiệu hóa kết quả cũ đang chờ trong phiên thường. Khi thu hồi vị trí, Summit yêu cầu WebView xóa quyền đã nhớ. API không bảo đảm dừng luồng camera, micro hoặc theo dõi vị trí đang hoạt động. Tải lại hoặc đóng trang nếu cần.

## Kiểm tra

Chạy Gradle với :app:testDebugUnitTest và :app:assembleDebug. Chạy python3 -B -m unittest discover -s security-eval -p '*Test.py' và bash security-eval/run.sh.

Bộ thử riêng tools/privacy-dashboard/PrivacyDashboardTest.java dùng Robolectric 4.16.1, API 36 và JUnit 4 trên classpath debug. Có thể chạy trong bản sao dự án bằng cách chép file vào app/src/test/java/com/example/webedge, thêm testImplementation("org.robolectric:robolectric:4.16.1") và chạy :app:testDebugUnitTest --tests com.example.webedge.PrivacyDashboardTest. Không thêm dependency vào bản phát hành.

Các ca thử dùng khóa AES kiểm thử, GeolocationPermissions giả lập và PermissionRequest mô phỏng. Cần thiết bị thật để xác minh StrongBox/Keystore, thông tin OEM, WebView thực, cảm biến và hình ảnh kính trên GPU.
