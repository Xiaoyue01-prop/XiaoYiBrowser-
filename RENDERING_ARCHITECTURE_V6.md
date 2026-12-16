# Summit V6 · Quyền sở hữu rendering

## Đường đi của một frame

1. Android dispatch touch cho toolbar, scroll, sheet hoặc detector của surface. `ElasticPull` đo gesture, publish draw-time Matrix, rồi giao vận tốc thả tay cho spring native. Smart Reach quyết định đích và handoff. Việc xử lý nội dung của WebView, Smart Action và Reader nằm ngoài đường này.
2. Native spring, ViewPropertyAnimator hoặc ValueAnimator cập nhật state trong phase animation. `LiquidMotionEngine` giữ session, trạng thái source/destination, tiến độ và vận tốc khi đổi hướng. `GlassMorphRenderer` chuyển state sang contour, rim, outline, opacity và transform của foreground.
3. `BlurFrames` chạy trong phase animation để đánh dấu các target/sampler của hold còn hiệu lực. `AnimationSystem` giữ vote theo owner trên View. `BlurRefreshVotes` tính floor lớn nhất theo Window đã nhận vote. Quyết định nhịp hiển thị thực thuộc Android và compositor.
4. `LiveAffineCoordinates` ghép layout trừ scroll, draw-time pull rồi View matrix từ ancestor bị ảnh hưởng cao nhất. Address và Menu giữ scratch và sampling policy riêng. Menu đọc lại transform ở `dispatchDraw` sau pre-draw.
5. `BlurTarget` record nguồn cho BlurView 3.2.0. BlurView lấy mẫu và blur trên đường managed. Shell `LiquidGlassBlurView` hoặc `GlassMorphRenderer.ContentOptics` có RuntimeShader theo surface/child và gắn RenderEffect cục bộ. Foreground glyph là sibling hoặc child với clip tương ứng. HWUI record display list, RenderThread submit và SurfaceFlinger trình bày.
6. MenuTabs đi theo đường ảnh riêng. `TabBackdrop` gắn publication với revision, tab, WebView và chế độ private. Một ảnh nhỏ được lọc bằng hai pass box blur khi capture thành công. Choreography đóng giữ ảnh frozen và thực hiện handoff độc lập với live sampling.

## Owner theo surface

| Surface | State và geometry | Redraw và backdrop | Optics và lifecycle |
|---|---|---|---|
| Address, toolbar và Homepage dock | `MainActivity`, `ToolbarController`, `ElasticPull`, `AddressEditText` | `AddressGlassView` có pre-draw và layout listener, sampler con lấy origin từ target WebView/Home. PillClip nằm ở toolbar host | Shell quản lý outline, rim, tint và shader, sampler giữ blur managed |
| PageMenu, Submenu và Orb | Menu/Card điều khiển resize và source. `LiquidMotionEngine` nắm tiến độ và handoff | Menu giữ live sampler dưới content, đọc transform hai lượt. Orb giữ nguồn do controller cấp. Overscan Menu là fixture opt-in tĩnh | RenderEffect theo shell. Content optics theo child, dọn khi restore. Diagnostic capture dùng revision riêng |
| MenuTabs | `TabSwitcherController` nắm grid, reflow và thumbnail handoff. `TabBackdrop` sở hữu revision và ảnh | Cached thumbnail hoặc WebView visual callback. Snapshot độc lập, freeze khi đóng, bỏ ảnh qua biên private | Kernel blur chạy khi publish, tài nguyên do ImageView giữ sau publish |
| Side rail, Rail Fusion và Smart Reach | `SmartGripController`, `DockLayout`, `RailFusionRenderer` và session morph | Sampler chung cho hai contour chỉ khi fusion active. Các lớp con chuyển auto-update theo trạng thái renderer | Shader fusion giữ shape/warp riêng, renderer trả về hai lớp khi kết thúc |
| Reader và Reader Reach | `ReaderModeController` giữ page, pill và overlay. `ReaderReachFusion` giữ animation transfer | Reader có BlurTarget riêng. Fused sampler chuyển visibility và auto-update theo transfer. Menu Reader có hold hữu hạn | Shader fusion, tint và fallback theo surface. Speech và nội dung Reader ngoài thay đổi V6 |
| Search Pill | `GlassSearchPill` nắm expansion, suggestion và input. Session có upper-edge seed riêng | Sampler managed theo target được truyền. IME hoặc layout có thể làm geometry đổi trong pre-draw | Shell giữ tách backdrop và foreground, seed ảo giữ source hiện |
| Selection Pill và Smart Action | Selection controller giữ anchor, layout, async result và spinner. `ElasticPull` quan sát gesture ngang | Surface dùng target của caller với Live Affine khi có opt-in. Indicator và label là foreground | Kính do factory, không chia shader với Menu. Spinner lifecycle theo view attach và Smart Action state |
| BrowserBottomSheet | Sheet sở hữu detent, drag, header và lớp graphite fallback | Header blur chỉ lấy content target riêng. Glass thân sheet dùng Activity target nếu hợp lệ, có observer source-draw theo visibility. Sheet đặc không dùng live affine | Private/secure guard giữ nguồn riêng, cửa sổ đóng gỡ observers |
| Segmented Control | `GlassSystem.SegmentedControl` owns selection, lift, spring và contour | Material theo local lens hoặc target riêng của MenuTabs. Overflow chỉ vẽ phần nhô, geometry gắn với View root | Hai lượt label clip in/out với paint tint khác nhau. SaveLayerAlpha overflow phục vụ alpha ancestor. Giữ hai đường này tới khi có chứng cứ pixel tương đương |
| Orientation, overlay và idle | Controllers giữ Window, insets, orientation và ownership của session | Layout/reattach bắt buộc đọc lại transform. Background và detach dừng work do owners chịu trách nhiệm | Registry pull thuộc UI thread. Hold chấm dứt theo deadline, cancel hoặc detach. WebView đứng yên vẫn có thể đổi pixel |

## Ranh giới tái sử dụng

V6 chỉ tái sử dụng kết quả affine khi chính **hai ma trận đầu vào** khớp từng bit. Ma trận được đọc lại ở cả hai lượt. Cache có kích thước cố định cho một instance và bị reset khi điều kiện Window, target hoặc attach mất hiệu lực. Nó không giữ WebView, pixel hay tab.

Backdrop có thể dùng chung target nhưng kết quả blur còn phụ thuộc transform, clip, blur config, generation nội dung và ownership. Cần trace và kiểm chứng pixel để hợp nhất những pass đó. Freeze chỉ áp dụng với MenuTabs. Các đường live, local, opaque và bảo mật giữ ranh giới tương ứng.

Các phép biến đổi kiểu refraction được tính riêng ở shader per-surface. V6 chỉ dùng lại kết quả scalar thuần và vùng nhớ cho tọa độ. Việc thay đổi RenderEffect lifetime với uniform động và thu nhỏ vùng GPU cần bằng chứng HWUI. [Phân tích bottleneck](RENDERING_OPTIMIZATION_V6_REPORT.md)
