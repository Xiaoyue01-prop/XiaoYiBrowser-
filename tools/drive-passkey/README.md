# Summit Drive thử nghiệm

Dùng hồ sơ Android và tài khoản Google thử riêng. Không dùng lịch sử thật. Trên từng máy hãy tắt đồng bộ ở Summit cũ. Xuất bản dự phòng trước. Cần Google OAuth cho đúng gói và chứng thư, cùng trình quản lý hỗ trợ PRF. Không gửi mã OAuth, khóa hay dữ liệu cho Worker.

## Cấu hình

Tạo Worker từ chính APK đã ký, bằng Android SDK Build Tools. Chỉ thêm cờ --allow-debug-trial nếu chủ động thử với chứng thư debug trong môi trường thử.

    python3 tools/drive-passkey/worker.py app/build/outputs/apk/release/app-release.apk --build-tools "$ANDROID_HOME/build-tools/37.0.0" > summit-drive-worker.js

Kiểm tra fingerprint với chứng thư phân phối đã biết. Thay Worker tại summit-passkey.cestmalune.workers.dev bằng kết quả sau khi kiểm tra. Tệp mới chỉ cấp get_login_creds cho com.example.webedge, thay thế liên kết Lab. Chờ xác minh Digital Asset Links. Đây là RP thử nghiệm dùng chung với Lab. Trước khi phát hành hãy dùng tên miền riêng lâu dài và chứng thư phát hành được kiểm soát, không tin cậy Lab hoặc debug. Thay RP sẽ cần kế hoạch chuyển khóa trước khi triển khai.

## Thử trên hai máy

1. Máy A vào Tài khoản Google → Mã hóa bằng Passkey, chọn Tiếp tục. Tạo Passkey Summit Drive rồi xác thực để nhận PRF. Chỉ khởi tạo trên một máy. Nếu chưa thành công, dùng Đồng bộ ngay hoặc bật lại đồng bộ. Sau khi chọn bảo vệ, cấu hình máy này không tự quay lại bản rõ khi đăng xuất hoặc tắt đồng bộ.
2. Tạo dấu trang mẫu, bấm Đồng bộ ngay, chờ thành công. Để A ngoại tuyến. Trên B độc lập, đồng bộ Passkey, dùng đúng tài khoản Drive, chọn Mã hóa bằng Passkey. Phải chọn được khóa hiện có, nếu bị yêu cầu tạo mới hãy hủy. Xác minh dấu trang mẫu, thử chiều ngược lại. Thử hủy rồi xác minh không có tải lên.
3. Chỉ các bản mới của lịch sử và dấu trang được mã hóa. Không xóa hay cập nhật summit-sync-v1.json khi dùng v2. Máy cũ vẫn có thể ghi bản rõ. Không có khôi phục nếu mất Passkey, chống phát lại phiên bản cũ hoặc xử lý tự động hai lần khởi tạo đồng thời khác khóa. Không bật mặc định trước khi xử lý các giới hạn này.

## Định dạng thử S2

Tệp summit-sync-v2.s2 chứa S2.id.salt.iv.ciphertextAndTag (Base64URL không padding cho từng trường nhị phân). ID Passkey và salt ngẫu nhiên 32 byte công khai. PRF nhận SHA-256 của ngữ cảnh có phiên bản, ID, salt và Google subject đã đối chiếu token. Dùng trực tiếp 32 byte PRF dành riêng cho mục đích này với AES-256-GCM, IV ngẫu nhiên 12 byte mỗi bản, tag 128 bit và cùng ngữ cảnh làm AAD. Không lưu kết quả PRF dạng rõ. Bản tự đồng bộ bọc khóa S2 bằng Android Keystore trên thiết bị. Drive vẫn thấy kích thước, thời điểm và ID Passkey. Giới hạn JSON gốc 8 MiB. Chỉ hợp nhất sau xác thực GCM và kiểm tra lược đồ.

## Đồng bộ tự động

Khi nâng cấp từ bản thủ công, nhấn Đồng bộ ngay và xác thực một lần. Sau khi thành công, thiết bị lưu bản mã của khóa S2 trong drive_auto, loại khỏi sao lưu và chuyển máy. Khóa bọc Keystore chỉ dùng khi thiết bị đã mở khóa. Dữ liệu xác thực bổ sung ràng buộc bản mã với tài khoản, phiên đăng nhập và đúng kho S2. Đăng xuất xóa bản mã và yêu cầu xóa khóa bọc. Tắt đồng bộ xóa bản mã trên máy. Việc này không xóa Passkey hoặc bản trên Drive.

Ứng dụng có thể mở khóa S2 khi máy đang mở khóa mà không yêu cầu xác thực lại mỗi lần. Trong cửa sổ thường đang hoạt động và không bị khóa, Summit kiểm tra theo chu kỳ 30 phút. Có thay đổi cục bộ thì đồng bộ hai chiều. Nếu chỉ máy khác có thay đổi, nhấn Đồng bộ ngay để lấy về. Không chạy lịch nền khi đóng ứng dụng. Lỗi Keystore sẽ dừng đồng bộ tự động cho đến khi người dùng xác thực lại. Không hạ cấp bản S2 về bản rõ.

## Dùng lại khóa

Sau lần đồng bộ mã hóa thành công, mục Tài khoản Google hiển thị “Đã bảo vệ bằng Passkey”. Những lần sau, nhấn Đồng bộ ngay để dùng lại khóa. Android quyết định phương thức xác minh. Summit chỉ yêu cầu khóa đã liên kết. Nếu hệ thống chỉ hiện USB/NFC, hãy hủy và kiểm tra tài khoản cũng như trạng thái đồng bộ của trình quản lý mật khẩu. Không xóa khóa cũ.

Chỉ xác nhận thiết lập lần đầu khi chưa có khóa. Nếu đã tạo khóa nhưng hủy lần mở đầu tiên, Đồng bộ ngay sẽ dùng thông tin thiết lập dở trên máy này. Khi đã liên kết một khóa, thiếu tệp mã hóa hoặc chọn sai khóa sẽ dừng đồng bộ. Trạng thái bảo vệ không áp dụng cho bản cũ chưa mã hóa.
