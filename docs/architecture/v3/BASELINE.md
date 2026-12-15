# Summit V3 · Baseline

Mã tham chiếu là `962639c0430d73bb9aebfc7b65d5c31ef19c8c2b` của repo `Xiaoyue01-prop/XiaoYiBrowser-`, đọc từ ref GitHub `refs/heads/summit-rebuild`. Commit này có parent `12b24b2`. So sánh **cây nguồn** với Runtime V2 local `c5c0b8274bb9948d4aca9a609cc7899dc66ade30` cho thấy đúng 18 tệp thay đổi, tập trung ở persistence hardening, probe, fixture và tài liệu. GitHub đóng gói hai giai đoạn trong một commit. Chọn commit có sẵn này làm baseline thật, dùng worktree riêng trên nhánh local `refactor/architecture-decoupling-v3`.

`PERSISTENCE_HARDENING_V2_1.md` xác định các dấu hiệu kiểm tra trong mã: preview có version và AAD, đường đọc TH1, commit cặp tabs/groups ở writer và xác nhận trước prune, retry giới hạn, snapshot lỗi chưa được xác nhận vẫn có thể phục hồi trong cùng process. Cây V2 local và những commit V1/V2 được bảo toàn. [Runtime V2.1](../../../PERSISTENCE_HARDENING_V2_1.md)

## Đếm trước sửa

| Thành phần | Dòng | `lateinit` | `isInitialized` | Khai báo `var` cấp class theo mẫu |
| --- | ---: | ---: | ---: | ---: |
| MainActivity | 3.166 | 23 | 155 | 69 |
| BiometricBrowserActivity | 746 | 0 | 0 | 35 |
| TabSwitcherController | 1.892 | — | — | — |
| Store | 497 | 0 | 0 | 17 |

Các con số `lateinit`/`isInitialized` đếm token trong mã, gồm cả guard trên lazy delegate. `var` theo indentation đầu class, không bao gồm mọi state nằm trong delegate, collection hoặc object lồng. Xem số cạnh/type và chu trình ở dependency map. Có build và kiểm thử riêng trên V2.1 với Wrapper 9.7.0, AGP/Kotlin của dự án, JDK 21 và SDK 37. [Kết quả thực thi](../../../VERIFICATION.md)
