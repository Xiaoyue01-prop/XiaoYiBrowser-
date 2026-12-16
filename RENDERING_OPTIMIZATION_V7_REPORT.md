# Summit V7 · Quyết định về pipeline kính

**Chờ kiểm thử trên Honor.** Release và mặc định Debug giữ cách vẽ V6. Có hai thử nghiệm độc lập trong cùng ZIP, chọn trong Debug. Chưa có số đo cho phép kết luận giảm GPU, tăng FPS hoặc đóng băng. Phản hồi V6 ban đầu trên Honor Magic 7 Pro, Android 17 / MagicOS 11 là thông tin sử dụng, chưa có trace.

Đối chứng là Summit-Rendering-Optimization-V6-source.zip, SHA-256 `9b2c3be0b65560fbb297aa0d0bd073facc909fb8467b8005088fcb9b19a479f2`. Giữ nguyên cây giải nén sạch, so bản làm việc theo từng byte. Không áp patch cũ. Đã đọc báo cáo tối ưu, kiến trúc, benchmark, device, rollback V6 và hai fixture trong tools/rendering-v6/android.

## Từ producer đến pixel

~~~text
MainActivity / Window
  addressMenuBackdrop (target ngoài, chrome và suggestions)
    blurTarget (target trong, ambientBottom + WebView + lớp chuyển trang)
      dispatchDraw HW → một RenderNode nguồn live
    toolbar / controls → sampler tham chiếu target trong
  menu layer → MenuCardLayout → MenuGlassBackdropView → sampler con
  context menu địa chỉ → target ngoài
Reader overlay → target bài đọc riêng → controls hoặc ReaderReachFusion
Dialog → target nội dung header riêng, thân sheet có guard nguồn riêng
TabSwitcher → TabBackdrop → ImageView frozen, target của lưới riêng
~~~

Đối chiếu [BlurTarget](https://github.com/Dimezis/BlurView/blob/version-3.2.0/library/src/main/java/eightbitlab/com/blurview/BlurTarget.java), [BlurView](https://github.com/Dimezis/BlurView/blob/version-3.2.0/library/src/main/java/eightbitlab/com/blurview/BlurView.java) và [RenderNodeBlurController](https://github.com/Dimezis/BlurView/blob/version-3.2.0/library/src/main/java/eightbitlab/com/blurview/RenderNodeBlurController.java) với AAR đúng bản Gradle tải, SHA-256 `c33e342020ae197ad7d7f6282100639ca63adcaa1a9e97e232e9840cff487283`. APK có minSdk 36. Trên canvas hardware, BlurTarget ghi children một lần **mỗi dispatchDraw của target**. Nhiều consumer cùng target không vì thế mà capture WebView nhiều lần. Target ngoài ghi thêm chrome, nên hai target lồng nhau không đồng nhất.

Mỗi controller có blurNode riêng. Pre-draw lấy origin và cập nhật pivot/translation. Khi BlurView.draw thực sự chạy, hardwarePath đọc lại origin, đặt node cỡ target, drawSnapshot ghi drawRenderNode(target.renderNode), applyBlur tạo và gắn RenderEffect CLAMP. Sau đó clip rect của BlurView, vẽ node, thêm noise nếu được cấu hình và tint nếu có. Trên API 36+ scaleFactor nhân radius, không tự thu nhỏ node theo hệ số đó. Software path có bitmap và fallback riêng, V7 không can thiệp. HWUI có thể phát lại display list mà không gọi Java draw. Không suy số pass GPU từ số instance, số lần draw hay diện tích logic.

## Bảng đối chiếu surface có thể cùng hiện

W×H ở đây là kích thước target nguồn, khác diện tích nhìn thấy. Kính thường khởi tạo 2 dp, khi optics hoạt động thường dùng 0,60 dp, nhân density rồi nhân hệ số controller. Kính cục bộ và fallback theo từng setter V6. Mỗi dòng mô tả cấu hình nguồn, không khẳng định mọi lớp cùng tồn tại ở mọi frame.

| Surface và owner | Nguồn, lúc lấy mẫu và vùng | Transform, clip | Blur, optics và thời gian sống |
|---|---|---|---|
| Home trái/phải, địa chỉ, nút menu/back và side search · MainActivity, ToolbarController | Cùng target trong. GlassSystem.createBlurSurface chọn AddressGlassView cho ADDRESS_BAR hoặc liveAffine. Chỉ sampler con setupWith, layout W×H, draw HW khi cần | Layout và pre-draw đọc global, animationMatrix target→glass, getLocationOnScreen khớp target. PillClip và shell bo góc | ×4 không noise ở nhánh thường. Tint sampler, AGSL và rim theo shell. Theo attach toolbar, giữ affordance kéo và IME |
| Rail tách · ToolbarController | Target trong, addGlassLayer với liveAffine=false. LiquidGlassBlurView trực tiếp lấy mẫu khi draw. Node W×H | Offset theo origin, clip theo rail, outline/morph riêng | ×4, optics riêng. Lớp vẫn tồn tại nhưng ẩn khi fusion |
| Rail và nút tròn hợp nhất · RailFusionRenderer | createRailFusionBlurView tham chiếu target trong. **Một** sampler cho hai contour. Layout rộng touch+2×padding, cao railHeight+gap+touch+2×padding, node thư viện vẫn cỡ target | Tính origin theo pivot, scale, vị trí sampler. Dùng searchShape, railShape, warp, corner, smoothing | ×4, shader fusion, gain và rim riêng. Khi active ẩn searchGlass và railGlass, tắt auto-update của cả hai. clear phục hồi. Không đếm orb menu là một lớp fusion thứ ba |
| PageMenu, trang con đổi cao · MenuController.toggle | Một card dùng lại createMenuBackdrop. Mặc định LIVE_AFFINE, child W×H. Pre-draw căn, dispatchDraw căn lần hai rồi concat và dispatch child | Ma trận toàn cục, pull và hai inverse. Clip theo card/outline, overlay vẽ sau child | ×4, noise off, shell refraction và viền card. Hết phiên khi tháo card. Đổi trang trong card không tạo thêm sampler theo từng hàng |
| Submenu tách · AnchoredChoiceMenu, EntryListSheet, ContextMenuController | attachSubmenuGlass nhận target của caller, có thể là chrome của sheet. Menu địa chỉ có thể lấy target ngoài. Node theo target, sampler theo panel hoặc child căn target | Offset trực tiếp hoặc liveAffine với layeredBackdrop. Panel clip bo góc, border riêng | attachSubmenuGlass ×1, 8 dp, tint scale 0,85. Layered context theo config riêng. Sống theo panel. Không dùng lại blur của PageMenu |
| Morph · GlassMorphRenderer | ContentOptics dùng pixel child, không capture BlurTarget. Chạy khi strength, alpha, scale và HW hợp lệ | Tâm theo origin sau scale, contourWarp và translation. Outline/glyph độc lập | Shader từng child và shell. Cập nhật effect theo uniform động, clear khi restore hoặc fallback |
| Reader và Reader Reach · ReaderModeController | Target của bài đọc. Hai control hoặc một sampler fusion khi transfer. Draw theo animation | Back và pill đổi chỗ theo thanh ngang, shape riêng | ×4 và shader fusion. Ẩn hai nền khi optical active, trả lại khi kết thúc hoặc cancel |
| Selection, Smart Action, Search Pill · controller từng loại | Target do caller truyền, preset hoặc liveAffine quyết định child. Draw theo viewport và gesture | Neo theo selection hoặc seed, clip pill, text/indicator riêng | Kính theo factory, theo vòng đời pill. Chỉ child thỏa đủ điều kiện bên dưới mới tham gia |
| MenuTabs · TabSwitcherController, TabBackdrop | Thumbnail hợp lệ hoặc web visual callback, bitmap cạnh dài ≤256 px. Target lưới riêng cho controls | ImageView đặt ảnh, revision, WebView, privacy và freeze theo phiên | Hai pass box blur khi publish. Không đổi bitmap, upload hoặc one-shot cleanup |
| Segmented · GlassSystem | trackTarget nội bộ hoặc target theo caller, lens cục bộ. Draw theo selection | Clip in/out hai lần để tint khác nhau, overflow theo ancestor alpha | ×1 cho lens cục bộ. saveLayer và saveLayerAlpha giữ nguyên tới detach |
| Sheet · BrowserBottomSheet | Header đọc contentTarget. Thân có thể lấy target Activity nếu guard cho phép, dialog có target riêng. Observer theo visibility | Clip bo phần trên, scrim, tint và lớp nền đặc. Không lấy chính sheet làm nguồn cho thân | Thân kính ×1, 10 dp. Sheet đặc giữ màu đặc. Không đưa target khác Window vào thử nghiệm |

## Thử nghiệm thực tế

Cặp đáng thử đầu tiên là các sampler căn target của toolbar khi Home hiện đồng thời, sau đó PageMenu trên cùng trang. Chúng có phép dịch nội bộ bằng 0 nhưng khác clip, tint, contour và lịch vẽ. Không có bằng chứng capture thô trùng. Rail fusion đã hợp nhất, còn các submenu thật có thể khác nguồn hoặc radius. Không có hợp đồng cho phép chia sẻ texture đã blur giữa các view với vùng hỗ trợ mép, kernel, không gian màu, độ phân giải, biến đổi và vòng đời chắc chắn giống nhau. Không tạo atlas, vùng hợp hay snapshot toàn màn hình.

- **A** gọi controller V6. **B** giữ đúng một lệnh tham chiếu node live. **C** giữ effect blur CLAMP bất biến với radius trùng raw bits và node hợp lệ, vẫn ghi lệnh mỗi draw. **D** bật cả hai. Không cache pixel. Node dùng thay cho lượt vẽ blurNode của V6, không vẽ nối tiếp hai node. Kích thước, clip, thứ tự overlay và không gian màu đi theo canvas gốc. Không cấp bitmap hay chờ fence mới.
- Debug thay target trong bằng LabTarget. Hai alias AlignedBlurView chỉ thay lớp con của Address và Menu. LabSampler dùng AlignedController kế thừa RenderNodeBlurController cho đúng target, ×4 và noise off. Các cấu hình khác đi setupWith gốc. Release dùng BlurTarget và BlurView gốc. Phụ thuộc vào trường package-private blurController của 3.2.0 chỉ ở Debug. Khi nâng thư viện cần đối chiếu lại.
- Chỉ producer đã ghi xong trong đúng generation và có tab thường phù hợp mới được dùng. Đọc lại id tab, active.webView, parent, visibility, lock, FLAG_SECURE, chuyển trang, Window token, root, layout, kích thước source và display list. Không có khóa thời gian. Lệnh giữ **tham chiếu** đến cùng RenderNode sống nên thay đổi CSS/canvas/video không yêu cầu đoán nội dung ổn định. Khi input node khác hay display list bị bỏ thì ghi lại. Nếu không chắc, super.draw thực hiện đường V6.
- Navigation, lịch sử, activateTab, thêm/bỏ WebView, pause/resume, cấu hình, resize và đổi lựa chọn làm mất hiệu lực phiên. Consumer detach bỏ đăng ký, discardDisplayList và setRenderEffect(null) cho node thử. Lỗi khi chuẩn bị node trả về V6. Không lưu web, ảnh hoặc id trong báo cáo. ID số nội bộ chỉ sống trong phiên, đặt lại khi reset.
- Giữ nguyên AGSL và tất cả lần gắn RuntimeShader động. Chưa xác thực được uniform trên Honor nên không reuse phần này. Không thu hẹp dirty rect, không bỏ vùng cũ khi dịch chuyển, không đổi refraction, overscan, highlight, bóng hay tint. Giữ nguyên hai lượt affine Menu, so 18 raw bits, fallback singular, BlurSync generation, votes, TabBackdrop, motion, timing, Reader, nghiệp vụ và dependency.

## Kiểm chứng và bàn giao

Đã build Debug, APK instrumentation và Release/R8. Cả ba APK qua apksigner verify. DEX Release không còn marker Lab hoặc bộ thu sau khi bổ sung guard ở call site. JUnit 225/225. Host 51 đạt, 12 lỗi, 7 bỏ qua, khớp V6. Robolectric legacy 39/40 với lỗi settle cũ. Các nhóm V5 và V6 đạt 16/16, V7 đạt 3/3. Tổng Robolectric 58/59. Lint Release của V6 sạch và V7 cùng 0 lỗi, 418 cảnh báo và 2 gợi ý. Xem bảng benchmark cho sai số và nguyên nhân từng lỗi. ADB không có thiết bị, chưa chạy APK trên Honor.

ZIP duy nhất có gốc Summit/ và quyền thực thi gradlew như V6. V6 không kèm up.sh, nên chỉ có thể kiểm tra cấu trúc đầu vào cho script ngoài. Giữ Gradle, wrapper, SDK, shader, asset và dependency theo bản gốc. Không kèm build output, Git, cache, local.properties hoặc khóa ký. Patch được tạo từ bản sạch, kiểm tra áp thuận cho kết quả giống cây giải nén V7 và áp ngược về V6 theo SHA-256 từng file và bit thực thi. Danh sách SHA-256 ngoài ZIP tránh tự tham chiếu. Không push hay merge.

## Rủi ro và điều kiện chốt

HWUI có thể giữ lại display list tới mức số lần Java draw đủ điều kiện rất ít. Mỗi controller tham gia có thể giữ thêm một node bên cạnh controller dự phòng. Chi phí kiểm tra owner, bộ nhớ native, tạo lần đầu, propagation của nội dung động, đổi radius, màu và độ ổn định GPU phải đo riêng. Cần đặc biệt kiểm tra sau discard, chuyển tab liên tục, cửa sổ mới và lúc bật/tắt fusion. Nếu có ảnh cũ hoặc lệch một frame, trở về A ngay. Không bật mặc định nhóm nào trừ khi lợi ích lặp lại lớn hơn độ dao động, P95/P99, jank, input-to-presentation và bộ nhớ đạt yêu cầu, không sai pixel, tương tác hay riêng tư. Loại nhóm vô ích. Sau khi chốt, V7.1 chỉ xử lý lỗi tái hiện được hoặc thay đổi có số đo.

[Kiểm thử và số liệu](RENDERING_BENCHMARK_V6_VS_V7.md) · [Thao tác trên Honor](RENDERING_DEVICE_TEST_V7.md) · [Hoàn tác](RENDERING_ROLLBACK_V7.md)
