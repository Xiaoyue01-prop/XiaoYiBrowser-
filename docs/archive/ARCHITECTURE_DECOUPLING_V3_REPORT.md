# Summit V3 · Architecture Decoupling

Baseline xác minh `962639c0430d73bb9aebfc7b65d5c31ef19c8c2b`, Runtime V2.1 Persistence Hardening. V3 dùng nhánh local `refactor/architecture-decoupling-v3`. [Audit và ownership](docs/architecture/v3/BASELINE.md) · [So sánh dependency](DEPENDENCY_COMPARISON.md)

## Ranh giới đã tách

- **Cổng startup và intent.** `ProtectedBrowserStartup` sở hữu callback một lần và vô hiệu hóa khi Activity bị hủy. Nó công bố trạng thái đã bắt đầu trước khi gọi bootstrap, cùng điểm V2.1 dùng để prewarm với màn khóa còn che. Activity vẫn sở hữu Android biometric, Recovery, window và View. `DeferredBrowserOpen` giữ link và account liên quan trong một request, thay thế hoặc tiêu thụ nguyên khối. Kotlin tests khóa thứ tự gọi, hủy và account check.
- **Logic tab và WebView.** TabManager giữ trạng thái active/group/private. Nó phát thông báo đã xóa tab qua callback do Activity đấu nối theo đúng thứ tự cũ. Hành động với một instance tab cũ bị từ chối, kể cả khi tab restore có cùng ID. Profile được áp trước khi publish reference để cấu hình client, guard lỗi chuẩn bị và lỗi cấu hình ở cùng owner. Khi renderer chết, kiểm tra sau destroy dựa trên chính instance tab đã tháo. Guard cleanup thêm cho startup dở.
- **WebView/browser boundary.** Client chỉ nhận phép kiểm tra mounted identity, chế độ tab, báo page metadata và xử lý renderer mất. Bộ intercept đọc cài đặt live từ capability read-only. History/Echo ghi qua contract riêng. External scheme, HTTPS First fallback, HTTP auth và desktop navigation vẫn qua các bước và callback hiện hữu trong adapter điều hướng. Permission, JS bridge, SSL cancel và Profile API giữ tầng sở hữu hiện có.
- **Menu/Toolbar.** Toolbar hỏi trạng thái Back. Menu lấy quyền đọc privacy và mounted resource đúng use case. Activity tạo BrowserTools/Organizer, tách lab diagnostics khỏi host chung. Menu quản lý chính xác các hành động chọn và tìm history/bookmark bằng model thuần. Toggle tập kết quả chỉ ảnh hưởng URL đang hiển thị, giữ lựa chọn ẩn do lọc.
- **Storage và Action.** Tách các kiểu dữ liệu Entry/PersistedTab khỏi tệp IO. Adapter Action chỉ đọc search engine và yêu cầu tạo bookmark nếu chưa có, bên dưới vẫn dùng đường ghi cũ. V2.1 tiếp tục dùng single writer/latest-wins, ảnh chia sẻ đã vẽ xong, retry hữu hạn, versioned preview và AES-GCM, commit xác nhận rồi prune. `Store` vẫn là façade cho các tầng cần nhiều loại dữ liệu. Các đường file, Keystore, JSON, ProtectedRecords, versioning, Sync/Recovery và schema giữ tương thích baseline. [Persistence Hardening V2.1](PERSISTENCE_HARDENING_V2_1.md)

## Hành vi có chủ đích

- Callback khởi tạo đã chạy hoặc đã bị hủy không thể được đăng ký lại trong lifetime của Activity. Cleanup né tài nguyên chưa được tạo nếu khởi tạo thất bại giữa chừng.
- Chặn thao tác từ instance tab đã bị xóa/restore hoặc mount native Action sau khi mode/target thay đổi ngay trong callback. Điều hướng/xử lý tab bình thường đi theo trình tự synchronous sẵn có.
- Với dữ liệu còn đang chờ writer hoặc commit chưa xác nhận, kill process vẫn có thể làm mất thay đổi mới nhất. ProtectedRecords vẫn giữ khóa trong lúc durable commit. Prune đợi xác nhận, và rollback qua V2 có thể cần tạo lại preview cache. Không cần xóa metadata hoặc khóa để rollback.

## Ranh giới còn lại và device gate

MainActivity tiếp tục chứa presentation các tab, dock/window/insets và các callback readiness gắn với Android. Chrome/bridge, PageEdge, Popup/Overlay, vòng đời fullscreen/PiP, khôi phục màn khóa và choreography MenuTabs cần đối chiếu trên thiết bị trước khi tách thêm. Thứ tự của cả các handler timeout/debounce được giữ. `onReceivedError` vẫn spool nội dung lỗi qua View.post hiện hành. Việc đổi điều kiện hủy cho document/error cần kiểm tra thứ tự native WebView. Luồng nền do người dùng bật của Reader Speech, Notify, Football và Sync giữ vòng đời service/worker.

Hash source của 43 tệp được bảo vệ đã kiểm tra. Build instrumentation cho phép chạy riêng probe ownership với WebView thật và các probe V2.1/optics sẵn có. ADB chưa có thiết bị Honor nên chưa xác nhận pixel, orientation/gesture, profile thật, process death/Keystore, FPS/RAM/điện năng hoặc startup Android. [Kiểm thử](VERIFICATION.md) · [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md)

## Khôi phục thay đổi

Các lát được commit riêng, có thể dùng `git revert <SHA>` từ lát mới về lát cũ khi có phụ thuộc. Nhánh có thể quay về hành vi V2.1 bằng cách mở commit `962639c` trong checkout riêng để so sánh. Patch tổng hợp được tính từ đúng commit này. [Nhật ký và commit](REFACTOR_PROGRESS.md)
