# Rollback Summit V6

Baseline `bb8786504a77d3b3ce40c739f21b7b9375a3f6de`, nhánh `optimization/rendering-v6`. Tạo nhánh thử nghiệm từ V6 và revert commit tương ứng khi tái hiện lỗi.

| Commit | Nhóm | Triệu chứng dùng để cô lập |
|---|---|---|
| `a3ca382` | Scheduling BlurSync | Hold lặp, cancel/reacquire trong callback, vote hoặc invalidate lệch |
| `8501b82` | Live Affine Menu | Offset mẫu nền, singular fallback, clip hoặc attach sau rotation |
| `5b88ba3` | Backdrop MenuTabs | Snapshot opening/closing, freeze hoặc khác thời điểm capture |
| `dbca087` | Optics CPU, motion scratch và memory | Rim/gain glyph, origin handoff, seed khi IME move hoặc overlay refresh |
| `1f3c411` | Diagnostics và tham chiếu yếu cho pre-draw | Counter, timing debug hoặc cleanup giữ WebView |
| `06b7d2c` | Regression fixtures | Các test mới dựa vào API và hành vi V6 |
| `74daa7c` | Cổng compile-time cho probe | Đường đo Debug và kiểm tra code bị loại khỏi Release |

Khi gỡ Live Affine hoặc backdrop, revert cổng compile-time, diagnostics và các fixture V6 trước nếu hunk giao nhau. Sau đó revert riêng nhóm lỗi. Chạy bài test tương ứng trên cùng máy, cùng viewport và workload. Giữ issue cũ đã xác nhận ở baseline trong báo cáo để tránh quy nhầm cho một nhóm.

Với checkout từ archive, kiểm tra hoàn nguyên toàn bộ bằng `git apply --check -R Summit-Rendering-Optimization-V6.patch` rồi áp reverse patch trên cây V6 sạch. ZIP V5 gốc là bản đối chiếu để xác minh byte sau rollback.
