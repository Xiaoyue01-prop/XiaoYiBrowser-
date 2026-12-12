# Kiểm thử Menu Backdrop V1 trên Android

Dùng bản debug trên Android 16 trở lên, thiết bị thật có tăng tốc phần cứng và WebView cập nhật. Chạy trên cùng phiên bản WebView, cấu hình màn hình và tần số quét khi so sánh các backend.

## Cài và chọn backend

Từ thư mục Summit, build và cài APK debug và APK instrumentation. Trên Linux, bản ZIP gốc dùng CRLF cho Gradle wrapper nên có thể gọi wrapper như sau.

```sh
bash -c 'source <(tr -d "\r" < gradlew)' ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell setprop log.tag.SummitMenuBackdrop DEBUG
```

Chọn backend qua log property trong debug. Đóng Menu rồi mở lại để lựa chọn áp dụng cho phiên mới. Cờ Legacy ưu tiên nếu cả hai đều bật.

| Backend | `log.tag.SummitGlassLegacy` | `log.tag.SummitGlassOverscan` |
| --- | --- | --- |
| Legacy | DEBUG | INFO |
| Live Affine | INFO | INFO |
| GPU Overscan | INFO | DEBUG |

```sh
adb shell setprop log.tag.SummitGlassLegacy INFO
adb shell setprop log.tag.SummitGlassOverscan INFO
adb shell am instrument -w -e menu_backdrop 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Probe `menu_backdrop` lấy PixelCopy của cửa sổ hardware và kiểm tra 32 trạng thái affine của `MenuCardLayout` với nền native. Probe `optical_glass` kiểm tra lens và WebView theo baseline đã có. Chuỗi đầu ra của instrumentation phải báo PASS. Trạng thái xác định của probe không thay thế các thao tác chạm thật bên dưới.

## Trang WebView cho ảnh đối chứng

Từ thư mục Summit, chạy server thử nghiệm chỉ trên loopback.

```sh
python3 -m http.server 8765 --bind 127.0.0.1 --directory tools/menu-backdrop
```

Ở terminal khác:

```sh
adb reverse tcp:8765 tcp:8765
adb logcat -v time -s SummitMenuBackdrop SummitMotion
```

Mở `http://127.0.0.1:8765/summit-glass-grid.html` trong một tab thường. Dùng đúng URL này để đánh dấu fixture tĩnh. Đợi tải xong rồi mở Menu. Ở chế độ GPU, đợi log `draw=overscan` trước khi bắt đầu ca steady-state. Nếu log chỉ có `draw=live`, ghi nhận fallback và chẩn đoán capture trước khi kết luận về GPU. Mở một trang động hoặc cùng fixture với query string để kiểm tra đường fallback live. Release mặc định Live Affine. Các log property không chọn backend cho release.

## Ma trận nghiệm thu

1. Ghi ảnh nền khi Menu đóng. Lặp lại Legacy, Live Affine và GPU trên cùng khu vực, cuộn trang về cùng vị trí trước mỗi lượt.
2. Trong Menu chính, Menu trang và submenu có chiều cao khác nhau, kéo theo N, NE, E, SE, S, SW, W, NW. Kéo từ tâm, cạnh và góc trên vùng nhận gesture. Giữ ở biên khả dụng, đổi hướng, thả hết nhịp hồi và kéo lại trước khi nhịp hồi kết thúc. Với dọc trên ScrollView, kiểm tra ưu tiên cuộn vẫn theo baseline. Dùng probe xác định mức 12 dp nếu biên màn hình giới hạn quãng chạm.
3. Ở lõi, so các giao điểm lưới, độ nghiêng và khoảng cách dòng với nguồn ở cùng tọa độ. Mục tiêu đăng ký ±1 px khi so với ảnh đối chứng đã áp cùng blur. So riêng vành với lens đang bật. Kiểm tra cạnh cửa sổ, clipping, vùng alpha trống, đường nối, vệt mờ ở biên crop và nhảy hình khi đổi backend hoặc nhấc tay.
4. Chạy portrait, landscape và tablet, cả light/dark. Lặp mở/đóng nhanh, Back lúc đang hồi, submenu đổi kích thước, thu Menu vào compact Pill và mở lại. So hình dáng và quỹ đạo với Legacy. Kiểm tra hồi quy MenuTabs opaque/top fade/freeze và Rail Fusion/Address Pill quanh các thao tác này.
5. Kiểm tra invalidation bằng cuộn, zoom, reload fixture, xoay cửa sổ, đổi chế độ màu, thay tab và bỏ Menu trước khi callback capture quay về. Dùng frame mới sau khi nguồn đã sẵn sàng. Kiểm tra capture cũ bị bỏ, acquisition lỗi trả về live, lần mở kế tiếp vẫn hoạt động. Với debug GPU, thử crop vượt ngân sách hoặc tắt server để kiểm tra đường fallback.

## Đo hiệu năng

- Bật `adb shell setprop log.tag.SummitMotion DEBUG` để lấy p50/p95/p99 và GPU p95 ở đoạn mở/đóng. Dùng Perfetto FrameTimeline cho steady drag/hold/release, ghi mỗi đoạn riêng.
- So ít nhất 10 lượt sau warm-up, trên cùng refresh rate. Đo p50/p95/p99, deadline miss, peak/steady graphics memory, số lần render crop và cấp phát. Chạy lượt perf độc lập với PixelCopy và ghi màn hình.
- Khi đóng Menu, tag `SummitMenuBackdrop` báo capture attempts, capture thành công, lần khởi tạo hàng đợi buffer, kích thước texture cuối và thời gian capture cuối. Đây là bộ đếm do app quản lý. Dùng Perfetto và graphics memory của thiết bị để đo buffer trung gian/driver. GPU fixture ổn định dự kiến một capture và không có capture bổ sung trong kéo/thả. Các backend live vẫn có blur GPU khi HWUI cần cập nhật.
