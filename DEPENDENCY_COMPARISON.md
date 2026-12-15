# Summit V3 · So sánh dependency

Baseline `962639c0430d73bb9aebfc7b65d5c31ef19c8c2b`. Audit dùng cùng bộ phát hiện type Kotlin top-level trên hai cây Git. Một cạnh đại diện cho type có tên duy nhất được nhắc trong tệp ngoài nơi khai báo. Chu trình là thành phần liên thông mạnh có từ hai tệp. Đây là proxy source, chưa tính Java/XML, suy luận kiểu, reflection hoặc callback captures. Thành phần lớn nhất vẫn gồm UI, Activity và các dịch vụ phụ thuộc nhau. [Audit baseline](docs/architecture/v3/DEPENDENCY_MAP.md)

| Proxy | V2.1 | V3 |
| --- | ---: | ---: |
| Tệp Kotlin trong source main | 215 | 222 |
| Cạnh phụ thuộc type theo tệp | 750 | 765 |
| Cặp cạnh hai chiều | 27 | 22 |
| Thành phần có chu trình | 5 | 6 |
| Tệp nằm trong chu trình | 68 | 63 |
| Kích thước thành phần lớn nhất | 41 | 41 |
| Cạnh ra/vào MainActivity | 80 / 10 | 87 / 10 |
| Cạnh ra/vào TabManager | 3 / 19 | 1 / 17 |
| Cạnh ra/vào Store | 15 / 25 | 17 / 16 |
| Khai báo `var` cấp class ở MainActivity | 69 | 67 |
| `lateinit` và `isInitialized` trong MainActivity | 23 / 155 | 23 / 160 |

MainActivity nắm cách đi dây các capability đã tách. Số cạnh tại composition root tăng khi menu không còn tự dựng BrowserTools/Organizer và kiểu dữ liệu được khai báo riêng. Số guard khởi tạo tăng để cleanup partial startup và chặn callback khi handle chưa có. Việc tồn tại cạnh tới `MainActivity` được kiểm tra riêng. Intent/PendingIntent hợp lệ của hệ điều hành được giữ.

| Consumer | V2.1 | V3 |
| --- | --- | --- |
| ToolbarHost | 28 member, có WebView | 28 member, truy vấn đúng khả năng Back. Toolbar không giữ WebView qua host. |
| MenuHost | 41 member, nhận cả TabManager | 26 member. 14 API diagnostics có contract riêng và hai API không có caller được bỏ. Type TabManager, cookie và web storage rời menu. |
| BrowserWebViewHost | 33 member, cấp Store, TabManager và WebView mounted | 29 member cho presentation, settings/history ports và state callback. 5 thao tác điều hướng/HTTP prompt đi qua contract riêng. |
| BrowserChromeHost / bridge / PageEdgeHost / config host | 9 / 8 / 15 / 14 | 9 / 8 / 15 / 14. Các contract và thứ tự có rủi ro phần cứng được giữ. |
| BrowserActionExecutor | Store và ProtectedRecords cùng phạm vi adapter | Tham số đọc search engine và thao tác thêm bookmark idempotent. Adapter không giữ Store hoặc chọn transaction. |
| History/Bookmarks panel | State mutable nằm chung với rendering | Model selection/filter thuần và test JVM. Cách panel xử lý morph/layout/click giữ tại controller. |

```sh
python tools/architecture-v3/audit.py 962639c HEAD
python tools/architecture-v3/audit.py --verify-protected 962639c HEAD
```

[SHA-256 trước và sau của tệp được bảo vệ](docs/architecture/v3/PROTECTED_FILES_SHA256.md)
