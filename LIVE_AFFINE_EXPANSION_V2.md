# Live Affine Expansion V2

Baseline duy nhất: Summit-ElasticPull-Momentum-V2.zip (SHA-256 881610fc7498414bfd723c4a599df155bec13db1c8862239a5b16247be9ee6ec). Không dùng patch V1, không push. Nhánh kiểm tra local: fix/live-affine-expansion.

## Audit

| Surface | Nguồn/gesture | Thay đổi |
|---|---|---|
| Menu chính, PageMenu, trang con trong cùng MenuCardLayout | WebView / ElasticPull | Giữ nguyên MenuGlassBackdropView, backend release LIVE_AFFINE; chỉ opt-in các nút kính con độc lập vốn vẫn lấy WebView. |
| ContextMenu long press | WebView / ElasticPull.menu | Opt-in AddressGlassView. |
| ContextMenu phía trên address | WebView + chrome/suggestions / ElasticPull.menu | Opt-in, giữ scaleFactor 1, blur 8dp, tint .85, opticalGain 1, noise false. |
| OverlayBrowser menu | WebView trong overlay / MenuCardLayout | Dùng createMenuBackdrop và anchoredBackdrop có sẵn; nguồn GPU static null. |
| OverlayBrowser nút Back | Target chứa WebView / standalone pull | Opt-in. |
| Address pill | WebView / observer | Sampler đã có, bổ sung ma trận ElasticPull của tổ tiên. |
| Selection pill WebView | WebView / observer | Opt-in; Reader Selection giữ nguyên. |
| Toolbar back/menu/cancel, side search | WebView / standalone pull | Opt-in, không đổi gesture. |
| Orb và các nút con | WebView / standalone pull | Opt-in. |
| Nút Back, nút chữ, select all và SearchPill bên trong menu | WebView / pull của menu cha | Opt-in cho lớp kính riêng, không thay backend của menu cha. |
| Rail và RailFusion | WebView / contour và morph riêng, không kéo cả rail bằng ElasticPull | Giữ nguyên. |
| Suggestions, FindBar, PullToRefresh, banner/toast, LiveActivityCard, GlassDialog | Có đường blur nhưng không có ElasticPull trên chính host/ancestor tương ứng; gesture/morph khác | Giữ nguyên, không khẳng định đã kiểm thử mọi morph. |
| MenuTabs, popup nhóm/tab action, segmented control | Target nội bộ overlay, nền opaque/thumbnail/freeze | Không opt-in. |
| Sheet nền đặc, AnchoredChoiceMenu, EntryListSheet, LocalOpticalDrawable | Nền cục bộ | Không opt-in. |
| Reader toolbar/menu/pill | Target native article, không phải WebView | Không opt-in. |

## Cách làm

ElasticPull chỉ publish và clear ma trận đã tồn tại, không sửa công thức, giới hạn, velocity, spring, event dispatch. LiveAffineCoordinates dùng weak keys, không copy ma trận mỗi frame; ghép layout -> animation matrix -> properties từ tổ tiên bị kéo, còn phần không bị kéo dùng transformMatrixToGlobal như trước. AddressGlassView lấy inverse(glassToGlobal) * targetToGlobal. Khi không kéo dùng đường cũ. Các opt-in thay sampler trực tiếp bằng wrapper + một sampler được setup với cùng BlurTarget, không có BlurTarget mới, capture bitmap, GPU overscan mới hay sampler trên từng row chưa có kính. Một child BlurView được thêm vào cấu trúc mỗi bề mặt opt-in vốn có blur; chỉ child này setupWith; outer là lens, không có hai controller blur hoạt động. Chưa đo chi phí GPU trên máy. Overlay menu dùng đường menu có sẵn. Không đổi AGSL, tint constants, Smart Reach, RailFusion, spring hoặc menu cha.

## Kiểm tra

- `python security-eval/SheetGlassPolicyTest.py`: 5/5 PASS.
- `python tools/menu-backdrop/check_live_affine.py`: 2/2 PASS, model 64 trạng thái (8 hướng x 4 mức kéo/hồi/reset x 2 phép xoay), không phải Android render.
- `git diff --check` với core.whitespace=cr-at-eol và `git apply --check` trên ZIP gốc: xem kết quả khi đóng gói.
- Chưa build Android: môi trường không có Android SDK/adb/emulator. Chưa có xác nhận hardware/PixelCopy, theme, frame time, Smart Reach hoặc rotation thực tế.

## Honor / Android test

Build debug và instrumentation theo tools/menu-backdrop/DEVICE-TEST.md. Chọn Live Affine debug (legacy/overscan INFO). Chạy probe menu cũ rồi hai mode mới, mỗi mode kiểm tra 32 trạng thái render với target native; probe mới có kính nằm dưới ancestor bị kéo. Các probe không thay thế WebView test thật:

```sh
adb shell am instrument -w -e menu_backdrop 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls 1 com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e live_affine_controls layered com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Dùng fixture tools/menu-backdrop/summit-glass-grid.html. Kéo 8 hướng trên từng surface opt-in, nhả chậm/nhanh/đảo hướng, kéo lại khi hồi; kiểm tra lõi lưới không trôi nhưng viền vẫn khúc xạ. Chạy trang sáng và tối, đổi palette khi đang mở, xoay dọc/ngang, đổi Smart Reach, mở/đóng nhanh, đổi tab, kiểm tra MenuTabs và Reader không đổi. Kiểm tra GPU/FrameTimeline vì mỗi wrapper có preDraw; không dùng PixelCopy khi đo frame time. Nếu gặp lỗi, tắt opt-in tại call site tương ứng; AddressGlassView đã có trước đó, có thể rollback riêng helper nếu cần.
