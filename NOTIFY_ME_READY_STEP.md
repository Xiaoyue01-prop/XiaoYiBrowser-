# Notify Me — bước "Đã tải xong" (hai lần bấm)

Lý do đổi: khi Xem ngay mở NotifyReleaseOpenActivity, app của Summit có cửa sổ trên màn hình nên Android ẩn chip Live Update của chính app đó (thông báo trong shade vẫn còn). Vì vậy giai đoạn chuẩn bị không còn dùng cửa sổ nào.

Luồng mới
1. Thông báo chương mới như cũ. Xem ngay và bấm vào thẻ là broadcast PREPARE (không mở Activity).
2. NotifyReleaseActionReceiver dùng goAsync, gọi NotifyReleaseDelivery.prepareAfterTap: đổi chữ thành "Đang chuẩn bị…", prefetch tối đa 5 giây (cùng hàm prepare, cache và kiểm tra mất mạng 200 ms như cũ). Bấm lần hai khi đang chuẩn bị bị bỏ qua.
3. Thành công: cùng thông báo, cùng ID, chữ "Đã tải xong" (hoặc "Sẵn sàng mở" khi WebView không hỗ trợ prefetch), nút đổi thành "Mở ngay", bấm thẻ cũng mở.
4. Bấm Mở ngay hoặc bấm vào thẻ đã tải xong: PendingIntent.getActivity trỏ trực tiếp MainActivity, không qua cửa sổ trong suốt. MainActivity xác thực rồi gọi run(open=true), nhận URL hợp lệ, mở tab mới hoặc chờ mở khóa. Không tắt animation của hệ thống.
5. Lỗi mạng, lỗi nguồn hoặc quá 5 giây: "Kết nối gián đoạn" kèm nút "Thử lại" (bấm lại chạy từ bước 2). Xem sau luôn dùng được.

Thay đổi khác
- Bỏ nhịp tối thiểu 3 giây ở luồng thật (trang xong là báo ngay). NotifyOpenTiming vẫn giữ cho DEMO và unit test.
- DEMO: Xem ngay chạy mô phỏng 3 giây (không WebView, không mạng), sau đó hiện "Đã tải xong" và "Mở ngay"; bấm Mở ngay kết thúc DEMO như trước. Không cần nâng số chap trong trang demo để thử.
- Thông báo đã đăng từ bản cũ: PendingIntent trỏ đến NotifyReleaseOpenActivity vẫn hoạt động qua relay cũ. Manifest và theme của relay giữ nguyên. DEMO cũ có session vẫn đi qua relay rồi hoàn tất tại MainActivity.

Chưa kiểm tra: chưa build (không có Android SDK/Gradle ở môi trường này), chưa thử trên MagicOS. Cần xác nhận chip còn trong lúc "Đang chuẩn bị…", và goAsync đủ ổn định cho 5 giây trên máy thật.


## Cập nhật 01/12/2026 — mở trực tiếp MainActivity

### Đường mở mới
- `NotifyReleaseActions.open()` tạo `PendingIntent.getActivity` tới `MainActivity`, cờ `FLAG_IMMUTABLE | FLAG_UPDATE_CURRENT`, Intent có `NEW_TASK | CLEAR_TOP`, không `NO_ANIMATION`. Giữ action OPEN, data `summit-release://event/{account}/{id}`, extras title/label/url và thêm `EXTRA_OPEN_RELEASE`.
- `loadStartPage` và `onNewIntent` gọi chung `handleNotifyReleaseOpen`. Với OPEN trực tiếp, xác thực intent rồi gọi `NotifyReleaseActions.run(this, request, open = true)`; chỉ dùng URL trả về. Không đưa data URI định danh vào trình duyệt. Với relay cũ đã chạy `run`, vẫn nhận URL ACTION_VIEW có marker cũ, không chạy inbox lần thứ hai.
- Xóa action, data, marker và các extra của thông báo trong finally, kể cả request bị từ chối. Một request bị từ chối không làm mất link hợp lệ đã chờ mở khóa. Giữ `ALREADY_HANDLED` và kiểm tra thông báo còn pending, không mở lại nếu bấm Xem sau hoặc đổi phiên.
- MainActivity là exported (launcher). Thêm chữ ký HMAC-SHA256 ràng buộc action, account, event ID, title, label, URL cho PendingIntent OPEN mới; khóa ngẫu nhiên 32 byte nằm trong file riêng `noBackupFilesDir/notify_open_key_v1`. Không dùng khóa này cho dữ liệu inbox/ACK/server, không backup. Thiếu/sai chữ ký, không còn pending hoặc sai phiên thì từ chối. Nếu không thể đọc/ghi khóa vì lỗi lưu trữ thì OPEN mới fail closed, không bỏ qua xác thực.
- Nếu browser chưa khởi tạo hoặc `deferBrowserAction()` trả true, lưu `pendingLockedLink` và account tương ứng trong RAM. Chỉ sử dụng sau `onBrowserUnlocked`, kiểm tra lại account rồi xóa trạng thái chờ trước khi mở. Không đưa URL chờ vào Bundle; nếu process bị kill trong lúc chờ mở khóa, URL trong RAM có thể mất (không replay thao tác đã tiêu thụ). Không sửa BiometricBrowserActivity hay cơ chế khóa.
- DEMO: bước PREPARE giữ nguyên, bước Mở ngay và bấm thẻ dùng PendingIntent trực tiếp MainActivity với ACTION_OPEN + EXTRA_SESSION; `handleOpen` gọi complete(session) chỉ với session hợp lệ, xóa action/data/extra, Toast “DEMO: Xem ngay – đã kết thúc thông báo”, không điều hướng. Relay DEMO cũ chuyển session tới MainActivity để hoàn tất đúng một lần.

### Nền cửa sổ và chuyển cảnh
- Không đổi `AppTheme` toàn cục thành nền tối; tránh làm chế độ sáng nháy tối. Với cold start do Notify Me hoặc DEMO, `MainActivity.onCreate` (trước khởi tạo trình duyệt) đặt window background #141416 nếu `web_dark_mode` bật, ngược lại màu trắng. Không khởi tạo Store sớm; khi khóa Summit bật, để gate/splash khóa hiện tại toàn quyền quản lý. `initializeBrowser` vẫn đặt nền đúng như trước. Warm start không đổi nền của cửa sổ đang hiển thị.
- Android có thể hiển thị starting window/splash trước `onCreate`, nên lựa chọn này không bảo đảm loại trừ mọi chớp trắng ở cold start. Hiệu ứng phóng to thẻ MagicOS phụ thuộc OEM; không gọi API ép transition, không thêm cửa sổ trung gian mới. Relay cũ vẫn giữ NO_ANIMATION để tương thích.

### Phạm vi
`NotifyReleaseDelivery.kt`, `NotifyOpenTiming.kt`, `NotifyBackground.kt`, `NotifyLocalStore.kt`, Worker/D1, icon Nebula, manifest, themes.xml, ID/kênh/thời hạn thông báo, prefetch 5 giây, inbox/ACK và các action lưu sau không đổi. Không service, overlay permission hoặc full-screen intent mới. Không cần deploy Cloudflare.

### Kiểm thử trong lượt sửa
- `python3 security-eval/NotifyDirectOpenPolicyTest.py`: 8/8 kiểm tra tĩnh mới qua.
- 7 bộ Python chính sách có sẵn: 45/45 qua (PhaseOnePolicyTest, PhaseTwoAPolicyTest, PhaseTwoBHardeningTest, RecoveryPolicyTest, RecoveryR2PolicyTest, RecoveryMenuPlacementTest, SourcePolicyTest).
- `bash security-eval/run.sh`: WebOrigin 19 ca và BridgeTouch 7 checks qua, SourcePolicyTest 4/4 (đã tính trong 45).
- Đã cập nhật assertion DEMO cũ (nút ban đầu là broadcast PREPARE, không phải Activity) và bổ sung 5 ca Robolectric trong `tools/notify-local-first/android/NotifyLocalFirstTest.kt`. Đây là test mới chưa thực thi, không phải kết quả đạt.
- Thử `./gradlew :app:assembleDebug :app:testDebugUnitTest`: ZIP không có gradlew; thử `gradle ...`: không cài Gradle. Không tìm thấy Android SDK/android.jar. Vì vậy chưa build APK, chưa chạy Android unit test/Robolectric, chưa đo animation MagicOS.
- CI hiện có tự tạo wrapper và cài SDK. Có thể chạy bổ sung `./gradlew -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest` với JDK 21 cho Robolectric API 36, hoặc cấu hình `-DnotifyLocalTestJava` theo LOCAL_FIRST_EVAL_LOG.md.

### Checklist thử tay trên Honor
1. Summit đang mở/đang ở đa nhiệm: từ thẻ Đã tải xong bấm Mở ngay; mở đúng URL trong một tab, không Activity trong suốt, không chớp tab cũ rõ rệt. Thử cả bấm vào thẻ.
2. Summit đã bị hệ thống giải phóng tiến trình (không force-stop qua Settings làm hủy thông báo): bấm Mở ngay từ thông báo còn tồn tại; kiểm tra cả sáng/tối, hiệu ứng OEM và không chớp nền sai tông.
3. Bật khóa Summit: cold start và warm start phải hiện khóa; không mở URL trước khi xác thực và xác nhận; sau mở khóa chỉ một tab mới. Đổi tài khoản lúc link đang chờ thì không mở link cũ.
4. Bấm Xem sau lúc Đang chuẩn bị: lưu vào inbox đúng một lần, không xuất hiện lại thẻ Đã tải xong hay tab mới khi prefetch hoàn tất.
5. Bấm Mở ngay hai lần thật nhanh (hoặc replay thẻ/callback sau khi Activity được khôi phục): tối đa một tab mới. Intent đã xử lý không được mở lại. Đăng xuất/sai account không điều hướng.
6. DEMO: Xem ngay chạy 3 giây giả lập không cửa sổ, Đã tải xong; Mở ngay hoặc bấm thẻ mở MainActivity trực tiếp, kết thúc đúng session, Toast cố định và không điều hướng URL. Tắt mạng, Thử lại, Xem sau và session cũ không ảnh hưởng DEMO mới.
7. Cập nhật APK trong khi có thông báo thật/DEMO của bản trước: nếu hệ thống vẫn giữ PendingIntent cũ, relay còn trong manifest phải xử lý được. Thử cả nút Xem ngay cũ và Mở ngay cũ (không kỳ vọng relay cũ có animation direct).
