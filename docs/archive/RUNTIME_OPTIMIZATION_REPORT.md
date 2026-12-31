# Summit Runtime Optimization V2

Baseline `b8283a5b2cc91274204c84d3021189ee8d1c61c6` trên nhánh Architecture V1. V2 được thực hiện trên nhánh local `optimization/runtime-v2`. [Số đo và phương pháp](BENCHMARK_COMPARISON.md) · [Kết quả kiểm thử](VERIFICATION.md) · [Kiểm thử Honor](HONOR_REGRESSION_CHECKLIST.md)

## 1. Tab persistence và quyền sở hữu dữ liệu

| Công việc | V1 | V2 |
| --- | --- | --- |
| Gửi snapshot | Khóa `TabSnapshotState` được giữ xuyên suốt lúc writer làm việc, kể cả lúc main cần tạo snapshot hoặc flush | `TabSnapshotWriter` giữ khóa trong lúc công bố và chuyển quyền xử lý snapshot. Main chỉ xuất metadata, nhóm và tham chiếu tới bitmap đã vẽ xong. |
| JPEG, AES-GCM, Keystore của thumbnail, hệ thống file | Chạy trên writer hoặc lúc flush đồng bộ từ Activity | Luồng `tab-persist` sở hữu toàn bộ chiều ghi. Khởi tạo thư mục theo nhu cầu. |
| Lưu liên tiếp | Hàng đợi có thể chứa nhiều bản và nhiều bitmap copy riêng | Tối đa một bản đang xử lý và một bản mới nhất chờ. Publisher đời Activity mới vô hiệu hóa lượt gửi từ owner cũ. |
| Ghi thiếu ảnh hoặc lỗi | So version và probe file trước khi copy. Lỗi ghi giữ version trước. | Writer kiểm tra version và file. Lỗi giữ cả URL lẫn version ảnh đã commit, thử thêm một lần nếu snapshot vẫn mới nhất. Snapshot kế tiếp có thể thử lại. |
| Metadata và nhóm | Hai lần cập nhật | Cùng một cập nhật `ProtectedRecords`. Prune sau khi metadata được nhận. |
| Restore | Đọc metadata, nhóm và thumbnail | Trong cùng process, dùng bản mới nhất nếu writer đang bận. Cold restore sau cổng khóa/recovery vẫn đọc bản đã lưu. |

Bitmap RGB_565 của tab được vẽ hoàn tất trên main trước khi công bố. Writer và màn hình có thể đọc các pixel đó đồng thời. Tab đánh dấu ảnh đã chia sẻ bằng tham chiếu yếu và bỏ sở hữu khi closing/destroy. Ảnh đã chia sẻ sống theo các tham chiếu còn lại. Khi tạo ảnh mới, tab thay reference và tăng version. Snapshot không giữ `WebView`, `Activity`, private tab hay private profile. Writer lấy danh sách tab thường theo giới hạn 100 sẵn có. Nếu snapshot cũ đã prune ảnh của tab quay lại tập lưu, writer có ảnh trong snapshot mới nhất để ghi lại khi phát hiện file thiếu.

Lần lưu lúc lifecycle flush giờ gửi công việc và trả về ngay. Khi process bị kill đột ngột, dữ liệu mới nhất có thể còn trong mailbox hoặc trong hàng đợi `SharedPreferences.apply()`. Hai record metadata cùng một lần cập nhật, còn file ảnh và metadata thuộc hai cơ chế commit. Một lần kill giữa hai commit vẫn có thể khiến ảnh đã ghi mới hơn metadata. Cơ chế tệp `AtomicFile`, định dạng bản ghi, khóa, backup exclusions và Recovery giữ tương thích V1. Kill-test và kiểm tra ảnh độ bền trên thiết bị là BLOCKED.

`ProtectedRecords` tiếp tục bảo vệ toàn bộ thao tác đọc, ghi và Recovery bằng khóa riêng. Ghi JPEG và mã hóa thumbnail nằm ngoài khóa đó. App không dùng khóa đó trong chiều gửi snapshot. Các thao tác `ProtectedRecords` khác trên main vẫn có thể chờ khóa metadata hoặc quá trình bật mã hóa. Android cũng có thể đợi SharedPreferences flush ở ranh giới lifecycle. Cold restore vẫn đồng bộ ở cổng startup và có chi phí giải mã thumbnail sẵn có. Các thời gian chờ đó cần trace trên thiết bị.

## 2. PSL và request hot path

Gradle tạo index deterministic từ `public_suffix_list.dat`. File gốc và giấy phép MPL vẫn đi cùng APK để fallback. Tất cả rule ICANN, PRIVATE, wildcard và exception giữ nguyên. Các rule JDK build không chuẩn hóa được đi cùng dưới dạng text để runtime áp dụng IDN tương đương V1. Quá trình nạp kiểm tra magic, kích thước và CRC trước khi publish. `AdBlocker.init` tiếp tục nạp PSL trước khi WebView điều hướng và dùng bản immutable chung. Trường hợp cả hai asset không đọc được giữ fallback so host chính xác của V1.

Host request chỉ chuẩn hóa một lần rồi tái sử dụng cho thống kê. Các phản hồi bị chặn dùng chung mảng rỗng và tạo stream riêng. `shouldInterceptRequest` vẫn hỏi cài đặt hiện hành trước khi dùng kết quả cache host. Top party cập nhật theo navigation, resource party tính sau khi blocklist khớp. Cache ghi nhận domain match, còn trạng thái site exception, profile và preference giữ ở đường quyết định cho mỗi request. Hai phương án eviction thử nghiệm bị loại do kết quả không ổn định trên workload domain nhỏ và gần ngưỡng. Bộ đếm unique hosts tiếp tục là thống kê chính xác cho phiên process. [Số đo trước/sau](BENCHMARK_COMPARISON.md)

## 3. Startup

| Nhóm | Mã nguồn và quyết định |
| --- | --- |
| Trước hiển thị | Manifest dùng Application mặc định và AndroidX Startup cho các initializer còn lại. Cổng `BiometricBrowserActivity`, kiểm tra Recovery, màu nền sớm, root/toolbar, GlassSystem và controller dùng trực tiếp tại first frame tiếp tục chạy theo thứ tự hiện có. |
| Trước navigation | Restore `BrowserTabSession`/`TabManager`, xác thực ProtectedRecords, cấu hình WebView settings, bridge và private profile, xóa private profile mồ côi, blocklists/PSL, URL khởi động. Thứ tự WebView, khóa và profile được giữ. |
| Sau khi UI có thể hiển thị | Những việc sẵn có như đánh giá cấu hình sau khi layout, nhắc cấp quyền và áp dụng chrome khi trang sẵn sàng tiếp tục theo callback của màn hình/trang. |
| Lazy | Store process-wide theo yêu cầu, media player, một số UI controller, Edge script template có cache, WebView tab nền tạo khi cần. Thư mục thumbnail chuyển sang tạo khi writer thực sự ghi ảnh. |
| Background | Site permissions được preload bằng IO trong lifecycle, tab persistence và legacy migration trên writer, Worker theo lập lịch hiện hành. |
| Một lần mỗi process hoặc theo nhu cầu | Index và filter list công bố một lần. WorkManager tự động khởi tạo đã được tắt trong manifest V1 và được lấy khi cần. Service media, Notify, Football và Reader Speech do chức năng tương ứng khởi động. |

Trace section `Summit browser bootstrap`, `Summit open Store`, `Summit filter initialization`, `Summit restore tab session`, `Summit root and controllers`, `Summit create tab WebView`, `Summit initial navigation` và `Summit overlay filters` chỉ mở khi `Trace.isEnabled()`. Tên trace cố định, không kèm URL, ID tab hoặc thông tin xác thực. Không có dữ liệu TTID, TTFD, first navigation hoặc startup Android trong môi trường này.

## 4. Bộ nhớ và lifecycle

- Payload Edge dùng lại hai mảng tọa độ trong `PageEdgeController` trên main. JSON, mẫu JavaScript, origin và lịch injection giữ hành vi hiện có. Đường JavaScript và observer trong asset không đổi.
- Snapshot chỉ giữ metadata cần thiết và bitmap đã công bố. Preview render, giới hạn số tab, thuật toán kéo/morph và kích thước preview giữ nguyên. Hai bitmap khác version có thể cùng sống trong lúc writer và UI còn dùng chúng.
- Khi destroy WebView, lifecycle bỏ callback selection, grip, overscroll và điều hướng cùng client/listener đã được gỡ ở V1. Khi configure lỗi, xóa reference đang thiết lập và giải phóng view trước khi truyền lỗi gốc. Đường eviction theo số tab và thông tin media giữ nguyên.
- `onPageFinished` có URL và title không đổi bỏ thông báo snapshot dư thừa. `onPageStarted` và `doUpdateVisitedHistory` vẫn thông báo với URL giống nhau để giữ session revision có ý nghĩa cho Summit Action API. Xử lý lịch sử, Reader, downloads, ad blocking, bridge và media của `onPageFinished` vẫn chạy.
- `WebMediaHub` giữ runner có owner yếu. Lệnh đã post vẫn phải thuộc runner đang active rồi mới gọi WebView. Activity cũ giải phóng controller riêng mà không bỏ binding của Activity thay thế.
- Listening Space dùng một timeout pending cho mỗi Activity, hủy khi đổi tab, điều hướng sang trang khác, hoàn tất mở Reader hoặc Activity bị destroy. Cửa sổ 30 giây giữ nguyên. Lệnh PiP delayed cùng Activity kiểm tra lại quyền sở hữu khi chạy.

## 5. Background, năng lượng và bảo mật phát hành

`NotifyBackground` có unique WorkManager jobs và policy KEEP/REPLACE theo mục đích. Football có scheduler theo sự kiện và lịch lấy score. Reader Speech có timeout và giải phóng callback/audio/focus theo lifecycle service. Sync và Recovery dùng cùng protected records. Các cadence, timeout có ý nghĩa chức năng, yêu cầu mạng và các Worker chạy theo lựa chọn của người dùng tiếp tục giữ như V1. Chưa có đo wakeup, CPU idle, năng lượng hoặc pin trên Honor.

Bề mặt thay đổi không bao gồm quyền Android, SSL, HTTPS First, mixed content, cleartext, origin JavaScript bridge, profile private, Action API, endpoint, Sync account binding, package manifest, ProGuard, giấy phép EasyPrivacy hoặc nguồn filter list. Giá trị giấy phép và PSL text vẫn được đóng gói. Build release tại đây dùng chứng chỉ debug fallback. Thiết bị và khóa ký production cần cho kiểm chứng release thực tế. [Security và release readiness V1](docs/architecture/RELEASE_READINESS.md)

## Các phương án đã loại

| Phương án | Kết quả |
| --- | --- |
| Cache direct-mapped cố định | Collision làm workload 96 host chậm và cấp phát nhiều thêm. |
| Cache hai bucket chọn theo mixed hash | Cải thiện churn/concurrency trên một số lượt, tail không ổn định gần ngưỡng 2.200 host. |
| Load PSL nền hoặc lazy trên request đầu | Risk cửa sổ chưa sẵn sàng, hoặc đẩy parse sang lần điều hướng đầu. Index giảm chi phí ngay khi load đồng bộ. |
| Cold restore bất đồng bộ, thay cadence background hoặc động tới renderer | Giữ luồng hiện tại để bảo toàn first frame, bảo mật khi mở khóa và trải nghiệm. Cần dữ liệu trên thiết bị trước khi thay. |

## Rollback local

Toàn bộ patch bắt đầu từ `b8283a5`. Với Git history V2 đã có, `git revert <commit>` tạo commit đảo từng lát. Khi đảo nhiều lát phụ thuộc, đảo theo thứ tự mới đến cũ và chạy lại build/test. `git switch refactor/summit-architecture-v1` chọn phiên bản V1 để so sánh hoặc build riêng. [Nhật ký và danh sách commit](REFACTOR_PROGRESS.md)
