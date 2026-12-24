# Summit 2.4.1 · Tối ưu hiệu năng lần 2

Mốc so sánh R1 là bản tối ưu lần trước trong `Summit-V2.4.1-optimized-source.zip`. R2 kế thừa các thay đổi ở R1, tiếp tục tối ưu lưới tab và cách trang web cập nhật khoảng trống cho thanh hệ thống. Báo cáo `PERFORMANCE-V2.4.1-vi.md` trong mã nguồn ghi lại phép đo lần trước so với ZIP gốc. Hai lần dùng mốc khác nhau.

## Lưới tab

Ở R1, mỗi lần nội dung tìm kiếm thay đổi, ứng dụng tháo toàn bộ thẻ, dựng lại cây View và hẹn hiệu ứng xuất hiện cho mọi kết quả. Ví dụ, gõ thêm một ký tự khi cả 30 tiêu đề vẫn khớp cũng tạo thêm 30 thẻ. Vòng chọn và dấu kiểm được tạo sẵn cả khi người dùng chưa chọn tab nào.

R2 sửa `TabSwitcherController.kt` và `TabGridPacking.kt`.

- Khi lọc, chỉ giữ thẻ khớp và còn đúng đối tượng tab, tiêu đề, URL, URL hiển thị, trạng thái hoạt động, ảnh xem trước và chiều cao. Gỡ thẻ bị loại, hủy tác vụ xuất hiện còn chờ và chỉ chuyển vị trí khi cột hoặc thứ tự thay đổi. Thẻ đã bị lọc đi sẽ được dựng mới nếu lại xuất hiện.
- Gắn nút đóng, chiều cao và trạng thái chọn vào từng thẻ. Bỏ ba bảng tra cứu phụ. Chỉ tạo vòng chọn và dấu kiểm khi vào chế độ chọn. Khi bật hoặc tắt một lựa chọn, chỉ cập nhật viền và dấu kiểm của thẻ đó cùng phần tiêu đề.
- Xếp cột bằng bộ đếm chiều cao theo từng cột trong một lượt. Giữ cách xử lý khi các cột có cùng chiều cao. Hủy tác vụ xuất hiện còn chờ khi bảng bị tháo khỏi cửa sổ. Giữ cơ chế tách ảnh riêng tư và đường dựng lại đầy đủ khi đóng nhiều tab hoặc chuyển nhóm.
- Mỗi truy vấn vẫn cần duyệt danh sách và so khớp chuỗi. Chi phí xây View phụ thuộc vào số thẻ mới hoặc đổi nội dung. Bộ nhớ trạng thái phụ vẫn tăng tuyến tính với số kết quả. Chi phí dịch phần tử trong ViewGroup có thể tăng khi đổi nhiều vị trí. Lưới vẫn dựng toàn bộ kết quả lúc mở.

### Số thẻ thực sự được tạo

Bộ đối chiếu chạy hai phiên bản của bộ điều khiển trong cùng môi trường Robolectric API 36. Dùng 30 tab có tiêu đề từ `Tin 0` đến `Tin 29`. Mỗi lần đổi truy vấn, bài kiểm tra duyệt cây View và ghi nhận các đối tượng thẻ khác nhau đã xuất hiện, kể cả 30 thẻ ban đầu.

| Truy vấn | Kết quả | Tổng thẻ đã tạo ở R1 | Tổng thẻ đã tạo ở R2 |
|---|---:|---:|---:|
| Mở bảng | 30 | 30 | 30 |
| T | 30 | 60 | 30 |
| Ti | 30 | 90 | 30 |
| Tin | 30 | 120 | 30 |
| Tin 1 | 11 | 131 | 30 |
| Tin 12 | 1 | 132 | 30 |
| Tin 1 | 11 | 143 | 40 |
| Xóa truy vấn | 30 | 173 | 59 |

R2 giảm 114 lần tạo thẻ, tương đương 65,9%. Đây là số đối tượng View gốc của thẻ được quan sát. Mức giảm dung lượng heap hoặc thời gian gõ cần đo riêng. Với 100 tab ở cấu hình ngang, qua 20 thay đổi truy vấn vẫn khớp toàn bộ danh sách, cả 100 đối tượng thẻ và thứ tự hiển thị được giữ nguyên sau lần gắn dữ liệu mới.

## Cập nhật vùng hiển thị trang web

Trên trang dài, mỗi lần Android gửi thông số, `edge_script.js` trước đây đều tắt quy tắc CSS của Summit để đo lại khoảng đệm gốc rồi dò lại tiêu đề. Nhiều lần gọi giống nhau trước khi trình duyệt vẽ có thể lặp lại phần việc này.

R2 chỉ dùng lại kết quả đo trong cùng khung hình khi tiêu đề cố định còn hợp lệ, thông số vùng nhìn và vị trí cuộn giữ nguyên, không có lớp tìm kiếm hoặc lớp phủ phía trên và không có thay đổi DOM đang chờ. Script vẫn chạy kiểm tra hình học, màu và thanh dưới. Khi thông số đổi, script đo lại ngay. Khi dùng lại kết quả, một lần đo đầy đủ được hẹn cho khung hình kế tiếp để bắt thay đổi CSSOM mà MutationObserver có thể bỏ sót. Vì thế một thay đổi CSSOM thuần túy trong chuỗi gọi lặp có thể cần đến khung hình tiếp theo để cập nhật. Tác vụ đang chờ được hủy khi đo lại đầy đủ hoặc rời trang.

### Kết quả trên Chromium

Mỗi hàng là trung vị của 5 lần đo mỗi phiên bản, luân phiên thứ tự R1 và R2. Mỗi mẫu dùng một trang mới có 6.000 dòng, tiêu đề cố định chứa 40 liên kết, khung nhìn di động 390 × 800. Chromium 156 trên Linux, Playwright 1.62.1, Node 24.22.3.

| Phép đo | R1 | R2 |
|---|---:|---:|
| Thời gian đồng bộ trung bình mỗi lần gọi trong chuỗi 30 lần liền nhau | 20,8 ms | 1,5 ms |
| Cả chuỗi 30 lần đến callback khung hình kế tiếp, gồm lần đo bù | 587,8 ms | 69,8 ms |
| Trung bình mỗi lần gọi khi tách 30 lần ra 30 khung hình | 18,4 ms | 18,8 ms |
| Khoảng thời gian trung bình mỗi bước cuộn trong 60 bước | 16,2 ms | 16,3 ms |

Chi phí đồng bộ mỗi lần gọi trong chuỗi giảm khoảng 93%. Đo đến callback kế tiếp bao gồm cả thời gian chờ trình duyệt. Phép đo này chưa xác định thời điểm màn hình thực sự hiển thị nội dung. Các lần gọi riêng và thao tác cuộn chưa cho thấy cải thiện. Giá trị 18,8 ms cho thấy một lần đo đầy đủ vẫn có thể vượt ngân sách 16,7 ms ở 60 Hz. Chưa có số liệu về tần suất chuỗi gọi lặp trên máy người dùng.

## Kiểm tra và điều kiện phát hành

- Build thành công APK debug, APK kiểm thử Android và APK release. 250/250 ca Gradle đạt khi bật bộ Robolectric trong dự án. Lượt đối chiếu riêng đạt 252/252, bao gồm hai ca đếm thẻ của R1 và R2. Bộ kiểm thử cô lập Store và bộ lập lịch hiệu ứng AndroidX giữa các ca để tránh dùng lại trạng thái khi Robolectric đổi Application. Phần này chỉ nằm trong mã kiểm thử và cần rà soát nếu nâng phiên bản thư viện AndroidX.
- Bộ chấm có sẵn đạt 10/10, 30/30 tình huống thay đổi DOM và 34/34 tình huống bố cục đạt. Kiểm tra mới xác nhận thay đổi khoảng đệm, sửa lớp CSS, sửa CSSOM và tắt chế độ trong cùng chuỗi gọi trên cả script nguồn và script release đã rút gọn.
- Chạy lại 38 bộ kiểm tra Python trên máy phát triển. 27 đạt, 11 còn lỗi với đúng 22 tên ca lỗi đã ghi nhận trên mã gốc. Xem `failures-r2.txt` trong gói kiểm chứng. Cần rà soát các yêu cầu về giao diện, đọc văn bản và dịch trang trước khi phát hành.
- Không có thiết bị Android kết nối hoặc KVM cho giả lập. Robolectric API 36 kiểm tra hành vi View trên JVM. Chromium máy tính mô phỏng trang web. Chưa đo FPS, khung hình trễ, PSS, heap sau GC hoặc rò rỉ bộ nhớ trên Android thật. Việc hủy callback giảm nguy cơ giữ View quá lâu, chưa xác nhận loại bỏ mọi rò rỉ.
- Giữ mã gói `com.example.webedge`, quyền, định dạng lưu và cấu hình ký có sẵn. 2.4.1 là nhãn ZIP. Android vẫn nhận `versionName 1.2`, `versionCode 8`, minSdk và targetSdk 36. APK arm64 dùng biến thể release ký bằng khóa Android Debug để thử nghiệm. Khi phát hành cần dùng khóa chính thức và quản lý versionCode theo kênh phân phối.

## Cách kiểm tra lại

Chạy từ thư mục gốc dự án R2 với Android SDK 37, JDK 21 và Playwright đã cài ở `eval`. Đặt R1 trỏ đến thư mục dự án đã giải nén của lần trước.

```bash
./gradlew -I tools/performance/fixtures.gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
export EVAL_CHROMIUM=/usr/bin/chromium
node eval/run.js
node tools/dyn_cases.cjs "$PWD"
node tools/check_edge_layout.cjs
node tools/performance/edge-refresh.cjs
EDGE_SCRIPT="$PWD/app/build/generated/edge/release/edge_script.js" node tools/performance/edge-refresh.cjs
node tools/performance/edge-compare.cjs "$R1" burst
node tools/performance/edge-compare.cjs "$R1" frames
```

Để lặp lại phép đếm thẻ, giải nén gói kiểm chứng và chạy `python3 /đường/dẫn/grid-compare.py "$R1"` tại thư mục gốc R2 rồi chạy lệnh Gradle do script in ra. Script đặt bản sao đổi tên của hai lớp R1 vào thư mục build dành riêng cho kiểm thử. Kết quả từng bước nằm trong `grid-count.log` và đầu ra XML của hai ca GridCountTest.

Để quyết định bước tối ưu tiếp theo, đo trên máy thật với cùng dữ liệu ở 10, 30 và 100 tab. Dùng Perfetto để so sánh p50 và p95 khi mở lưới, gõ, xóa truy vấn và chuyển nhóm, rồi so sánh PSS và số View còn sống sau 20 lần mở đóng. Tách chi phí WebView khỏi chi phí luồng giao diện. Nếu phần lớn chi phí nằm ở lần mở lưới, thử tái chế các thẻ ngoài khung nhìn, kiểm tra lại thứ tự cột, hiệu ứng đóng và cách ly ảnh riêng tư trước khi áp dụng.
