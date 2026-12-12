# Notify Me – Live Update mặc định

- Live Update không còn là lựa chọn trên từng watch. Watch mới và watch cũ sử dụng cùng chính sách khi nhận event mới; không cần đăng ký lại.
- Giữ nguyên bit Instant Open (2), bỏ đọc bit Live Update cũ (1). Không xóa preferences, không đổi D1, API, Worker, lịch nền hoặc xử lý URL.
- DEMO và event thật dùng chung kênh `summit_notify_releases`, builder, màu xanh và hàm yêu cầu promote. Giữ quyền/kênh hiện có; kênh DEMO cũ không bị xóa.
- Nếu hệ thống không cho phép promote hoặc URL không vượt kiểm tra an toàn hiện hành, gửi thông báo thường. Nếu OEM không hiển thị chip dù đã yêu cầu, thông báo vẫn tồn tại trong shade theo quyết định hệ thống. Không tự đặt timeout.
- Giữ Xem ngay/Xem sau, xử lý đăng nhập, lưu inbox, chống trùng, prefetch và ACK. Không phát lại event đã ACK, không tự chuyển đổi thông báo đã gửi từ bản cũ.
- Menu Cài đặt > Test Live Update hiển thị số thông báo thật đang tồn tại, yêu cầu promote, đủ đặc tính và được hệ thống promote; không ghi URL/tên truyện vào log chẩn đoán mới.

## Kiểm thử thực hiện

```text
PASS public URL and title
PASS invalid/internal schemes and credential URLs blocked
PASS title fallback and cap
PASS save/update without duplicates
PASS invalid request or interval not saved
PASS cap, update at cap, delete, clear
PASS later starts empty and saves only explicit sample action
7/7 PASS
PASS No per-watch liveUpdate flag or toggle
PASS Legacy Instant Open bit retained
PASS DEMO and real delivery use shared builder, channel and promotion helper
PASS Promotion gated by platform and actionable URL only
PASS Live Update green, ongoing, no auto cancel, no timeout
PASS Actual release actions and event acknowledgement retained
PASS Actual promoted state available in diagnostics
```

Các kiểm tra thứ hai là đối chiếu mã nguồn, không phải kiểm thử Android. Không có Android SDK/Gradle trong môi trường này; chưa build APK hay xác nhận MagicOS.

## Kiểm thử trên máy

1. Cập nhật APK với cùng chữ ký, không xóa dữ liệu. Watch cũ và Instant Open vẫn còn.
2. Vào Cài đặt > Test Live Update > Gửi mẫu; thoát ứng dụng, xác nhận chip và hai nút. Hủy mẫu trước khi thử event thật.
3. Khi nguồn có chương mới, dùng kiểm tra nền/chạy ngay để lấy event. Xác nhận không cần bật công tắc nào. Mở lại Test Live Update để xem số liệu promote trước khi xử lý.
4. Bấm Xem sau, xác nhận nội dung xuất hiện trong inbox và notification biến mất. Với event khác bấm Xem ngay, xác nhận mở đúng URL và kết thúc notification.
5. Tắt quyền promote nếu thiết bị cho phép và xác nhận fallback; không tắt quyền thông báo tổng thể.
