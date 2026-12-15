# Summit V3 · Dependency map trước khi sửa

```mermaid
flowchart TD
    Bio[BiometricBrowserActivity] --> Main[MainActivity bootstrap]
    Main --> Tabs[BrowserTabSession]
    Tabs --> Manager[TabManager]
    Tabs --> Persistence[TabPersistenceController]
    Main --> Ops[TabOperationsController]
    Ops --> Manager
    Ops --> Present[Activity tab presentation]
    Main --> Lifecycle[TabWebViewLifecycleController]
    Lifecycle --> Config[TabWebViewConfigurator]
    Config --> Clients[WebViewClient / ChromeClient / native bridge]
    Clients --> Hosts[Activity capability adapters]
    Hosts --> Main
    Persistence --> Store
    Store --> Records[ProtectedRecords]
    Store --> Writer[TabSnapshotWriter]
    Writer --> Preview[Versioned thumbnail storage]
    Main --> Menu[Menu controller]
    Main --> Toolbar[Toolbar controller]
    Menu --> Manager
    Main --> Action[ActionDispatcher / BrowserActionExecutor]
    Action --> Tabs
    Action --> Ops
```

## Host surfaces

| Host | Khai báo | Caller, thread và phạm vi |
| --- | ---: | --- |
| MenuHost | 41 | MenuController trên main. Layout/inset, rail, hành động trang, diagnostics/grip và profile-scoped stores. Danh sách sử dụng thực tế cho thấy một số member thừa. Menu còn nhận cả TabManager và Store. |
| ToolbarHost | 28 | ToolbarController trên main. Input, layout, navigation, animate/morph và backdrop. Chỉ dùng WebView trực tiếp để hỏi khả năng Back. |
| BrowserWebViewHost | 33 | BrowserWebViewClient. Navigation/page/media/Reader/SSL trên main, một phần request settings từ WebView worker. `store` nhận khả năng ghi rộng hơn nhu cầu callback, `tabManager` cho truy cập trạng thái mutable trong client. |
| BrowserChromeHost | 9 | BrowserChromeClient trên main hoặc chuyển về main theo callback framework. File chooser, window/dialog, tiến trình và quyết định media/geo theo owner. |
| BrowserJavascriptBridgeHost | 8 | BrowserJavascriptBridge sau xác thực origin/gesture. UI áp dụng trên main. Các nhánh page tone, media, PiP, selection và haptic có dữ liệu từ trang. |
| PageEdgeHost | 15 | PageEdgeController main. Layout/insets/owner handle và generation của payload. Đọc layout, script cache và hai mảng tọa độ V2 phục vụ nhiều lần gửi. |
| TabWebViewConfigHost | 14 | TabWebViewConfigurator main. Client, desktop UA, file find/download, bridge và profile. Quyền cài đặt WebView đi qua WebViewPolicy. |

Các host được khai báo trong cùng file controller, sau đó MainActivity cung cấp adapter đọc dữ liệu hiện hành. Các callback nhạy cảm gồm profile, origin, quyền, history, SSL/HTTP auth và dữ liệu organizer. Giữ riêng `isPrivateMode`, tri-state ownership của mounted WebView và guard của từng feature vì những nhánh fail-closed hiện tại khác nhau.

## Cạnh và tham chiếu

Source graph dùng các type Kotlin top-level có tên duy nhất. Một tệp có một cạnh tới tệp khai báo type khi token của nó xuất hiện sau khi bỏ comment và literal. Đếm thành phần liên thông mạnh có hơn một tệp và cặp cạnh hai chiều. Phép đo gần đúng, bỏ qua suy luận kiểu, Java/XML, method references không mang tên type và capture qua lambda. Trong baseline có 215 tệp Kotlin, 750 cạnh, 5 thành phần chu trình, 68 tệp nằm trong chu trình, thành phần lớn nhất 41 tệp và 27 cặp hai chiều. MainActivity có 80 cạnh đi và 10 cạnh đến.

Từ khóa `MainActivity` hiện xuất hiện 12 lần trong 10 tệp ngoài chính Activity. Các entry point Android ở BrowserBottomSheet, DownloadLiveUpdate, FootballLiveService, Notify và Reader dùng Intent/PendingIntent. Overlay, Recovery và WebMedia cũng dùng type này làm đích Intent. `BrowserBottomSheet` là ngoại lệ kiến trúc, cast Activity để hỏi tool-sheet backdrop. Đổi ranh giới này có thể ảnh hưởng nguồn kính khi mount/lock nên giữ tới khi có thiết bị xác minh.


## Member inventory

Các tên theo thứ tự khai báo trên baseline. `used_here` đếm member xuất hiện tại call site trong tệp controller; nó không thay cho review quyền và thread ở bảng trên. `MenuHost.applyInsets` và `MenuHost.setBarHidden` không có caller trong MenuController. Chúng được bỏ khi tách diagnostics. Host cấu hình WebView còn một khai báo thừa theo phép đếm; thay đổi hợp đồng này được giữ cho lát kiểm tra riêng khi có provider thật.

```text
BrowserChromeHost members=9 used_here=9 web popup glassDialog webPermissions fullscreenVideo isDestroyed runOnUi setPageProgress chooseFile
BrowserJavascriptBridgeHost members=8 used_here=8 isBridgeHostDestroyed onBridgeTopColor onBridgePageBackground onBridgeMediaState onBridgePipRequest onBridgeLongPress onBridgePullGuard onBridgeHaptic
BrowserWebViewHost members=33 used_here=33 web store tabManager isDestroyed startActivePage updateActivePageHistory revealActivePage finishActivePage isUrlBarFocused webDarkMode handleSpecialUrl preparePageNavigation applyDesktopViewportFallback toast applyTextZoom forgetPageBackground confirmHttpFallback requestHttpAuth clearWindowPageBackground showDomain setBarHidden updateNav adaptiveStart adaptiveHistory adaptiveReady adaptiveForget updateTabDescription activateTab checkReaderHint canCaptureEchoHistory onListeningNavigation onListeningPageReady dismissReaderHint
MenuHost members=41 used_here=39 web currentUrl insetTop insetBottom insetLeft insetRight imeBottom dockEdge sideMenuInsets sideMenuCutouts setSideRailMenuInputBlocked onLandscapeDockChanged rotationRecording rotationSummary rotationHasReport startRotationRecording stopRotationRecording copyRotationReport exportRotationReport gripLiveReading gripStatus gripFixedDock setGripCondition startGripRecording stopGripRecording exportGripReport cookieManagerFor webStorageFor clearAllWebsiteData toast load openFind isDesktopMode toggleDesktopMode applyInsets setBarHidden textZoomPercent stepTextZoom resetTextZoom setWebDarkMode openInNewTab
PageEdgeHost members=15 used_here=15 density insetTop dockEdge homeSideLayout insetBottom imeBottom barHidden barPresent isEdgeMode isAdaptiveViewport isDestroyed isFullscreenVideoShowing hasBar web pillFrame
TabWebViewConfigHost members=14 used_here=13 web tabManager youtubeAdBlockEnabled webViewClient privateProfileManager bridgeHost downloads downloadPrompt contextMenu isUrlBarFocused createChromeClient setBarHidden setFindCount toast
ToolbarHost members=28 used_here=28 web autoHideBar isNight density foreground imeBottom isAddressImeSession onAddressFocusChanged currentUrl blurTarget rootView bottomFade isMenuOpen canChangeRailOnScroll isFindBarShown goBack toggleMenu openTabSwitcher togglePageMenu load scheduleSuggest hideSuggestions syncOrbMenuVisibility syncBlur copyText showAddressMenu dismissAddressMenu pushBottomReserve
```
