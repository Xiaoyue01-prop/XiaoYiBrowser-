# Architecture baseline

Inspected `summit-rebuild` at `12b24b2c376ea7d770bae52b67655629a59dbdd4` in a clean local clone. GitHub and the clone returned the same SHA. Every tracked file matched the supplied V2.2 ZIP after line-ending normalization. Nine `.kt.b2` / `.kt.b4` backups exist only in the ZIP. Gradle's Kotlin inputs and the Git tree exclude them. The attachment remains available as the source of those backups. ZIP SHA-256: `f9e2c012506f52b87d84034d778b5e73eecc663fa312be263915e55726652cff`.

## Inventory

631 tracked files. Counted physical lines, including blanks and comments, in tracked Kotlin, Java, JavaScript, Python, Kotlin build scripts, shell, XML, HTML and CSS. Markdown, generated outputs and filter data are outside the counts.

| Scope | Files | Lines |
| --- | ---: | ---: |
| Android main | 239 | 55,295 |
| Android debug and release | 10 | 850 |
| JUnit | 37 | 2,498 |
| Instrumentation source set | 6 | 1,363 |
| tools | 64 | 4,783 |
| security-eval and eval | 34 | 1,701 |
| Build scripts | 3 | 203 |
| Total | 393 | 66,693 |

Main contains 200 Kotlin files. MainActivity has 3,095 lines, 25 `lateinit` declarations and 160 textual `.isInitialized` occurrences, including Lazy delegates. There are 29 Activity-level private fields with explicitly declared types ending in Controller or Manager. Inferred, lazy and other typed collaborators are additional. The dependency map groups their lifetimes. [Dependency map](DEPENDENCY_MAP.md) `TabSwitcherController.kt` has 1,906 lines and `show` spans lines 292–1879 inclusive (1,588). Store has 521 lines. The edge asset has 2,351 lines. Main contains five `postDelayed` sites and the production package has 85 lines containing a call to it.

## Findings by evidence

| Class | Evidence |
| --- | --- |
| Confirmed defects | The Unix wrapper has CRLF in the baseline and fails before starting Gradle. Several legacy Python source checks already fail. See the progress report for the suite outcomes. Link tracking groups different tenants under public hosting suffixes because it uses a short ccTLD heuristic. |
| Architecture risks | Main initializes collaborators in multiple stages and handles activation, presentation, PiP, Reader, permission results and teardown. MenuHost, BrowserWebViewHost and ToolbarHost depend on Activity-backed adapters. Store couples cache, settings, tab persistence, history, bookmarks, protected storage and sync. |
| Performance hypotheses | Every available tab preview is copied on the UI thread before Store applies its 100-tab limit and checks versions. Request interception recomputes the top registrable domain. Edge initialization builds several whole-script strings. BlurSync and render invalidation require device traces to attribute CPU, RenderThread and GPU costs. |
| Intentional decisions | Bitmap copies protect against recycling by tab close and menu actions. WebView profiles serve different capabilities, including authenticated popup and restricted background checking. History and tab debounce preserve coalescing. Frozen backdrop and thumbnail handoff deliberately hold presentation state after the source frame changes. |
| Stale or imprecise claims | The initialization check count is 160. `siteKey` callers serve two purposes: the desktop toggle groups aliases and AdBlocker stores a registrable-domain preference. `EdgeScript` already caches the raw asset. App build has a checked-in wrapper JAR. The source no longer contains OriginTransitionController. |

The baseline is a source and host-test reference. Device-specific findings are described as hypotheses until measured on Android.
