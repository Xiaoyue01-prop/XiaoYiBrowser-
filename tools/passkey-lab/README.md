# Summit Passkey Lab

Bản thử dùng Android 16 trở lên, AndroidX Credentials 1.6.0. Mở Worker summit-passkey, vào Edit code và thay Hello World bằng nội dung summit-passkey-worker.txt. Deploy rồi kiểm tra đường dẫn /.well-known/assetlinks.json trả JSON chứa com.example.webedge.passkeylab.

Cài cùng APK thử trên hai máy. Trên máy A, tạo Passkey thử lưu trong Google Password Manager, chọn đúng tên đó khi mã hóa. Thử mở mã mẫu ngay trên A. Chuyển riêng chuỗi S1- sang B. Chờ đồng bộ Passkey, cho A ngoại tuyến, dán mã trên B và chọn bước 3 với cùng Passkey. Ghi lại thông báo, loại thiết bị và phiên bản Android. Không cần gửi mã mẫu.

Kết quả ĐẠT xác nhận mở được mẫu với PRF tương ứng. Ứng dụng chỉ thử thao tác cục bộ với dữ liệu cố định. Chưa thực hiện xác thực tài khoản trên máy chủ hay đồng bộ với Drive. Dùng credential thử riêng. Sau khi thử xong, xóa Passkey thử trong trình quản lý mật khẩu và gỡ liên kết với chứng thư thử trước khi dùng tên miền cho sản phẩm.

Build bằng JDK 17+, Gradle 9.7 và Android SDK 37. Bản build lại cần ký riêng rồi thay fingerprint bằng SHA-256 của chứng thư mới. Worker kèm theo chỉ liên kết APK thử đã phát hành trong gói này.
Mỗi build ký bằng khóa thử mới. Dùng APK và Worker cùng artifact trên hai máy. Nếu Android báo xung đột chữ ký khi đổi build, gỡ riêng Summit Passkey Lab trước khi cài lại.
