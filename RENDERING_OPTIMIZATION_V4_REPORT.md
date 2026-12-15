# Summit V4 · Rendering optimization continuation

Tiếp tục từ ZIP **Summit-Rendering-Optimization-V4-source.zip** được cung cấp, SHA-256 `c3551fad1750d233a3bdedf2389a37ddffc62c81e193f52656a4c06cab6d3943`. Import local `a2c0bbb1a392957b1444b5fd94f2a8bb18185f50`, tree `b7764e8257a6c72d354a1364d80edf682c24b203`. ZIP comment `a12fdf3791a476ec29dceeed8d746478fa38abcd` ghi nguồn bàn giao. Các commit sau import nằm trên nhánh local `optimization/rendering-v4`. Phiên bản V3 được dùng làm đối chứng lịch sử và làm gốc cho patch tích lũy. [Tiến độ và commit](REFACTOR_PROGRESS.md)

## Pipeline và quyền sở hữu

- WebView, Home và nội dung local cung cấp nguồn cho `BlurTarget`. `AddressGlassView` dùng sampler con và giữ quy ước gốc của target. `MenuGlassBackdropView` lấy mẫu live, có backend overscan riêng cho fixture chẩn đoán. `LiquidGlassBlurView` ghép optical effect, contour, rim và content trước khi HWUI/RenderThread dựng hình.
- `LocalGlassLens` dùng dữ liệu material local. Các surface opaque giữ đường vẽ riêng. `TabBackdrop` lọc ảnh nhỏ và publish theo revision. MenuTabs giữ ảnh frozen trong close và dùng thumbnail cached khi handoff về WebView.
- Input cập nhật `ElasticPull` và publish pull matrix. `AnimationSystem` giữ native spring và timeline. `LiquidMotionEngine` quản lý morph/source; `GlassMorphRenderer` dùng `LiquidGeometry`. Menu đọc pull từ `MenuCardLayout`, căn ở pre-draw và căn lại trong draw nếu geometry vừa thay đổi.
- `BlurSync` giữ callback theo instance trong cửa sổ hold. Target và sampler có thể cần hai lệnh invalidate riêng. Boost tại View và floor tại Window có quyền sở hữu khác nhau. `RuntimeShader` được giữ theo từng View; refraction và fusion cập nhật uniform theo nhánh riêng và cài `RenderEffect` như trước. [Inventory của ZIP đầu vào](docs/rendering/v4/STATIC_INVENTORY.md)

| Phase | Trạng thái | Kết quả |
|---|---|---|
| 0 · Baseline | DONE | ZIP nguyên trạng, build và regression đối chứng trước các lát mới |
| 1 · Đo lường | PARTIAL | Inventory, Perfetto SQL và patch counters; thiếu trace thiết bị |
| 2 · BlurSync | PARTIAL | Cache lookup framework theo process; coalesce invalidation và lifecycle overlap cần trace |
| 3 · AGSL / RenderEffect | PARTIAL | Audit per-surface; patch uniform bất biến và probe; cần pixel parity trên HWUI |
| 4 / 4A · Live Affine | PARTIAL | Dùng chung math ở pull registry và Address; adapter Menu nằm trong patch riêng |
| 5 / 5A · Motion | PARTIAL | Native timeline factory cho glass tone/Orb; Sheet candidate riêng; physical choreography chờ thiết bị |
| 6 · MenuTabs | PARTIAL | Giữ nguyên rolling blur và ownership của ZIP V4; freeze/handoff chờ device |
| 7 · Frame pacing | PARTIAL | Patch floor theo owner với fixture overlap; power/cadence cần thiết bị |
| 8 · Regression | PARTIAL | JUnit, Debug và R8 đạt; Verification ghi snapshot các lượt còn chạy và benchmark đã có trong ZIP |
| 9 · Bàn giao | DONE | Source, patch replay theo từng baseline, patch thử nghiệm, báo cáo và hướng dẫn rollback |

## Quyết định và bảo toàn

`LiquidGeometry`, `TabBackdropBoxBlur` và `TabBackdrop` giữ nguyên byte so với ZIP V4. Đường AGSL, hệ số refraction, tint, blur, rim, ElasticPull 8 hướng, momentum, Liquid/Rail Fusion, Smart Reach và choreography renderer cũng được bảo toàn theo kiểm tra source. Các thay đổi mặc định là chia sẻ phép tính tương đương, tạo native animator qua factory và memoize metadata framework. Cache BlurSync dùng lại kết quả tìm field (kể cả field vắng) từ lookup đầu tiên trong process. Mọi hook đếm rendering thuộc patch thử nghiệm. [Kiểm tra parity](RENDERING_PARITY.md)

REJECTED cho bản mặc định: cache affine theo mốc vsync (geometry có thể đổi hai lần), debounce 16 ms, chuyển live WebView sang snapshot, dùng một mutable shader chung giữa các surface, tái sử dụng RenderEffect dựa trên giả định uniform cập nhật, dedupe giữa View khác nhau và scheduler toàn cục. Các phương án này đòi hỏi hợp đồng state hoặc bằng chứng runtime hiện chưa có. [Patch thử nghiệm và cách kiểm chứng](docs/rendering/v4/EXPERIMENTS.md)

Đợt V4 này giữ nguyên Manifest, quyền, đường WebView/bridge, nguồn filter, khóa/mã hóa, private-store, Sync và Recovery so với input. Security-eval đã chạy trên baseline và continuation. Android lint baseline có kết quả; trạng thái continuation ghi theo thời điểm chốt. Giải thuật, số liệu APK và CPU nằm trong bảng Before/After; percentile màn hình, GPU, pin và Honor còn BLOCKED. [Verification](VERIFICATION.md) · [Benchmark](RENDERING_BENCHMARK_COMPARISON.md) · [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md)
