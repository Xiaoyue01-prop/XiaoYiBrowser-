# Summit V5 · Rendering và ổn định frame

**Baseline** là `Summit-V4.1.2-PillClip-source.zip`, SHA-256 `1eb7cbdf6fc472868dbe3b9efa09b924f8174b3a8b92566f9739fe5655da61ae`. Git import `f71384ac6bcf17dd29a2597c5288d87ef2a69c62`, tree `9f7fb8520cb40a804ae0fd6973cb5cf66d91339f`. ZIP đã chứa báo cáo V4.1, năm thử nghiệm đã tích hợp và bản sửa toolbar host chống clip capsule khi ElasticPull. Điểm xuất phát của diff là đúng source V4.1.2 được gửi. [Báo cáo tích hợp V4.1](V4_1_INTEGRATION_REPORT.md)

## Pipeline và phát hiện

Touch đi qua dispatch của Android tới các surface và `ElasticPull`. Pull cập nhật biến dạng và publish ma trận dùng cho vẽ. Khi nhả tay, toán giữ vận tốc đưa vào spring native. `LiquidMotionEngine` điều phối trạng thái source/destination, spring và handoff. `GlassMorphRenderer` dựng contour, outline, rim và biến đổi nội dung. Choreographer chạy phase animation trước pre-draw/traversal. Pre-draw hoặc draw tính tọa độ sampler. BlurView dùng `BlurTarget` của WebView, Home hoặc composite local, rồi pha AGSL/RenderEffect chạy qua HWUI, RenderThread và compositor. FrameTimeline đo frame được trình bày.

| Ưu tiên | Khu vực | Bằng chứng và quyết định |
|---|---|---|
| Cao · lỗi ownership xác nhận từ source | `GlassSystem.BlurSync`, `BlurRefreshVotes`, `AnimationSystem`, Reader, toolbar, liquid morph | V4.1 có vote theo owner cho Window, còn mỗi caller ghi DEFAULT trực tiếp lên View khi kết thúc. Callback bị lặp khi nhiều hold invalidate cùng target. V5 thêm lease theo View và gộp riêng callback BlurSync. Gate Honor cho OS refresh arbitration, cadence và thứ tự lấy mẫu. |
| Trung bình · lặp xác nhận từ source | `LiveAffineCoordinates`, `AddressGlassView`, `MenuGlassBackdropView`, Selection Pill, Search Pill, Dashboard/Home | Registry cũ quét lại ancestor để tìm pull ở mỗi bước đệ quy. V5 tìm edge cao nhất một lần, dựng lại bằng thứ tự cũ. Menu có hai lượt alignment có chủ đích vì geometry có thể đổi sau pre-draw. Address giữ contract gốc sampler, window token, layout và scratch Matrix. |
| Trung bình · work cố định xác nhận từ source | `LiquidGlassBlurView`, `GlassMorphRenderer`, Rail Fusion, Reader Reach | Content optics ghi lại `clipContour=0` ở mỗi lần cập nhật. Fusion có thể clear effect lần nữa sau khi effect đã được gỡ nhưng material còn calibrated. V5 chuyển uniform cố định sang lúc tạo shader, tránh clear thừa và bỏ list lọc tạm lúc vào morph. |
| Tùy workload · thiết bị cần đo | `BlurTarget`, `BlurView`, live backdrop, diagnostic overscan | Pre-draw live giữ hình ảnh CSS/video/canvas cập nhật ngay cả khi WebView đứng vị trí. Diagnostic overscan có visual-state callback, frame commit và `syncAndDraw()` chờ presentation trên main thread. Đường này phục vụ fixture tĩnh opt-in, có guard FLAG_SECURE và fallback live. Thời gian GPU, overdraw và benefit effect reuse chưa xác định. |
| Tùy workload · thiết bị cần đo | MenuTabs, `TabBackdrop`, rotation và source handoff | Thumbnail cached/rolling blur, revision và frozen backdrop là contract riêng. Allocation bitmap, CPU blur và handoff là các mốc cần trace. MenuTabs giữ ảnh frozen trong choreography đóng. Các file MenuTabs, `TabBackdrop`, rolling blur và `LiquidGeometry` bằng byte với baseline. |
| Thấp hoặc chuyên biệt | PageMenu/Submenu, BrowserBottomSheet, Segmented Control, Smart Action, Smart Reach, orientation | Native ViewPropertyAnimator, spring, timeline, pre-draw và timeout giữ nhiệm vụ riêng. Layout submenu điều khiển resize, clipping của sheet và segmented geometry phụ thuộc trạng thái. Smart Reach/Reader chuyển owner theo state, selection giữ anchor và cleanup. Hồ sơ điểm đo mô tả hai hướng xoay và rapid re-entry. |

## Lát source

### Frame coordination và vòng đời

`AnimationSystem` duy trì tập token identity cho mỗi View. Hai animation/scope trùng View giữ HIGH đến lần release hợp lệ cuối. Acquire/release trùng token idempotent. Listener detach tháo registry entry và trả DEFAULT. Spring replacement acquire vote mới trước khi giải phóng vote cũ, trong khi native spring cũ vẫn được cancel trước khi start spring mới. `AddressEditText`, `ReaderModeController`, `ReaderReachFusion`, `LiquidMotionEngine` và `GlassSystem.BlurSync` dùng token độc lập. Window floor vẫn dùng `BlurRefreshVotes` của baseline theo max vote.

`GlassSystem.BlurFrames` đăng ký một Choreographer callback cho các hold BlurSync đang hoạt động trên main thread. Nó invalidate mỗi View identity một lần trong lượt callback và giữ refresh riêng cho sampler nếu sampler là View khác. Callback giữ phase animation của Choreographer và gửi invalidate trước traversal. Khi hold hết hạn, cancel hoặc target/sampler detach, owner gỡ listeners và bỏ cả vote View lẫn Window. Overlay release hold khi layer đóng xong. Các caller dùng target dài hạn còn lại có deadline hữu hạn. Choreography warm-up, pre-draw, draw và các callback native riêng giữ phase ban đầu. Gate device cần kiểm tra thứ tự tương đối giữa một callback gộp với các pipeline vẽ khác, frame đầu/cuối và idle vote.

### Affine và chuyển động

`LiveAffineCoordinates` giữ Android mapping từ base gồm inset, scroll và transform chưa bị pull. Dựng lại mỗi edge theo layout trừ parent scroll, rồi draw-time pull, rồi child properties. Matrix borrow đọc mới mỗi lượt. Hai inversion của Menu, fallback khi singular, pre-draw và draw-time alignment được bảo toàn. Toolbar host PillClip của V4.1.2 và các chính sách surface opaque, local, frozen giữ căn theo baseline.

`AnimationSystem.rotationLoop` dùng cùng native ObjectAnimator cho biểu tượng pull-to-refresh và trạng thái chờ của Selection/Smart Action. Giữ endpoint và góc ban đầu của mỗi caller, 800 ms hoặc 1.200 ms, nội suy linear, restart, infinite và call site cancel. Các spring, thuật toán ElasticPull, overshoot, damping, momentum và đường fusion không đổi công thức. Cơ chế cancel/reverse và giới hạn animator duration scale vẫn ở owner cũ.

### Optics và memory

Shader content morph chuyển một uniform bất biến sang lúc khởi tạo. `LiquidGlassBlurView` theo dõi effect đã gắn độc lập với material đã calibrated để tránh clear lặp khi rail fusion tắt hoặc detach. Các cập nhật depend vào contour, màu, kích thước và gain vẫn tạo effect với đúng dữ liệu như baseline. AGSL, blur radius, refraction/distortion, tint, rim, fallback và nội dung động giữ nguyên theo diff. Việc bỏ list trung gian lúc chụp state cho morph giữ thứ tự View. Không bổ sung bitmap, layer hoặc snapshot.

## Phạm vi xác minh

Gradle, host test, mô hình FrameTimeline và giao thức đo được ghi theo đúng lần chạy. Thiết bị mục tiêu Honor Magic 7 Pro chưa kết nối. Chưa có kết luận về GPU, input-to-presentation latency, P95/P99 hay tiêu thụ pin. Các đường WebView behavior, auth, mã hóa, tải xuống, network, AdBlock, Reader Speech, LinguaSense, Smart Action logic, Notify Me và tab persistence giữ nguyên phạm vi feature. Những tệp lớn có chỉnh sửa chỉ thay đổi các điểm render/vote được liệt kê trên. [Before/After và kiểm thử](RENDERING_BENCHMARK_V4.1_VS_V5.md) · [Thiết bị](RENDERING_DEVICE_TEST_V5.md) · [Rollback](RENDERING_ROLLBACK_V5.md)
