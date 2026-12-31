# Summit · Before/After V4.1.2 PillClip và V5

Đối chứng là ZIP V4.1.2 PillClip được gửi. Dùng cùng Android SDK 37, JDK 21, Gradle Wrapper và cấu hình dự án. Ở host, phép đo và build chạy trên Cloud Linux. Các lượt Chromium và microbenchmark tranh CPU với build nên các thời gian đó chỉ ghi nhận điều kiện đã chạy.

## Work theo source và kiểm thử

| Mục | V4.1.2 | V5 |
|---|---|---|
| Hai BlurSync cùng target, hai sampler khác nhau trong một nhịp hold | Hai callback và bốn lời gọi invalidate | Một callback, ba lời gọi invalidate. Hai owner vẫn cập nhật deadline độc lập |
| View HIGH khi hai owner còn overlap | Mỗi owner có thể ghi DEFAULT khi kết thúc | View giữ HIGH cho đến khi lease hợp lệ cuối cùng rời View |
| BlurSync idle | Callback ngừng khi hết deadline từng instance | Choreographer rời hàng đợi khi owner cuối cancel, hết deadline hoặc detach |
| Registry Live Affine khi có pull | Quét chuỗi tổ tiên lặp khi dựng mỗi edge, O(d²) trong trường hợp xấu | Một lượt tìm base và một lượt dựng edge O(d), số phép nối/invert theo contract cũ |
| Content morph optics | `clipContour` được ghi mỗi lần xử lý content đã opt-in | Một write trên vòng đời shader của mỗi child. Các uniform động và effect install đi theo đường cũ |
| Fusion teardown | Clear lặp nếu material còn active sau `clearFusionFrame` | Chỉ clear một effect đang gắn. Material/tint fallback giữ hợp đồng cũ |
| Morph content snapshot | List lọc tạm trước khi tạo content state | Duyệt trực tiếp cùng thứ tự |
| MenuTabs thumbnail/box blur và `LiquidGeometry` | Hai tối ưu V4 đã tích hợp | Cùng byte và cùng thuật toán |

Các tỷ lệ callback/invalidate ở trên mô tả đúng workload đã nêu và kiểm thử bằng counter host. Chúng không phải số draw, GPU pass hoặc FPS. Pacing cần đo trên thiết bị thật.

## Kết quả thực thi

| Kiểm tra | V4.1.2 | V5 |
|---|---|---|
| JUnit Gradle mặc định | 222/222 PASS, 0 FAIL, 0 SKIPPED | 222/222 PASS, 0 FAIL, 0 SKIPPED |
| Debug APK | PASS | PASS |
| Instrumentation APK | PASS | PASS |
| R8 | PASS | PASS |
| Release APK | PASS | PASS |
| Release lint | 0 error, 413 warning, 0 hint | 0 error, 413 warning, 0 hint |
| Hồi quy host | 51 PASS / 12 FAIL / 7 SKIPPED | 51 PASS / 12 FAIL / 7 SKIPPED |
| Robolectric V5 (Matrix, timeline và vote) | Bộ test riêng của V5 | 12/12 PASS, 0 FAIL, 0 SKIPPED |
| Robolectric legacy (Notify, ElasticTouch, Privacy, Segmented) | 39/40 PASS, 1 FAIL, 0 SKIPPED | 39/40 PASS, 1 FAIL, 0 SKIPPED |

Python Live Affine 2/2 PASS. Window `FrameVotesParity` PASS. Fixture FrameTimeline SQL PASS (bao gồm P90, deadline miss và lặp token). Geometry: `PASS bit-identical contour/translation: 217377 cases, 9 floats each`. Backdrop: `PASS exact RGB/alpha, transpose and both passes: 3594 cases, 5722776 compared pixels`.

Bộ host có 12 suite cùng FAIL ở hai bản. Bảng theo suite ở [CONTINUATION_HOST.tsv](tools/rendering-v5/CONTINUATION_HOST.tsv). Fixed và Sticky đều 10/10, 0 safety failures. Asset và harness JavaScript giống nhau. Cả hai lượt Chromium vượt hai ngưỡng timing khi chạy cùng build (`__edgeRun` 107,7 và 51,7 ms, scroll 20,8 và 20,0 ms, theo thứ tự V4.1.2/V5). Các số này không được quy nguyên nhân cho rendering Android.

Robolectric legacy tái hiện cùng một lỗi `SegmentedControlTest.followsAndReversesThenSettles` ở V4.1.2 lẫn V5 (kỳ vọng `0.0`, thực tế `0.0021148855`). Assertion giữ nguyên.

Robolectric V5 đạt sau khi chuyển thư mục tạm của native runtime sang vùng đủ dung lượng. Lượt trước gặp lỗi hệ thống khi giải nén, trong khi năm ca frame coordination đã đạt.

Đối chiếu byte của `assets/edge_script.js` và `assets/public_suffix_index.bin` trong các APK Debug và Release đối chứng cho kết quả giống nhau. Cả hai Release APK dài 23.247.797 byte. Checksum APK và classes.dex khác nhau. `apksigner` xác nhận chữ ký APK v2 của V5 với Android Debug certificate trong môi trường kiểm thử.

## Metrics cần đo trên Honor

| Metric | V4.1.2 | V5 |
|---|---|---|
| P50/P90/P95/P99, longest, jank% và missed deadlines ở 60/90/120 Hz | BLOCKED | BLOCKED |
| Input-to-visual latency, UI/RenderThread/WebView/GPU duration | BLOCKED | BLOCKED |
| Android allocation rate, GC, peak memory | BLOCKED | BLOCKED |
| Backdrop capture/effect recreation và idle/power dưới workload thật | BLOCKED | BLOCKED |
| HWUI pixel parity, refraction động và refresh vote ngoài app | BLOCKED | BLOCKED |

ADB chạy được và danh sách thiết bị trống. Fixture SQLite chạy trên dữ liệu tổng hợp. Thời gian CPU của geometry/box blur là benchmark JVM V3→V4 có sẵn, chạy lại cho kiểm tra parity ở V5 vì kernel giữ nguyên từ baseline. Không suy hiệu năng trên Honor từ JVM hoặc Chromium. [Lệnh và ma trận đo](RENDERING_DEVICE_TEST_V5.md)

## Lệnh host

```sh
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease :app:lintRelease
python3 tools/check_all.py --host-only
./gradlew -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest \
  --tests com.example.webedge.FrameCoordinationTest \
  --tests com.example.webedge.UnifiedAffineTest \
  --tests com.example.webedge.UnifiedMotionTest
python3 tools/rendering-v4/verify-frame-summary.py
bash tools/rendering-v4/run-geometry.sh
bash tools/rendering-v4/run-backdrop.sh
```
