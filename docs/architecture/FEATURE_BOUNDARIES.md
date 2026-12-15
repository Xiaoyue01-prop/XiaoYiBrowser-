# Feature boundaries

| Feature | Entry and owned state | Contract |
| --- | --- | --- |
| Browser core and Tabs | BrowserTabSession, TabManager, TabOperationsController | Logical tab identity and activation; Activity presents the attached WebView. |
| WebView and navigation | TabWebViewConfigurator, BrowserWebViewClient, BrowserChromeClient, HttpsFirst, PopupWindowController | Per-profile settings, navigation/renderer callbacks and explicit permission/intent gates. The client consumes page presentation callbacks. |
| Storage, Sync, Recovery | Store, ProtectedRecords, ThumbnailRepository, ThumbnailStorage, GoogleSyncController, RecoveryArchive | Store exposes entry snapshots and coordinates durable transactions. The protected store and thumbnail vault retain separate keys and formats. Drive I/O returns to the Activity's lifecycle scope before applying state. Recovery can precede Store creation. |
| Security and private mode | BrowserLockPolicy, PrivateProfileManager, WebPermissionController, SitePermissionVault, WebOrigin | Browser/profile and Android permission checks precede grants. Serialized provider origin keys retain ports and scheme. |
| Glass and motion | GlassSystem, LiveAffineCoordinates, LiquidMotionEngine, GlassMorphRenderer, ElasticPull | Geometry, sampling and motion are separate from Browser Core. Local controller scopes own visual lifetimes. |
| Reader and Reader Speech | ReaderModeController, ReaderSpeechService, ListeningSpaceStore | Reader owns the article surface and playback; a tab remains the underlying page. |
| Smart Action and LinguaSense | SelectionPillController, SmartActionDetector, PageTranslateController, ScreenTranslateController | Feature-specific local selection/media inputs and presentation. Translation cancels on page ownership changes. |
| Echo Sense | EchoHistoryIndex, EchoHistorySheet, Store history projection | Index and presentation layers observe regular history. History deletion invalidates older captures. |
| Notify Me | NotifyMeSheetController, NotifyLocalCheck, WorkManager workers, NotifyMeCloud | User-consented watch setup, bounded background extraction and explicit release opening. |
| Football | FootballSheetController, FootballLiveService | Feature screens and scheduled live score updates. |

The Gradle module and Android class names remain stable. Existing manifest declarations, instrumentation, R8 names and source-based tools resolve the same paths. Further package moves need caller and release-variant verification.
