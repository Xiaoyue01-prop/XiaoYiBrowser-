# Smart Organizer V1 — 04/12/2026

Baseline: `summit_code_20261204_121301.Zip`, Worker `0.4.0-local-first`.

## Behavior
- Open main menu → Visual Sense → Smart Organizer → Phân tích bằng AI.
- Explicit consent before sending sanitized titles, hosts, and temporary integer identifiers to the existing authenticated Summit Cloud Worker. Full URL, path, query, cookies, HTML, saved history and private tabs are not included. The filters are heuristic, not a guarantee against sensitive titles; consent offers the exact request payload. Internal/home/local pages and several sensitive URL patterns are excluded.
- Analyze only normal tabs from the main group. No background scanning, automatic grouping, points, daily/user quota, D1 migration or new cron. Technical per-request maximum 100 eligible tabs, 64 KiB JSON. Existing authentication restrictions and Cloudflare platform capacity remain. No new AI quota for Organizer.
- Worker `POST /v1/organizer/analyze` calls the same configured model as Notify Me; validates input and rejects invented/repeated IDs, invalid names and overlapping groups. The model can omit uncertain tabs. No page retrieval or Organizer database writes. Raw titles are not intentionally logged or stored by app/Worker; Cloudflare service-side retention is outside this code's control.
- Preview uses BrowserBottomSheet solid palette and dedicated idle/active Nebula animation. Per-group and per-tab checkboxes, editable names, existing group picker, collapsible members, move members across suggested groups. Renaming to an existing group means appending selected tabs to it, never renaming that existing group. Deselecting leaves tab in main group.
- Pending preview and edits stored in encrypted no-backup file using separate Android Keystore AES-GCM key. Account handle binds pending preview; switching account discards it. A tab fingerprint detects navigation, title or group changes; apply rejects stale selected tabs. Pending preview is surfaced via `Có đề xuất AI` under Smart Organizer in Visual Sense, not automatically on app entry. In-flight work may complete if Activity remains alive; process death cancels unfinished analysis. Apply uses metadata only, no closing/reloading WebViews. Single listener notification for group changes. Undo is available for the last successful grouping while this controller/Activity remains alive; it refuses if affected tabs/created groups changed. Undo is not persisted across process death. No V2 adaptive behavior or feedback logging yet; the preview model separates original snapshot fingerprints, proposed groups, and excluded members so later opt-in feedback can be layered on it.

## Deploy
1. Deploy `tools/notify-me-ai/worker.mjs` to the **existing** Summit Cloud/Notify Me Worker (version `0.4.1-organizer`), keeping existing bindings, secrets, D1 and configuration. Do not turn on cron. The source archive does not contain deployment credentials or a Wrangler config. No migration necessary.
2. Build Android via existing CI/Android Studio with the repository's normal SDK and Gradle setup. This archive has no Gradle wrapper binaries and the current execution environment has no Android SDK, so no full APK build/device test was possible here.
3. Verify GET `/` reports version `0.4.1-organizer`, then sign in and test Android UI. The existing Worker deployment is NOT changed by this archive. Without the updated Worker, Organizer will display an upgrade message when the authenticated route returns not_found.

## Test results (local)
- `node --check tools/notify-me-ai/worker.mjs`: pass.
- `node tools/notify-me-ai/organizer-test.mjs`: pass (mock AI, SQLite, real route/session code; 25 repeated requests accepted without a quota).
- `node tools/notify-me-ai/auth-test.mjs`: 12 groups pass.
- `node tools/notify-me-ai/extractor-test.mjs`: pass.
- `node tools/notify-me-ai/test.mjs`: 18 groups pass.
- `SmartOrganizerGroupingTest.kt`: 3 cases passed by compiling actual TabManager with minimal JVM Android/JUnit stubs; not an Android build. Test is also available to run in normal Gradle unit test suite.
- Not verified: live Workers AI schema compatibility/model output, Android full compilation, device UI/IME, real process-death restoration, lock/account-change races, performance on large sessions.

## Device checklist
1. Open several ordinary ungrouped pages from two or more topics plus a private tab. Check payload excludes private/home/internal URLs and full URLs.
2. Cancel consent: no network analysis. Accept: active Nebula, then preview; no groups changed yet.
3. Edit group name, choose existing group, move a member, uncheck a tab/group. Apply only chosen members. Active tab and WebViews preserved.
4. Undo immediately; original groups remain, only Organizer-created empty groups removed. Manually change a created group before Undo; safe refusal expected.
5. Close preview or background app; Visual Sense shows pending proposal without auto-opening. Restart after result persisted; reopen Smart Organizer from Visual Sense. Close/navigate a selected tab before applying; reject stale plan.
6. Switch to private mode or sign out; no private analysis and old account proposal not shown. Simulate offline/Worker old version; no tab changes.

## Visual Sense entry update
- Organizer and its Undo are accessible only through Visual Sense; group menu is restored to manual operations. The controller is owned by MenuController and destroyed with it. After apply/undo, sync the current group to the active tab. Pending status appears beneath the Smart Organizer row when opening Visual Sense. Hidden in private mode.
- No 8-hour scheduling or new consent model in this UI-only update. Worker 0.4.3 CI Fix is unchanged.
