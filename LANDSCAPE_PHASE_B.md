# Summit · Dock ngang pha B

Landscape dùng dock cạnh **Phải** mặc định. Đổi cạnh trong **Menu chính → Cài đặt → Vị trí thanh công cụ khi xoay ngang**. Lựa chọn được lưu trong `Store` và áp dụng ngay khi đổi ở landscape. Portrait dùng dock đáy.

## Các bước

| Bước | Kết quả |
| --- | --- |
| 1. Cạnh dock và rail | `DockLayout` tính vị trí, vùng chạm, khoảng né và hướng mở của các bề mặt. Thứ tự rail từ trên xuống là **Tab → Menu trang → Menu chính → Orb**. Kính lúp là nút riêng dưới rail. |
| 2. Kính lúp và thanh địa chỉ | Morph hai chiều dùng `LiquidMotionEngine` với nút kính lúp là nguồn. Ô nhập, tiến độ tải, nút xóa, nút hủy và gợi ý dùng lại các View và luồng nhập liệu của toolbar. |
| 3. Menu, tìm trong trang và Reader | Menu chính, menu trang, hộp chọn hệ chữ, thẻ Live Activity và thanh Find đặt về phía trong màn hình. Tab switcher vẫn phủ toàn cửa sổ và morph từ chính nút Tab. Reader mở từ vị trí của nút gọi và dùng toolbar ngang gọn của Reader; menu Reader ưu tiên phía trong. Menu chọn có thể dùng bố cục trên/dưới nếu thiếu chỗ theo chiều ngang. Các sheet công cụ giữ bố cục và detent riêng. |
| 4. Ẩn/hiện rail | Dùng lại hướng cuộn WebView, `setBarHidden` và cấu hình tự ẩn của toolbar. Rail co về kính lúp và bung trở lại bằng morph. Tạm dừng cập nhật từ cuộn khi bàn phím, tìm kiếm, menu, sheet, Reader hoặc video toàn màn hình đang mở. |
| 5. Cài đặt | Trái và Phải được lưu theo tên enum. `AUTO` là giá trị dành sẵn, chưa có giao diện hay bộ đoán tay. |
| 6. Camera và viewport | Theme riêng của MainActivity dùng `windowLayoutInDisplayCutoutMode="always"`. WebView nằm sát mép và nền Activity lấy màu trang đã báo. Rail và kính lúp chừa inset vật lý hoặc vùng cử chỉ Back, lấy giá trị lớn hơn. Vùng chụp Live Translate chừa cạnh đang có dock. |

Cửa sổ thấp cho phép cuộn riêng rail theo chiều dọc. Mỗi ô vẫn cao 48dp và kính lúp ở ngoài vùng cuộn. Khi IME chỉ để lại một dải hẹp, ưu tiên nút kính lúp và ô nhập. Quay lại vẫn đi qua cử chỉ hệ thống hoặc hành động Quay lại trong Orb. Rail chừa vùng cử chỉ hệ thống và dùng các vùng nhận chạm thông thường, nên không cần khai báo loại trừ cử chỉ.

WebView nhận inset cạnh qua `PageEdgeController` và giữ vùng vẽ sát mép. Trang hỗ trợ safe-area của WebView có thể dùng inset đó để chừa chỗ cho nội dung tương tác. Trang tự bố trí phần tử sát mép và bỏ qua safe-area vẫn có thể bị kính nổi che một phần. Bố cục của các trang đó phụ thuộc vào CSS của trang và phiên bản WebView. Edge JS giữ nguyên.

## File thay đổi

- **Thêm** `LANDSCAPE_PHASE_B.md`.
- **Sửa bố cục và cấu hình** `DockLayout.kt`, `MainActivity.kt`, `ToolbarController.kt`, `Store.kt`, `AndroidManifest.xml`, `res/values/themes.xml`.
- **Sửa bề mặt liên quan** `MenuController.kt`, `OrbMenuController.kt`, `FindBarController.kt`, `AnchoredChoiceMenu.kt`, `AnchoredChoiceMenuPlacement.kt`, `ReaderModeController.kt`, `ReaderSuggestionController.kt`, `PageEdgeController.kt`.
- **Mở rộng test** `DockLayoutTest.kt`, `AnchoredChoiceMenuPlacementTest.kt`.
- **Số file xóa** 0.

## Kiểm chứng

- JVM host chạy 21 test cho dock, vị trí menu chọn và xếp tab. Trong đó có hai hướng cutout, cả hai cạnh dock, chiều cao rail ngắn và điều kiện chặn đổi trạng thái khi cuộn. Bộ test trạng thái IME qua 10/10.
- Kiểm tra mã nguồn `adaptive-viewport/check-toolbar-sizing.py` qua 5/5 và `reader-speech/check_v31.py` qua 12/12.
- `:app:assembleDebug` và `:app:testDebugUnitTest` build thành công với JDK 17 và SDK 37. Unit test qua 102/102. Đã xác minh chữ ký APK và theme cutout riêng của MainActivity trong APK.
- Kiểm tra adaptive viewport trên Chromium host qua 15/15.
- AVD API 36 chạy bằng mô phỏng CPU, dùng ANGLE và tắt Vulkan. Trong lần thử, Android chưa hoàn tất boot và Package Manager chưa sẵn sàng để cài APK. Chưa xác minh trên thiết bị việc xoay hai chiều, hiển thị dưới camera, morph, bàn phím, Back, Reader, video toàn màn hình, PiP, Live Translate hoặc màn khóa.

## Cập nhật hiệu ứng rail

- Trên cả hai cạnh, rail dùng bounds của kính lúp làm điểm neo ảo trong `LiquidMotionEngine`. Khi ẩn, các biểu tượng và Orb mờ ở nửa đầu, còn lớp kính co về nút dưới cùng. Khi hiện, cả cụm biểu tượng bắt đầu rõ lại từ nửa sau của morph. Rail và nút tròn có cùng bề rộng, nên chiều cao và đường viền tạo phần co giãn nhìn thấy được.
- Rail dùng chung các preset spring của menu, rồi nảy nhẹ theo chiều dọc bằng spring `SETTLE`. Kính lúp giữ nguyên vị trí và kích thước. Phiên morph tiếp tục từ tiến độ và vận tốc hiện tại lúc đổi hướng.
- Rail nhường vùng chạm và ẩn khỏi trợ năng trong khi morph hoặc khi đã ẩn. Xoay, đổi cạnh, đổi kích thước cửa sổ, vào Reader, video toàn màn hình hoặc PiP sẽ hủy morph và đặt rail về trạng thái đích ngay. Rail cũng cập nhật tức thì khi hệ thống tắt animation hoặc cửa sổ quá thấp để chứa điểm neo tròn trong rail.
- Sửa `ToolbarController.kt`, `MainActivity.kt` và tài liệu này. Thêm `RailMorphState.kt` và `RailMorphStateTest.kt`.
- Build debug thành công và đã xác minh chữ ký APK. Unit test qua 106/106, gồm bốn ca mới kiểm tra yêu cầu lặp, đảo chiều và hủy giữa chừng. Các bộ test host cho IME, adaptive viewport, kích thước toolbar và Reader Speech đều qua.
- ADB chưa thấy thiết bị Android kết nối. Cảm giác nảy, đảo chiều bằng thao tác chạm, hành vi Orb và chuyển trạng thái khi xoay hoặc đổi chế độ vẫn cần kiểm chứng trên máy thật.

## Checklist test tay trên Android

- [ ] Xoay cả hai chiều ngang với dock Phải, rồi lặp lại với dock Trái. Thử camera cùng mép và khác mép dock. Kiểm tra nội dung và màu nền dưới camera trên trang sáng, tối, có và không có `viewport-fit=cover`.
- [ ] Bấm kính lúp. Kiểm tra morph đi và về đúng nút, gõ địa chỉ, xóa, hủy, duyệt gợi ý và tìm trong trang. Xoay khi bàn phím đang mở.
- [ ] Bấm lần lượt Tab, Menu trang, Menu chính và Orb. Kiểm tra điểm neo, Back/chạm ngoài, menu chọn, sheet và các nút trên cửa sổ thấp.
- [ ] Trên cả dock Trái và Phải, vuốt trang lên để rail co về kính lúp và vuốt xuống để rail bung ra. Đổi chiều liên tục, kể cả giữa lúc đang co hoặc bung. Kiểm tra kính lúp đứng yên, Orb đi cùng các nút khác và vùng rail đã ẩn nhường chạm cho trang.
- [ ] Thử rail trong giao diện sáng và tối. Kiểm tra icon mờ ở đầu đoạn co, hiện lại từ khoảng giữa đoạn bung và rail nảy nhẹ ở đích. Đặt `Animator duration scale` về 0, xác nhận rail đổi trạng thái ngay, rồi khôi phục cài đặt.
- [ ] Xoay máy khi rail đang co. Đổi Trái/Phải và thử mở bàn phím, thanh địa chỉ, menu hoặc sheet. Kiểm tra rail giữ trạng thái phù hợp với từng bề mặt và vùng dock cũ nhường chạm cho trang.
- [ ] Thử tab switcher với nhiều tab và tab riêng tư. Kiểm tra thumbnail và morph khi thoát tab switcher.
- [ ] Bấm Orb để mở điều hướng, giữ Orb để mở Live Activity. Mở Reader rồi thử Aa, menu Reader, tốc độ và hẹn giờ.
- [ ] Khi rail đang ẩn hoặc đang co, thử vào rồi thoát Reader, video toàn màn hình và PiP. Kiểm tra trạng thái rail khi quay lại. Thử Live Translate và luồng khóa/mở khóa sinh trắc học. Kiểm tra vùng chụp Live Translate chừa đúng phía dock.
- [ ] Vuốt Back từ cả hai cạnh khi dock ở Phải và khi Orb đang mở. Bấm Back hệ thống để so sánh với thao tác vuốt.
- [ ] Đổi Trái/Phải trong landscape. Xoay liên tục qua dọc rồi ngang lại và khởi động lại app để kiểm tra lựa chọn đã lưu.
