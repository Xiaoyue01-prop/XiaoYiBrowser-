# Summit V5 — migration Liquid Glass và motion

## Baseline và phạm vi

Source đầu vào là `Summit-LiquidGlass-Transient-V4.zip` đính kèm. ZIP không chứa lịch sử Git. Các phiên bản compile SDK 37, min/target SDK 36, plugin Android, Kotlin, BlurView và các dependency của ứng dụng giữ nguyên. Gradle Wrapper trong gói bàn giao dùng Gradle 9.7.0 và SHA-256 của workflow CI đi kèm V4.

## Luồng render

V4 có hai vòng đời độc lập. `OriginTransitionController` scale và dịch toàn bộ menu, sau đó bù ngược transform của BlurView. `DropletMotion` tự chạy một cặp spring khác cho toast, banner và dialog, với contour bị chặn trong thẻ. Cả hai đã dùng vật lý của `AnimationSystem`.

Trong V5, `AnimationSystem.springFloat` cung cấp spring, vận tốc và cancellation. `LiquidMotionEngine` quản lý một session cho mỗi bề mặt. Nút thật, khung neo từ điểm chạm và điểm ảo ở tâm thẻ cùng đi qua hàm mở, đóng và renderer. Hai spring điều khiển hành trình nảy và mức mở. Khi đảo chiều, engine giữ giá trị và vận tốc của spring còn chạy. Khi đóng, spring quay về nguồn bắt đầu trong lúc contour còn đang thu. `MotionCompletion` chờ cả hai spring và bỏ callback thuộc lượt đã hủy.

`LiquidGeometry` tính vector hướng vào tâm vùng cửa sổ nhìn thấy, giới hạn hành trình theo kích thước nguồn, viewport và giới hạn của caller. Nó trả về translation cùng một rounded rectangle theo pixel. `GlassMorphRenderer` dịch sampler kích thước thật, áp contour cho outline, viền và shader. Hai spring đánh dấu frame cần vẽ, renderer đọc cả hai giá trị trước lượt vẽ. Nút thật hiển thị trong pha nảy ban đầu. Khi chuyển sang menu, engine ẩn nút theo số bề mặt đang sử dụng nó. Lớp chứa kính có thể dịch ra ngoài khung layout ban đầu. Renderer khôi phục outline, clipping, translation, độ trong suốt nội dung và RenderEffect của lượt morph khi settle hoặc cancel.

## MenuTabs

```text
Activity root
├── Browser BlurTarget → WebView
└── MenuTabs root
    ├── MenuTabs BlurTarget
    │   ├── ImageView → snapshot đã blur + tint thích ứng
    │   ├── Lưới cuộn → thumbnail, tiêu đề, URL và thao tác trên thẻ
    │   └── Gradient vùng status bar
    └── Glass overlay
        ├── Header → chọn nhóm, tìm kiếm
        ├── Bottom bar → thêm tab, segmented control, Xong
        └── Lớp menu nổi → nhóm tab, chọn nhiều tab, chuyển nhóm
```

Dialog nghiệp vụ của Activity dùng target của MenuTabs khi bảng đang mở. Nền của bottom sheet vẫn đi qua đường render nền đặc của sheet. Nút Xong giữ màu nhấn đặc.

`TabBackdrop` nhận thumbnail vừa chụp nếu version tăng và tab/chế độ khớp. Nó tạo bản độc lập có cạnh dài tối đa 256 px và lọc hai chiều một lần trên ảnh thu nhỏ. Resize hoặc đổi chủ sở hữu sẽ bỏ ảnh cũ và chờ frame WebView qua visual-state callback. Callback kiểm tra revision, đối tượng tab, WebView và chế độ duyệt trước khi gắn ảnh. Ảnh thuộc riêng lần mở MenuTabs, chỉ tồn tại trong RAM. Detach xóa drawable và vô hiệu hóa callback đến trễ. Trong lúc chưa có ảnh hợp lệ, nền dùng màu theo theme. Tint dùng cùng bộ nội suy vật liệu của GlassSystem, không chụp lại trang khi chỉ đổi tông. Thumbnail chứa trong lưới và snapshot đã lọc là hai đối tượng riêng.

Lưới cuộn cập nhật RenderNode của target. Các sampler trong header, thanh đáy và menu nhóm nằm ngoài target. Không có BlurView toàn màn hình lấy mẫu lại WebView trong vòng lặp animation của bảng.

## Thành phần và preset

| Thành phần | Đường xử lý V5 |
| --- | --- |
| PageMenu, menu ba chấm, menu trong trình duyệt overlay | Nguồn thật → MENU. Tiếp tục hỗ trợ thu menu về Address Pill khi thanh công cụ compact. |
| MenuTabs và menu nhóm/chọn nhiều tab | MENU, backdrop riêng và glass overlay. Reflow trong lưới vẫn dùng AnimationSystem. |
| Orb Live Activity | Handoff từ Orb, contour capsule và nội dung theo kích thước thực. Paging, seek và đổi chiều cao tiếp tục do LiveActivityCard và OrbMenuController điều phối. |
| Context Menu, menu của EntryListSheet, menu công cụ Reader | Nguồn thật hoặc khung neo theo tọa độ màn hình, dùng chung engine. Reader mở từ banner hoặc hàng trong thư viện cũng đi qua đường này. |
| Banner tải xuống, Reader, Reader Speech/suggestion, banner dịch | BANNER. Suggestion banner có thể settle trước khi bàn giao làm nguồn cho Reader. |
| Toast, Undo Toast | TOAST. Action dùng ngưỡng chấp nhận input của session. |
| Dialog quyền, xác nhận, website và nhập liệu | DIALOG trong GlassDialogController. Hàng đợi, scrim, kết quả và IME vẫn do controller quản lý. |
| Selection Pill, Find in Page | CAPSULE. Selection giữ cách tính vị trí và quy tắc ổn định viewport. Find giữ focus và thao tác với bàn phím. |
| Search Suggestions | Một FrameLayout chứa glass và danh sách. Cả hai dùng một contour và một bộ margin khi IME thay đổi. |
| GlassSearchPill | Một spring chiều rộng cho ba trạng thái, dùng preset CAPSULE. Layout thật quyết định hitbox và vùng nhập. Đã bỏ các spring scale và lịch pop riêng. |
| Screen Translate | Thanh điều khiển hiện từ virtual origin theo CAPSULE. Pipeline chụp/dịch và trạng thái viewport giữ nguyên. |

`MENU`, `CAPSULE`, `BANNER`, `TOAST`, `DIALOG` chọn spring mở, đóng, nảy và blur chuyên biệt khi cần. Press dùng QUICK/PRESS_RELEASE, reflow dùng FLIP trong AnimationSystem, sheet dùng DISMISS/SETTLE và vận tốc kéo. Chuyển màu vật liệu tiếp tục dùng `glassToneAnimator` với thời gian 600 ms.

## Controller chuyên biệt

- AddressGlassView giữ bộ căn chỉnh matrix giữa sampler của Address Pill và target khi toolbar hoặc tổ tiên đang transform. Counter-scale của engine morph cũ đã được gỡ.
- BrowserSheetMotion giữ gesture, detent, scrim và bù bàn phím. Visual Sense, LinguaSense và các sheet công cụ tiếp tục dùng chuyển động của sheet.
- OrbMenuController giữ quỹ đạo xuyên tâm của các nút con. OrbGlyph, BiometricGlyph, màn khóa và spinner kéo để tải lại giữ các animation có thời gian hoặc lặp riêng.
- PageTransitionController, điều hướng tab, thao tác cuộn, ElasticPull, AddressEditText và chuyển động toolbar/IME giữ hợp đồng gesture và vận tốc riêng.
- GlassSystem giữ đường chuyển màu trang, quản lý preset, fallback, shader mờ mép lưới và viền thích ứng. Status bar tiếp tục theo cơ chế adaptive của ứng dụng.

## Quang học và cleanup

AGSL tính khoảng cách tới rounded rectangle và pháp tuyến của cạnh hoặc cung tròn. Bề rộng dải khúc xạ và mức dịch mẫu phụ thuộc kích thước hiện hành, radius và mật độ. Phần tâm lấy mẫu ở tọa độ ban đầu. Shader của glass và pass nội dung dùng chung chương trình AGSL. Pass nội dung chỉ dịch mẫu nhẹ ở viền, cường độ giảm về 0 lúc settle. Pass này áp vào các con trực tiếp được renderer quản lý trên bề mặt kính, có thể tắt bằng `OpticalRenderConfig.REFRACT_CONTENT`. Lỗi shader có fallback sang blur do BlurView quản lý. Shader được giữ lại, RenderEffect được tạo lại khi cần chốt uniform mới. Không tạo bitmap chữ/icon trong draw của morph.

Đã gỡ `DropletMotion.kt`, `DropletMotionGeometry.kt`, `OriginTransitionController.kt`, hai đường counter-scale, giao diện radius hai trục, preset TABS_DIALOG và flag bật/tắt đường AGSL cũ. Test hình học được chuyển sang `LiquidGeometryTest.kt`. Các tài liệu V4 và bản sao lịch sử ngoài source set được giữ để đối chiếu.

## Kiểm thử và giới hạn

Đã chạy trên Linux x86_64 với JDK 17, Gradle 9.7.0 và SDK theo CI:

```sh
./gradlew --no-daemon --stacktrace assembleDebug assembleDebugAndroidTest testDebugUnitTest lintDebug
```

| Kiểm tra | Kết quả thực tế |
| --- | --- |
| assembleDebug và assembleDebugAndroidTest | BUILD SUCCESSFUL. Đã kiểm tra CRC và xác minh chữ ký APK Signature Scheme v2 bằng apksigner cho cả hai APK. |
| testDebugUnitTest | 33/33 đạt, 0 lỗi, 0 bỏ qua. Bốn test V5 bao phủ nhiều vị trí trên viewport 360×800, 800×360, 1200×1600 và 1600×1200, giới hạn vector, contour, radius, đường đảo chiều, điểm settle và việc hủy callback từ lượt spring cũ. |
| lintDebug | 0 lỗi, 396 cảnh báo, 2 gợi ý. |
| Reader Speech V3.1 | 12/12 kiểm tra source đạt. |
| Adaptive viewport | 15 fixture Chromium headless đạt, gồm sticky bottom, full-height player và chuyển chế độ reserve. |
| Script source bổ sung | 17/20 đạt. Ba assertion đối chiếu chuỗi trong sheet-ui/test_primary_state, translation-menu/test_cancel_and_cleanup và screen-translate/test_invalidation cũng thất bại độc lập trên ZIP V4 nguyên bản, với cùng chuỗi dự kiến. |
| UI smoke Android, ảnh kiểm tra light/dark/private, số liệu 60/120 Hz | Chưa chạy. Môi trường không có thiết bị Android hoặc KVM cho emulator tăng tốc. Kết quả build AndroidTest chỉ xác nhận test APK biên dịch và đóng gói được. |

Kiểm tra tĩnh xác nhận không còn tham chiếu đến hai engine morph V4 trong source Kotlin/Java đang biên dịch. Các tham chiếu lịch sử trong tài liệu và bản sao lưu không tham gia build.

Instrumentation chẩn đoán chỉ ghi log khi ứng dụng có FLAG_DEBUGGABLE và tag SummitMotion được bật, ví dụ `adb shell setprop log.tag.SummitMotion DEBUG`. Mỗi cửa sổ đo một khoảng thời gian quanh transition. Log gồm tổng thời gian frame P50/P95/P99, GPU P95, frame vượt deadline, ước lượng số khung hình lỡ, số mẫu FrameMetrics bị mất, tổng số lần cập nhật backdrop, số transition chạy đồng thời cao nhất và lượng heap Java cấp phát trong cả tiến trình. Số byte này không đo riêng allocation của renderer.

Cần kiểm tra trên thiết bị:

1. Điện thoại 60 Hz và 120 Hz, tablet ngang/dọc, split screen. Đo khi lưới đang cuộn dưới menu nổi và khi đóng/mở nhanh ở cả hai tần số.
2. Đổi light/dark giữa lúc morph, xoay khi menu con mở, hiện/ẩn bàn phím, Back liên tục, double tap và Activity recreate. Kiểm tra hitbox, focus, clipping và nguồn đã rời hierarchy.
3. Đổi normal/private khi WebView còn tải, đóng tab riêng tư cuối cùng và đưa app về nền. Kiểm tra bằng nội dung hai màu dễ phân biệt, quan sát cả các frame chuyển tiếp.
4. Kiểm tra đường viền, độ nét chữ, icon, và màu nguồn khi handoff, nhất là nguồn có drawable tùy biến. Hình học hiện dùng contour rounded rectangle nội suy, có giới hạn kích thước local theo khung sampler đích. Cần soi trường hợp nguồn lớn hơn đích.
5. Chạy smoke Reader Speech, Selection Smooth Viewport, sticky bottom, download, trang có video fullscreen, phục hồi phiên và các controller chuyên biệt. Kiểm tra đường fallback khi GPU không dùng được RuntimeShader.

## Chỉ mục audit API trong baseline V4

Các số dưới đây là dòng trong source V4 đính kèm, gồm nơi khởi tạo, khai báo kiểu, cấu hình và sử dụng API. Phép quét bỏ import, comment và file backup ngoài source set. Các lời gọi qua factory và AnimationSystem được truy tiếp tới controller trong bảng migration. Không tìm thấy tham chiếu AnimatorSet trong source ứng dụng.

| File V4 | API và dòng |
| --- | --- |
| AddressEditText.kt | ValueAnimator 131, 176 |
| AddressGlassView.kt | BlurTarget 12, 36 · BlurView 14 |
| AnimationSystem.kt | SpringAnimation 117, 123, 164, 189 · ValueAnimator 55, 56 · View.animate() 216 |
| BiometricBrowserActivity.kt | ValueAnimator 387, 540 · View.animate() 335, 392 |
| BiometricGlyph.kt | ValueAnimator 47, 178, 180, 183 |
| BrowserBottomSheet.kt | BlurTarget 49, 98, 102 |
| ContextMenuController.kt | BlurTarget 98 · RenderEffect 343 |
| DownloadPromptController.kt | BlurTarget 22 |
| DropletMotion.kt | ValueAnimator 106, 145 |
| ElasticPull.kt | ValueAnimator 33, 54 |
| FindBarController.kt | BlurTarget 128 |
| GlassDialogController.kt | BlurTarget 31 |
| GlassSearchPill.kt | BlurTarget 40 |
| GlassSystem.kt | BlurTarget 492, 514, 753, 860, 902, 934 · BlurView 73, 347, 448, 453, 492, 939, 946 · RenderEffect 693 · RuntimeShader 686 · ValueAnimator 97, 208 |
| LiquidGlassBlurView.kt | BlurView 20 · RenderEffect 104 · RuntimeShader 21, 93 |
| LiveActivityCard.kt | BlurTarget 32 |
| MainActivity.kt | BlurTarget 88, 695, 958 · BlurView 92, 171 |
| MenuController.kt | BlurTarget 79 |
| OrbGlyph.kt | ValueAnimator 49, 147 |
| OrbMenuController.kt | BlurTarget 20 |
| OverlayBrowserActivity.kt | BlurTarget 64, 77, 140 |
| PopupWindowController.kt | BlurTarget 146 |
| PullToRefresh.kt | BlurTarget 29 · ObjectAnimator 67, 182, 184 |
| ReaderModeController.kt | BlurTarget 119, 577, 767 · BlurView 86 |
| ReaderSuggestionController.kt | BlurTarget 28 |
| SelectionPillController.kt | BlurTarget 35 · ValueAnimator 91 |
| TabSwitcherController.kt | BlurTarget 36 · BlurView 1689 |
| ToastController.kt | BlurTarget 23 |
| ToolbarController.kt | BlurTarget 41 |
| SummitBackdrop.java | BlurTarget 9 |
