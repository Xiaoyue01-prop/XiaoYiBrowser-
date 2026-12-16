# Kiểm thử Summit V5 trên thiết bị

Đối chứng bằng V4.1.2 PillClip và V5 trên cùng Honor Magic 7 Pro nếu có, cùng Android/MagicOS, WebView provider, build variant, độ sáng, chế độ nguồn, nhiệt độ và bộ tab test. Ghi lại phiên bản thực tế và mode màn hình thiết bị cung cấp. Dùng profile thử nghiệm và dữ liệu không riêng tư. Giữ `FLAG_SECURE` và dùng workload private với fixture giả lập. Trace có thể chứa metadata cửa sổ, ứng dụng và process.

## Build và probe pixel

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb devices -l
adb shell dumpsys webviewupdate
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e menu_backdrop 1 -e v4_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls layered -e v4_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 -e v4_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_capsule 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e morph_source 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Các probe PixelCopy chạy tách khỏi lượt đo frame. Dùng cùng backend mặc định Live Affine, sau đó kiểm tra overscan riêng trên fixture tĩnh và fallback sang live khi trang động. Khi probe quang học, so trên cùng input ở các mốc contour trước, giữa, sau transition. So rim, blur, refraction, tint, opacity, fallback, layout và đóng/mở lại. [Fixture Menu Backdrop](tools/menu-backdrop/DEVICE-TEST.md)

## Ma trận tương tác

| Nhóm | Kiểm chứng |
|---|---|
| Home và dock | Home trái/phải, kéo và nhả nhanh/chậm theo tám hướng, đảo hướng, giữ rồi chạm lại, chuyển Smart Reach hai chiều, Rail Fusion |
| Menu | PageMenu mở/đóng nhanh, Menu/Submenu resize, menu reverse về nút thật, sheet đóng giữa spring, MenuTabs 1/10/30/100 tab, freeze/reflow/handoff, regular và private |
| Reader và Selection | Reader Reach và Liquid Fusion, Selection Pill khi bôi đen rồi cuộn, Smart Action chờ kết quả, bắt đầu/hủy hai spinner |
| Search và controls | Search Pill và suggestion, IME, Segmented Control giữ/kéo/đảo chiều, touch ngay khi morph đang settle |
| Lifecycle | Xoay ngang trái/phải và về dọc, recreate, overlay đóng nhanh, background/resume, đổi theme sáng/tối trong lúc animation |
| Overlap | Kích hoạt blur toolbar với PageMenu hoặc Orb. Cho một hold kết thúc trước hold khác. Quan sát chung target, hai Window (main và overlay), detach sampler, idle sau khi hold cuối kết thúc |
| Nội dung live | CSS/video/canvas chuyển động dưới kính khi WebView đứng yên, scroll và fling. So vị trí, clipping PillClip, frame đầu/cuối và bám tay ở tám hướng |

## Perfetto và lặp phép đo

```sh
adb shell perfetto --query
adb push tools/rendering-v4/perfetto.pbtxt /data/local/tmp/summit-v5.pbtxt
adb shell perfetto --txt -c /data/local/tmp/summit-v5.pbtxt -o /data/misc/perfetto-traces/summit-v5.pftrace
adb pull /data/misc/perfetto-traces/summit-v5.pftrace
trace_processor_shell -q tools/rendering-v4/frame-summary.sql summit-v5.pftrace
```

Chạy cùng query V5 cho trace của cả hai bản. Query báo P50/P90/P95/P99 và longest theo surface-frame token, jank trên token được phân loại, cùng số token gắn nhãn deadline missed. Đọc expected vs actual frame và loại jank trong trace. Các budget tham chiếu là 16,67 / 11,11 / 8,33 ms ở 60 / 90 / 120 Hz. So deadline thực khi thiết bị dùng VRR. FrameTimeline nhóm theo process ứng dụng và token bề mặt. Dùng track riêng cho RenderThread, WebView renderer và GPU trong Perfetto hoặc Android Studio System Trace. Thiết bị có thể thiếu một số data source.

Warm-up 3 lượt rồi lấy ít nhất 10 cặp V4.1.2/V5 xen kẽ cho mỗi chế độ máy hỗ trợ. Ghi số frame, build, refresh, nhiệt, p50/p90/p95/p99, worst frame, missed deadline và jank. Dành lượt riêng cho allocation/GC, peak memory, power và idle. Để đo input-to-visual ở tải thực, ghép event input với frame hiển thị phản ánh gesture hoặc dùng đo camera tốc độ cao riêng. Duration của frame không đại diện cho input latency.

Các counter `summit_v4_*` dùng chung tên với baseline ở instrumentation. `BLUR_CALLBACK` đếm callback Choreographer, `BLUR_OWNER_FRAME` mới ở V5 đếm hold đang thực thi, `BLUR_INVALIDATE` đếm các lời gọi invalidate. Các counter capture áp dụng cho diagnostic capture, `TAB_BACKDROP_PUBLISHED` đếm publish, và counter optics hiện tại đo effect của `LiquidGlassBlurView`. Dùng lượt có và không bật counters để xác định overhead. Binder/window frame-rate votes, frames được present và GPU work cần trace thiết bị riêng.

Rollback nhóm tương ứng nếu hình ảnh hoặc cảm giác kéo khác baseline, frame đầu/cuối bị trễ, hoặc vote còn cao khi đã idle. Chỉ kết luận lợi ích khi độ lệch lặp lại lớn hơn nhiễu giữa lượt.
