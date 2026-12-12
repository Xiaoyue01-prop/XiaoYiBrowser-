# Notify Me V0.3.5 — đọc nguồn bằng WebView nền trên máy (Android)

Bối cảnh: Hinettruyen trả HTTP 403 với `cf-mitigated: challenge` cho Cloudflare Worker (xem log `notify_check`). Worker không chạy được JavaScript nên không qua được kiểm tra trình duyệt. App thì có WebView thật.

## Cách hoạt động
Trong `NotifyReleaseWorker` (WorkManager ~1 giờ), trước `/v1/check`:
1. `GET /v1/watches` lấy danh sách. Chọn watch có `status = source_forbidden` hoặc `last_error = source_forbidden` (nhớ thêm 7 ngày trong SharedPreferences `summit_notify_local`, để không mất theo dõi khi server tạm hiện "ok" sau lần quan sát của chính app). Tối đa 3 watch mỗi lượt, cách nhau ít nhất 45 phút.
2. Mở trang bằng WebView ẩn (HTTPS, chỉ cùng site, không lưu mật khẩu, không file access, không cửa sổ mới, chặn tải ảnh). Chờ tối đa 30 giây để script của trang tự chạy.
3. `assets/notify_local_read.js` chạy trong trang: nếu còn trang challenge thì trả `challenge`; nếu không thì đọc các link khớp selector đã lưu, chỉ giữ link `Chương/Tập N` cùng origin HTTPS, tối đa 20 link số lớn nhất.
4. `POST /v1/observe {id, links}`. Server dùng đúng `latest()` + `record()` như cloud: số tăng thì tạo event 588, trùng/lùi thì bỏ.
5. Phần còn lại không đổi: `/v1/check`, `/v1/events`, thông báo, `/v1/events/ack`.

Chỉ link chương/tập và id watch rời máy. Không gửi cookie, HTML hay nội dung khác. App không giải, không né CAPTCHA: nếu trang vẫn đòi xác minh thì kết quả là `challenge`.

## Hiển thị
Following: "Chương 587 · source_forbidden · đọc trên máy: ok · 09:05 29/11" hoặc "bị challenge, cần mở trang" / "không thấy danh sách" / `webview_error`.

## Tệp
Mới: `NotifyLocalCheck.kt`, `assets/notify_local_read.js`, `tools/notify-me-local/read-test.mjs`.
Sửa: `NotifyBackground.kt` (gọi local check, dọn dữ liệu khi đăng xuất), `AuthManager.kt` (cho phép `/v1/watches`, `/v1/observe` ở nền), `SummitCloud.kt` (thêm `/v1/observe`), `NotifyMeSheetController.kt` (dòng trạng thái). Không đổi auth, không đổi schema; Worker V0.3.5 dùng nguyên.

## Kiểm thử
- `node tools/notify-me-local/read-test.mjs`: 5 nhóm qua (DOM giả lập).
- Chưa build APK (không có Android SDK/Gradle), chưa chạy trên thiết bị. Mã Kotlin chưa được biên dịch.

## Cần thử trên máy thật
1. Build, cài, đăng nhập Google, bảo đảm có quyền thông báo. Watch đang `source_forbidden`.
2. Chờ một lượt WorkManager (hoặc dùng `adb shell cmd jobscheduler run -f com.example.webedge <jobId>`), rồi vào Following → Đồng bộ danh sách, xem dòng "đọc trên máy".
3. Log: `adb logcat -s SummitNotifyLocal SummitNotifyBackground`.
4. Kỳ vọng: `ok` và chương 588 thành sự kiện + thông báo. Nếu `challenge` thì WebView ngầm chưa qua được: cần mở trang trong Summit; báo kết quả để chọn bước tiếp.
5. Rủi ro đã biết: Android có thể hoãn việc nền, mỗi lần mở WebView tốn vài giây và chút pin, cookie dùng chung cookie của WebView mặc định trong app.
