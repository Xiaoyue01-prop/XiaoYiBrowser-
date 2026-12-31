# Rollback Summit V5

Baseline local `f71384ac6bcf17dd29a2597c5288d87ef2a69c62`, nhánh `optimization/rendering-v5`. Dùng checkout thử nghiệm riêng hoặc một nhánh cạnh nhánh đang kiểm thử. Giữ bản release/debug đầu vào và output trace để đối chứng. Các commit chỉ thay source và test, nên rollback không đòi đổi định dạng dữ liệu ứng dụng.

| Commit | Nhóm | Dấu hiệu để cô lập |
|---|---|---|
| `73d8bdd` | Lease theo View cho BlurSync, spring, morph và Reader | HIGH/DEFAULT vote bất ngờ khi các owner trùng nhau, hạ vote muộn sau detach |
| `69c98f6` | Gộp callback BlurSync và cleanup | Mất frame đầu/cuối, sampler chậm, callback còn sau cancel, jank ở cùng target |
| `c4100a3` | Một lượt tìm ancestor Live Affine | Offset sau pull, nested hierarchy, rotation hoặc sai mapping khi reattach |
| `fdf7b25` | Native ObjectAnimator rotation loop | Thay đổi góc, tốc độ hoặc reset của spinner |
| `ccba690` | Uniform cố định, bỏ clear effect lặp, bỏ list tạm | Khác pixel ở content refraction hoặc lỗi fusion re-entry |
| `2995dfc` | Native-host regression fixtures và tích hợp opt-in | Phụ thuộc API V5 của lease, scheduler và rotation loop |
| `3bb4db4` | Thêm P90/deadline vào SQL | Chỉ thay output của harness trace |

Ví dụ cô lập optics trên một nhánh mới bằng `git revert ccba690`. Muốn gỡ lease, frame coordinator hoặc rotation mà vẫn chạy opt-in fixtures, đưa fixtures về baseline trước bằng `git revert 2995dfc`, hoặc chỉnh riêng fixture phụ thuộc lát đã gỡ. Test nested Matrix có thể chạy với cả hai phát triển affine và baseline. Nếu cần gỡ nhiều lát, revert theo thứ tự commit mới đến cũ để giảm xung đột.

Với checkout dựng từ ZIP, khôi phục toàn bộ bằng ZIP V4.1.2 PillClip gốc hoặc chạy `git apply --check -R /path/to/Summit-Rendering-Optimization-V5.patch` rồi `git apply -R /path/to/Summit-Rendering-Optimization-V5.patch` trên cây V5 sạch. Sau rollback, dùng cùng lệnh build và cùng workload trong [hướng dẫn thiết bị](RENDERING_DEVICE_TEST_V5.md). Giữ bí mật ký riêng trong môi trường build.
