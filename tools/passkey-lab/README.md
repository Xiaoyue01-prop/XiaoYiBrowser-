# Summit Passkey Lab

Bản thử dùng Android 16 trở lên, AndroidX Credentials 1.6.0. Mở Worker summit-passkey, vào Edit code và thay Hello World bằng nội dung summit-passkey-worker.txt. Deploy rồi kiểm tra đường dẫn /.well-known/assetlinks.json trả JSON chứa com.example.webedge.passkeylab.

Cài cùng APK thử trên hai máy. Trên máy A, tạo Passkey thử lưu trong Google Password Manager, chọn đúng tên đó khi mã hóa. Thử mở mã mẫu ngay trên A. Chuyển riêng chuỗi S1- sang B. Chờ đồng bộ Passkey, cho A ngoại tuyến, dán mã trên B và chọn bước 3 với cùng Passkey. Ghi lại thông báo, loại thiết bị và phiên bản Android. Không cần gửi mã mẫu.

Kết quả ĐẠT xác nhận mở được mẫu với PRF tương ứng. Ứng dụng chỉ thử thao tác cục bộ với dữ liệu cố định. Chưa thực hiện xác thực tài khoản trên máy chủ hay đồng bộ với Drive. Dùng credential thử riêng. Sau khi thử xong, xóa Passkey thử trong trình quản lý mật khẩu và gỡ liên kết với chứng thư thử trước khi dùng tên miền cho sản phẩm.

## Ký cố định cho Lab

Chủ repo chạy một lần `bash tools/passkey-lab/setup-key.sh` trên máy cá nhân có GitHub CLI đã đăng nhập, JDK và OpenSSL. Khóa thử ở ~/.summit-passkey-lab cần sao lưu riêng. Script dừng nếu phát hiện secret có sẵn. Nếu chỉ có SUMMIT_LAB_PASSWORD do upload gián đoạn, xác minh mật khẩu thuộc khóa vừa tạo rồi chạy riêng lệnh gửi SUMMIT_LAB_KEYSTORE_B64 từ cùng thư mục khóa. Giữ khóa Lab riêng với Summit chính.

Build bằng JDK 17+, Gradle 9.7 và SDK 37. Bước ký yêu cầu hai Actions secrets SUMMIT_LAB_KEYSTORE_B64 và SUMMIT_LAB_PASSWORD. Thiếu khóa hoặc sai mật khẩu sẽ dừng. Khi chuyển từ bản ký tạm, gỡ riêng Lab cũ, cài Lab mới và cập nhật Worker một lần. Các bản dùng cùng khóa có thể cài cập nhật. Khi lỗi, ghi lại bước và tên lỗi DOM hiện trên màn hình.
