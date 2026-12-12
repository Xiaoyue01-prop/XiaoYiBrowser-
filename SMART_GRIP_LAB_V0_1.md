# Summit · Smart Grip Lab V0.1

Mở **Menu ba chấm → Cài đặt → Smart Grip Lab**, cạnh Rotation Lab. Chọn nhãn tay và nhãn dock, rồi chọn **Bắt đầu đo**. Thử trên tab thường ở landscape. Quay lại Lab để đổi nhãn trong cùng bản ghi, dừng hoặc xuất TXT. **Ghi tiếp vào báo cáo** giữ dữ liệu đã thu trước khi tạm dừng.

Để đo cùng một tay trên hai vị trí dock thật, đổi **Vị trí thanh công cụ khi xoay ngang** trong Cài đặt rồi cập nhật nhãn dock trong Lab. Báo cáo có cả vị trí thật và nhãn khai báo để nhận ra lượt thử bị gán lệch. Chỉ số độ đúng dùng nhãn **Tay trái** hoặc **Tay phải**. Các nhãn **Hai tay**, **Ngón trỏ tay kia** và **Chưa gán** vẫn góp vào số phiếu và coverage.

## Thu cử chỉ

- Hook nằm trong `SummitWebView.dispatchTouchEvent`, chỉ lắp cho WebView tab thường của MainActivity. Chỉ tab đang hiển thị được thu. Hook đọc sự kiện trên View thực sự nhận chạm và trả đúng kết quả dispatch gốc. Các listener và luồng xử lý cử chỉ hiện có tiếp tục hoạt động.
- Activity theo dõi trạng thái chạm UI để kiểm tra lúc rảnh. Nguồn nhận cử chỉ hiện có báo khi kéo làm mới bắt đầu, vuốt đổi tab, vuốt Back hoặc chọn chữ. Long press có tín hiệu từ listener hiện có và kiểm tra giữ yên qua timeout của Android.
- Giữ điểm đầu tạm thời để tính khi UP. Chỉ lưu X đầu và độ dời dọc tuyệt đối đã chuẩn hóa theo viewport, cùng thứ tự, thời gian tương đối, góc màn hình, dock thật, nhãn và mã kết quả. Cử chỉ kết thúc sớm có `dy=-`. UI nhận chạm trước WebView không tạo mẫu. Cuộn lồng trong HTML có thể bỏ phiếu dù `scrollY` của WebView không thay đổi.
- Chỉ thu lúc bấm ghi. Đi khỏi Activity, tắt màn hình hoặc vào tab riêng tư dừng đo và giữ báo cáo trong RAM. Phiên giới hạn 12.000 sự kiện. Tọa độ gốc hết vòng đời cùng cử chỉ đang theo dõi. Dữ liệu chứa thông tin cử chỉ, không có URL, nội dung trang, văn bản nhập hoặc đường đi ngón tay.
- **Xuất TXT** chạy mô phỏng trên máy và ghi vào Downloads bằng MediaStore. Bản ghi không gửi ra mạng. Đường xuất dùng cùng cơ chế scoped storage với Rotation Lab.

## Quy tắc thử nghiệm

| Tham số | Tham chiếu |
| --- | --- |
| Bỏ phiếu | Một ngón, lên hoặc xuống, dọc tối thiểu `max(24dp, 2 × scaledTouchSlop)` và ít nhất 1,5 lần độ dời ngang. Vận tốc không tham gia. |
| Vùng | Dải đối xứng mỗi mép bằng 48dp dock cộng 10dp lề, chia cho chiều rộng WebView. Vùng giữa 40–60% bỏ phiếu trắng. |
| Cửa sổ | Một bộ đệm 10 phiếu gần nhất. Đủ 8 phiếu cùng phía mới quyết định LEFT hoặc RIGHT. Thiếu mẫu, chia đều hoặc dưới ngưỡng trả UNKNOWN. |
| Ngữ cảnh | Chỉ bỏ phiếu ở 90° hoặc 270°. Đổi góc hoặc đổi dock thật sẽ bắt đầu lại bộ đệm. Kết quả tối đa một mẫu cho mỗi cử chỉ WebView. |
| Đề xuất | Khi quyết định khác phía dock mô phỏng, giữ đề xuất cho tới một cơ hội rảnh có ngữ cảnh phù hợp. Thay đổi nhãn giữ phiếu cũ để đo thích ứng, đồng thời đợi phiếu mới trước khi đề xuất tiếp. |
| Thực thi mô phỏng | Ít nhất 250 ms yên sau chạm và khi có tín hiệu cuộn WebView thì đợi cuộn lắng xuống. Kiểm tra cửa sổ vẫn có focus, không có menu, sheet, IME, Reader hay fullscreen. Chỉ đổi phía mô phỏng rồi xóa phiếu; phía thật lấy từ cài đặt. |
| Ranh giới | Xóa phiếu tham chiếu lúc dừng, tắt màn hình, Activity pause hoặc sau 30 giây không tương tác. Đây là điểm ngắt thử nghiệm. |

`HandDetector.kt` chứa bộ lọc và bộ đệm JVM thuần. `SmartGripController.kt` điều phối thu và xác nhận lúc UI rảnh. `SmartGripReplay.kt` và `SmartGripReport.kt` dùng cùng quy tắc tham chiếu để phát lại bản ghi đã dừng. 96 cấu hình là tích Descartes của N 6/8/10/12, ngưỡng 0,70/0,80/0,90, dải mỗi mép 10%/15%/20%/dock và tùy chọn reset theo phiên. Tách góc và dock thật áp dụng cho cả hai tùy chọn reset.

## Mã kết quả

| Mã | Nghĩa |
| --- | --- |
| `ACCEPT` | Phiếu hợp lệ theo cấu hình tham chiếu. |
| `CANCEL` | Chuỗi chạm bị hủy hoặc kết thúc khi đang ghi dở. |
| `MULTI` | Có từ hai ngón trong chuỗi, gồm pinch. |
| `NON_FINGER` | Công cụ chạm không phải ngón tay. |
| `TOO_SHORT` | Cử chỉ quá ngắn, gồm tap. |
| `LONG_PRESS` | Giữ yên đủ timeout hoặc long press được WebView báo. |
| `NOT_VERTICAL` | Tỷ lệ dọc/ngang dưới ngưỡng. |
| `UI_OWNED` | Summit hoặc hệ thống nhận thao tác, có bề mặt chặn hoặc đang chọn chữ. |
| `MIDDLE_ZONE` | X bắt đầu ở dải giữa. |
| `EDGE_ZONE` | X bắt đầu ở dải loại trừ một trong hai mép. |
| `ROTATION_CHANGED` | Góc màn hình đổi giữa cử chỉ. |
| `LAYOUT_CHANGED` | Hình học viewport hoặc cạnh dock đổi giữa cử chỉ. |
| `NOT_LANDSCAPE` | Ngoài ngữ cảnh 90° hoặc 270° với dock cạnh. |
| `OUTSIDE` | Điểm bắt đầu ngoài bounds WebView. |

## Đọc TXT

Tóm tắt và bảng tham số nằm trước các dòng `SGL`. So sánh cùng nhãn tay theo dock thật bằng số phiếu trái/phải, coverage và độ đúng. Độ đúng chỉ dùng quyết định trái/phải có nhãn tương ứng. Cử chỉ đạt lọc nhưng rơi vào dải giữa hoặc mép vẫn được tính vào mẫu số coverage. Thích ứng đếm cử chỉ đạt lọc và số phiếu tới quyết định đúng đầu tiên sau khi đổi giữa hai nhãn một tay. Báo cáo cũng ghi ca chưa thích ứng, tỷ lệ đổi sai và số lần đổi ngược lại trong cùng ngữ cảnh vật lý. Bảng nhất quán dùng tỷ lệ phiếu đa số trong bộ đệm đầy và tỷ lệ đa số khớp nhãn. Tỷ lệ phiếu chỉ đo mức đồng thuận trong cửa sổ đang xét.

## Checklist trên máy Android

- [ ] Đo tay phải, tay trái và hai tay ở 90° và 270°. Thử nhãn ngón trỏ tay kia trên cùng trang.
- [ ] Đổi tay và đổi nhãn giữa bản ghi. Xuất TXT và kiểm tra mốc nhãn, số phiếu thích ứng và nhóm UNKNOWN.
- [ ] Với cùng một tay, thử dock cố định Trái rồi Phải bằng Cài đặt. Kiểm tra hai nhóm dock thật, thử gán lệch nhãn để thấy báo cáo phân biệt.
- [ ] Vuốt chậm, vuốt ngang, tap, long press, pinch, chọn chữ, vuốt cạnh Back và kéo làm mới. Thử cả phần tử cuộn lồng trong trang. Kiểm tra mã loại tương ứng.
- [ ] Xoay hoặc đổi kích thước khi đang chạm. Mở menu, sheet, IME, Reader hoặc video gần lúc có đề xuất. Kiểm tra đổi mô phỏng chỉ diễn ra lúc rảnh, cạnh dock thật theo cài đặt.
- [ ] Tắt màn hình, chuyển app và thử vào tab riêng tư. Kiểm tra dừng ghi, ghi tiếp theo yêu cầu và xuất file Downloads mà không dùng ADB.

## Build và kiểm thử

- Gradle `:app:assembleDebug` và `:app:testDebugUnitTest` thành công, 133/133 unit test đạt.
- `SmartGripTest.kt` có 11 ca cho bộ lọc, vùng đối xứng, bộ đệm tham chiếu, đổi góc/dock, hai tay, ít phiếu, đổi tay, độ đúng, đổi sai và cấu trúc TXT 96 cấu hình. Bộ 11 ca cũng chạy độc lập trên host JVM.
- Các test host kích thước toolbar 5/5 và Reader Speech 12/12 đạt. ADB chưa thấy máy Android kết nối. Chưa đo độ chính xác trên cử chỉ người dùng thật, kiểm chứng thao tác trong app hoặc thử xuất Downloads trên thiết bị.

## File

- Bộ lọc, mô phỏng và báo cáo mới gồm `HandDetector.kt`, `SmartGripController.kt`, `SmartGripReplay.kt` và `SmartGripReport.kt`.
- Hook và giao diện tích hợp qua `WebUtils.kt`, `MainActivity.kt`, `MenuController.kt`, `ContextMenuController.kt`, `PullToRefresh.kt` và `RotationReportExport.kt`.
- Thêm `SmartGripTest.kt` và tài liệu này.
