# Summit Android architecture

Summit uses one Android Gradle module and a View-based UI. MainActivity owns the Android lifecycle, startup gates and mounted browser surface. OverlayBrowserActivity owns the browser sheet. Popup windows inherit their opener's browsing profile. Notify's local background checker uses a restricted, short-lived WebView.

TabManager is the owner of logical tab, group and private-mode state. TabOperationsController delegates changes to it and hands the resulting selection to Activity presentation. TabWebViewLifecycleController owns construction and disposal. Navigation policies, WebView callbacks, native bridge handling and browser chrome remain separate from persistence. Store and ProtectedRecords own the app's durable metadata, and ThumbnailStorage handles encrypted preview files. Sync and Recovery depend on protected storage. The runtime tab writer accepts regular-tab snapshots through a process-wide mailbox. It owns thumbnail JPEG encoding, authenticated file writes and the paired tab/group update.

ProtectedBrowserStartup owns the one-shot startup callback. DeferredBrowserOpen owns the single validated navigation waiting for an Activity to unlock. The composition root supplies the WebView client with navigation, request preferences, visit history and tab-state contracts. Toolbar reads back-navigation state. Menu receives its tools, organizer and diagnostics through feature-specific bindings.

GlassSystem, LiquidMotionEngine, LiquidGlassBlurView and GlassMorphRenderer support the View-based chrome and transient surfaces. MenuTabs has a backdrop lifecycle and thumbnail handoff. Reader, Smart Action, translation, Echo Sense, Notify Me and Football maintain their feature-specific state through their controllers and services.

- [Baseline and measurements](docs/architecture/ARCHITECTURE_BASELINE.md)
- [Dependency map](docs/architecture/DEPENDENCY_MAP.md)
- [State ownership](docs/architecture/STATE_OWNERSHIP.md)
- [Feature boundaries](docs/architecture/FEATURE_BOUNDARIES.md)
- [UI verification](docs/architecture/UI_VERIFICATION.md)
- [Architecture V1 performance audit](docs/architecture/PERFORMANCE_AUDIT.md)
- [Security and release readiness](docs/architecture/RELEASE_READINESS.md)
- [Refactor plan](docs/architecture/REFACTOR_PLAN.md)
- [Architecture V1 verification](docs/architecture/VERIFICATION.md)
- [Runtime Optimization V2](RUNTIME_OPTIMIZATION_REPORT.md)
- [Runtime V2.1 Persistence Hardening](PERSISTENCE_HARDENING_V2_1.md)
- [Architecture Decoupling V3](ARCHITECTURE_DECOUPLING_V3_REPORT.md)
- [Dependency comparison](DEPENDENCY_COMPARISON.md)
- [Verification history and V3 results](VERIFICATION.md)
- [Refactor progress](REFACTOR_PROGRESS.md)
- [Historical documents](docs/archive/README.md)
