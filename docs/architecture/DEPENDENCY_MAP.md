# Dependency map

| Entry or subsystem | Direct relationships and lifetime |
| --- | --- |
| SummitApplication | Process-level initialization and verification. WorkManager initialization is deferred in the manifest. |
| MainActivity / BiometricBrowserActivity | Recovery and biometric gates precede Store and tab-view creation. Activity-result launchers belong to the Activity lifecycle. |
| Browser initialization | Configure window/PiP, obtain Store, initialize private profiles and permissions, restore TabManager via TabPersistenceController, attach listeners, create WebView lifecycle and tab-operation delegates, then create roots, chrome, feature controllers and listeners before loading the start page. |
| Tabs | TabOperationsController coordinates TabManager, capture, activation and WebView disposal. TabWebViewLifecycleController constructs and destroys WebViews. TabWebViewConfigurator installs clients, their callbacks, profile cookies, document scripts and download hooks. |
| Web callbacks | BrowserWebViewClient talks to an Activity adapter for active view, navigation, history, page and tab transitions, media and error UI. BrowserChromeClient delegates permissions, fullscreen, popup, file chooser and dialog results. |
| Native bridge | BrowserWebMessageBridge validates serialized origin and frame, then delegates to BrowserJavascriptBridge and Activity-owned handlers. Provider callbacks, active view and gesture gates determine which UI capabilities are available. Native-to-web execution uses fixed scripts for edge metrics, media/PiP, context menu, selection, Reader and display mode. |
| Other WebViews | OverlayBrowserActivity owns its clients, chrome and window. PopupWindowController inherits the opener's profile and download plumbing. NotifyLocalCheck owns a short-lived checker with separate clients, lifecycle and request handling. |
| Chrome | ToolbarController owns toolbar/address presentation. MenuController owns menu tree and submenu interactions. TabSwitcherController owns MenuTabs presentation and delegates tab grid math, backdrop and preview to dedicated components. |
| Features | ReaderModeController, ReaderSpeechService, SelectionPillController, Smart Action policies, translation controllers (LinguaSense), EchoHistoryIndex, Notify controllers/workers and Football services consume browser/storage state through feature-specific callbacks. |
| Persistence | Store delegates protected metadata to ProtectedRecords and image bytes to ThumbnailStorage. Sync and Recovery use protected snapshots and own protocol/transaction policies. |
| Rendering | GlassSystem builds optical surfaces. LiquidGlassBlurView, LocalGlassLens and AGSL handle samples, tint, rim and distortion. LiveAffineCoordinates and backdrop views map motion-space geometry to source-space samples. ElasticPull and LiquidMotionEngine produce motion. GlassMorphRenderer draws morph surfaces. Rail fusion, Smart Reach, MenuTabs reflow and Selection Pill consume specialized geometry and lifecycles. |

Main's controller total depends on whether the inventory includes delegates, composites, helper objects and lazy or optional controllers. Count declarations by role when comparing revisions. A structural comparison of the interface breadth can use its abstract members rather than the number of Activity references.

## Host interfaces

| Interface | Capability boundary |
| --- | --- |
| BrowserWebViewHost | Tab identity, navigation/error callbacks, page presentation lifecycle and history/Echo. The client no longer reaches the concrete transition, swipe, refresh or media controllers. |
| BrowserChromeHost | Dialog and permission flow, popup ownership, file chooser, fullscreen and media Chrome callbacks. |
| BrowserJavascriptBridgeHost | Active browser ownership and the native endpoints reached after bridge validation. |
| TabWebViewConfigHost | Constructing and configuring page WebViews, profiles, clients, bridge and download/selection hooks. |
| PageEdgeHost | Current View/insets and geometry used by JS injection and Android viewport calculation. |
| MenuHost | Browser/website tool callbacks, dock geometry and diagnostic controls. Diagnostic and website-capability extraction remains separate from move-sensitive rendering changes. |
| ToolbarHost | Chrome actions, presentation references and the single auto-hide setting. |

## Timing boundaries

| Site | Purpose and gate |
| --- | --- |
| TabPersistenceController and Store | Debounce disk writes; keep cancellable handlers and serial write order. |
| MainActivity | Grip readout polling, Reader listening timeout and PiP return workarounds. The first two have functional durations. PiP also depends on real OS and WebView timing. |
| MenuController and TabSwitcherController | Init/layout pre-draw and animation callbacks, with fallback timers for presentation. Review against repeated open/close, Back and orientation on device before replacing fallbacks. |
| OverlayBrowserActivity | Delayed measurement captures late theme changes. A navigation generation now invalidates callbacks from superseded documents. |
| NotifyLocalCheck and Worker | Bounded page/settling delays and scheduling handle a short-lived network-dependent checker; lifecycle cleanup remains in place. |
