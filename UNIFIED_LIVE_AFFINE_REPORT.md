# Unified Live Affine · PARTIAL

`LiveAffineCoordinates` là nơi dùng chung phép toán. `ElasticPull` publish/remove theo View vào WeakHashMap trên UI thread. `toGlobal` giữ Android mapping khi không có pull và dựng lại chuỗi ancestor bị ảnh hưởng khi có pull.

| Consumer | Trạng thái | Contract |
|---|---|---|
| Pull registry | DONE | `appendChild` áp layout offset trừ parent scroll, explicit draw-time pull, rồi `child.matrix` |
| `AddressGlassView` và các call site opt-in | DONE theo host | `mapBetweenGlobals(target, glass)` dùng inverse của glass nhân target; scratch theo owner; singular giữ output trước. Giữ guard attach/window/size, layout và origin |
| `MenuGlassBackdropView` | Candidate, BLOCKED trên Honor | Dùng chung edge/helper; đọc bản sao pull từ card. Tính glass→target rồi invert lần hai đúng thứ tự cũ. Giữ pre-draw và draw-time alignment, guard validity/coverage và live fallback |
| `AnchoredChoiceMenu` | Giữ contract | Gọi `toGlobal` cho anchor geometry |
| Rail, Reader, selection, opaque/local và MenuTabs frozen | Giữ contract | Mỗi caller có target, factory opt-in và lớp sampling riêng |

Kiểm thử Robolectric với native Matrix bao gồm 160 biến đổi có xoay, scale, skew và pull, cùng hai ca singular/near-singular, hierarchy có scroll + pull theo tám hướng và trường hợp geometry đổi trong cùng lượt vẽ. Fixture source/model kiểm tra thứ tự biến đổi. Các test này kiểm tra số học và ràng buộc caller; cùng frame trên thiết bị còn phụ thuộc native draw, window và sampler. Address tái sử dụng cùng scratch; số Matrix allocation và lần invert theo source giữ nguyên. Xem kết quả thực tế và cổng cho Menu. [Verification](VERIFICATION.md) · [Candidate](docs/rendering/v4/EXPERIMENTS.md)
