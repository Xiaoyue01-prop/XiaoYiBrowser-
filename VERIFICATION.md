# Summit V3 · Verification

Baseline git `962639c0430d73bb9aebfc7b65d5c31ef19c8c2b`. Bảng này ghi kết quả thực thi trên V2.1 và V3. Gradle Wrapper 9.7.0 cùng cấu hình AGP/Kotlin của dự án, JDK Temurin 21.0.13.1, SDK 37 và `--max-workers=1`. Node/Chromium/Python và phiên bản Miniflare của fixture dùng chung cho hai revision.

| Android kiểm tra | V2.1 | V3 |
| --- | --- | --- |
| Debug APK | PASS | PASS |
| Release ARM64, R8 và APK Signature Scheme v2 | PASS · Android Debug certificate | PASS · Android Debug certificate |
| Release lint | PASS · 0 errors, 418 warnings, 2 hints | PASS · 0 errors, 418 warnings, 2 hints |
| Gradle JUnit | PASS · 210/210 | PASS · 222/222 |
| Build instrumentation APK | PASS | PASS |
| Robolectric tùy chọn | 39/40 | 39/40 |
| Thiết bị Android/Honor, production signing | BLOCKED | BLOCKED |

Cùng diagnostic khi bỏ qua số dòng. Các lượt Robolectric đều ghi lỗi spring settle `SegmentedControlTest.followsAndReversesThenSettles` với `expected:<0.0> but was:<0.0021148855>`. Các fixture vẫn được thực thi, các ngưỡng và assertion timing/physics giữ nguyên. JUnit V3 bổ sung 12 bài cho startup, deferred open, ownership tab và state selection/filter. Probe WebView mới được biên dịch trong APK instrumentation, chưa chạy được trên thiết bị.

| Byte theo APK | V2.1 | V3 |
| --- | ---: | ---: |
| Debug | 93,450,314 | 93,466,698 |
| Release ARM64 | 23,247,797 | 23,247,797 |
| Debug instrumentation | 195,616 | 204,396 |

Các APK debug được đóng gói lại từ đầu để so kích thước. Lượt đóng gói incremental trước đó giữ khoảng trống ZIP 4.222.304 byte ở debug và 170.220 byte ở instrumentation. Bản đo trong bảng dùng kết quả đóng gói mới.

## Host và bảo toàn runtime

`tools/check_all.py --host-only` ghi **51 PASS / 12 FAIL / 7 SKIPPED** ở V2.1 và **51 PASS / 12 FAIL / 7 SKIPPED** ở V3. Bảy mục Android bị skip có chủ đích trong lượt host và được ghi riêng theo bảng trên. Tập suite FAIL giống baseline.

Các suite legacy FAIL chung gồm tools/adaptive-viewport/check-symbol-weights.py, tools/adaptive-viewport/check-toolbar-sizing.py, tools/minimal-ui/check.py, tools/reader-speech/check_engine_advisory.py, tools/reader-speech/check_google_tts.py, tools/reader-speech/check_touch.py, tools/reader-speech/check_v2.py, tools/reader-speech/check_v31.py, tools/screen-translate/check.py, tools/sheet-ui/check.py, tools/translation-menu/check.py. Kiểm tra source policy Recovery/Notify/external dispatch theo dõi cả binding capability mới và guard cũ. Một lượt thử trong worktree V3 đọc nguồn ở hai thời điểm khác nhau trong lúc đổi chữ ký filter; lượt trên cây cố định đã build và test lại. Lượt đầu của RecoveryMenuPlacement còn tìm đường TabManager cũ. Sau khi chuyển assertion sang cả hai guard privacy hiện hành, suite đó đạt.

Thời gian Chromium Edge đăng ký trong host suite, theo thứ tự `__edgeRun` 6.000 node và scroll frame. V2.1 ghi **49.7ms, 18.7ms**, V3 **45.9ms, 17.8ms**. Đây là kết quả trên host có tải build, cạnh ngưỡng 20 ms/18 ms và cùng byte JavaScript. Release Edge trích trực tiếp từ APK đạt **10/10** chức năng khi chạy tùy chọn không tính timing và **30/30** ca động. Security, Worker, ProtectedRecords, Recovery R2, writer failure fixture, Action API và Live Affine checks liên quan vẫn chạy theo suite.

SHA-256 của 43 tệp engine/policy/persistence và năm đoạn mã đã được đối chiếu. JavaScript Edge và PSL index trong APK đã được so byte với V2.1. Writer benchmark fixture chạy trong cả hai host suite. Source writer/crypto vẫn theo V2.1. Chưa có kết quả timing JPEG, Keystore/AtomicFile thật, frame pacing, RAM, startup hay pin trên Honor. Những mục này giữ BLOCKED. [Hash](docs/architecture/v3/PROTECTED_FILES_SHA256.md) · [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md)

## Tái lập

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

[Tiến độ và commit](REFACTOR_PROGRESS.md)

---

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

# V4 archive history — original ZIP verification

Historical V2.1/V3 results above retained, not claimed as new V4 build results. V3 archive source comment `7b730b5ba8938c324e035044956d763d1c7651e2`; local import `5535c17678d81191d077b2c00e7642d330008e51`. Separate fixed worktrees for V3 baseline and V4 production slices (`b1ba2181df58d518d897c0bb6b96349f22c911a5`); host suites run without editing those trees. Initial exploratory run overlapped editing, not used for final comparison.

| Check | V3 current | V4 current |
|---|---|---|
| `tools/check_all.py --host-only` | 48 PASS / 11 FAIL / 11 SKIPPED | 48 PASS / 11 FAIL / 11 SKIPPED |
| Status by suite | identical across 70 entries | no new host FAIL or SKIPPED |
| Geometry differential | reference | PASS, 217,377 cases |
| Backdrop differential | reference | PASS, 3,594 cases; 5,722,776 pixels |
| Build assembleDebug | BLOCKED Gradle distribution DNS | BLOCKED Gradle distribution DNS |
| Android JUnit / release / lint / instrumentation / Robolectric | not run in this environment | not run |
| Honor device / GPU / APK signing | BLOCKED | BLOCKED |

Full suite status: `docs/rendering/v4/HOST_COMPARISON.tsv`. The 11 FAIL are the same named legacy fixtures listed in historical V3 report (adaptive symbols/toolbar, minimal UI, five Reader checks, screen translate, sheet UI, translation menu); no assertion disabled. 11 SKIPPED = 7 Android suites (host-only), 3 Node Playwright suites and 1 Miniflare suite unavailable. JVM toolchain available, Android SDK and adb absent. Baseline and candidate build attempts fail at Gradle 9.7.0 download (`UnknownHostException`), not a Kotlin compile verdict. Two new host fixtures run separately, not counted as legacy suites. Candidate affine Python guard/model PASS 2/2; native affine and timeline probes not compiled/run. Candidate patches apply-check only; not production. Runtime/performance evidence in RENDERING_BENCHMARK_COMPARISON.md. No device or production signing claim.

# V4 continuation · Kết quả kiểm tra

Baseline là ZIP V4 được giao, import `a2c0bbb1a392957b1444b5fd94f2a8bb18185f50`. Các lượt production sau thay đổi ở `fb42e323eafd3db6ebcaefdfedda692ad0a6299c`. Các commit báo cáo chỉ cập nhật tài liệu. Tái sử dụng lượt build và kết quả đã thực thi. Các APK build tại host để kiểm tra kỹ thuật; bàn giao source và patch.

| Kiểm tra | V4 đầu vào | V4 tiếp tục |
|---|---|---|
| Gradle JVM JUnit | 222/222 PASS | 222/222 PASS |
| Debug / instrumentation APK | PASS / PASS | PASS / PASS |
| R8 release minification | PASS | PASS; mapping đã sinh, task tiếp theo đã chạy |
| Release APK | PASS; 23.247.797 byte | Chưa có kết quả khi chốt |
| Release lint | 0 error, 418 warning, 2 hint | Chưa có kết quả khi chốt |
| Host regression | 51 PASS / 12 FAIL / 7 SKIPPED | 42 PASS / 12 FAIL / 0 SKIPPED trên 54/70 mục đã ghi kết quả khi chốt |
| Robolectric fixtures opt-in | 39/40 PASS; 1 FAIL | Chưa có kết quả khi chốt |
| APK instrumentation cho stack thử nghiệm | Không áp dụng | Chưa có kết quả build của stack lúc chốt; đã kiểm tra replay từng patch |

Debug incremental tại thời điểm đo dùng 97.710.873 byte và chứa 4.243.720 byte khoảng trống giữa các ZIP entry. Debug baseline dài 93.466.698 byte. Giữ nguyên output sẵn có theo yêu cầu; kích thước hai file chưa phải số đo clean-build có thể so sánh.

| Kiểm tra riêng | Kết quả |
|---|---|
| `UnifiedAffineTest` / `UnifiedMotionTest` | 5/5 PASS ở checkout production `fb42e32`, native-host Robolectric SDK 36 |
| `tools/menu-backdrop/check_live_affine.py` | 2/2 PASS |
| `tools/rendering-v4/verify-frame-summary.py` | PASS trên fixture SQLite (empty, duplicate token, process filter và phân vị) |
| `FrameVotesParity.kt` | PASS trên JVM (overlap, duplicate release, hai Window và release cuối) |
| Năm patch thử nghiệm | `git apply --check` từng patch độc lập lên source mặc định |
| Device probes, Honor, GPU, Perfetto trace thật | BLOCKED. ADB của baseline không liệt kê thiết bị; instrumentation APK compile và thực thi là hai bước riêng |

Baseline JS đã fail timing `__edgeRun` tại 6.000 node (36,6 ms với ngưỡng 20 ms). Lượt continuation đầy đủ cho JS ghi 55,2 ms và scroll 22,4 ms (ngưỡng 18 ms; baseline 16,0 ms). Lượt sau chạy đồng thời với các build. Chỉ số chức năng Fixed/Sticky đều 10/10, safety failures 0; asset nguồn và harness JS giữ nguyên. Chênh lệch timing được ghi nhận, chưa có đo độc lập để quy nguyên nhân. Mười một legacy source checks khác nằm trong bảng suite. [Danh sách theo suite](docs/rendering/v4/CONTINUATION_HOST.tsv)

Baseline Robolectric cũ là 39/40, với `SegmentedControlTest.followsAndReversesThenSettles` kỳ vọng `0.0` và nhận `0.0021148855`. Các host test chạy với Android SDK 37, Java 21 và Gradle Wrapper của source. `minSdk=36`, `targetSdk=36`, `compileSdk=37`; cảnh báo AGP về Kotlin/legacy DSL tiếp tục là backlog. Các binary asset, manifest và source bảo mật được đối chiếu SHA-256. Chưa xác nhận production signing hoặc chất lượng trên Honor. [Parity](RENDERING_PARITY.md) · [Benchmark](RENDERING_BENCHMARK_COMPARISON.md)
