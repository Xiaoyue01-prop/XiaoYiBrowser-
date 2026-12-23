# Summit V2.4.1 · Tối ưu hiệu năng Android

Bản đối chiếu là `Summit-V2.4.1-Unified-FrostedSheets-source.zip`. Các thay đổi tập trung vào chi phí khi danh sách lớn, tìm kiếm liên tục và mở lại giao diện. Giữ nguyên mã gói, phiên bản, cấu trúc dữ liệu lưu, quyền Android và ranh giới giữa tab thường với tab riêng tư.

## Kết quả đo trên JVM

Mỗi hàng là một thao tác trên 300 mục giả lập. Số liệu là trung vị của 21 lượt cho mỗi phiên bản, sau 8 lượt làm nóng, chạy xen kẽ trong cùng JVM. Đơn vị MB là 1.000.000 byte. Dùng Kotlin 2.4.21, OpenJDK Temurin 21, heap 512 MiB, máy Linux x86-64 giới hạn 2 CPU. Bộ đo dùng `System.nanoTime()` và `ThreadMXBean.currentThreadAllocatedBytes`. Đã chờ tác vụ build và Chromium kết thúc trước lượt đo trong `jvm.csv`.

| Thao tác | Trước | Sau | Cấp phát trước | Cấp phát sau | Giảm cấp phát |
|---|---:|---:|---:|---:|---:|
| Xóa khỏi nhật ký đồng bộ lịch sử | 23,166 ms | 0,369 ms | 37,828 MB | 0,376 MB | 99,0% |
| Xóa khỏi nhật ký đồng bộ dấu trang | 1,827 ms | 0,197 ms | 4,442 MB | 0,189 MB | 95,7% |
| Chuẩn bị kết quả Dư âm | 3,651 ms | 0,844 ms | 2,413 MB | 0,564 MB | 76,6% |

Hai dòng đầu đo riêng `SyncData` ở thời điểm xóa cố định. Dòng cuối dùng từ khóa “cong nghe” với 300 tiêu đề tiếng Việt khớp, không có thân bài. Tốc độ còn tùy dữ liệu, trạng thái JVM và thiết bị. Các số này loại trừ việc ghi preferences, mã hóa, I/O, dựng View và thời gian phản hồi toàn ứng dụng. Byte cấp phát tích lũy mỗi thao tác không cho biết dung lượng RAM còn giữ lại sau GC.

Để kiểm tra chức năng, công cụ biên dịch các tệp Kotlin lấy trực tiếp trong ZIP gốc dưới tên package riêng. Cả 420 phép đối chiếu tìm kiếm và 30 bộ dữ liệu xóa, gộp lại đều khớp. Bộ dữ liệu có URL bị lặp, URL không hợp lệ cho tìm kiếm, xếp hạng tiêu đề/URL/nội dung, Unicode tổ hợp và dấu tiếng Việt. Các dấu xóa được so ở cùng mốc thời gian đầu vào.

## Trạng thái bản dựng

**Đã dựng được APK debug, APK instrumentation và bản release ARM64 thu gọn bằng R8.** Gradle chạy thành công 246/246 ca kiểm thử, gồm 2 ca tích hợp Robolectric trên API 36. Đã kiểm tra hai APK ứng dụng chứa đúng script và font. APK release 23.455.951 byte đã được `apksigner` xác minh, dùng chữ ký Android Debug dự phòng của dự án. Chỉ dùng APK này cho thử nghiệm. Bản phát hành chính thức cần được ký bằng khóa của chủ ứng dụng và xác minh trên thiết bị.

Chưa đủ bằng chứng để kết luận đạt yêu cầu production. Điểm còn mở gồm ngưỡng xử lý trang lớn, các kiểm tra Python lỗi từ bản gốc và hiệu năng thực tế trên Android. Thay đổi và hướng kiểm tra tiếp theo được liệt kê bên dưới.

## WebView và kiểm thử trình duyệt

Trong `edge_script.js`, mọi bộ chọn trường tìm kiếm đều kết thúc bằng phần tử input. Trước đây, trên cả trang không có input, mỗi lần dò đều thực hiện truy vấn CSS phức tạp trên toàn bộ DOM. Bản sửa kiểm tra nhanh sự hiện diện của input ngay tại lần dò. Không giữ cache qua các đợt thay đổi DOM. Các trang có input vẫn đi qua bộ chọn cũ và có thêm chi phí của bước kiểm tra ngắn.

Dùng Chromium 156.0.8078.79 trên Linux, chạy hàm `perf` của `eval/run.js` với 5 cặp xen kẽ, đảo thứ tự cho từng cặp, mỗi phiên bản tạo một trang mới cho từng lượt. Kịch bản có 6.000 dòng, 30 lần gọi `__edgeRun` và 60 khung cuộn mỗi lượt. Trung vị của các giá trị trung bình từng lượt nằm trong bảng dưới, số liệu chi tiết ở `chromium-pairs.csv`.

| Chỉ số | Bản gốc | Đã sửa | Ngưỡng dự án |
|---|---:|---:|---:|
| Xử lý `__edgeRun` | 22,7 ms | 20,6 ms | ≤ 20 ms |
| Khoảng cách khung cuộn | 16,2 ms | 16,1 ms | ≤ 18 ms |

Thời gian xử lý trung vị giảm khoảng 9,3%. Còn 3/5 lượt trên 20 ms, chưa đạt ổn định. Chênh lệch 0,1 ms ở phép cuộn quá nhỏ để kết luận độ mượt đã cải thiện. Các bước đo lại padding trang và lấy phần tử tại nhiều tọa độ vẫn đáng khảo sát bằng trace trên WebView. Giữ nguyên các mẫu tọa độ và cách kiểm tra vùng an toàn để tránh dịch sai thanh điều hướng.

Đạt 30/30 trường hợp nội dung động và 34/34 trường hợp bố cục, gồm cả ô tìm kiếm chèn sau khi tải. Kết quả chạy trọn bộ chấm Edge trước và sau nằm trong `chromium-original.log` và `chromium-final.log`. Trong lần chạy riêng cuối cùng, các kiểm tra chức năng và an toàn đều đạt, còn phép đo xử lý trang đạt 20,1 ms, vượt ngưỡng 0,1 ms. Không thay đổi tiêu chí chấm.

## Những thay đổi quan trọng

| Vị trí | Vấn đề quan sát được trong mã gốc | Xử lý và giới hạn |
|---|---|---|
| `EntryListSheet`, `MenuController`, `Store` | Hai giao diện xóa nhiều mục gọi hàm xóa từng URL. Mỗi vòng lại lọc danh sách, tạo JSON, ghi dữ liệu và gửi trạng thái lịch sử sang Dư âm. | Dùng tập hợp URL đã chọn. Chỉ lọc một lần, ghi danh sách một lần và thông báo xóa một lần. Khi ghi lịch sử thành công, hủy lần ghi trì hoãn đã được thay thế. Chỉ xóa những URL được chọn, kể cả các lần ghé thăm trùng URL. |
| `SyncData`, `SyncJson` | Xóa K mục làm K bản sao bản đồ. Lịch sử còn được lọc và băm lại theo từng URL. JSON tạo lại cùng biểu thức chính quy cho từng khóa. | Mỗi thao tác theo lô sao chép bản đồ một lần và chuẩn hóa lịch sử một lần. Dùng thời gian tại lúc xóa và tăng đồng hồ logic theo thứ tự chọn. Giữ dấu xóa để lần gộp dữ liệu cũ không làm mục đã xóa xuất hiện lại. Tái sử dụng biểu thức kiểm tra khóa. |
| `ReaderSpeechResume`, `ListeningSpaceStore`, `ReaderSpeechTimeline` | Mỗi URL có thể gây thêm một lần đọc, giải mã, ghi lại thư viện nghe. Mỗi lần tra vị trí đọc lấy toàn bộ preferences. | Đọc thư viện một lần cho lô, chỉ ghi khi danh sách thay đổi. So khớp URL sau khi bỏ fragment, dọn vị trí bằng một editor. Đọc một khóa khi phát lại. Giữ nguyên định dạng hex chữ thường của khóa cũ. |
| `EchoHistorySearch`, `EchoResultText`, `EchoHistorySheet` | Truy vấn bị tách từ nhiều lần, URI bị phân tích lại và một số kết quả phải tìm lại để quyết định có khớp nội dung. Luồng chính kiểm tra từng kết quả bằng cách quét lịch sử. | Trả tên host và hạng khớp cùng kết quả. Dùng chung các từ khóa cho tìm kiếm, trích đoạn và tô sáng. Hủy tác vụ cũ khi có truy vấn hoặc dữ liệu mới, kiểm tra hủy giữa các mục. Xác nhận đúng bản lịch sử tại thời điểm hiển thị và kiểm tra lại từng mục khi người dùng mở trang. |
| `TabSwitcherController`, `TabManager` | Với N tab và V thẻ hiển thị, việc tìm lại chỉ số gốc từng thẻ có thể tốn O(N×V). Khôi phục nhóm dò danh sách lặp lại. | Duyệt có chỉ số để lọc và tính chiều cao trong O(N) lượt xét tab. Với 100 tab hiển thị đầy đủ, bỏ 5.050 phép so ID trong bước tìm chỉ số. Tạo tập ID tạm khi khôi phục, chi phí kỳ vọng O(G+T) cho G nhóm và T tab. Đếm tab không tạo danh sách. Việc tạo View vẫn tăng theo số thẻ. |
| `EntryListSheet`, `SakuraWelcomeView` | Đổi truy vấn có thể dựng lại 30 dòng giống cũ. Các giá trị spring khác nhau làm tròn về cùng số pixel vẫn yêu cầu layout. Màn chào gọi vẽ sau 41 ms trong khi hình chỉ thay đổi mỗi 83 ms. | Giữ hàng nếu kết quả giống nhau và không cần đặt lại trạng thái. Bỏ qua cập nhật chiều cao trùng, bỏ xử lý nút ẩn của dòng lịch sử đang đóng. Lên lịch một lần tại mốc vẽ kế tiếp của màn chào. Chỉ yêu cầu lớp alpha trong giai đoạn chuyển mờ. |

## Bộ nhớ và vòng đời

`MenuController` giữ `entrySheet` trong vòng đời Activity. Trước đây khi đóng, các trường `bodyView`, `listHolder`, `moreButton`, `checks` có thể giữ cây View cũ, còn `visible` và `selected` giữ dữ liệu đã duyệt. Đã bỏ tham chiếu khi đóng hoặc khi cửa sổ bị từ chối, dừng đồng bộ blur, giải phóng VelocityTracker và hủy spring chiều cao khi dòng rời cửa sổ. Callback xóa kiểm tra dòng còn thuộc bảng hiện tại. Đây là đường giữ tham chiếu tìm thấy qua mã nguồn. Chưa có heap dump để kết luận số byte giữ lại hoặc khẳng định không còn rò rỉ khác.

## Khả năng mở rộng và rủi ro còn lại

1. Việc lọc nhiều URL trong danh sách dùng tập băm, chi phí kỳ vọng O(N+K) thay cho quét lại N phần tử cho từng URL. Ghi danh sách và ghi nhật ký đồng bộ vẫn là hai lần cập nhật riêng. JSON, xác thực dữ liệu và thao tác với Keystore vẫn có thể chặn luồng chính. Nên đo độ trễ đuôi khi bật mã hóa và đồng bộ trước khi quyết định chuyển phần ghi sang hàng đợi tuần tự có xác nhận.
2. Giữ giới hạn 300 lượt lịch sử, 100 tab lưu và phân trang 30 mục. Dấu trang và nhật ký đồng bộ có thể lớn theo thời gian. Nếu đo thấy p95 vượt ngân sách, ưu tiên thử kho dữ liệu theo từng bản ghi, có giao dịch và phương án di chuyển, khôi phục. Không tự động bỏ dấu xóa khi thiết bị khác còn có thể đồng bộ dữ liệu cũ.
3. Lưới tab vẫn tạo View cho mọi thẻ khớp. Khi 100 thẻ gây giật, thử tái sử dụng View theo vùng nhìn thấy và kiểm tra lại hiệu ứng chuyển thẻ, bố cục lệch cột, lựa chọn, thumbnail và chế độ riêng tư. Chưa thay đổi cơ chế chụp, chất lượng ảnh hay giới hạn WebView.
4. Kết quả chỉ áp dụng cho lớp ứng dụng Android. Không có đo tải backend, số người dùng đồng thời, điện năng, FPS hoặc bộ nhớ PSS trên điện thoại.

## Xác minh trước khi phát hành

- Theo `PERFETTO_CAPTURE_GUIDE.md`, dùng cùng thiết bị Android 36 trở lên, cùng WebView, tần số quét và loại bản dựng. Làm nóng 3 lượt, chạy ít nhất 10 cặp trước và sau xen kẽ. Dùng dữ liệu giả, giữ các lớp bảo vệ màn hình và quyền riêng tư.
- Đo riêng từng luồng gồm gõ nhanh truy vấn tiếng Việt, xóa 1/30/300 URL khi bật và tắt đồng bộ, mở và lọc 1/10/30/100 tab, đổi nhóm, chuyển riêng tư, đóng bảng khi đang vuốt và xoay màn hình. Dùng FrameTimeline và gfxinfo để so p50, p95, p99, tỷ lệ khung hình trễ, thời gian main thread và RenderThread.
- Lặp mở và đóng bảng 30 lần rồi trở lại cùng màn hình. So sánh meminfo trước và sau khi chờ ổn định. Nếu số View hoặc Activity còn tăng, kiểm tra đường tham chiếu bằng heap dump sau GC. Kiểm thử dừng tiến trình và khởi động lại ngay sau xóa để xác minh lưu bền và không phục hồi dữ liệu đã xóa.
- Kiểm tra phát hành với khóa ký chính thức do chủ ứng dụng quản lý. Dự án có cơ chế dùng khóa debug khi không cung cấp cấu hình ký release.

## Kiểm tra và tái lập

- Gradle 9.7.0, AGP 9.3.1, Kotlin 2.4.21, compile SDK 37, min/target SDK 36. Đã sửa một lỗi biên dịch có sẵn tại `SmartOrganizerController.kt:670` bằng cách escape dấu gạch chéo trong biểu thức gom khoảng trắng khi đổi tên nhóm.
- Bộ kiểm thử debug có thêm 4 ca JUnit và 2 ca Robolectric API 36. Hai ca Robolectric xác nhận nhật ký và danh sách đã cập nhật, giữ nguyên URL không chọn, xóa vị trí đọc theo URL, giải phóng tham chiếu sau ba vòng mở/đóng và khi Activity kết thúc. Kiểm tra trường tham chiếu không thay thế phân tích heap.
- Lượt `tools/check_all.py --host-only` đầu ghi nhận 55 bộ đạt, 12 lỗi, 8 bỏ qua. Một trong 12 là ngưỡng Chromium, đã đo lại riêng. 11 bộ Python còn lại báo cùng 22 ca lỗi trên ZIP đầu vào và bản sửa. Danh sách nằm trong `existing-failures.txt`. Các kiểm tra này liên quan kích thước, biểu tượng, dịch, Reader/TTS và giao diện bảng. Cần đối chiếu từng kỳ vọng với đặc tả giao diện hiện hành trước phát hành. Không sửa hay tắt các ca này. Kiểm thử Worker bị bỏ qua do thiếu Miniflare đã chạy riêng và đạt với phụ thuộc khóa phiên bản của dự án. Các mục Android bị bỏ qua bởi cờ host-only được báo cáo theo lần chạy riêng. Chưa chạy toàn bộ lintRelease, toàn bộ fixture mở rộng hay kiểm thử trên thiết bị.
- `adb devices` không có mục nào, máy Linux không có `/dev/kvm`. Số lượt chạy app trên thiết bị hoặc AVD là 0. Không có số liệu gfxinfo, Perfetto, Simpleperf hay heap dump. Các phép đo Chromium dùng trình duyệt máy tính với viewport di động. Không thể suy ra mức tăng FPS trên Android từ những phép đo này.

Từ thư mục Summit, dùng JDK 21, Android SDK và các công cụ Kotlin, Node, Python theo cấu hình dự án. Tệp font tải trước khi build theo CI. Chạy phép so sánh chỉ với bản ZIP gốc đáng tin cậy vì script sẽ biên dịch và chạy mã Kotlin trong đó.

```bash
python3 tools/fetch-welcome-font.py
./gradlew --max-workers=2 -I tools/performance/fixtures.gradle :app:testDebugUnitTest --rerun :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease
bash tools/performance/compare.sh /path/to/Summit-V2.4.1-Unified-FrostedSheets-source.zip
export EVAL_CHROMIUM=/usr/bin/chromium
node eval/run.js
node tools/dyn_cases.cjs "$PWD"
node tools/check_edge_layout.cjs
```

Công cụ kiểm thử mở rộng được gắn qua init script, không thêm thư viện Robolectric vào APK. Gói minh chứng gồm bảng CSV thời gian và cấp phát, danh sách kiểm thử, các ca lỗi có sẵn, log dựng và kiểm tra chữ ký. Bản vá dùng được từ thư mục gốc Summit bằng `git apply Summit-performance.patch`.
