# Nhiệm vụ DeepSeek · Summit R3.0 · Đo hiệu năng nền của R2

Bạn là kỹ sư Android phụ trách triển khai. Hãy thực hiện nhiệm vụ trong kho Summit hiện tại, chạy các kiểm thử khả dụng, tự rà soát thay đổi và bàn giao bằng tiếng Việt cho Technical Lead. Đọc hết tài liệu trước khi bắt đầu.

## Mục tiêu và điểm dừng

Tạo bộ đo có thể chạy lại để xác định thời gian và bộ nhớ tiêu tốn khi khởi động, khôi phục phiên, mở lưới và chuyển tab. Tách chi phí từng bước để chọn một thay đổi cho R3.1. R3.0 chỉ bổ sung công cụ, kiểm thử và điểm đo tối thiểu. Chưa triển khai tối ưu R3.1, kể cả khi tìm được nguyên nhân. Dừng sau khi bàn giao.

## 1. Xác nhận mốc R2 và bảo vệ công việc đang có

- Chạy pwd, git status --short, git rev-parse HEAD, git diff --stat và git diff --cached --stat. Đọc hướng dẫn trong kho. Có thể R2 nằm ở staged hoặc working tree. Không dùng riêng HEAD làm mốc.
- Đọc PERFORMANCE-R2-vi.md, PERFETTO_CAPTURE_GUIDE.md, tools/performance/fixtures.gradle, tools/performance/android/TabGridReuseTest.kt, tools/rendering-v4/perfetto.pbtxt và frame-summary.sql. Nếu có Summit-R3-review-vi.md hoặc Summit-R3-DeepSeek-Audit.md thì đọc thêm, xác minh từng nhận định bằng code.
- Xác nhận TabSwitcherController có tái sử dụng thẻ khi lọc và edge_script.js có refreshNativeInsets. Nếu thiếu, báo sai mốc và chưa sửa source. R2 trước đó có 250 test chính, 252 khi thêm hai ca đối chiếu riêng. Không yêu cầu ca đối chiếu nếu thiếu nguồn R1. Có 11 bộ Python lỗi cũ, đối chiếu theo tên nếu có log.
- Trước khi sửa, lưu bản gốc từng tệp sẽ chạm tới ở thư mục tạm ngoài repo. Giữ cả thay đổi staged, unstaged và untracked của người dùng. Không reset, clean, checkout đè, stash, add, commit, push hoặc đổi nhánh. Không đưa dữ liệu nhạy cảm vào báo cáo.

## 2. Phạm vi triển khai

Ưu tiên tái sử dụng công cụ hiện có. Đặt script, tài liệu và test cho phép đo mới trong tools/performance/r3/. Chỉ thêm fixture Android trong app/src/androidTest khi thật sự cần. Với mã ứng dụng, chỉ chèn marker tối thiểu quanh khối sẵn có. Không đổi logic, thứ tự, luồng, thời điểm gọi, callback, hành vi lỗi hay API công khai. Không thêm SDK phân tích, quyền, dependency production hoặc dịch vụ mạng.

Tận dụng BrowserStartupTrace.kt và android.os.Trace. Giữ marker Summit browser bootstrap, Summit open Store, Summit filter initialization và Summit restore tab session. Marker mới phải có tên tĩnh, cân bằng begin/end bằng try/finally, cùng thread, không sinh chuỗi theo tab, không duyệt thêm danh sách hay cấp phát bitmap để đo. Không để section đồng bộ bắc qua callback. Khi tắt trace, tránh cấp phát và công việc phụ. Không ghi URL, ID tab, tiêu đề, nội dung, khóa, tài khoản, ảnh hoặc dữ liệu riêng tư. Không bật trace nội dung private. Không thay cấu hình ký, release, profile hay bảo mật chỉ để đo.

### P0 · Khởi động và khôi phục phiên

- Đọc MainActivity, BrowserTabSession, TabPersistenceController, Store, ThumbnailRepository, ThumbnailStorage, TabManager và TabSnapshotWriter trong app/src/main/java/com/example/webedge/.
- Phân biệt khôi phục snapshot trong tiến trình với đọc phiên từ đĩa. Tách metadata tab và nhóm, đọc file ảnh, lấy khóa ảnh, giải mã, đọc bounds, decode pixel và gắn danh sách. Đo riêng thời gian chờ writer nếu quan sát được. Không cộng thời gian cha và con hai lần.
- Xác định marker lọc có bao gồm AdBlocker.init và WebSiteIdentity.initialize. Bộ lọc có khoảng 47.300 dòng đầu vào. PSL đã có chỉ mục nhị phân. Tách chi phí nếu marker hiện tại không đủ.
- Phân biệt khung đầu của Activity với khung trình duyệt dùng được sau mở khóa. Ghi rõ định nghĩa và cách quan sát. Không coi thời điểm hàm trả về hoặc am start -W là bằng chứng nội dung đã hiển thị.

### P0 · Mở lưới và chuyển tab

- Kiểm tra TabSwitcherController.show, renderCards, placeCards, TabManager.captureThumbnail, TabSwipeController.begin, TabOperationsController, đường pause và lưu trạng thái.
- Tách chụp ảnh, cấp phát bitmap, web.draw, dựng thẻ và xếp cột. Đếm số lần capture thực sự xảy ra từ trace. Phân biệt yêu cầu với lần vẽ thành công. Không gắn marker từng thẻ trong vòng lặp nóng nếu có thể dùng số liệu tổng.
- Phân biệt mở bảng lần đầu, lọc lại, mở rồi chọn tab, vuốt có đích, pause và save. Vuốt có đường đã tắt chụp lại. Cùng URL không chứng minh ảnh giống nhau. Chỉ kết luận trùng khi tái hiện được bằng trang tĩnh và cùng trạng thái.
- Dùng FrameTimeline đo khung hình đã trình bày. Ghi rõ cách liên kết thao tác với khung đầu có thẻ sử dụng được. Nếu chỉ đo được thời gian show, đặt tên đúng và ghi phần còn thiếu.

### P1 · Khảo sát khi P0 đã sẵn sàng

- Quan sát vòng chuyển 3, 6, 7, 10 tab. Tách số lần tạo, hủy, tải lại WebView, thời gian quay lại nội dung và PSS app/renderer nếu xác định được. Kiểm tra đường đổi chế độ tối của web riêng.
- minSdk 36. Mức 2 WebView nằm trong onLowMemory, callback hệ thống không còn gọi từ API 34. Không mặc định gửi trim-memory là đã chạy nhánh này. Không đổi giới hạn 6/2.
- Ghi kế hoạch đo lịch sử, lock ProtectedRecords, parse JSON và JS renderer nếu thiếu thiết bị. Không mở rộng chỉnh sửa P1 khi chưa hoàn tất P0. Script media và CSS đã có chặn khởi tạo lại. Đo số lần bridge riêng với số lần cài thực. Trang thử trích xuất lịch sử phải dùng HTTPS đủ điều kiện.

## 3. Những thay đổi bị loại khỏi nhiệm vụ này

Không lazy load, cache khóa, thay thuật toán mã hóa, PixelCopy, pool bitmap, RecyclerView, debounce, đổi cách lưu hoặc thay chính sách WebView. Không sửa edge_script.js, hiệu ứng Seabed Glass, animation hay chất lượng ảnh. Không dời web.draw khỏi UI thread. Không đổi ABI, versionCode, quyền, hành vi profile hoặc định dạng dữ liệu.

R2 có thể giữ preview private trong RAM. Snapshot bền chỉ lấy tab thường. Giữ nguyên sự cách ly này. Giới hạn 100 áp dụng cho snapshot, không phải trần tab sống. Không chỉnh test để làm kết quả đẹp hơn.

## 4. Quy trình và số liệu

1. Kiểm tra môi trường Termux hoặc máy phát triển, JDK, SDK, Gradle wrapper, adb devices -l, phiên bản WebView và trace_processor nếu có. Không giả định máy đang chạy Termux có sẵn ADB kết nối. Không tự cài APK thay bản cá nhân, xóa app data, force-stop phiên thật hoặc thay cấu hình thiết bị. Chỉ dùng thiết bị thử nghiệm và dữ liệu giả do người dùng cho phép.
2. Viết hướng dẫn và công cụ CLI chạy lại từng kịch bản. Có chế độ --help và kiểm tra trước khi chạy. Nếu nhiều thiết bị thì yêu cầu serial rõ ràng. Không chọn đại thiết bị. Lưu mỗi lượt vào thư mục riêng ngoài source, không ghi đè kết quả cũ. Dùng đường dẫn tương đối hoặc biến môi trường. Kiểm tra cả lỗi thiếu thiết bị, thiếu công cụ, trace rỗng và thiếu marker.
3. Chọn fixture 0/1/10/30/100 tab thường có và không có ảnh, ưu tiên 1, 30, 100 nếu thời gian hạn chế. Xác nhận số ảnh đã lưu trước khi đo. Đo khởi động lạnh riêng với tạo lại Activity. Kiểm tra ảnh thiếu, ảnh cũ, ảnh lỗi và snapshot chờ ghi bằng dữ liệu test biệt lập. Không phá dữ liệu thật để tạo lỗi.
4. Mở, cuộn, lọc, xóa truy vấn, đóng bảng 20 chu kỳ ở nhóm lớn. Đo PSS lúc ổn định sau chu kỳ 1, 10, 20. Không suy ra leak từ PSS đơn lẻ. Đo heap/GC riêng. Không quay màn hình, chụp PixelCopy chẩn đoán hoặc dump heap trong lượt đo frame.
5. Cùng thiết bị, WebView, build tương đương release, tần số quét, trạng thái nhiệt và fixture. 3 lượt làm nóng rồi tối thiểu 10 lượt khảo sát nếu có điều kiện. R3.0 là baseline. Chỉ thực hiện đối chiếu ảnh hưởng instrumentation khi có hai bản tương đương. Để đánh giá p95 tương tác ở vòng sau, hướng tới ít nhất 100 quan sát mỗi cấu hình. Không báo p99 đáng tin từ 10 lần mở app.
6. Ghi số mẫu, đơn vị, p50, p95 khi đủ mẫu, frame dài nhất, số frame được phân loại, tỷ lệ jank, PSS và thời gian từng bước. Mẫu thiếu để N/A kèm lý do. Không chuyển N/A thành 0. frame-summary.sql chỉ lọc process app. Không gộp các renderer chưa xác định chủ sở hữu.
7. Không có Android thử nghiệm thì vẫn hoàn tất công cụ, kiểm thử parser với dữ liệu tổng hợp ghi nhãn rõ, kiểm tra build khả dụng và cung cấp lệnh chạy bù. Ghi trạng thái DEVICE_BASELINE_PENDING. Không dùng số liệu Chromium hay Robolectric thay kết quả Android. Không tự tuyên bố đạt hiệu năng R3.1.

## 5. Xác minh và nghiệm thu

- Kiểm tra diff chỉ gồm công cụ, tài liệu, test và marker như trên. Kiểm tra git diff --check phù hợp quy ước CRLF của kho. Không format hàng loạt.
- Từ root dự án, khi đủ môi trường chạy ./gradlew -I tools/performance/fixtures.gradle :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest :app:assembleRelease --continue
- Khi có thiết bị thử tương thích, kiểm tra preview_durability và tab_webview_ownership qua SecurityInstrumentation. Tách lượt kiểm tra chức năng khỏi lượt đo tốc độ. Nếu thiếu SDK, ABI, dependency hoặc thiết bị, ghi rõ lệnh lỗi, nguyên nhân và cách kiểm tra lại. Không tự sửa cấu hình production để vượt lỗi môi trường.
- Kiểm thử công cụ bằng ít nhất một bộ dữ liệu hợp lệ, một bộ thiếu marker và một bộ rỗng. Đối chiếu thủ công ít nhất một phép tổng hợp. Xác nhận không tính trùng section lồng nhau.
- Điều kiện sẵn sàng review gồm patch tách khỏi thay đổi R2, chạy lại được từ hướng dẫn, số đo truy về được từng lượt, không lẫn thông tin riêng tư và không thay đổi logic. Thiếu trace Android thì chỉ bàn giao phần công cụ và ghi rõ phần chưa nghiệm thu.

## 6. Bàn giao rồi dừng

Tạo thư mục ../Summit-R3.0-output/ bên ngoài repo. Nếu đã tồn tại thì tạo thư mục mới có hậu tố thời gian. Xuất các tệp sau.

- REPORT.md bằng tiếng Việt, gồm trạng thái, mốc R2, môi trường, file thay đổi, từng marker và vị trí, bảng số liệu, giới hạn, lỗi, hồi quy, cách rollback và một đề xuất tiếp theo có bằng chứng.
- R3.0-only.patch gồm cả file mới, so với bản working tree trước khi bắt đầu nhiệm vụ. Không đưa thay đổi R2 có sẵn vào patch. Kiểm tra git apply --check trên bản sao mốc ban đầu. Không thay đổi index để tạo patch.
- RUNBOOK.md có lệnh chính xác để chạy lại từ Termux hoặc máy có Android SDK, gồm chuẩn bị fixture an toàn, thu trace, phân tích, xuất kết quả.
- results/ chứa dữ liệu CSV theo lượt, báo cáo tổng hợp, kết quả test và log đã lọc. Tách dữ liệu tổng hợp khỏi dữ liệu thiết bị. Giữ trace thô trên máy kiểm thử, không tự gửi ra ngoài.
- Đóng gói bản bàn giao thành Summit-R3.0-review.zip gồm các tệp trên. Không kèm khóa, token, hồ sơ thật, thư mục build, APK hoặc trace thô. Kiểm tra ZIP và in đường dẫn tuyệt đối.

Trả lời cuối trong tối đa 12 dòng, nêu trạng thái, thay đổi, test pass/fail/skipped, bằng chứng Android có hay chưa, đường dẫn ZIP và điểm cần Technical Lead quyết định. Dừng tại R3.0, không tự chuyển sang R3.1.
