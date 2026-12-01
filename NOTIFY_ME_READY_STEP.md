# Notify Me — bước "Đã tải xong" (hai lần bấm)

Lý do đổi: khi Xem ngay mở NotifyReleaseOpenActivity, app của Summit có cửa sổ trên màn hình nên Android ẩn chip Live Update của chính app đó (thông báo trong shade vẫn còn). Vì vậy giai đoạn chuẩn bị không còn dùng cửa sổ nào.

Luồng mới
1. Thông báo chương mới như cũ. Xem ngay và bấm vào thẻ là broadcast PREPARE (không mở Activity).
2. NotifyReleaseActionReceiver dùng goAsync, gọi NotifyReleaseDelivery.prepareAfterTap: đổi chữ thành "Đang chuẩn bị…", prefetch tối đa 5 giây (cùng hàm prepare, cache và kiểm tra mất mạng 200 ms như cũ). Bấm lần hai khi đang chuẩn bị bị bỏ qua.
3. Thành công: cùng thông báo, cùng ID, chữ "Đã tải xong" (hoặc "Sẵn sàng mở" khi WebView không hỗ trợ prefetch), nút đổi thành "Mở ngay", bấm thẻ cũng mở.
4. Bấm Mở ngay: NotifyReleaseOpenActivity chỉ chuyển ngay sang MainActivity rồi đóng, giữ nguyên run(), inbox, màn khóa.
5. Lỗi mạng, lỗi nguồn hoặc quá 5 giây: "Kết nối gián đoạn" kèm nút "Thử lại" (bấm lại chạy từ bước 2). Xem sau luôn dùng được.

Thay đổi khác
- Bỏ nhịp tối thiểu 3 giây ở luồng thật (trang xong là báo ngay). NotifyOpenTiming vẫn giữ cho DEMO và unit test.
- DEMO: Xem ngay chạy mô phỏng 3 giây (không WebView, không mạng), sau đó hiện "Đã tải xong" và "Mở ngay"; bấm Mở ngay kết thúc DEMO như trước. Không cần nâng số chap trong trang demo để thử.
- Thông báo đã đăng từ bản cũ: Xem ngay cũ vẫn là Activity, giờ mở thẳng không qua bước chuẩn bị.

Chưa kiểm tra: chưa build (không có Android SDK/Gradle ở môi trường này), chưa thử trên MagicOS. Cần xác nhận chip còn trong lúc "Đang chuẩn bị…", và goAsync đủ ổn định cho 5 giây trên máy thật.
