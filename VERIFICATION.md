# Summit Runtime V2 · Verification

Baseline commit `b8283a5b2cc91274204c84d3021189ee8d1c61c6`. JDK Temurin 21.0.13.1, Gradle Wrapper, Android SDK Platform 37 và Build Tools 36/37. Chromium 156, Node 24, Python 3.12 và Miniflare theo phiên bản fixture đã có trong repository.

## Android

| Kiểm tra | V1 | V2 |
| --- | --- | --- |
| Debug APK | PASS | PASS |
| JUnit mặc định | PASS · 207/207 | PASS · 209/209 |
| Instrumentation APK | PASS | PASS |
| Release APK ARM64 và R8 | PASS | PASS · `apksigner` xác minh APK Signature Scheme v2 với chứng chỉ Android Debug |
| Release lint | PASS · 0 errors, 418 warnings, 2 hints | PASS · Cùng mã lỗi, thông báo, tệp và số lượng với V1 |
| Robolectric tùy chọn | 39/40 | 39/40 · Cùng lỗi spring settle đã có ở V1 |
| `connectedDebugAndroidTest` | BLOCKED | BLOCKED · `adb devices` rỗng và không có thiết bị ảo hỗ trợ SDK cần thiết |
| Cài đặt Honor / phát hành production | BLOCKED | BLOCKED · thiếu thiết bị và khóa ký production |

JUnit V2 kiểm tra publisher vẫn trả về trong lúc writer bị giữ bằng latch, bản mới nhất thắng khi có nhiều yêu cầu, writer xử lý tiếp sau lỗi, metadata không đổi, PSL trên mọi rule và lân cận, hỏng checksum/truncation. Action API, bảo mật URL, viewport, motion policy và tab session trong suite mặc định tiếp tục chạy.

`SegmentedControlTest.followsAndReversesThenSettles` báo `expected:<0.0> but was:<0.0021148855>` như baseline V1. Assertion zero và các fixture vẫn bật.

## Host checks

Lượt V2 `--host-only` hoàn tất **50 PASS, 12 FAIL, 7 SKIPPED**. 12 lỗi gồm 11 suite source legacy và một ngưỡng timing của Edge.

11 công cụ kiểm tra source legacy có cùng lỗi ở V1 và V2. Assertion của các suite này vẫn chạy. Các công cụ liên quan đến adaptive viewport symbol/toolbar, minimal UI, engine/advisory/touch/v2/v3.1 của Reader Speech, screen translate, sheet UI và translation menu.

Security eval, ProtectedRecords, R2 Recovery, Sync, các fixture Worker, JavaScript dynamic layout, Live Affine và các kiểm tra sheet policy hiện hành chạy trên host. Lượt baseline mở đầu có một shell R2 chạy sau lúc source trong working tree đã bắt đầu đổi. Đã chạy lại shell đó từ bản `git archive` cố định của `b8283a5`, kết quả PASS cả 15 ca JVM và 8 ca Python. V2 cập nhật assertion để kiểm tra đường migration thực tế từ `TabSnapshotWriter` qua executor, ThumbnailRepository và encrypted storage. Các assertion về đọc/ghi, khóa, xác thực thumbnail và backup giữ nguyên.

`app/src/main/assets/edge_script.js` trùng SHA-256 `640e30997c57517f6b8328df7f82a65eab99a9195ea634c0e71a78677a570e00` ở V1 và V2. Lần chạy đầu V1 trên host đạt 16,1 ms với DOM 6.000 node và 16,1 ms cho scroll. Lần suite V2 chạy song song Gradle đạt 39,7 ms và 17,4 ms. Cả hai lượt có fixed 10, sticky 10 và 0 safety failure. JavaScript đã minify được trích từ release cũng trùng byte với V1, SHA-256 `f764acf665ca55a9d5aaa1afc7006a4371c69cfff37b75920569fe285ad11bf1`. Các ngưỡng 20 ms và 18 ms giữ như cũ. Sau khi Gradle xong, hai lượt V1 đạt cả hai ngưỡng, hai lượt V2 với cùng JavaScript vượt ngưỡng `__edgeRun` (21,5 ms và 21,8 ms). Cả bốn lượt qua ngưỡng scroll và các kiểm tra chức năng/an toàn. Lượt V1 lịch sử cũng từng vượt cả hai ngưỡng trên shared host. [Số đo và phạm vi](BENCHMARK_COMPARISON.md)

Asset release được kiểm tra lại sau khi trích trực tiếp từ APK. Functional Edge đạt **10/10** với timing tắt theo tùy chọn fixture, dynamic Edge đạt **30/30**. Các lượt timing đầy đủ ở trên giữ nguyên ngưỡng.

## Security và dữ liệu

Source review và các suite hiện tại bao phủ parity SSL/HTTPS First, origin của bridge, profile private, hỗn hợp nội dung, Recovery và Storage policy. SHA của source asset UI/motion và cấu hình manifest/ProGuard đối chiếu với V1. Production signing, tài khoản Google thật, private WebView instrumentation, process-death trong lúc ghi file, Android IDN/PSL và toàn bộ visual regression trên Honor cần môi trường thiết bị. [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md)

## Lệnh tái lập

```sh
python tools/check_all.py --host-only
./gradlew --max-workers=1 :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
./gradlew --max-workers=1 :app:assembleRelease :app:lintRelease
./gradlew --max-workers=1 -I tools/notify-local-first/test-android.init.gradle :app:testDebugUnitTest \
  --tests com.example.webedge.NotifyLocalFirstTest \
  --tests com.example.webedge.ElasticTouchTest \
  --tests com.example.webedge.PrivacyDashboardTest \
  --tests com.example.webedge.SegmentedControlTest
```

Lượt `--host-only` chủ động bỏ qua bảy mục Android. Bảng trên và kết quả fixture ghi trạng thái thực thi riêng. [Nhật ký các phase](REFACTOR_PROGRESS.md)
