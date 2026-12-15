# Summit V4 · Parity

So với ZIP V4 đầu vào, 285/290 đường dẫn production, build và Gradle có cùng SHA-256. Năm tệp đổi là `AddressGlassView.kt`, `LiveAffineCoordinates.kt`, `AnimationSystem.kt`, `OrbGlyph.kt` và `GlassSystem.kt`. [Bảng SHA-256 V4 đầu vào/tiếp tục](docs/rendering/v4/CONTINUATION_SHA256.tsv)

| Contract | Bằng chứng host | Kiểm chứng còn mở |
|---|---|---|
| Morph contour, translation, warp, radius | `LiquidGeometry` nguyên byte so với input V4; 217.377 trường hợp so 9 float raw bits với reference V3 | Render/pixel và gesture thật |
| RGB, alpha/clamp/transpose của rolling blur | `TabBackdropBoxBlur` và `TabBackdrop` nguyên byte; 3.594 ca, 5.722.776 pixel so chính xác qua hai pass | Android Bitmap/color và HWUI |
| Affine layout/scroll/pull/child transform | Native Matrix fixture so raw bits, singular và explicit pull, thêm source/model guard | Sampler live trong cùng frame; Menu candidate cần pixel probe |
| Timeline, callbacks và replacement | Native ValueAnimator fixture so fixed timestamps, cancel/end và silent disposal; spring và physics giữ logic cũ | Vsync, gesture, animator duration scale trên máy thật |
| Tab capture/revision, freeze/handoff, private | Tệp production của MenuTabs, backdrop và session/private boundaries giữ nguyên so với V4 input | Menu rapid close, rotation, tab switch, process/app lifecycle |
| AGSL, local lens, Kính đáy biển, layered/opaque | Source shader, RenderEffect, blur, rim, tint và fallback byte-identical | Pixel, RenderThread/GPU, fallback và fusion |
| Liên tục lấy mẫu | BlurSync vẫn post theo mỗi instance; target và sampler invalidate, native refresh request và final frame theo thứ tự cũ. Chỉ chia sẻ lookup metadata | Overlap floor, stale ownership/detach, jank, idle/tải động |

SHA-256 cũng bao phủ Manifest, source WebView, AGSL, PSL, storage và toàn bộ asset production ở các đường dẫn trên. Tệp `PROTECTED_FILES_SHA256.tsv` từ ZIP cũ đối chiếu V3 → V4 ban đầu. Tolerance và ngưỡng hiện có được giữ. [Lượt kiểm thử](VERIFICATION.md) · [Checklist Honor](HONOR_REGRESSION_CHECKLIST.md)
