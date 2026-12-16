# Đối chiếu V6 và V7

**Chưa đo trên Honor.** ADB platform-tools 37.0.3 trả danh sách trống. Số cặp chạy trên máy cho từng kịch bản là 0. Chưa có số frame, thời lượng, độ dao động, P50/P95/P99, jank, deadline, UI thread, RenderThread, GPU, độ trễ trình bày, peak bộ nhớ hay xác nhận pixel/độ bám. Không suy FPS từ kết quả host.

## Phép đếm từ đường gọi

Xét một sampler hợp lệ, N ≥ 1 lần draw hardware **thật sự đi vào controller** sau reset, cùng source node, cùng kích thước và radius, không mất display list. Không tính lần gọi setBlurRadius trong setup, attach hay đổi cấu hình.

| Công việc trong N lần draw | A · V6 | B · giữ lệnh | C · giữ effect | D · cả hai |
|---|---:|---:|---:|---:|
| Ghi lệnh tham chiếu target vào blurNode | N | 1 | N | 1 |
| createBlurEffect và setRenderEffect blur | N | N | 1 | 1 |
| Gửi drawRenderNode blur lên canvas | N | N | N | N |
| Node thử nghiệm thêm mỗi owner đủ điều kiện | 0 | 1 | 1 | 1 |
| Lượt capture bitmap thêm cho live | 0 | 0 | 0 | 0 |

N là số lần ghi lại phía UI. Phát lại display list có thể khiến N thấp hơn số frame. Với N=1 không tiết kiệm lần tạo nào và có thêm startup. Node thử nghiệm thay vị trí vẽ của node thư viện, giữ cùng W×H logic và clip. Không thêm lượt compositing toàn màn hình. Không cam kết số intermediate GPU hoặc vùng GPU xử lý thực giảm. Hai consumer độc lập vẫn có hai node. B/C/D đều có chi phí kiểm tra owner và bỏ qua bước lấy origin nội bộ trùng nhau khi draw vì child đã trả origin target. So B với D, C với D để tách đóng góp, luôn so lại A và V6 sạch.

## Các chỉ số trong Debug

| Trường | Cách hiểu |
|---|---|
| BROWSER_RECORD / BROWSER_AREA | Số dispatchDraw HW của target trong và tổng width × height, không đếm target ngoài hay lượng pixel thật sự tô |
| ALIGNED_DRAW / ALIGNED_AREA | Số draw HW bật blur của child đủ cấu hình, tổng diện tích sampler logic. Có thể lớn hơn nhiều diện tích nhìn qua pill |
| V6_ALIGNED_BLUR, ALIGNED_RADIUS_INSTALL | Lượt đi vào controller gốc khi HW bật blur và lời gọi setter riêng. Với mã thư viện đã kiểm tra, mỗi lượt trên có một applyBlur nếu thành công |
| RECORD_HIT/MISS và EFFECT_HIT/MISS | Bỏ qua hoặc thực hiện ghi lệnh, bỏ qua hoặc cài blur mới trên nhánh thử. Nhánh bị tắt trong B/C luôn miss. A không chạm các bộ đếm này. Không phải hit pixel |
| FALLBACK_WINDOW / SOURCE / GEOMETRY / CONFIG / HWUI | Sai attach/token/root, producer hoặc phiên không hợp lệ, layout/size lệch, software/tắt blur/transform không hỗ trợ, lỗi chuẩn bị node. Scope không đủ cấu hình khi setup dùng nguyên thư viện ngay từ đầu |
| NODE_NEW / RELEASE, extra_node_bytes_start/end | Số đối tượng tạo/thả trong lượt và tổng computeApproximateMemoryUsage của node thêm ở hai mốc. Node đã có trước lúc đo không tăng NODE_NEW. Không bao gồm toàn bộ texture/driver |
| OPTICAL_EFFECT_INSTALL/CLEAR và CONTENT_INSTALL/CLEAR | Lần gắn/gỡ AGSL shell và child, không gộp với blur |
| MENU_CAPTURE_*, TAB_BACKDROP_PUBLISHED, BLUR_CALLBACK, BLUR_INVALIDATE, MENU_AFFINE_REUSE | Capture chẩn đoán, publish snapshot MenuTabs, callback/invalidations của BlurSync và hit ma trận V6. Không phải số frame GPU |
| total/draw/issue/gpu_ns | FrameMetrics, percentile nearest-rank trên giá trị ≥0. DRAW và COMMAND_ISSUE là các stage. GPU_DURATION chỉ dùng nếu thiết bị hỗ trợ. Deadline khi TOTAL_DURATION > DEADLINE dương. So jank riêng với FrameTimeline |
| ART_alloc_bytes, process_VmHWM | Chênh lệch bytes cấp phát ART toàn tiến trình giữa hai lần đọc và đỉnh RSS suốt đời tiến trình nếu Android cho phép. Không phải peak riêng của một lượt |
| first_sample_ns, elapsed_ns, frames | Frame đầu nhận được, khoảng listener và số callback lưu. Đo 20 giây sau đếm ngược 3 giây, 4 mảng Long × 4096 ≈ 128 KiB payload. dropped_callbacks/overflow là mất mẫu, không phải jank |

## Host và Android

Temurin JDK 21, Gradle Wrapper 9.7.0, SDK platform 37.0 và cấu hình dependency theo ZIP gốc. JDK, SDK và công cụ host được cài ngoài source. Bảng ghi rõ kết quả lịch sử và lượt chạy mới. Dùng AAR BlurView từ classpath do Gradle phân giải.

| Kiểm tra | V6 | V7 |
|---|---|---|
| JUnit thường | Lịch sử 222/222 | 225/225, gồm 3 ProducerSessionTest mới, 0 fail, 0 skip |
| Host-only | Chạy lại 51 đạt, 12 lỗi, 7 bỏ qua | 51 đạt, 12 lỗi, 7 bỏ qua, trùng trạng thái cả [70 suite](tools/rendering-v7/host.tsv) |
| Robolectric legacy | Lịch sử 39/40 | 39/40, cùng test và sai số |
| Robolectric V5 và V6 | Lịch sử 12/12 và 4/4 | 12/12 và 4/4 |
| Robolectric V7 | Chưa có | 3/3, gồm kiểm thử sampler attach, đổi tab, private, reset, fallback, detach và cân bằng tạo/thả node. Tổng đợt Robolectric 58/59 nên tác vụ trả về FAILED |
| Python Live Affine, SQLite FrameTimeline | Lịch sử 2/2 và đạt | 2/2 và đạt, gồm trace rỗng, ngưỡng, token trùng và lọc process |
| Debug và APK instrumentation | Lịch sử build đạt | Build đạt cả hai, apksigner verify đạt. Chưa chạy instrumentation |
| Release/R8 | Lịch sử build đạt | Build và apksigner verify đạt với khóa debug của môi trường, không kèm khóa trong ZIP |
| Lint Release | Lịch sử 0 lỗi, 413 cảnh báo | 0 lỗi, 418 cảnh báo và 2 gợi ý |

**Robolectric.** Lỗi cũ duy nhất là SegmentedControlTest.followsAndReversesThenSettles, dòng 108, kỳ vọng 0.0 nhưng giá trị sau settle là 0.0021148855. V6 ghi nhận cùng kết quả. Không thay đổi epsilon hay spring. LiveBlurCommandsTest chạy với graphics native SDK 36, kiểm tra độc lập các bit, hit khi ghi lại nguồn vào cùng node, thay một ULP của radius, thay nguồn, resize, mất display list và release. ProducerSessionTest kiểm tra cùng frame đổi phiên, cùng id sau reset, tab khác, private, chưa publish và geometry sai. Không dùng các bài này thay cho kiểm tra ảnh.

**Release.** DEX bản dựng đầu bỏ bộ thu nhưng còn chuỗi tên enum trong RenderingCounters.Event. V7 bổ sung cổng const tại các chỗ gọi trong GlassSystem, LiquidGlassBlurView, GlassMorphRenderer và MenuGlassBackdropView. AnimationSystem.recordBackdropUpdate đã có guard ở đầu hàm. Usage của R8 liệt kê cả RenderingCounters lẫn Event đã loại. Kiểm tra trực tiếp tất cả DEX trong APK Release không còn các marker Rendering V7, RenderingLab, LabSampler, ALIGNED_DRAW, RECORD_HIT, FALLBACK_SOURCE, BLUR_CALLBACK, summit_v4_, Summit aligned blur, art.gc.bytes-allocated hay v7_pixels. Debug giữ marker Lab, APK instrumentation có v7_pixels. Tổng byte DEX chưa nén của hai lượt V7 lần lượt là 3969468 và 3967184, chênh 2.284 byte. Không quy mức chênh này thành lợi ích GPU hay giảm dung lượng APK.

**Lint.** Chạy lại lintRelease trên V6 sạch cùng môi trường cho 0 lỗi, 418 cảnh báo, 2 gợi ý. Đối chiếu đa tập từ XML theo id, severity, đường dẫn tương đối, thông báo và nội dung dòng mã, bỏ số dòng thay đổi. Không có mục thêm hay mất trong cả 420 mục. Cả hai có 5 khuyến nghị phiên bản mới cho work-runtime-ktx, googleid, fragment, core-pip và org.json. Không có XML lịch sử 413 cảnh báo để khẳng định chính xác năm mục nào khác lần cũ. Không sửa Gradle hay nâng thư viện.

**Fixture và công cụ.** Chromium headless đã tải cả ba biến thể qua HTTP loopback, kiểm tra chiều cao cho phép cuộn và xác nhận video tổng hợp phát. Đã thử pairs.py với sáu báo cáo tổng hợp theo A/B, B/A, A/B, gồm trường hợp thiếu GPU. Kiểm tra DEX instrumentation có cờ v7_pixels. Không có ảnh PixelCopy trên host. Rà lại 30 suite Python ngoài trình duyệt sau thay đổi cổng compile-time, trạng thái và chi tiết lỗi giữ nguyên.

### Các suite host lỗi

Đã so cả 23 tên test lỗi Python, loại exception và biểu thức không tìm thấy, trùng trên hai cây. Các assertion kiểm tra chuỗi dưới đây mô tả nguyên nhân trực tiếp, chưa chứng minh hành vi tương ứng có lỗi lúc chạy. Giữ nguyên test và các chức năng đó. Đường dẫn tương đối dưới tools/ trừ eval.

| Suite | Nguyên nhân trên V6 và V7 |
|---|---|
| adaptive-viewport/check-symbol-weights.py | Nhóm TRASH, PRINT, PASTE, TUNE, COPY không khớp chuỗi trọng số 1.9f |
| adaptive-viewport/check-toolbar-sizing.py | Không khớp phép gán textSize = Constants.ADDRESS_TEXT_SIZE_SP |
| minimal-ui/check.py | Không thấy mẫu InlineHelp.wrap(run của Lingua |
| reader-speech/check_engine_advisory.py | Marker chọn giọng bị thiếu khi split, chuỗi thông báo RS04 và RS07 không khớp |
| reader-speech/check_google_tts.py | Không tìm được hai marker guard khởi động/voice, tên package TTS, đối số GOOGLE_TTS và thông báo RS12 |
| reader-speech/check_touch.py | Thiếu marker dispatch Reader, đoạn bảo vệ khi split và dòng menu HEADPHONES |
| reader-speech/check_v2.py | Không tìm thấy cặp stop(activity) và removeSpeechBanner liền nhau |
| reader-speech/check_v31.py | Compact input không khớp it.isEnabled = false, vòng lặp toolbar listOf(back, more) không khớp |
| screen-translate/check.py | Yêu cầu stop nằm ngay đầu activateTab. V6 đã có guard ownership trước đó |
| sheet-ui/check.py | Thiếu bốn mẫu về màu sheet, createTopFade, StateListDrawable và pageSurfaceColor(color) |
| translation-menu/check.py | Chuỗi guard dismissTranslationBanner không khớp |
| eval/run.js | Fixed 10/10, Sticky 10/10 và 0 lỗi an toàn ở cả hai. V6 chạy lại có __edgeRun 21,7 ms vượt 20 ms, scroll 16,1 ms đạt. V7 có 109,0 ms và 20,5 ms vượt 20/18 ms. V6 lịch sử 40,9/29,1 ms. Cùng asset, script và hash integrity 435b005249dd1667. Tải biên dịch đồng thời khác nhau, không dùng delta này để đánh giá rendering Android |

Bảy mục SKIPPED của host-only gồm assembleDebug, testDebugUnitTest, assembleDebugAndroidTest, assembleRelease, lintRelease, RobolectricFixtures và connectedDebugAndroidTest. Các tác vụ chạy riêng được ghi ở bảng trên.

## Lệnh tái lập

~~~sh
python3 tools/check_all.py --host-only
python3 tools/menu-backdrop/check_live_affine.py
python3 tools/rendering-v4/verify-frame-summary.py
./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew :app:assembleRelease :app:lintRelease
./gradlew -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest \
  --tests '*NotifyLocalFirstTest' --tests '*ElasticTouchTest' --tests '*PrivacyDashboardTest' \
  --tests '*SegmentedControlTest' --tests '*FrameCoordinationTest' --tests '*UnifiedAffineTest' \
  --tests '*UnifiedMotionTest' --tests '*MenuAffineMappingTest' --tests '*BackdropLifetimeTest' \
  --tests '*LiveBlurCommandsTest'
~~~

[Quy trình A/B và Perfetto](RENDERING_DEVICE_TEST_V7.md) · [Thiết kế và quyết định](RENDERING_OPTIMIZATION_V7_REPORT.md)
