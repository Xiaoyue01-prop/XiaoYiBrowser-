# Summit V6 · Kiểm thử Honor

So V5 và V6 trên cùng Honor Magic 7 Pro nếu có, với Android/MagicOS, WebView provider, build variant, độ sáng, chế độ nguồn, nhiệt độ, dữ liệu và mức refresh giống nhau. Ghi lại phiên bản và mode thực trước từng lượt. Dùng profile thử nghiệm với nội dung giả lập để giảm metadata riêng tư trong trace.

## Build và đối chiếu hình ảnh

```sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb devices -l
adb shell dumpsys webviewupdate
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell am instrument -w -e menu_backdrop 1 -e v6_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls layered -e v6_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 -e v6_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e morph_source 1 -e v6_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_capsule 1 -e v6_render_counters 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

V5 dùng cờ `v4_render_counters`. V6 chấp nhận cả cờ cũ lẫn mới trên Debug. Cờ compile-time của Release tắt ghi mẫu. Prefix kết quả `summit_v4_*` giữ tương thích. `AFFINE_INVERT` đếm lần gọi inverse, kể cả singular. `MENU_AFFINE_REUSE` đếm hit ổn định của hai ma trận. `TAB_BACKDROP_PREDRAW_CANCEL` đếm listener được gỡ theo owner. `VIEW_VOTE_HIGH` và `VIEW_VOTE_DEFAULT` đếm lần gửi hint, còn `BLUR_BOOST_*` đếm scope và không xác nhận tần số panel. Các counter V5 tiếp tục mô tả lượt draw, capture chẩn đoán, số byte bitmap đã capture và effect install/clear.

Chạy probe PixelCopy riêng với timing. Cùng nền, orientation và frame của contour thì so alignment, mép overscan, rim, highlights, độ trong, refraction và trạng thái source/destination. Cần xem đầu, giữa, cuối, reverse và cancel. Dùng trang test cục bộ động để so nền cuộn, CSS, video hoặc canvas mà không thu nội dung private. Các cờ diagnostic overscan và fixture tĩnh đã có trong [Menu Backdrop device test](tools/menu-backdrop/DEVICE-TEST.md).

## Trace, workload và idle

```sh
adb shell perfetto --query
adb push tools/rendering-v4/perfetto.pbtxt /data/local/tmp/summit-v6.pbtxt
adb shell perfetto --txt -c /data/local/tmp/summit-v6.pbtxt -o /data/misc/perfetto-traces/summit-v6.pftrace
adb pull /data/misc/perfetto-traces/summit-v6.pftrace
trace_processor_shell -q tools/rendering-v4/frame-summary.sql summit-v6.pftrace
```

Warm up 3 lần. Chạy ít nhất 10 cặp V5/V6 luân phiên cho mỗi workload chính và mức Hz thiết bị thực sự cung cấp. Cùng SQL cho P50/P90/P95/P99, longest, jank đã phân loại và deadline misses. So expected/actual FrameTimeline, UI thread, RenderThread, WebView renderer và GPU tracks riêng. Budget tham khảo 16,67/11,11/8,33 ms ở 60/90/120 Hz. Ghi thời gian từ event input đến frame phản ánh input nếu trace đủ correlation, hoặc dùng camera tốc độ cao. Đo allocation rate, GC, peak memory và power trong lượt khác. Một frame duration không phải input latency.

Đo idle riêng khi Home/WebView đứng, sheet đang mở và app resume. Phân biệt trang động có chủ đích và animation cần dừng khi settle. So counters bật/tắt và dùng lượt tắt counters cho timing chính. Có thể bật FrameMetrics trên Debug bằng `adb shell setprop log.tag.SummitMotion DEBUG` rồi xem `adb logcat -s SummitMotion`. `drawP95` và `commandIssueP95` là metric Android của stage tương ứng, không đại diện toàn bộ CPU hoặc thời lượng RenderThread. Metric GPU có thể không sẵn có. Chuyển log tag về INFO sau lượt đo.

## Ma trận hồi quy

Cột trạng thái áp dụng cho thiết bị vật lý. Các kiểm tra host liên quan được ghi trong bảng Before/After. Các ca có kết quả host vẫn cần so trực quan trên Honor.

| # | Kịch bản | Trạng thái Honor |
|---|---|---|
| 1 | Homepage dock trái | Chưa chạy |
| 2 | Homepage dock phải | Chưa chạy |
| 3 | ElasticPull tám hướng | Chưa chạy |
| 4 | Thả chậm và nhanh | Chưa chạy |
| 5 | Chạm lại khi spring đang nảy | Chưa chạy |
| 6 | Đổi Smart Reach liên tục | Chưa chạy |
| 7 | Rail Fusion | Chưa chạy |
| 8 | Reader Fusion | Chưa chạy |
| 9 | PageMenu mở đóng nhanh | Chưa chạy |
| 10 | Submenu resize | Chưa chạy |
| 11 | MenuTabs mở, đóng, đổi tab | Chưa chạy |
| 12 | Frozen MenuTabs backdrop | Chưa chạy |
| 13 | Search Pill morph | Chưa chạy |
| 14 | Selection Pill | Chưa chạy |
| 15 | Smart Action | Chưa chạy |
| 16 | Segmented Control | Chưa chạy |
| 17 | BrowserBottomSheet | Chưa chạy |
| 18 | Sheet đặc | Chưa chạy |
| 19 | Sheet kính mờ | Chưa chạy |
| 20 | CSS animation trong WebView | Chưa chạy |
| 21 | Video | Chưa chạy |
| 22 | Canvas | Chưa chạy |
| 23 | Xoay ngang trái | Chưa chạy |
| 24 | Xoay ngang phải | Chưa chạy |
| 25 | Xoay về dọc | Chưa chạy |
| 26 | Đổi sáng tối giữa animation | Chưa chạy |
| 27 | Private browsing | Chưa chạy |
| 28 | Background và resume | Chưa chạy |
| 29 | Nhiều animation và nhiều hold cùng target | Chưa chạy |
| 30 | Thao tác nhanh liên tục | Chưa chạy |
| 31 | Toolbar PillClip | Chưa chạy |
| 32 | Nested glass | Chưa chạy |

Giữ trace theo revision, workload, Hz và lần chạy. Ghi FAIL theo bước tái hiện và thiết bị. Dùng nhóm rollback tương ứng khi hình ảnh hoặc hành vi lệch baseline. [Rollback](RENDERING_ROLLBACK_V6.md)
