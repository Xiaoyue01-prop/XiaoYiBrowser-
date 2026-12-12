# Summit · Landscape UI Polish V1

Baseline dùng bản `Summit-Liquid-Fusion-V1-Rotation-Diagnostics-V0.2.zip`. Rotation Lab vẫn là công cụ đo theo yêu cầu. Blend kính, Liquid Fusion của rail khi cuộn, spring dùng chung, cấu hình xoay Android và freeze backdrop của MenuTabs giữ baseline.

## V1.1 · Menu phủ rail

Page Menu và menu ba chấm dùng chung vị trí chồng lên mép rail ở cả dock Trái và Phải. Mỗi menu mở và thu về nút kích hoạt tương ứng. Menu ba chấm dùng lại giới hạn chiều cao cũ trong vùng đủ chỗ và chỉ nhường thêm khi gặp cutout. Cả hai dùng nội dung, spring và vật liệu kính hiện có.

Rail tiếp tục được vẽ trong suốt quá trình mở và đóng. Lớp menu nhận thao tác chạm, còn rail tạm ngừng nhận chạm, focus và trợ năng cho tới khi menu đóng hoặc bị hủy. Phần rail ngoài bề mặt thẻ vẫn hiển thị. Thay đổi này nằm ở `MenuController.kt`, `DockLayout.kt`, `MainActivity.kt`, `ToolbarController.kt` và `LandscapePolishTest.kt`.

V1.1 qua 122 unit test. Test mới kiểm tra giới hạn chiều cao của menu ba chấm và trường hợp cutout bên dưới rail. Chưa có thiết bị Android kết nối để kiểm tra hình ảnh lúc morph và thao tác chạm thực tế.

## Nguyên nhân và cách sửa

| Hạng mục | Nguyên nhân | Cách sửa |
| --- | --- | --- |
| Rail cạnh camera | Dock dùng inset gộp system bars, gesture và cutout. Safe inset camera có hiệu lực trên cả cạnh dù lỗ camera nằm ngoài vùng nút. | Tách lề hệ thống và gesture khỏi các hình chữ nhật cutout trong tọa độ root. Dò giao với rail và kính lúp riêng, rồi dời cả hai đúng mức vừa hết giao. Vùng chừa cho trang lấy từ vị trí dock thực và safe inset của trang. |
| Page Menu | Nhánh landscape đặt thẻ ở phía trong, bên cạnh rail. | Căn thẻ phủ rail, giữ độ rộng thiết kế và giới hạn vùng cuộn theo khoảng trống camera. Morph dùng nút Menu trang làm nguồn và đích. |
| Menu nhóm thẻ | Tính chiều rộng từ 55% viewport khiến menu tăng kích thước khi chỉ xoay máy. | Landscape dùng 236dp theo chiều rộng thiết kế, thu hẹp khi không đủ chỗ. Giữ neo ở nút Nhóm thẻ, giới hạn chiều cao theo vùng an toàn và cho danh sách cuộn. Khi bên dưới quá thấp, menu có thể mở lên. |
| Quạt Orb | Landscape dùng một bộ góc khác Portrait nên quạt trông như một đường chéo. | Giữ độ mở 90° của quạt Portrait, xoay cả quạt 45° về phía trong viewport và phản chiếu cho dock Phải. Giữ thứ tự, bán kính, khoảng cách cặp và spring. Khi sát vùng an toàn, dời cả quạt tối thiểu. Chỉ đổi tọa độ đích của các nút. |
| Tìm trong trang | Nguồn landscape là một ảnh chụp tọa độ. Portrait dùng điểm xuất phát chung. Hai đường này thiếu nguồn sống cho lúc đóng hoặc sau khi layout thay đổi. | Page Menu chuyển View của nút Menu trang cho Find. Morph đọc lại tọa độ View đó khi layout hoặc IME dịch chuyển. Find giữ quyền sở hữu toolbar tới khi đóng xong. Thao tác quay lại và IME hide dùng cùng đường đóng với nút Xong. |
| Thoát Search Mode | Pill và kính lúp di chuyển cùng IME nhưng tọa độ có thể cũ trong phiên morph. Các lần đồng bộ toolbar có thể đưa rail thẳng tới hình dạng cuối. | Bắt đầu thu Pill khi nhận tín hiệu IME hide. Phiên morph cập nhật lại nguồn và đích từ layout hiện tại. Khi kính lúp đã về sát hình dạng nghỉ, hoàn tất handoff theo trạng thái thực. Khi bố cục dock đã sẵn sàng, trả rail bằng Liquid Fusion nếu rail mở trước đó. Lần mở lại trong lúc thu dùng cùng phiên morph. |

## File thay đổi

- Bố cục và insets trong `DockLayout.kt` và `MainActivity.kt`.
- Menu, Orb và nhóm thẻ trong `MenuController.kt`, `OrbMenuController.kt` và `TabSwitcherController.kt`. Thêm `OrbFanLayout.kt` và `TabGroupMenuLayout.kt`.
- Điểm neo và bàn giao trong `AddressImeMotion.kt`, `FindBarController.kt`, `LiquidMotionEngine.kt` và `ToolbarController.kt`. Hai tùy chọn đọc lại layout và nhận biết lúc nguồn đã về chỗ chỉ được bật ở các luồng cần dùng.
- Cập nhật `DockLayoutTest.kt`. Thêm `LandscapePolishTest.kt` và tài liệu này.

## Kết quả kiểm thử

- :app:assembleDebug và :app:testDebugUnitTest chạy với JDK 17, Gradle 9.7.0 và Android SDK của workspace. 121/121 unit test đạt. Bộ test gồm kiểm tra cutout hai cạnh, camera chỉ giao rail hoặc kính lúp, khoảng trống giữa hai khối, IME, điểm neo Page Menu, kích thước nhóm thẻ, quạt Orb và phục hồi rail. Các test Liquid Fusion, Rail Morph và Rotation Capture cùng chạy.
- Test host Address IME 10/10, adaptive viewport trên Chromium 15/15, kích thước toolbar 5/5 và Reader Speech 12/12. Đối chiếu trực tiếp dữ liệu ZIP xác nhận manifest, Rotation Diagnostics và hình học, renderer, shader Liquid Fusion khớp baseline.
- ADB chưa thấy thiết bị Android kết nối. Các ca host xác minh hình học và điều phối trạng thái. Cần thiết bị để xác nhận bounding rect do máy báo, điểm neo trong lúc IME thật di chuyển, giao diện kính, chất lượng chuyển động và FPS.

## Checklist trên Android

- [ ] Thử Portrait, Landscape 90° và 270°. Lặp với dock Trái và Phải, trên màn hình có và không có cutout. Kiểm tra lề cùng cạnh và khác cạnh camera, vùng chạm và cử chỉ Back ở mép.
- [ ] Mở, đóng và mở lại Page Menu liên tục. Kiểm tra thẻ phủ rail, không nhìn xuyên thấy rail, kính lúp vẫn đúng vị trí. Xoay máy khi thẻ đang mở, đang đóng và khi Page Menu chuyển sang Find.
- [ ] Lặp với menu ba chấm trên cả hai dock. Kiểm tra hai điểm neo riêng, phần rail nằm ngoài thẻ vẫn thấy được và chạm các nút rail trong lúc menu đang mở chỉ đóng menu.
- [ ] Mở menu Nhóm thẻ với ít và nhiều nhóm, kể cả tên dài. Kiểm tra chiều rộng, cuộn, thao tác giữ lâu, nền đóng băng và thoát MenuTabs.
- [ ] Mở Orb ở cả hai dock và ở Portrait. Bấm từng nút Back, Forward và Home. Kiểm tra hình quạt, thứ tự, giới hạn và hướng icon. Thử giữ lâu để mở Live Activity.
- [ ] Mở Find từ Page Menu, gõ từ khóa và thử chuyển kết quả. Đóng bằng Xong, Back và cử chỉ tắt bàn phím. Xoay rồi đóng để kiểm tra thanh thu về nút Menu trang.
- [ ] Vào Search Mode khi rail đang mở, rồi lặp khi rail đang ẩn. Đóng bằng Hủy, Back và cử chỉ tắt IME. Bấm lại kính lúp khi Pill đang thu, kiểm tra đích và trạng thái rail sau mỗi lần.
- [ ] Lặp trong sáng/tối, với animation hệ thống tắt và bật. Thử cuộn ẩn/hiện rail sau khi đóng Find/Search, rồi thử Reader, fullscreen và PiP. Kiểm tra Rotation Lab chỉ ghi khi bật và báo cáo TXT vẫn xuất được.
