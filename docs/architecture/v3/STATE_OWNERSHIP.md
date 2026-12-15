# Summit V3 · Quyền sở hữu và lifetime

| State hoặc resource | Owner baseline | Contract |
| --- | --- | --- |
| Active ID, tab/group, regular/private | TabManager | Hai vùng chọn độc lập, cùng một mode hiện hành. Active ID được suy từ `isActive` của vùng hiện hành. Restore giữ regular tabs. Không xuất tab private sang writer. |
| `Tab.webView` và `MainActivity.web` | TabWebViewLifecycleController quản lý handle theo tab, Activity quản lý handle mounted | Ref chỉ là resource handle. Có một đoạn chuyển giao đồng bộ với UI callbacks. Một số caller chọn tab trước khi yêu cầu mount, riêng activation trực tiếp mount trước khi đánh dấu active. Giữ thứ tự từng đường. |
| Chọn profile WebView | PrivateProfileManager và configurator | Gắn trước cấu hình và navigation, popup theo nguồn. Failed configure giải phóng view. Chỉ kết thúc private profile sau khi đã dọn các view phụ thuộc. |
| Revision hành động và trạng thái document | BrowserTabSession và guard của owner callback | `onPageStarted` và `doUpdateVisitedHistory` vẫn thông báo trên reload cùng URL. `onPageFinished` chỉ báo metadata đổi. Bridge/viewport/Reader giữ identity hoặc generation riêng. |
| Startup/auth/reveal | BiometricBrowserActivity | Recovery route của Main đi trước khởi tạo. Auth có thể prewarm; start là one-shot, khác với UI đã unlock. onDestroy hủy auth, reveal, frame callback và pending init. |
| Intent bị khóa | MainActivity | Tối đa một request mới nhất. Release trực tiếp đi qua authorize trước khi chờ. Khi unlock tiêu thụ một lần rồi đối chiếu lại account. Intent bị từ chối được clear mà không ghi đè request hợp lệ cũ. |
| Cài đặt và metadata | Store / ProtectedRecords | Store process-wide. Đọc preferences trên đúng thread hiện tại, lớp bảo mật sở hữu key và transaction. UI submit bằng tab serializer; JPEG/IO/commit durable thuộc single writer. |
| Preview | TabManager capture và tab writer | Bitmap đã công bố giữ theo reference, writer dùng versioned files. Cache độc lập với metadata; prune cần xác nhận commit. V2.1 còn rủi ro trước durable commit và lock metadata. |
| Toolbar, rail, window/insets | Activity và ToolbarController | Trạng thái view dẫn xuất, callbacks main. Report thiết bị cần so layout, first frame, rotation và Smart Reach. |
| Menu, backdrop, origin/destination | MenuController/TabSwitcherController và renderer | Giữ presentation với View lifecycle. Frozen backdrop và preview handoff tự giữ owner/generation. Thay đổi logic thuần tách khỏi hình học hoặc timing. |
| Reader/Reader Speech, fullscreen/PiP | Controller Activity và service riêng | Activity điều phối handoff. V2 WeakReference media runner theo Activity. Service/user work có lifetime riêng. |
| Quyền web, file callback | Activity launcher, WebPermissionController, ChromeClient | Request nhạy cảm check view/profile theo đường hiện có. Hủy/cancel trước destroy WebView. |
| Action grants/confirmation | ActionDispatcher | Native only, serialized, session revision và private denial. BrowserActionExecutor chỉ adapter sang chức năng native có sẵn. |

## Thứ tự

Cold start hoặc unlock gọi startup một lần. Main thực hiện recovery fixups và kiểm tra gate, lấy Store sau cổng, chuẩn bị profile và quyền, nạp AdBlock/PSL trước navigation, restore BrowserTabSession, đi dây WebView và tab operations, tạo root/toolbar/controllers, đăng ký window observers rồi navigation đầu. `onNewIntent` có thể đến trước bước restore. Settings/profile liên quan đến unlock tiếp tục áp vào private, media và window theo thứ tự gate.

Pause flush snapshot sang mailbox. Stop xử lý Live Update/PiP tùy trạng thái. Destroy dừng Action/grip/UI, bỏ callbacks, đóng session, hủy Handler/file callback, giải phóng WebView rồi profile, sau đó gọi superclass để dọn auth/window. V2.1 giữ writer hoạt động qua Activity replacement. Các đường failure/reentrancy được xác minh bằng test logic và vẫn cần thiết bị cho cửa sổ render/auth.

## Timing và cancellation

| Công việc | Loại và owner |
| --- | --- |
| Biometric grace/reveal | Grace timeout có chủ đích. Reveal frame-commit có fallback và generation check. Activity superclass hủy auth, fallback, frame callback, và pending init. |
| Tab save debounce | TabPersistenceController đặt lại cùng một Runnable, enqueue khi pause hoặc close. Store writer tiếp tục theo process lifetime sau khi Activity kết thúc. |
| MenuTabs preview/morph | Preview poll có timeout và check owner, handoff có postVisualStateCallback và pre-draw. Renderer/cancel giữ choreography. Đổi cơ chế này cần đối chiếu trên thiết bị. |
| Listening và PiP | Timeout Listening hủy theo owner và readiness. PiP delayed work kiểm tra mode/lifecycle hoặc media runner theo owner. Các khoảng timing có ý nghĩa chức năng giữ nguyên. |
| Inset và diagnostics | Layout/recheck theo cửa sổ và View. Grip readout có removeCallbacks khi tắt. Rotation/Reader/UI guard sống cùng Activity. |
| Worker/Service | Notify, Football, Sync và Reader Speech do feature sở hữu. Shutdown Activity không đổi policy/cadence đã được người dùng bật. |
