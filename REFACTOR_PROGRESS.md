# Summit architecture reformation V1

Baseline `12b24b2c376ea7d770bae52b67655629a59dbdd4` from `summit-rebuild`. All refactor commits are local to `refactor/summit-architecture-v1`.

## Phases

| Phase | Result | Open verification or work |
| --- | --- | --- |
| 0 · Audit | Verified Git and V2.2 ZIP, counted source, mapped dependencies, lifecycle and data ownership. | See baseline and dependency map. |
| 1 · Foundation | Added a Unix/Windows Python runner, fixed wrapper line endings, characterized tab activation, private mode and restore. | Legacy host assertions already fail at baseline. Additional on-device history/bookmark and process-death cases remain open. |
| 2 · Web Core | Explicit WebView profiles, PSL site comparison with private suffixes and legacy AdBlock key compatibility, single-pass edge template. | Android provider coverage, popup authentication and checker isolation need device verification. Document-start edge migration is gated on lifecycle parity. |
| 3 · Persistence | Serialized copy eligibility, thumbnail repository, and independent snapshot views for entry lists. | Real Keystore, partial-write and process-death validation, and measured bitmap/IO/frame costs are BLOCKED without an Android device. Settings and Sync remain on the Store façade. |
| 4 · Composition | Composed tab lifecycle, replaced direct page animation controller dependencies with narrow callbacks, reduced toolbar settings access, and ignored stale overlay tone callbacks. | Broader MenuHost/ToolbarHost decomposition and PiP timing changes are gated on device regressions. |
| 5 · UI | Extracted MenuTabs selection state with JVM tests, added the morph source instrumentation probe and matrix. | Renderer/morph/geometry changes are BLOCKED by the physical-device gate. Honor glass, frozen backdrop, reflow, Smart Reach and gesture feel remain unverified on-device. |
| 6 · Features | Established feature ownership and dependency contracts. Kept Gradle module and runtime component names stable. | Broader package moves remain separate work that requires release and source-fixture checks. |
| 7 · Action API | Eight typed actions, native grants and confirmation, private-session isolation, cancellation/timeout, bounded execution, redacted audit and fake-executor tests. Integrated existing Tabs, navigation, Bookmark, Reader and Notify paths. | Future model integration is outside V1. Native integration must provide its trusted confirmation UI when invoking mutations. |
| 8 · Performance | Ran host snapshot-selection benchmark at 1/10/30/100 tabs and audited Edge eval, callback paths, invalidations and caches. | Perfetto, frame P50/P95/P99, true Android allocations, GPU results and Honor-specific comparisons are BLOCKED by hardware access. |
| 9 · Release | Reviewed source, profile parity, endpoint/configuration bindings, direct dependency POM licenses, filter-list provenance and R8/manifest rules. | Signed production installation, device validation, deployed integration and full transitive notices remain release gates. |

## Verification workflow

Use `python tools/check_all.py` or `py -3 tools/check_all.py` from the repository. `--host-only` runs without Android and `--skip-browser` selects tasks that do not require Chromium. Logs default to `build/check-all`. The runner exits nonzero when an executed task fails. The repo's documented local Worker runtime is Miniflare `4.20260730.0`, resolved via `NODE_PATH` or a local installation.

Quick edit checks can use `./gradlew :app:compileDebugKotlin` or `./gradlew :app:testDebugUnitTest`. Gradle 9.7.0, AGP 9.3.1, Kotlin plugin 2.4.21, compile SDK 37 and min/target 36 are retained. AGP emitted deprecation warnings for both compatibility flags and legacy variants. A separate migration should adopt AGP built-in Kotlin and the supported Android DSL, then verify debug, test and minified release before removing the flags.

## Baseline failures and intentional changes

The baseline Unix wrapper did not start with CRLF. Legacy Python source assertions already failed in adaptive viewport (symbols and toolbar), minimal UI, Reader Speech (advisory, engine, touch and v2/v3.1), screen translation, sheet UI and translation menu. The Chromium Edge evaluator exceeded its host timing threshold before any production edits. Later tests preserve those failures rather than changing thresholds or fixtures. Security assertions for WebView defaults and encrypted thumbnails follow their extracted implementation and assert the corresponding call sites.

Link tracking and first-party request comparison now distinguish separate PSL tenants, including private hosting suffixes. Explicit AdBlock exceptions retain their existing broad settings key. The background checker explicitly enables Safe Browsing and prohibits mixed content. Overlay tone callbacks from superseded documents are ignored. Store entry reads return snapshots. MenuTabs retains its rendering and choreography, with multi-selection stored outside the rendering method. The Action API adds an internal, consent-gated entry point.

## Reports

- [Architecture and audit index](ARCHITECTURE.md)
- [Build and test results](docs/architecture/VERIFICATION.md)
- [Performance measurements](docs/architecture/PERFORMANCE_AUDIT.md)
- [Security and release gates](docs/architecture/RELEASE_READINESS.md)
- [Device and Honor regression matrix](docs/architecture/UI_VERIFICATION.md)

## Final status

Debug, instrumentation APK, release APK and release lint completed on baseline and refactor. Default JUnit passed 187 baseline tests and 207 refactor tests. The optional Robolectric harness passed 39 of 40 on each revision with the same spring assertion failure. The minified release edge asset passed functional and dynamic Chromium checks. Device-only gates stay open. See the [verification report](docs/architecture/VERIFICATION.md).

# Runtime Optimization V2

Baseline `b8283a5b2cc91274204c84d3021189ee8d1c61c6`. Nhánh local `optimization/runtime-v2` bắt đầu từ cây V1 sạch. Các kiểm tra build V1 chạy trước khi sửa source. Từng lát production có commit riêng để rollback.

| Phase | Commit | Kết quả |
| --- | --- | --- |
| 1 · Non-blocking persistence | `8dcea27` | Mailbox latest-wins, metadata tab/nhóm cùng transaction, quyền sở hữu bitmap và ghi nền. JUnit giữ writer có chủ đích. Kill/restore và chi phí JPEG trên Android BLOCKED. |
| 2 · PSL | `2628ffb` | Index checksum với fallback text đầy đủ. So tương đương từng rule trên JVM. Kiểm tra Android IDN BLOCKED. |
| 3 · Startup | `a5b1cf3` | Trace theo giai đoạn và trì hoãn tạo thư mục thumbnail. TTID/TTFD, first navigation và CPU trên thiết bị BLOCKED. |
| 4 · Memory | `953d8a1`, `3b851f6`, `8e67e0a` | Bỏ mảng tọa độ theo callback, dọn callback WebView, Media runner owner yếu. Peak memory/GC Android BLOCKED. |
| 5 · AdBlock | `5dce59e` | Dùng lại normalize và body rỗng. Hai phương án cache eviction không đạt tiêu chí lặp lại và đã bị loại. |
| 6 · Tabs / WebView | `3b851f6` | Bỏ notification `onPageFinished` trùng metadata, dọn callback khi destroy, giải phóng WebView configure lỗi. UI/device regressions BLOCKED. |
| 7 · Background | `8e67e0a`, `d19e8b1` | Cancel timeout Listening khi owner/state đổi, scope media command theo owner. Tần suất nền của các feature giữ như V1. Đo pin/wakeup BLOCKED. |
| 8 · Verification | `63078b7`, `9893dac`, báo cáo bàn giao | Bảng JVM/mô hình trước-sau, bộ Android build và host, PSL parity. [Kết quả chi tiết](VERIFICATION.md). |
| 9 · Delivery | Commit báo cáo bàn giao | ZIP và patch từ cây Git cuối, so lại tree sau replay patch. [Báo cáo runtime](RUNTIME_OPTIMIZATION_REPORT.md) · [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md). |
