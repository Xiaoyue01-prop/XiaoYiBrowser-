# Tầm với thông minh V1

Vào **Menu ba chấm → Cài đặt → Vị trí thanh công cụ khi xoay ngang → Tự động (Tầm với thông minh)**. Chế độ Tự động bắt đầu ở cạnh đã quyết định gần nhất, mặc định Phải. Hai tùy chọn cố định có hiệu lực ngay. Store lưu cạnh tự động ở khóa riêng `smart_grip_last_side`, chỉ nhận LEFT hoặc RIGHT sau khi kính lúp đến đích. Cài đặt chế độ dùng khóa `landscape_dock_side`.

## Thu và quyết định

Hook nằm ở `SummitWebView.dispatchTouchEvent`. Chỉ WebView của tab thường được gắn observer. Controller kiểm tra lại WebView đang hiển thị và hướng 90°/270°. Điểm bắt đầu được đọc ở DOWN, mẫu được chốt sau khi WebView xử lý UP để nhận biết chọn chữ và thao tác bị Summit tiếp quản. WebView chuyển nguyên sự kiện đến Android và trả kết quả dispatch gốc. Activity chỉ báo trạng thái chạm và thao tác UI.

`GripParameters` đặt N=6 và ngưỡng 0,8 (5/6 phiếu). Cờ FAST_PATH_ENABLED bật thêm đề xuất khi cả 4 phiếu hợp lệ gần nhất đều ở phía đối diện. Hai đường dùng cùng bộ đệm và cùng điều kiện UI. Chỉ dùng X đầu cử chỉ. Bỏ dải giữa 40–60% và hai dải đối xứng có bề rộng bằng nút dock cộng lề (48+10dp). Lọc vuốt dọc một ngón với quãng dọc tối thiểu max(24dp, 2 × touch slop), quãng dọc ≥ 1,5 × quãng ngang. Không có ngưỡng tốc độ. Đây là điểm khởi đầu từ dữ liệu một người dùng.

`ReachSource` cung cấp đề xuất, tín hiệu thay đổi và reset. Nguồn Android dùng `HandDetector` với một bộ đệm phiếu trong RAM. `SmartGripController` sở hữu lịch đánh giá và kiểm tra lại đề xuất trước khi bàn giao cạnh. Đổi hướng, rời activity, tắt màn hình, đổi tab, tắt Tự động hoặc 30 giây không tương tác kết thúc chuỗi bằng chứng. Trong một phiên, phiếu được giữ khi hoãn và xóa sau khi đổi thành công. Sau khi đổi, cả hai đường phải tích lũy phiếu mới từ đầu.

Chế độ thật chỉ giữ điểm đầu trong thời gian một cử chỉ đang diễn ra và giữ phiếu bên sau khi hoàn tất. Lab có thể ghi độc lập khi người dùng chủ động bật. Bảng Lab dựng lại mô phỏng từ nhật ký khi cần. TXT vẫn phát lại 96 cấu hình, thêm số lần đổi thật trong thời gian ghi và số đợt hoãn theo lý do. Mỗi lý do liên tục được đếm một lần khi đánh giá đề xuất. Để so sánh hai điều kiện dock cố định, chọn Trái hoặc Phải thủ công khi đo Lab.

## Điều kiện chuyển cạnh

- Activity đã resume, có focus, tab thường đang hiện, app đã mở khóa và hướng xoay còn khớp với đề xuất.
- Đã nhấc tay, yên ít nhất 250ms sau lần chạm và sau lần WebView báo cuộn. Lớp cuộn lồng trong HTML có thể không báo chuyển động quán tính qua WebView. Trường hợp này chỉ có mốc chạm để xác định thời gian yên.
- Đã đóng menu, orb, popup, dialog, sheet, Find, trường địa chỉ và IME. Sheet dùng cửa sổ riêng, được nhận biết qua focus.
- Đã rời Reader, tab switcher, video toàn màn hình, PiP, chọn chữ và dịch màn hình. Không có thao tác Back, kéo làm mới hoặc chuyển trang/tab đang chạy.
- Rail đã hoàn tất morph và spring settle. Trong lúc di chuyển, một lần chạm mới, xoay, mất focus, mở bề mặt UI hoặc đổi cài đặt có thể hủy chuyển động. Đề xuất và vị trí đích được kiểm lại khi tới nơi.

Rail mở sẽ co bằng Liquid Fusion hiện có. Kính lúp đi đến X do cùng phép bố trí dock tính cho cạnh đích, dùng spring SETTLE. Khi rail co 60%, cả cụm bắt đầu trượt. Khi kính lúp đi được 80% quãng đường, rail bắt đầu bung. Hai tiến độ lấy trực tiếp từ morph và spring. Khoảng 0,7 giây là mục tiêu cần đo trên thiết bị. Rail đã ẩn giữ trạng thái đó. Orb vẫn ở trong rail. Khi tắt animation hệ thống, toolbar cập nhật trực tiếp. Vùng Back, lề dock và quyền xử lý sự kiện của hệ thống được giữ nguyên.

## Kiểm chứng

Đã chạy bộ unit test JVM, bao gồm cửa sổ chưa đầy, 5/6 phiếu và chuỗi 4 phiếu, hai tay, thay đổi giữa phiên, điều kiện hoãn, hết hiệu lực sau xoay, reset sau đổi, ưu tiên thủ công và khôi phục cạnh đã lưu. Đã chạy kiểm tra kích thước toolbar và build debug. Kiểm tra ghi/đọc SharedPreferences qua lần khởi động app thực tế thuộc checklist thiết bị.

ADB không có thiết bị kết nối. Chưa kiểm chứng cảm giác chuyển động, độ trễ thực, tỷ lệ đoán đúng trên nhiều người, hay tương tác Back sát rail trên Android/OEM. Hook WebView hiện tại cho phép Android sở hữu Back, và UI rail nằm ngoài WebView. Nếu thấy tranh chấp trên máy thật, cần phân biệt một lần tap bị hệ thống nhận thành vuốt với một lần vuốt trang bị nhận phiếu qua Lab trước khi chỉnh vùng chạm.

## Checklist trên thiết bị

- [ ] Mở tab thường. Ở cả 90° và 270°, thử dock Trái và Phải, sau đó bật Tự động. Xác nhận rail và kính lúp sát đúng mép.
- [ ] Cuộn dọc bằng một tay ở cạnh đối diện và đếm từ phiếu đầu tiên tới khi kính lúp bắt đầu di chuyển. Thử 4 phiếu liên tiếp, 5/6 có xen kẽ và hai tay luân phiên. Kiểm tra rail mở co, kính lúp sang cạnh kia, rail mở lại. Lặp lại khi rail đã ẩn.
- [ ] Đổi tay giữa phiên. Thử xen kẽ hai tay và thử dùng hai ngón cùng lúc. Kiểm tra không đổi qua lại khi thiếu phiếu.
- [ ] Khi vừa đủ phiếu, mở menu, sheet, Find hoặc bàn phím. Thử cả Reader, tab switcher, video và PiP. Đóng rồi kiểm tra lại đề xuất.
- [ ] Xoay hoặc chạm trong từng giai đoạn co, di chuyển và bung. Kiểm tra vị trí, hitbox, orb bấm/giữ lâu và lượt đổi tiếp theo.
- [ ] Vào tab riêng tư, cuộn rồi trở lại tab thường. Thử tắt màn hình, rời app và nghỉ trên 30 giây khi sắp đủ phiếu.
- [ ] Chọn thủ công trong lúc có đề xuất, bật lại Tự động, khởi động lại app và kiểm tra cạnh tự động gần nhất.
- [ ] Tắt animation hệ thống và thử đổi cạnh. Ở cả hai cạnh, tap từng nút rail và vuốt Back từ sát mép ngay ngang rail.
- [ ] Bật Lab trong khi dùng Tự động. Xuất TXT và đối chiếu số lần đổi thật, các lý do hoãn với những thao tác vừa thực hiện.

## Camera và kiểm tra bản cập nhật

Ở bản trước, nếu hai API bất đồng, hàm chọn hình học dùng Display.cutout thay vùng camera trong WindowInsets của root. Nếu Display báo trái và cửa sổ báo phải, cả hai cạnh đều đặt sai như quan sát. Bản sửa dùng vùng của cửa sổ, chuẩn hóa về root, kể cả trường hợp danh sách trống. Khi root chưa cung cấp insets, dùng lần dispatch cửa sổ gần nhất. Display.cutout chỉ dùng để đối chiếu khi bật Rotation Lab. Mốc DOCK_INSETS ghi rotation (Surface 1/3 tương ứng 90°/270°), edge, windowCutout, displayCutout, x và maxX.

Mô phỏng 2800×1280 ở mật độ 3,5 với camera sát mép rộng 82px, nút 168px và lề 35px cho khoảng cách 35px ở mép trống và 117px ở mép có va chạm. Chạy lại với camera phía đối diện và với cửa sổ không có cutout. Workspace không có video 22088.mp4 hay bản xuất Rotation Lab của thiết bị. Đã tái hiện đường gây lỗi trong mã. Nguồn nào sai trên điện thoại cụ thể vẫn cần log.

Dữ liệu Lab của một người gợi ý cửa sổ 6 thích ứng sau khoảng 7 lần vuốt so với khoảng 9 của cửa sổ 8. Chuỗi 4 là tham số thử riêng. Bảng phát lại 96 cấu hình giữ phép đo cửa sổ đầy để tiếp tục so sánh các cỡ N. Dòng tham chiếu dùng cả hai đường khi cờ nhanh bật.

- [ ] Bật Rotation Lab, xoay 90° rồi 270°. Với mỗi hướng, thử dock Trái và Phải. Đối chiếu cạnh của camera thật với windowCutout, displayCutout, x và maxX trong TXT.
- [ ] Bật Tự động và bắt đầu đo Lab. Hai dòng trên trang hiển thị số phiếu trái/phải và lý do đang chờ. Vuốt cùng một ngón phía đối diện, đếm số **phiếu hợp lệ** và số lần vuốt vật lý. Thử giữ tay, cuộn quán tính, mở menu, đảo hướng và xoay giữa quá trình đổi.
- [ ] Quay video đổi cạnh khi rail đang mở và đang ẩn, đo từ frame co/trượt đầu tiên đến khi rail ổn định. Khi Rotation Lab đang ghi, TXT có mốc REACH_START, REACH_SLIDE, REACH_OPEN và REACH_COMMIT. Kiểm tra kính, orb và việc hủy khi kính lúp đã đi qua 80%.

## Sensitivity V1.2 — thử nghiệm
Đường nhanh giảm từ 4 xuống 3 phiếu liên tiếp ở cạnh đối diện; đường chính vẫn 5/6. Vùng giữa giảm từ 40–60% xuống 45–55%; ngưỡng quãng vuốt tối thiểu giảm từ max(24dp, 2 × touch slop) xuống max(16dp, 2 × touch slop). Giữ tỷ lệ dọc/ngang 1,5, dải mép đối xứng, mọi điều kiện UI và 250ms yên sau chạm/cuộn. Không đổi Liquid Fusion hoặc spring. Các ngưỡng mới là thử nghiệm, chưa xác nhận trên thiết bị. Lab dùng thông số mới; các kết quả cũ không trực tiếp so sánh tỷ lệ nhận mẫu nếu bộ lọc đã khác.
