# Summit · DownloadManager PENDING ở 0 B

## Kết luận

**Chưa xác minh nguyên nhân gốc trên Honor Magic 7 Pro (MagicOS 11, Android 17).** Người dùng ghi nhận DownloadManager đã trả ID, hàng tải giữ PENDING và 0 B sau 97 giây, trong khi mạng hoạt động của Summit có cờ VALIDATED. Đây là bằng chứng về hàng tải và mạng quan sát từ Summit. Cần trạng thái job của DownloadProvider và phép thử đối chứng trên cùng thiết bị để phân biệt lỗi lập lịch, ràng buộc mạng theo UID, lỗi OEM và khác biệt giữa các request.

Bản ZIP bổ sung công cụ đối chứng trên Android Runtime. Mã production được giữ theo bản Diagnostics vì chưa có bằng chứng để chọn một bản sửa cho hiện tượng PENDING. Giới hạn nghiệm thu được ghi ở cuối báo cáo.

## Rà soát nguồn và dấu vết hồi quy

| Vị trí | Phát hiện |
| --- | --- |
| `Downloads.kt` | Tab chính và popup dùng DownloadListener, lấy cookie theo profile, xác nhận rồi enqueue. Kiểm tra HTTPS và host trước khi enqueue. User-Agent, Cookie và Referer chỉ thêm khi có giá trị. MIME wildcard được bỏ để hệ thống dùng kiểu do server trả. |
| `PageActions.kt` | Tải ảnh từ menu nhấn giữ dùng cùng `buildRequest` và `enqueue`, bỏ qua bước xác nhận và để trống MIME lúc dựng request. Đây là đường đối chứng hữu ích vì khác entry point nhưng dùng chung DownloadManager. |
| `DownloadPromptController.kt` | Gọi callback ngay khi xác nhận, trước animation thoát. Nếu đã có ID tải thì callback đã qua bước enqueue. |
| `DownloadLiveUpdate.kt` | Đọc các cột trạng thái, lý do và byte theo ID sau enqueue. Theo dõi và hiển thị tiến trình. Thao tác hủy chủ động mới gọi xóa hàng. Lỗi đăng/khởi tạo thông báo được bắt riêng khỏi kết quả enqueue. |
| `AndroidManifest.xml`, `app/build.gradle.kts` | Đã có INTERNET và ACCESS_NETWORK_STATE. POST_NOTIFICATIONS phục vụ thông báo Summit. Enqueue chạy trước kiểm tra/xin quyền này. Destination công cộng Downloads dùng API public, phù hợp cơ chế scoped storage trên Android 16/17. Cấu hình dự án là min/target SDK 36, compile SDK 37. |
| `BrowserToolsController.kt` | PENDING lấy trực tiếp từ `DownloadManager.COLUMN_STATUS`. Bộ đếm 30 giây bắt đầu khi UI quan sát hàng, và chỉ kiểm tra VALIDATED của mạng Summit. Để đo từ enqueue, dùng log của probe. |
| `TabWebViewConfigurator.kt`, `MainActivity.kt`, `PrivateProfileManager.kt`, `OverlayBrowserActivity.kt` | Tab và cửa sổ chính dùng cookie theo WebView/profile. Overlay chuyển URL sang MainActivity, nơi tải có thể trải qua điều hướng lại. Kiểm thử cookie ở tab chính trước, sau đó lặp ở popup/overlay nếu lỗi phụ thuộc điểm vào. |

ZIP không có lịch sử Git. Tài liệu `SECURITY_CHANGES.md` ghi việc thêm kiểm tra HTTPS trước enqueue, dùng chung cho ảnh. `PROJECT_MAINTENANCE.md` ghi chuyển tab riêng tư sang profile riêng, đồng thời đánh dấu cần kiểm thử DownloadManager trên thiết bị. Bản Diagnostics cũng có đo PENDING ở giao diện. Có thể kiểm tra các thay đổi này theo nguồn hiện tại, nhưng chưa xác định được commit hoặc bản APK đầu tiên gây hồi quy.

### Các giả thuyết cần phân biệt

- **Job không chạy hoặc chưa thỏa ràng buộc hệ thống.** AOSP tạo hàng PENDING, lưu header và yêu cầu JobScheduler lên lịch DownloadJobService theo package gọi. ID chỉ xác nhận đường enqueue đã trả về. Trong các tag AOSP 16/17 đã rà soát, `Helpers.scheduleJob` gọi `scheduleAsPackage` rồi trả true mà không đọc mã kết quả của lời gọi. Hàng PENDING do đó có thể tồn tại ngay cả khi JobScheduler trả RESULT_FAILURE. Không có bằng chứng MagicOS đã trả mã này trong lần báo lỗi. Request hiện tại dùng mặc định cho mọi loại mạng, cho phép metered và roaming, không yêu cầu sạc hay idle. DownloadProvider vẫn có thể áp dụng giới hạn mạng theo kích thước, chính sách theo UID và điều kiện của scheduler. MagicOS có thể có triển khai khác. [DownloadProvider](https://android.googlesource.com/platform/packages/providers/DownloadProvider/+/refs/heads/main/src/com/android/providers/downloads/DownloadProvider.java) · [Helpers.scheduleJob](https://android.googlesource.com/platform/packages/providers/DownloadProvider/+/refs/heads/main/src/com/android/providers/downloads/Helpers.java) · [DownloadInfo](https://android.googlesource.com/platform/packages/providers/DownloadProvider/+/refs/heads/main/src/com/android/providers/downloads/DownloadInfo.java)
- **Khác biệt lập lịch trong Android 17.** Đối chiếu tag AOSP cho thấy Android 16 ưu tiên job tải có thông báo theo cơ chế foreground. Android 17 có thể chọn User-Initiated Data Transfer (UIDT) nếu cờ `setVisibleDownloadsAsUidt` bật và UID gọi có cả quyền manifest `RUN_USER_INITIATED_JOBS` lẫn app-op tương ứng. Khi thiếu điều kiện, mã AOSP 17 quay về cơ chế cũ. Manifest hợp nhất Debug/Release của Summit thiếu quyền UIDT, nên theo AOSP dự kiến dùng nhánh cũ. Chưa biết MagicOS bật cờ nào hoặc có xử lý khác ở nhánh này. Nếu đối chứng trên Honor chỉ ra job không được lập lịch, có thể kiểm tra A/B trên hai bản Debug có cùng chữ ký, chỉ thêm quyền này ở manifest Debug của biến thể B và chạy cùng một ca `watch` ở foreground. Xác nhận kiểu job và lặp A → B → A trước khi coi khác biệt là nguyên nhân. [AOSP Android 16](https://android.googlesource.com/platform/packages/providers/DownloadProvider/+/refs/tags/android-16.0.0_r1/src/com/android/providers/downloads/Helpers.java) · [AOSP Android 17](https://android.googlesource.com/platform/packages/providers/DownloadProvider/+/refs/tags/android-17.0.0_r1/src/com/android/providers/downloads/Helpers.java)
- **Destination và cấu hình thông báo hệ thống.** Request đầy đủ đặt tên, dùng thư mục Downloads công cộng và bật thông báo khi hoàn tất. Việc tạo đường dẫn bị từ chối đồng bộ thường làm enqueue báo lỗi. Trùng tên, lỗi ghi và thiếu chỗ cần kiểm tra qua FAILED/reason. Probe có chế độ dùng cấu hình công cộng để thu hẹp nhóm khác biệt khi baseline đạt.
- **HTTP, MIME, cookie, User-Agent và Referer.** Các yếu tố này có thể gây lỗi theo URL, khác profile, redirect hoặc lỗi xác thực. Nếu cả endpoint HTTPS công khai cũng giữ PENDING khi bỏ toàn bộ dữ liệu WebView thì nghi vấn nghiêng về phần chung của hệ thống. Kiểm tra server có nhận GET của DownloadManager bằng số đếm theo endpoint thử nghiệm và thời gian, tránh lưu URL, header hoặc cookie thật.
- **Quyền thông báo.** Luồng mã Summit cho phép enqueue khi quyền bị từ chối. Để xác minh hành vi thực tế của DownloadProvider trên Honor, so kết quả cùng fixture và thiết bị khi cấp và khi từ chối. Notification của hệ thống và Live Update của Summit là hai lớp riêng.

## Thử nghiệm Android Runtime

Chuẩn bị một bản cài thử có thể bỏ đi, dùng cùng chữ ký cho APK Debug và APK instrumentation. Tránh gỡ bản Summit đang sử dụng để thay chữ ký vì có thể mất dữ liệu. Dùng JDK 17, Gradle 9.7.0, SDK platform `android-37.0`, build-tools 36.0.0/37.0.0 và Node/npm theo workflow dự án. ZIP đầu vào không có Gradle Wrapper. Dùng Gradle cài sẵn hoặc tạo wrapper theo workflow có sẵn.

```sh
gradle --no-daemon assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
gradle --no-daemon assembleRelease
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
```

### Chuẩn bị fixture

Chạy `python3 tools/download-runtime/fixtures.py` trên máy chủ thử nghiệm sau một HTTPS reverse proxy có chứng chỉ được Android tin cậy. Có thể dùng `--bind`, `--port`, `--cert` và `--key` để phục vụ TLS trực tiếp. Cấu hình proxy giữ Range, ETag, Cookie và Set-Cookie, không buffer toàn bộ phản hồi lớn và tắt access log cho các endpoint thử. Trang `/` có link, SHA-256, ảnh cho menu nhấn giữ và đăng nhập giả lập qua Set-Cookie. Dữ liệu đều là fixture dùng một lần. Thiết bị cần kết nối đến hostname thử nghiệm bằng HTTPS với xác thực TLS bình thường.

### Chạy đối chứng

Chạy lần lượt trên Honor. Lặp trên Android 16 và 17 AOSP nếu có thiết bị hoặc emulator, dùng cùng endpoint, mạng, cài đặt hệ thống và quyền. Các chế độ `minimal` và `public` chỉ nhận URL fixture công khai, không có userinfo, query hay fragment. Sửa hostname ví dụ trước khi chạy.

```sh
runner=com.example.webedge.test/com.example.webedge.SecurityInstrumentation
fixture=https://download-lab.example/download/zip
adb shell am instrument -w -e download_probe minimal -e fixture "$fixture" "$runner"
adb shell am instrument -w -e download_probe public -e fixture "$fixture" "$runner"
adb shell am instrument -w -e download_probe watch -e seconds 240 "$runner"
```

- **minimal** gọi `DownloadManager.enqueue(DownloadManager.Request(uri))` dưới UID của Summit, không dùng WebView, header, cookie, MIME hoặc destination tùy chỉnh.
- **public** giữ cùng URL và thêm tên ngẫu nhiên, destination Downloads và visibility giống Summit. So với baseline, chế độ này cô lập một nhóm ba thiết lập.
- **watch** mở MainActivity rồi theo dõi hàng mới thực sự tạo qua UI. Sau khi thấy `Ready`, mở trang fixture, chọn ZIP và xác nhận tải trong Summit. Chỉ enqueue một tệp mỗi lần. Gỡ tệp cũ cùng tên trước khi lặp. Các ca header/cookie thật chỉ được thao tác qua UI và dùng tài khoản thử nghiệm.
- Probe báo SDK, UID, ID tải, thời điểm lấy mẫu, trạng thái, reason, byte, cờ VALIDATED và kết quả kiểm tra quyền thông báo. Chu kỳ lấy mẫu 250 ms có thể bỏ qua PENDING/RUNNING nếu tải rất nhanh. `NO_ROW` ở watch trước khi bấm là bình thường. Hai chế độ tự enqueue dọn đúng ID thử lúc kết thúc. Các mốc elapsedMs của watch tính từ lúc probe bắt đầu theo dõi. Dùng mẫu đầu tiên có ID làm mốc gần thời điểm enqueue. `watch` giữ hàng và tệp để xác minh SHA-256. Instrumentation có thể khởi động lại hoặc kết thúc tiến trình Summit giữa các lệnh.
- Giá trị `FAILED` là kết quả mong đợi cho ca HTTP 404. Android instrumentation sẽ xuất mã RESULT_CANCELED cho cả FAILED và TIMEOUT. Đọc dòng kết quả cuối thay vì chỉ dựa vào mã thoát của ADB.

Khi probe vẫn đang chạy và hàng giữ PENDING, kiểm tra job bằng ID in ra. Chọn đúng user nếu máy dùng hồ sơ công việc. AOSP dùng ID hàng dưới dạng Int làm job ID và chạy job trong package DownloadProvider. Điều chỉnh package nếu OEM dùng tên khác. Nếu OEM thay cách ánh xạ job ID hoặc namespace, `unknown` từ lệnh này chưa chứng minh job vắng mặt.

```sh
adb shell pm list packages --user current downloads
adb shell cmd jobscheduler get-job-state -u current com.android.providers.downloads ID
```

Ghi trạng thái scheduler ở 10, 30 và 97 giây sau enqueue. Nếu job active nhưng chưa có byte, kiểm tra số yêu cầu đến server và lỗi TLS/mạng bằng fixture. Nếu cả ba request treo và job chưa ready hoặc vắng, đối chiếu lại dưới Wi-Fi đã xác thực và trên AOSP, rồi kiểm tra điều kiện hệ thống của UID Summit và DownloadProvider trên Honor. Nếu chỉ `public` và `watch` treo, thử tách riêng visibility và destination. Nếu chỉ `watch` treo, thu hẹp bằng MIME, từng header, tên tệp, profile, redirect và khác biệt giữa có Activity foreground và chế độ probe. Dùng ID/new row để đối chiếu, tránh trích logcat hoặc dump nội dung cơ sở dữ liệu thô có thể chứa URL và thông tin đăng nhập.

### Ma trận nghiệm thu

| Ca | Thao tác và kết quả cần ghi |
| --- | --- |
| Ảnh | Tải `/download/image` qua prompt. Lặp bằng nhấn giữ ảnh `/pixel.png` và chọn tải ảnh. SUCCESSFUL, mở được PNG và SHA đúng. |
| PDF | Tải `/download/pdf`. SUCCESSFUL, mở được PDF, MIME/đuôi tệp và SHA đúng. |
| ZIP | Tải `/download/zip`. SUCCESSFUL, mở được ZIP và SHA đúng. Đối chiếu cả ba chế độ. |
| Tệp lớn | Tải `/download/large` (16 MiB, khoảng 31 giây nếu tải liên tục). Đo RUNNING và byte tăng. Khi đang tải, ngắt mọi kết nối trên thiết bị thử, quan sát PAUSED và reason, rồi kết nối lại để kiểm tra resume và SHA cuối. |
| Redirect | Chọn `/redirect`. 302 cùng origin đến ZIP qua HTTPS, SHA trùng fixture ZIP. Xóa ZIP trùng tên trước khi chạy lại. WebView có thể theo redirect trước callback. Với phép thử `minimal`, redirect do DownloadManager xử lý. |
| Cookie đăng nhập | Mở trang `/` trong tab Summit thử rồi tải `/download/cookie` ở chính tab đó. SUCCESSFUL, SHA đúng. Đối chứng `minimal` trên cùng endpoint phải nhận FAILED/403 vì thiếu cookie giả lập. |
| PENDING và FAILED | PENDING có thể xuất hiện thoáng qua ở ca thành công. Ca mất kết nối trước khi job chạy hoặc tái hiện lỗi Honor cho phép ghi PENDING kéo dài và kiểm tra job. Chạy `minimal` với `/missing` cho FAILED/reason HTTP 404. |
| Từ chối thông báo | Trên bản cài thử, vào Android Settings tắt quyền thông báo, hoặc revoke bằng ADB, rồi dùng `watch` tải và chọn từ chối nếu Summit hỏi. Ghi `notificationGranted=false` lúc vào RUNNING/SUCCESSFUL và kiểm tra SHA. Lặp khi cấp quyền để đối chiếu Live Update. |

```sh
adb shell pm revoke com.example.webedge android.permission.POST_NOTIFICATIONS
```

## Kết quả tại thời điểm bàn giao

| Nhóm | Kết quả |
| --- | --- |
| Android Runtime, Honor Magic 7 Pro | Chưa chạy trong môi trường này. Theo người dùng, bản Diagnostics đã quan sát PENDING, 0 B và mạng Summit VALIDATED sau 97 giây. |
| Android Runtime, emulator Android 17 | Không boot được. Đã tải và xác minh checksum emulator x86_64 và system image AOSP 37.0. Cloud thiếu VMX/SVM và KVM. Cả thử chạy phần mềm, giảm phân vùng và dùng ảnh dữ liệu sparse đều dừng ở bước kiểm tra dung lượng. Yêu cầu tạo phân vùng là khoảng 7.2 GiB, trong khi còn khoảng 2.4 GiB trên volume sau khi cài image. ADB không thấy thiết bị vật lý. |
| Android Runtime, Android 16 và ma trận nghiệm thu | Chưa chạy. Chưa có kết quả đối chứng HTTPS, kết quả sáu loại tải, năm trạng thái hay thử nghiệm từ chối thông báo trên Android Runtime. |
| Kiểm thử API giả lập do người dùng cung cấp | 14/14 PASS theo mô tả. Đây là dữ liệu từ lần kiểm thử trước. |
| Gradle `testDebugUnitTest` | 13/13 PASS, gồm UnifiedAuthTest, NotifyOpenTimingTest và VisualMenuLimitsTest. |
| Hồi quy host | 46 kiểm tra nguồn Python, 26 ca/kiểm tra Java và 33 nhóm kiểm tra Node đã đạt. Có ca kiểm tra guard HTTPS của đường tải trên mã nguồn. |
| Fixture HTTP loopback | PASS cho ảnh, PDF, ZIP, cookie hợp lệ, 403 khi thiếu cookie, 302, 404 và HTTP Range 206 với ETag. Đây là kiểm tra server fixture trên host. |
| APK Debug và APK instrumentation | `assembleDebug` và `assembleDebugAndroidTest` thành công. Đã xác minh chữ ký cả hai APK. APK instrumentation đã biên dịch probe trên SDK 37.0. |
| APK Release và Android Lint | `assembleRelease` và `lintDebug` thành công. Lint Debug có 0 lỗi, 321 cảnh báo và 2 gợi ý. Đã kiểm tra chữ ký APK Release và xác minh Edge JS đóng gói khớp bản minify tạo từ nguồn. |

### Rủi ro còn lại

- Chưa có trạng thái JobScheduler của ID thật trên MagicOS. Kết quả emulator AOSP chỉ mô tả image được thử. So sánh chính sách mạng, pin, dữ liệu, hồ sơ người dùng và trạng thái DownloadProvider trên thiết bị lỗi trước khi sửa cấu hình request.
- Fixture cookie kiểm tra cơ chế chuyển cookie với cùng origin. Luồng xác thực thật có thể thêm ràng buộc redirect, cookie partition hoặc phiên ngắn hạn. Không đưa cookie hoặc URL ký vào tham số ADB.
- DownloadManager không có API public để Summit xét từng redirect. Chính sách HTTPS tại điểm enqueue và giới hạn hiện có đối với redirect được ghi trong `SECURITY_CHANGES.md`. Ca redirect ở đây cố ý dùng HTTPS cùng origin.
- Ca PAUSED phụ thuộc thời điểm Android phát hiện mất mạng hoặc vào backoff. Cần ghi `reason` và nhật ký chuyển trạng thái, đồng thời lặp với tệp lớn nếu PAUSED không được quan sát.

## File thay đổi

- `app/src/androidTest/java/com/example/webedge/DownloadRuntimeProbe.kt` — probe Android Runtime cho ba chế độ, mẫu trạng thái và dọn hàng thử.
- `app/src/androidTest/java/com/example/webedge/SecurityInstrumentation.kt` — cho phép chọn probe bằng argument, giữ đường kiểm tra hiện có khi không truyền argument.
- `tools/download-runtime/fixtures.py` — phục vụ fixture tổng hợp, cookie giả lập, chuyển hướng, 404 và tải lớn có hỗ trợ Range.
- `DOWNLOAD_FIX_REPORT.md` — kết luận, giới hạn và quy trình kiểm thử thiết bị.
