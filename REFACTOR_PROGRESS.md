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

# Architecture Decoupling V3

Baseline Git `962639c0430d73bb9aebfc7b65d5c31ef19c8c2b`. Runtime V2.1 được xác nhận bằng diff cây nguồn với Runtime V2, báo cáo hardening, và lượt build/test riêng. Các lát V3 được chuẩn bị trong worktree độc lập để preflight V2.1 tiếp tục đọc đúng source.

| Phase | Commit local | Bằng chứng |
| --- | --- | --- |
| 0 · Audit | `b768d01` | Baseline, sơ đồ host và ownership, kế hoạch và bộ đo dependency. |
| 1 · Contracts | `053b037`, `07da5ef`, `a0f86a7`, `a397436` | JUnit startup/intent/tab và probe WebView ownership trên Android. Chạy probe vật lý BLOCKED. |
| 2 · Composition | `053b037`, `07da5ef`, `522f517`, `d3162a9` | One-shot bootstrap gate, intent owner, đi dây diagnostics/organizer/browser tools. Guard partial startup. |
| 3 · Session | `a0f86a7`, `a397436`, `b653a81` | Kiểm tra tab identity, explicit prepare/publish WebView, recovery check sau renderer mất. |
| 4 · Host capabilities | `8ed5789`, `b653a81`, `522f517`, `d3162a9`, `2ec3c5b`, `fddf3d4` | Back read, navigation/transport, UI/diagnostics, tab ownership và privacy. Source policy kiểm tra guard qua binding mới. |
| 5 · Storage | `b653a81`, `a0dbab5`, `29d7729` | Preferences, visit history, kiểu dữ liệu và bookmark idempotent. Kiểm tra fault fixtures V2.1. Android durability BLOCKED. |
| 6 · Coordination | `07da5ef`, `29d7729` | Hủy intent theo owner, thu hẹp capability Action. Timing UX và toàn bộ worker/service giữ theo hợp đồng hiện có. |
| 7 · Menu state | `7a478d8`, `8a4064b` | Logic thuần cho list selection/filter. Đối chiếu morph và pixel trên Honor BLOCKED. |
| 8 · Verification | `ca7036b` và báo cáo bàn giao | Đối chiếu byte của tệp bảo vệ. [Build, test và device gates](VERIFICATION.md). |
| 9 · Delivery | Commit báo cáo cuối | Source ZIP và patch replay từ `962639c`. [Báo cáo](ARCHITECTURE_DECOUPLING_V3_REPORT.md) · [Checklist](HONOR_REGRESSION_CHECKLIST.md). |

# V4 Unified Glass & Motion / Rendering · Lịch sử ZIP đầu vào

Baseline local import `5535c17678d81191d077b2c00e7642d330008e51`, source archive V3 comment `7b730b5ba8938c324e035044956d763d1c7651e2`. Local branch optimization/rendering-v4.

| Commit | Scope | State |
|---|---|---|
| `4287cafa90d6d2c7b26c2b28b40ef8673adede02` | Morph profile inline, exact differential host test | DONE host, Android build/device open |
| `b1ba2181df58d518d897c0bb6b96349f22c911a5` | Pixel-exact rolling box blur | DONE host, Android build/device open |
| delivery commit | audit, verification, parity, trace guide | PARTIAL overall; candidate patches external |

See RENDERING_OPTIMIZATION_V4_REPORT.md for phase states; device-gated migrations not enabled. Rollback independently with git revert (latest-first if combining). No push.

## V4 continuation trên ZIP V4 được giao

Nhánh local `optimization/rendering-v4`, import `a2c0bbb1a392957b1444b5fd94f2a8bb18185f50`. Mỗi lát có thể revert theo commit. Khi gỡ nhiều lát, revert các test phụ thuộc trước lớp production tương ứng.

| Commit | Lát đã thực hiện |
|---|---|
| `355d673` | Dùng chung affine edge và relative transform ở registry/Address, cùng regression source guard |
| `21fd025` | Factory native timeline và silent disposal cho glass tone/Orb |
| `fde860d` | Cache framework metadata của BlurSync theo process |
| `38b4430` | Native-host characterization cho Matrix và ValueAnimator |
| `fb42e32` | SQL FrameTimeline và fixture smoke |
| Commit báo cáo | Before/After, parity, verification, quy trình đo và rollback |

Các lát cần HWUI, GPU và Honor đứng riêng. [Phase 0–9](RENDERING_OPTIMIZATION_V4_REPORT.md) · [Patch thử nghiệm](docs/rendering/v4/EXPERIMENTS.md) · [Verification](VERIFICATION.md)
