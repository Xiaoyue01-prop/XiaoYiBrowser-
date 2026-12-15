# State ownership

| State | Owner | Execution boundary |
| --- | --- | --- |
| Logical active tab, group, mode and tab membership | TabManager with separate regular and private lists and active flags | UI thread. Restore sanitizes zero/multiple active flags. Private tabs are excluded from export. |
| Mounted page and WebView lifetime | MainActivity mounts the current `web`; each Tab owns its retained WebView reference via TabWebViewLifecycleController | UI thread. Activation can briefly stage a different mounted view. Reader and fullscreen retain related presentation state. |
| Displayed menu, Reader, overlay, PiP, tab grid | Respective Activity/controller, with presentation state distinct from TabManager | UI thread, animation callbacks and layout readiness. |
| Thumbnail source and persisted bytes | Tab owns capture and preview reference. TabPersistenceController owns bitmap copies until write/discard. Store/ThumbnailStorage own persisted bytes and versions | Capture and snapshot on UI. Debounced writer on one executor. Synchronous lifecycle save serialized with the executor. |
| Tab metadata, groups, History, Bookmarks, closed tabs, settings and Sync journal | Store over SharedPreferences and ProtectedRecords | ProtectedRecords mediates security and serialized mutations. Store synchronizes selected operations. History maintains a UI-side delayed flush. |
| Website permissions and cookies | WebPermissionController and SitePermissionVault own pending decisions and stored grants. WebView profile owns cookies/storage | Android prompts and WebViews on UI. Active origin and owner are checked again on result. |
| Background data | Reader/Media/Football services, Notify and Sync workers, Store maintenance, request interception | Service/worker lifetimes and explicit IO dispatch. Callbacks must account for page/Activity destruction. |
| Live glass state | A surface owns its transform. Sampler owns sampled content. MenuTabs separately owns frozen close backdrop and destination preview. | UI geometry and invalidation, GPU shader rendering when enabled. |

Potential duplication: mounted view and model active tab can change in distinct steps. Finishing an async callback must check the intended owner. Changing orientation keeps the Activity in place and dismisses/rebuilds selected surfaces through the existing handlers.
