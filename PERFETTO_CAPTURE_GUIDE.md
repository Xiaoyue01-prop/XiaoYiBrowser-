# Summit V4 · Đo frame trên Honor

Trạng thái: SDK/adb có sẵn ở host; chưa có thiết bị để thực thi trace. Không cần root. Dùng máy/profile thử nghiệm không có tài khoản, dữ liệu riêng tư hay FLAG_SECURE bị vô hiệu. Không lưu ảnh/traces của browsing thật. Trace có metadata process/window, nên xem và lọc trước khi chia sẻ.

## Chuẩn bị
- Dùng ZIP V4 đầu vào và V4 tiếp tục trên cùng WebView/MagicOS, cùng variant, tần số quét, độ sáng/chế độ pin, nhiệt độ, dữ liệu test. Không so debug với release. Ghi phiên bản và kết quả `adb devices`, `adb shell dumpsys webviewupdate` trên máy test; chỉ ghi các thông tin cần thiết. Android Studio System Trace là lựa chọn thay thế khi CLI không hỗ trợ.
- Build theo `VERIFICATION.md`; giữ các signing/profile riêng. Dùng `tools/menu-backdrop/DEVICE-TEST.md` cho fixture loopback và probe. Không mở URL thật khi ghi.
- Kiểm tra `adb shell perfetto --query` và `adb shell atrace --list_categories`. Nếu data source/category thiếu, ghi N/A và chỉ chỉnh bản sao config; không giả lập GPU data.

```sh
adb push tools/rendering-v4/perfetto.pbtxt /data/local/tmp/summit-v4.pbtxt
adb shell perfetto --txt -c /data/local/tmp/summit-v4.pbtxt -o /data/misc/perfetto-traces/summit-v4.pftrace
adb pull /data/misc/perfetto-traces/summit-v4.pftrace ./summit-v4.pftrace
```

Lệnh ghi khoảng 20 giây. Thao tác một workload chuẩn hóa trong lúc ghi (dùng terminal riêng). Đặt tên file theo revision, workload, variant, Hz, round. Warm up 3 lượt, chạy ít nhất 10 cặp V4 đầu vào/V4 tiếp tục xen kẽ; báo số frame và biến động. Không dùng screen recording hoặc PixelCopy cùng lượt đo performance. Sau khi sao lưu file test, xóa trace trên máy bằng đường dẫn chính xác nếu không cần.

## Workload
1. Home/web idle, nội dung CSS/video/canvas động dưới kính; scroll/fling. Đo riêng idle và dynamic.
2. Home lệch trái/phải, Rail Fusion, Smart Reach, drag tám hướng, reversal, release nhanh/chậm.
3. MenuTabs 1/10/30/100 tab giả lập: open/close/reflow, cached handoff, mode regular/private; không capture private content.
4. Menu, nested submenu, selection, Reader, segmented control, IME, banner, overlay.
5. Xoay trái/phải/dọc, light/dark, recreation, tab switch, fullscreen/PiP. Mỗi scenario ghi riêng.

## Đọc kết quả
Mở bằng Perfetto UI hoặc Android Studio. Chọn FrameTimeline của window/app, tách expected/actual deadline và jank reason; ghi P50/P95/P99, jank%, số frame và longest frame. So riêng main thread, RenderThread, WebView process và GPU nếu thiết bị cung cấp timing. Không xem số invalidate là số GPU draw. Tần số 60/90/120 Hz chỉ khi máy có hỗ trợ; dùng deadline thật chứ không ép 16ms. Ghi scheduler/CPU time, ART GC, allocation/peak memory từ công cụ phù hợp, không suy từ CPU box-blur host.

Probe có sẵn: `SummitMotion` opt-in debug với `adb shell setprop log.tag.SummitMotion DEBUG` (FrameMetrics có overhead; chạy lượt riêng; log chỉ số tổng hợp). `SummitMenuBackdrop` log capture/buffer counters và `SummitMenuOverscanCapture` trace section dành fixture; ghi N/A nếu đường production live không phát sinh capture. Tắt các tag bằng INFO sau đo. Chưa có số đếm đầy đủ effect install/invalidate/request/callback và chưa đo overhead của instrumentation mới; không suy đoán. GPU timing, năng lượng và allocation Android vẫn là gate.

```sh
adb shell am instrument -w -e menu_backdrop 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls layered com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e morph_source 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e preview_durability 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e tab_webview_ownership 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Chạy tổng hợp FrameTimeline bằng `trace_processor_shell -q tools/rendering-v4/frame-summary.sql summit-v4.pftrace`. Query nhóm process/token bề mặt, bỏ slice chưa hoàn tất, dùng duration lớn nhất trên mỗi token và nearest-rank percentile. Jank% dùng số token đã được FrameTimeline phân loại làm mẫu số. Xem riêng expected deadline và timing theo thread/GPU trên UI. Host chỉ kiểm tra SQL với fixture SQLite tổng hợp (`python3 tools/rendering-v4/verify-frame-summary.py`); kiểm tra schema và truy vấn trên trace thật còn mở.

Chạy counters trong checkout thử nghiệm và tách lượt có probe PixelCopy khỏi lượt đo frame. Mỗi lượt dùng cùng workload, nhiệt độ, build và refresh. Kiểm tra độ lệch giữa khi bật và tắt counters. [Các patch và scope đo](docs/rendering/v4/EXPERIMENTS.md)
