# Summit Selection Precision V1.4

Nguồn gốc là `Summit-Selection-Precision-V1.3-NativeScrollIsolation.zip`.

## Nguyên nhân và mức độ xác minh

**Selection Pill hiện lại khi đang kéo.** V1.3 dùng trạng thái chạm của Activity và khoảng nghỉ 240 ms kể từ lần thay đổi hình học gần nhất. Trên đường xử lý WebView dùng compositor đồng bộ, Chromium tạo tay nắm bằng `PopupTouchHandleDrawable`. View của popup chuyển tọa độ sự kiện sang hệ tọa độ WebView rồi chuyển sự kiện thẳng vào `EventForwarder.onTouchHandleEvent`. Giữ ngón tay đứng yên ở mép có thể làm cả rect lẫn scroll offset ngừng thay đổi. Khi đó bộ đếm V1.3 hết hạn dù thao tác kéo vẫn đang diễn ra. Chromium gọi `ActionMode.hide()` với thời hạn mặc định khi bắt đầu giữ toolbar và gia hạn trong lúc kéo hoặc cuộn. Khi kết thúc, Chromium có thể gọi `hide(300)` hoặc tạo lại ActionMode cho vùng chọn đã cập nhật. [Popup tay nắm của WebView](https://github.com/chromium/chromium/blob/4f5378f2df81a67eb01ce995fc2b4afd7f5a60f9/android_webview/java/src/org/chromium/android_webview/PopupTouchHandleDrawable.java) · [Chromium SelectionPopupControllerImpl](https://github.com/chromium/chromium/blob/4f5378f2df81a67eb01ce995fc2b4afd7f5a60f9/content/public/android/java/src/org/chromium/content/browser/selection/SelectionPopupControllerImpl.java)

**Auto-scroll trên Honor/MagicOS.** Mã upstream cho thấy Android cập nhật đầu mút vùng chọn qua `MoveRangeSelectionExtent`. Blink có thể cuộn để đưa đầu mút đó vào vùng thấy được qua `RevealSelection`. Đường `StartAutoscrollForSelectionToPoint` được biên dịch cho iOS trong snapshot này. WebView dùng compositor đồng bộ lấy tay nắm từ client của WebView. Popup của tay nắm tự tắt clipping cửa sổ. Có thể cắt vùng nội dung ở lớp cha của WebView mà popup vẫn nhận chạm. Đường có browser compositor dùng tay nắm composited. Chrome trên Honor là một tham chiếu hành vi, còn WebView nguyên bản trên cùng Honor và cùng trang mới là đối chứng cùng provider. Mã upstream giải thích hai đường xử lý nhưng chưa xác định điều kiện nào gây lỗi trên phiên bản WebView của Honor. [Tay nắm và đường render trên Android](https://github.com/chromium/chromium/blob/4f5378f2df81a67eb01ce995fc2b4afd7f5a60f9/content/browser/renderer_host/render_widget_host_view_android.cc) · [Đường cập nhật vùng chọn trong Blink](https://github.com/chromium/chromium/blob/4f5378f2df81a67eb01ce995fc2b4afd7f5a60f9/third_party/blink/renderer/core/frame/web_local_frame_impl.cc) · [Cuộn để lộ đầu mút vùng chọn](https://github.com/chromium/chromium/blob/4f5378f2df81a67eb01ce995fc2b4afd7f5a60f9/third_party/blink/renderer/core/editing/frame_selection.cc)

**Toolbar Android và geometry.** Trong AOSP, `FloatingActionMode.hide()` cập nhật trạng thái hiển thị của floating toolbar. `onGetContentRect()` cung cấp hình học neo cho chính toolbar đó. V1.3 gọi callback provider để lấy rect thật trước, giữ bản sao cho pill rồi trả rect ngoài màn hình cho AOSP. Source upstream không cho thấy AOSP gửi rect đã park ngược lại cho cơ chế kéo hoặc cuộn của Blink. Ảnh hưởng thực tế trên OEM cần được đo qua các chế độ callback, hide và park của đối chứng. [AOSP FloatingActionMode](https://github.com/aosp-mirror/platform_frameworks_base/blob/master/core/java/com/android/internal/view/FloatingActionMode.java) · [Android ActionMode API](https://developer.android.com/reference/android/view/ActionMode)

## Thay đổi V1.4

- `SummitWebView` trả về một `ActionMode` chuyển tiếp qua SDK công khai. Nó ghi nhận yêu cầu `hide` từ provider và chuyển tiếp tới ActionMode thật. Các menu item, callback lệnh native và vòng đời selection vẫn do provider và Android quản lý.
- `SelectionStability` giữ pill ẩn khi nhận tín hiệu giữ toolbar từ provider, kể cả khi rect và offset đứng yên. Tín hiệu thả từ provider, hoặc ActionMode mới sau khi kéo, đưa pill trở lại luồng chờ ổn định. Một lần chạm đang giữ mà Activity thấy vẫn chặn pill. Với provider không phát cùng tín hiệu, cơ chế theo dõi geometry của V1.3 vẫn hoạt động. Nếu provider gửi tín hiệu giữ nhưng không gửi tín hiệu thả tương thích, pill có thể chờ đến ActionMode kế tiếp. Các thời lượng là hành vi quan sát được trong source Chromium, không phải hợp đồng về thao tác kéo của Android SDK.
- V1.4 giữ cả `ActionMode.hide()` do Summit gọi lẫn `parkedCoordinate` trong bản chính để bảo vệ hành vi ẩn menu đã báo cáo từ V1.2. Reader giữ ActionMode của TextView. Code giao diện kính, Notify Me, Smart Organizer và hành vi pill địa chỉ giữ nguyên so với V1.3.
- Việc cuộn và tốc độ cuộn vẫn do provider điều khiển. Android WebView không công bố API đặt tốc độ cuộn cho thao tác kéo tay nắm. V1.4 không can thiệp vào tốc độ hoặc tự phát lệnh cuộn.

## WebView đối chứng

`NativeSelectionLabActivity` có trong APK debug. Hai engine chạy cùng bộ assets và cùng provider. Trang **Trang dài** cuộn ở document. **Scroll container** giữ document tại 0 và chỉ cuộn vùng `overflow:auto`. Script của fixture chỉ đọc offset, chiều cao visual viewport và trạng thái đã chọn. Log không chứa văn bản được chọn.

| Chế độ | So sánh |
| --- | --- |
| WebView nguyên bản | Android WebView trực tiếp, menu gốc làm mốc |
| SummitWebView trần | Cùng host, khác lớp WebView, chưa gắn controller |
| Callback + rect thật | Gắn callback của Summit, trả rect provider, bỏ hide bổ sung của Summit |
| Chỉ Summit hide() | Giữ rect thật, bật thêm hide ở lớp Summit |
| Chỉ rect ngoài màn hình | Park tại −1.000.000, bỏ hide bổ sung của Summit |
| Hide + rect −10000 | Đổi khoảng cách park để so với V1.3 ở cùng viewport |
| V1.3 | Park và hide như baseline, Selection Pill dựa trên geometry và chạm Activity |
| V1.4 | Cùng điều kiện như V1.3, thêm tín hiệu hide từ provider |

Các chế độ luôn giữ yêu cầu hide của Chromium. Vì vậy, so sánh **Chỉ Summit hide()** với **Callback + rect thật** đo riêng hide bổ sung của Summit. Các chế độ debug có thể hiện menu Android để đối chứng. Chế độ V1.3 và V1.4 là đường dùng để kiểm tra hồi quy menu.

Các tùy chọn viewport thay đổi bottom reserve và vertical insets. So **Sát mép, giữ insets** với **Sát mép, xóa insets dọc** để giữ nguyên kích thước view. So **Chừa thanh hệ thống** với **Thêm khoảng trống đáy** để thay đổi mép viewport. **Clip đáy** cắt 24 dp ở lớp cha mà không đổi chiều cao WebView. **Theo dõi chạm** bật hoặc tắt đường quan sát chạm của Selection Pill. Mọi sự kiện Activity đều được ghi log và đi tiếp qua dispatch chuẩn. Fixture không chạy các script và overlay của trình duyệt Summit đầy đủ. So sánh thêm trong app chính để bao phủ EdgeScript, adaptive viewport, pull-to-refresh và pill địa chỉ.

Dùng Gradle 9.7.0, Android SDK platform 37.0 và Build Tools như cấu hình CI.

```bash
gradle assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell am start -n com.example.webedge/.NativeSelectionLabActivity
adb logcat -v time -s SummitSelectionLab:I
```

## Quy trình trên Honor

1. Ghi model, phiên bản MagicOS/Android, Chrome và package/version WebView trong tiêu đề fixture. Bắt đầu với **WebView nguyên bản**, **SummitWebView trần**, **V1.3** và **V1.4**, trên cả hai trang. Chọn chế độ rồi bấm **Chạy lại**.
2. Chọn một từ gần giữa viewport. Nắm chính tay nắm native và kéo xuống mép, giữ ít nhất 3 giây. Nhích thêm khoảng ngắn, rời mép rồi thả. Để thử mép trên, cuộn vào giữa trang trước khi chọn từ. Ghi offset khi kéo, khi giữ và sau thả, cùng tình trạng vùng chọn, pill và menu. Nếu cuộn, tính tốc độ bằng chênh lệch offset chia chênh lệch timestamp trong khoảng tay giữ yên.
3. Nếu WebView nguyên bản cuộn mà SummitWebView trần không cuộn, tập trung vào khác biệt lớp và host. Nếu cả hai cuộn nhưng V1.3 không cuộn, chạy các cặp hide/rect, sau đó đổi từng tùy chọn viewport, clip và chạm. Nếu fixture cuộn nhưng app chính không cuộn, ưu tiên so biên WebView, thanh hệ thống, layout adaptive, pill địa chỉ lớn/nhỏ và các can thiệp EdgeScript.
4. Nếu cả WebView nguyên bản và Summit đều không cuộn trong cùng điều kiện, lặp lại với Chrome và ghi nhận provider cụ thể trước khi kết luận về MagicOS. Có thể phục vụ cùng thư mục fixture qua HTTP cục bộ để dùng cùng hai trang trong Chrome và Summit đầy đủ. Với thiết bị nối ADB, chạy `python3 -m http.server 8765 --bind 127.0.0.1 --directory app/src/debug/assets/selection-lab` trên máy build, rồi `adb reverse tcp:8765 tcp:8765`. Mở `http://127.0.0.1:8765/document.html` hoặc `container.html`. Nếu cấu hình cleartext của bản cài chặn HTTP, dùng một địa chỉ HTTPS cho đúng hai fixture.
5. Trong V1.4, kiểm tra pill biến mất suốt lần giữ yên và chỉ hiện lại sau thả. Tìm `provider hide(...)`, `pill hidden`, `pill shown` và các sự kiện tạo/hủy ActionMode. Nếu log Activity không có DOWN/UP trong khi tín hiệu provider xuất hiện, đó là bằng chứng đường chạm riêng của tay nắm. Thử thêm xoay máy, zoom, đổi tay nắm, Sao chép rồi Dán vào ô clipboard, Chọn tất cả và cuộn thường sau khi đóng vùng chọn. Thử Dịch và Reader trong Summit đầy đủ. Kiểm tra không có menu Android chớp lúc chọn, kéo, thả hoặc đổi focus.

## Kết quả kiểm thử

- **Build.** APK debug và APK instrumentation được build bằng Gradle 9.7.0, JDK 21 và SDK 37.0. Chữ ký APK hợp lệ. Kiểm tra manifest và assets xác nhận có Activity đối chứng cùng hai trang. V1.4 là phiên bản của tính năng Selection Precision. APK vẫn dùng mã phiên bản 8 và phiên bản ứng dụng 1.2 của baseline.
- **Gradle unit test.** 36/36 ca qua trong bảy bộ test.
- **Android lint.** `lintDebug` hoàn tất với 0 lỗi, 381 cảnh báo và 2 gợi ý trong toàn dự án. Lint ghi nhận Activity đối chứng chưa có xử lý riêng nếu tiến trình render WebView dừng và nhãn của fixture dùng tiếng Việt trực tiếp.
- **Mô phỏng chính sách, JVM.** 33/33 ca qua, gồm giữ im quá thời hạn hide, rect đổi trong lúc giữ, tín hiệu kết thúc, độ trễ và bắt đầu ActionMode mới.
- **Chromium desktop, mô phỏng.** 16/16 ca DOM hiện có qua. Các ca này bao phủ context menu trong trang và bảo vệ vùng chọn. Cả hai fixture cũng qua kiểm tra offset thử trong Chromium desktop (2/2).
- **Máy ảo AOSP Android 16.** Ảnh Google APIs vượt dung lượng khi giải nén. Ảnh AOSP nhỏ hơn khởi chạy được bằng TCG vì Cloud không có KVM. ADB xác nhận Android 16 và nhận diện `com.android.webview` 133.0.6943.137 là provider ưu tiên. Sau khi Package Manager xuất hiện, lệnh cài vẫn trả về `Error: device is still booting`. Log hệ thống cho thấy lần khởi động đầu còn ở pha dexopt. Chưa chạy thao tác kéo tay nắm trong máy ảo. Mã Chromium theo đúng tag 133.0.6943.137 cũng có tín hiệu hide mặc định khi bắt đầu kéo và nhánh 300 ms khi mở lại toolbar. [Chromium WebView 133.0.6943.137](https://github.com/chromium/chromium/blob/133.0.6943.137/content/public/android/java/src/org/chromium/content/browser/selection/SelectionPopupControllerImpl.java)
- **Android thật.** Chưa kiểm tra thao tác kéo trên Honor/MagicOS. Trạng thái auto-scroll, tốc độ và tương thích menu Android của thiết bị đó vẫn cần xác minh.
