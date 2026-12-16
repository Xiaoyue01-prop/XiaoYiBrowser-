# Summit · Before/After V5 và V6

Baseline là đúng ZIP V5 đã xác minh SHA-256. Kết quả V5 lấy từ lượt build/test của bản ZIP đó. V6 dùng Android SDK, Java và Gradle Wrapper tương ứng. So sánh GPU và các percentile thật cần cùng thiết bị, build và workload.

## Số đo kiểm thử host

| Kiểm tra | V5 | V6 |
|---|---|---|
| Gradle JUnit | 222/222 PASS | 222/222 PASS, 0 FAIL, 0 SKIPPED |
| Debug APK | PASS | PASS |
| APK instrumentation | PASS | PASS |
| Release/R8 | PASS / PASS | PASS / PASS |
| Release lint | 0 lỗi, 413 cảnh báo | 0 lỗi, 413 cảnh báo |
| Host regression | 51 PASS / 12 FAIL / 7 SKIPPED | PASS 51 / FAIL 12 / SKIPPED 7 |
| Robolectric legacy | 39/40 PASS, 1 FAIL | 39/40 PASS, 1 FAIL, 0 SKIPPED |
| Robolectric V5 | 12/12 PASS | 12/12 PASS, 0 FAIL, 0 SKIPPED |
| Robolectric V6 | Fixture mới | 4/4 PASS, 0 FAIL, 0 SKIPPED |

Live Affine Python 2/2 PASS. SQLite FrameTimeline PASS trên fixture tổng hợp. Trạng thái của 70 suite host trùng V5, gồm 12 FAIL từ baseline và 7 mục Android được tách khi chạy host-only. [Danh sách suite baseline](tools/rendering-v5/CONTINUATION_HOST.tsv)

Chromium V6 ghi Fixed và Sticky 10/10, 0 safety failure. `__edgeRun` 40,9 ms (ngưỡng 20 ms), scroll 29,1 ms (ngưỡng 18 ms). Asset và harness giống V5. Timing Chromium là mẫu host có tải build đồng thời.

Đối chứng hai fixture vòng đời với cùng assertion. V5 0/2 PASS, 2 FAIL, 0 SKIPPED. V6 2/2 PASS, 0 FAIL, 0 SKIPPED.

- Baseline `supersedeAndFreezeReleaseOneShotWithoutDiscardingFrozenImage` gặp `java.lang.AssertionError: expected:<2> but was:<0>`.

- Baseline `cancelAndReacquireBeforeAnOwnersTurnWaitsForTheNextFrame` gặp `java.lang.AssertionError: expected:<1> but was:<2>`.

- `com.example.webedge.SegmentedControlTest.followsAndReversesThenSettles` gặp `java.lang.AssertionError: expected:<0.0> but was:<0.0021148855>`. Lỗi settle này đã tái hiện trước V6 ở V4.1.2 và V5.

Edge script và PSL của hai APK Release khớp byte. APK V6 vượt `apksigner verify` với khóa Android Debug của môi trường kiểm thử. DEX Release thiếu runner và marker của FrameMetrics/trace V6. Cổng `DeveloperTools.ENABLED` bỏ thao tác ghi counter khỏi đường Release.

ADB đã được kiểm tra trong lượt V6. Danh sách thiết bị trống.

## Công việc xác nhận từ source

| Ca | V5 | V6 | Điều kiện |
|---|---|---|---|
| Menu pre-draw và draw với cùng hai global transform | Bốn phép inverse nếu cả hai lượt thành công | Hai inverse ở lần tính và zero ở cache hit | Cả 18 phần tử float phải trùng raw bits. Hai lượt vẫn thu geometry độc lập |
| Đổi transform muộn ngay trong frame | Tính lại | Tính lại với đúng thứ tự cũ | Native Matrix parity kiểm tra xoay, biến dạng, thay target và singular |
| Hold cancel rồi reacquire trong callback cũ | Vị trí cũ trong danh sách có thể phục vụ generation mới | Next callback chuẩn mới phục vụ generation đó | Không thêm delay cho đường bắt đầu hold ngoài dispatch |
| MenuTabs refresh mới hoặc freeze khi listener chưa chạy | One-shot cũ còn chờ, revision chặn tác vụ | Gỡ one-shot ngay, revision tiếp tục chặn visual callback đã gửi | Không đổi publication, kernel blur, freeze hoặc biên normal/private |
| Draw morph có k child optics và shell | Có thể gọi gain k+2 lần, gọi refraction k lần | Một giá trị gain và tối đa một giá trị refraction trên renderer | Đếm tại `GlassMorphRenderer.draw`, không gồm gain của renderer fusion chuyên biệt |
| Layout refresh của một morph | Mảng location, RectF đích và Rect cửa sổ tạo mới | Dùng lại ba scratch của session | Source-anchor bounds và hình dạng vẫn có object riêng |

Các cột trên là số lời gọi hoặc cấp phát từ source với điều kiện ghi rõ. Cache affine cần đọc và so phần tử, vì vậy chưa biết net CPU ở workload ma trận đổi liên tục. Không có số liệu RenderThread hay GPU chứng minh giảm pass. Geometry và box blur trong V5 giữ nguyên kernel, nên số đo JVM lịch sử của chúng không đại diện cho V6.

## Chưa đo trên Honor

P50/P90/P95/P99, jank, missed deadlines, input-to-presentation, UI thread/RenderThread/GPU, capture counts khi dùng workload thật, Android allocation/GC/peak memory, idle và power đều chờ thiết bị. Lint, parity host và phép đếm callback không xác nhận chất lượng pixel HWUI hoặc mức refresh của panel. [Lệnh thu trace và ma trận kiểm thử](RENDERING_DEVICE_TEST_V6.md)

## Chạy lại trên host

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lintRelease
python3 tools/check_all.py --host-only
./gradlew -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest \
  --tests com.example.webedge.MenuAffineMappingTest \
  --tests com.example.webedge.BackdropLifetimeTest \
  --tests com.example.webedge.FrameCoordinationTest \
  --tests com.example.webedge.UnifiedAffineTest \
  --tests com.example.webedge.UnifiedMotionTest
python3 tools/menu-backdrop/check_live_affine.py
python3 tools/rendering-v4/verify-frame-summary.py
```
