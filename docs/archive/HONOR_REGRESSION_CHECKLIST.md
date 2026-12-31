# Checklist Summit Runtime V2 trên Honor

**Trạng thái BLOCKED.** Cloud không có Android/Honor được adb cấp quyền, không có `/dev/kvm` và không có khóa ký production. Build instrumentation APK chỉ xác minh biên dịch. Chọn cùng Honor, phiên bản MagicOS, Android System WebView, tần số quét, chế độ pin, theme và profile trước khi so sánh V1/V2.

| Nhóm | Ca kiểm tra | Tiêu chí |
| --- | --- | --- |
| Startup và khóa | Cold/warm start về Home, website đang mở, link ngoài, resume khóa sinh trắc, hủy unlock, mở Recovery | Màn riêng tư xuất hiện đúng lúc. Trace TTID, TTFD và first navigation khi có. Xác nhận bootstrap và WebView startup không lọt qua cổng khóa. |
| Persistence đang ghi | 1, 10, 30, 100 tab. Giữ writer bằng fixture hoặc tạo đợt lưu liên tục. Thay ảnh, đóng tab, đưa tab trở lại tập 100, xoay và mở lại Activity | Main tiếp tục tương tác. Bản tab/nhóm mới nhất được phục hồi. Ảnh khớp URL và trước sau rotation/handoff. Đo thời gian submit/JPEG/IO/Keystore, peak, GC. |
| Kill/restore | Kill trước publish, lúc ghi JPEG, ngay sau `AtomicFile`, ngay sau metadata, sau khi flush đã bền. Thiếu file, file hỏng, legacy cache | Ứng dụng khởi động lại từ metadata đọc được, ảnh thiếu có thể tạo lại, không ghi đè record không đọc được. Ghi nhận nếu preview metadata và file khác thế hệ sau kill. |
| Private, Sync, Recovery | Đổi private/regular, mở Popup và Overlay từ profile phù hợp, restart, archive/restore, Gmail/Drive, Reader private | Không xuất hiện private tab, URL hay thumbnail trong snapshot, lịch sử hay Recovery. Cookie, quyền và tài khoản đúng profile. Đăng nhập/Sync/Recovery qua đường chính thức ở bản ký production. |
| WebView, media và tải | Nhiều tab nền, history back/forward, reload cùng URL, login, playback, fullscreen, PiP vào/ra/đóng, tải tệp, Activity recreation trong lúc media command chờ | Không gắn lệnh cũ lên Activity mới. Phiên đăng nhập, history, downloads, thời gian phát và fullscreen giữ hành vi. Action API phân biệt document reload trong cùng tab. |
| Site identity và request | ICANN và PRIVATE tenant như `github.io`, `blogspot.com`, `pages.dev`, `vercel.app`. IDN như `ᬩᬮᬶ.id`, phân biệt same-party/site exception. Thử SSL lỗi, HTTP auth, mixed content, camera/mic/location | Quyết định tại app khớp V1. SSL lỗi bị chặn, quyền cần xác nhận, isolation và HTTPS First giữ đúng profile. So Java IDN trên Android với text resolver cho PSL asset. |
| Kính và chuyển động | Kính đáy biển, Liquid Glass, Live Affine, AGSL, Rail Fusion, Smart Reach, MenuTabs frozen backdrop và thumbnail handoff, submenu morph, Selection Pill | Kéo 8 hướng, nhanh/chậm, đảo chiều, mở/đóng liên tục, Back giữa morph, đổi hướng trái/phải/dọc/ngang, đổi bên Smart Reach, sáng/tối, tab private, Home, Reader và Overlay. Cho origin thật ẩn/khôi phục, pixel rim, tint, distortion, refraction và backdrop đúng. |
| Reader và nền | Listening Space timeout 30 giây, tab switch trước readiness, Reader Speech khi app background, Notify Me, Football và Sync | Hủy callback cũ đúng đời UI, thông báo người dùng bật vẫn đến đúng điều kiện; tác vụ nền dừng khi chính feature yêu cầu. |
| Perf và pin | Perfetto Startup, `FrameTimeline`, RenderThread/GPU, app CPU, WebView process, `dumpsys meminfo`, power rails/Battery Historian nếu thiết bị cho phép | Lấy cùng workload, tối thiểu 15 lượt cold/warm startup và đủ frame cho P50/P95/P99. Lưu dữ liệu trace và điều kiện thử, so V1 trước V2 rồi đảo thứ tự. |

Lệnh xác minh thiết bị sau khi cài debug APK và instrumentation APK trên máy thử phù hợp:

```sh
adb devices -l
./gradlew :app:connectedDebugAndroidTest
adb shell am start -W -n com.example.webedge/.MainActivity
adb shell dumpsys meminfo com.example.webedge
```

`am start -W` là thời điểm Android báo activity đã launch. Dùng system trace và mốc của WebView để kết luận về first frame, fully drawn, first navigation hoặc frame pacing. Thực hiện kill-test và thử Recovery bằng profile kiểm thử có thể phục hồi.

## V3 · Kiểm chứng với baseline Runtime V2.1

**BLOCKED.** Không có Android/Honor được adb cấp quyền trong môi trường build. So giữa hai APK cùng cấu hình trên thiết bị thử. Dùng profile có thể bỏ đi cho kill/restore, mất khóa và trong lúc mô phỏng lưu thất bại.

| Nhóm | Bổ sung dành cho V3 |
| --- | --- |
| Startup và intent | Mở từ cold/warm, có và không có khóa. Auth rồi prewarm, hủy auth, rời Activity trước kết quả. Gửi hai link trước unlock, đổi tài khoản Notify, kiểm tra direct intent bị từ chối và không replay. |
| Ownership và revision | Dùng tab regular/private, 100 tab, đổi tab nhanh, đóng tab cuối, thao tác khi renderer mất hoặc profile fail. Reload cùng URL vẫn đổi revision cho Action API. Kiểm tra lệnh cũ khi Activity thay thế, login popup, SSL error, quyền, download, media và PiP. |
| V2.1 storage | Kiểm tra TH1 legacy, thumbnail version, file thiếu/hỏng, unconfirmed/durable commit, private exclusion, Recovery và Sync. Kill trước/sau publish và trước/sau prune. Đo thời gian khóa metadata ở cả hai bản. |
| Hiển thị và menu | Mở/đóng nhanh, Back khi morph, anchor detach, xoay trái/phải, light/dark, Smart Reach, ElasticPull 8 hướng, MenuTabs frozen backdrop/reflow/handoff, thật origin của submenu và Selection Pill. Kiểm tra tìm/chọn Lịch sử/Dấu trang và private mode. |
| Hệ thống nền | Reader, Reader Speech, Notify Me, Football và Sync khi đổi tab, vào nền, xoay, pause/resume. Kiểm chứng manifest entry points và bản ký production trên máy thử. |

Có thể chạy các probe riêng sau khi cài debug APK và instrumentation APK. Mỗi lệnh chạy trong một phiên instrumentation mới.

```sh
adb shell am instrument -w -e tab_webview_ownership 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e preview_durability 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e morph_source 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e menu_backdrop 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Probe ownership kiểm tra profile trước publish, configure có thể đọc đúng handle đã publish, cleanup một lần, lỗi prepare/configure, reload cùng URL và callback của resource đã detach. Dùng ma trận ở trên để bổ sung các ca gesture/render và kiểm tra ứng dụng có khóa thật.

# V4 addendum — all physical-device checks pending

- [ ] Compare input V4 and V4 continuation on the same build variant / refresh / WebView, test profile only. Build APKs and run existing full probes before visual review.
- [ ] Check morph contour progression, velocity and settle; 8-direction pull/reverse and Home Smart Reach, Rail, IME, Reader, nested submenu, orientation two ways.
- [ ] MenuTabs 1/10/30/100 tabs, cached and live snapshot, no RGB/alpha/radius change, frozen backdrop, close/handoff, mode boundary, rapid cancellation/recreation.
- [ ] Live dynamic WebView (CSS/video/canvas even without scroll), menu/backdrop alignment, origin/coverage, nested/layered controls, no self-capture. Private and FLAG_SECURE preserved.
- [ ] Trace real frame deadline/CPU/GPU/GC/memory using PERFETTO_CAPTURE_GUIDE.md; compare same conditions. No FPS claim from host.
- [ ] Apply candidate patches individually only on separate checkout; run existing Android pixel/gesture probes and the matching checklist, then compare cancellation/retarget/disabled animation/rotation and dynamic page. Reject if any regression. No merge/push.

- [ ] Window floor experiment: two simultaneous BlurSync owners on one Window, separate overlay Window, last release, quick reopen, detach, recreation and screen-off/resume.
- [ ] Optics experiment: compare first attach, resize, moving contour, fusion, fallback and detach/reattach against default under the same inputs.
- [ ] Check power and actual 60/90/120 Hz modes that the test device offers. Compare counters on/off and separate PixelCopy runs from frame timing. [Patch and workload matrix](docs/rendering/v4/EXPERIMENTS.md)
