# Summit V6 · Rendering optimization

Baseline `Summit-Rendering-Optimization-V5-source.zip`, SHA-256 `782a50463935081a0b6f1315e0c891c6fc59d46f6f025cf230950ca4c04e25d6`. Archive CRC và comment commit khớp `bb8786504a77d3b3ce40c739f21b7b9375a3f6de`, tree `8e0fefdde500e0a9c1d3e28b94fbe392a8b38244`. V6 xuất phát từ worktree local của commit này. Báo cáo V5 và báo cáo tích hợp V4.1 được lưu trong source để đối chiếu. [Kiến trúc rendering](RENDERING_ARCHITECTURE_V6.md)

| Bằng chứng | Vấn đề và quyết định | Source |
|---|---|---|
| Xác nhận bằng thứ tự callback | V5 snapshot danh sách owner. Nếu một hold bị cancel rồi tái nhập trong lúc danh sách cũ đang chạy, callback có thể phục vụ hold mới bằng vị trí cũ. V6 snapshot thêm generation tại lúc nhận vào frame. Sau khi invalidate target, chỉ phiên đó được phép invalidate sampler. Giữ Choreographer phase, dedupe theo View và thời điểm release mỗi owner. | `GlassSystem.kt` |
| Xác nhận bằng phép toán | Menu tính hai inverse cả pre-draw lẫn draw ngay cả khi đầu vào giống từng bit. V6 tính lại hai global Matrix như trước, reuse phép map chỉ khi toàn bộ phần tử trùng. Khi matrix thay đổi hoặc singular, chạy lại đúng chiều, đúng thứ tự hai inversion. Window token là guard trước mapping. | `MenuAffineMapping.kt`, `MenuGlassBackdropView.kt` |
| Xác nhận bằng vòng đời | MenuTabs trước đây chỉ bump revision khi capture bị thay thế. Pre-draw cũ vẫn chờ WebView. V6 gỡ one-shot listener khi supersede, freeze hoặc clear. Weak reference tránh giữ WebView khi AndroidX đã tháo listener lúc detach. Visual callback đã gửi vẫn qua guard revision, tab, WebView và private. | `TabBackdrop.kt` |
| Xác nhận bằng đường gọi và allocation | Morph lặp `opticalGain` cho shell, glyph và content. V6 tính một giá trị gain trong draw và một giá trị refraction cho tập child có optics. Phiên morph tái sử dụng target RectF, mảng location và Rect của cửa sổ. Các phép đọc hierarchy và geometry vẫn chạy tại vị trí cũ. | `GlassMorphRenderer.kt`, `LiquidMotionEngine.kt` |
| Xác nhận bằng source, lợi ích GPU cần đo | Renderer gắn effect mới khi input động. Optics content chạy ở child riêng, fusion kết hợp contour trong sampler riêng. Bộ nhãn Segmented cần hai lượt clip và hai tint. RuntimeShader và blur kết quả giữ theo owner của từng surface để tránh trộn dữ liệu. | `LiquidGlassBlurView.kt`, `GlassMorphRenderer.kt`, `GlassSystem.kt`, `RailFusionRenderer.kt` |
| Chờ profiling | Diagnostic overscan có `syncAndDraw()` chờ fence. Scope chỉ gồm fixture tĩnh debug, không đại diện live Menu. Dirty region, layer retention, shared blur, cache RenderEffect động, bitmap upload và idle renderer cần trace HWUI trước khi thay vòng đời. | `MenuGlassBackdropView.kt`, `BrowserBottomSheet.kt`, BlurView |
| Tách quyền đo | Instrumentation Debug bật aggregate counts cho inversion, hit của cache, hủy pre-draw và View votes. Probe FrameMetrics lấy thêm P90, draw và command-issue sample. Cổng compile-time `DeveloperTools.ENABLED` khóa ghi mẫu và các call site mới trong Release. Lượt Perfetto với probe tắt dùng cho số thời gian chính. | `RenderingCounters.kt`, `SecurityInstrumentation.kt`, `AnimationSystem.kt` |

Một điểm cần đo trong chuyển sáng/tối là các snapshot danh sách observer và foreground View ở `GlassSystem`. V6 giữ hợp đồng callback vì listener có thể đổi trong lúc đổi tone. Lượt benchmark đổi sáng/tối tách riêng để đo allocation của paths này.

## Motion continuity và chất lượng

Native gesture và spring giữ thời lượng, nội suy, stiffness, damping, momentum, overshoot, resistance và rebound tám hướng. Review đường `ElasticPull.begin` xác nhận gesture mới lấy offset đang hiển thị. `LiquidMotionEngine.drive` đọc vận tốc đang chạy trước stop và dùng generation của completion để chặn callback cũ. V6 tập trung vào ownership của hold và bộ nhớ tạm trong các vòng lặp đó. Thao tác chạm lại, reverse, xoay, Smart Reach và Reader handoff cần kiểm tra hình ảnh trên thiết bị.

Source V6 giữ các hàm AGSL, công thức contour, refraction và optical depth, blur radius, overscan, rim, shadow, tint, opacity, độ tương phản và chính sách clip. Logic nghiệp vụ, WebView behavior, dependency và cấu hình Gradle giữ byte theo kiểm tra diff. Không có gói patch thử nghiệm vì các hướng thay đổi sampling và effect lifetime chưa có thử nghiệm đủ chứng cứ trong lượt này.

[Build và Before/After](RENDERING_BENCHMARK_V5_VS_V6.md) · [Ma trận Honor](RENDERING_DEVICE_TEST_V6.md) · [Rollback theo nhóm](RENDERING_ROLLBACK_V6.md)
