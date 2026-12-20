# Live Sense Worker thử nghiệm

| Đường đọc | API-Football cố định | Dữ liệu trả về |
| --- | --- | --- |
| `GET /fixtures` | `/fixtures?league=24&season=2024` | `leagueId`, `season`, `rounds`. Mỗi vòng giữ nhãn từ API và danh sách `matches` có giờ, đội, trạng thái, tỉ số và luân lưu nếu có. |
| `GET /standings` | `/standings?league=2&season=2024` | `leagueId`, `season`, `standings`. Mỗi dòng có `rank`, `team`, `played`, `goalDifference`, `points`. |
| `GET /fixtures/c1` | `/fixtures?league=2&season=2024` | `leagueId`, `season`, `rounds` có nhãn vòng gốc, `stage` và `matches` từ play-off loại trực tiếp tới chung kết. Một đội chưa xác định có giá trị `null`. |

Các đường đọc nhận URL không có query. Worker gửi Secret `FOOTBALL_API_KEY` qua header `x-apisports-key`. Cache API của Worker giữ JSON hợp lệ trong 24 giờ theo từng điểm hiện diện Cloudflare. Thiếu Secret trả `503`. Lỗi HTTP, lỗi trong JSON từ nhà cung cấp hoặc dữ liệu sai cấu trúc trả `502` và được thử lại ở lần đọc sau. Trình khách nhận `Cache-Control: no-store`.

## Chạy kiểm thử bằng dữ liệu giả

Từ thư mục `tools/live-sense-worker/`, dùng Node.js 22 trở lên.

```sh
npm ci
npm test
```

## Chạy cục bộ với API-Football

Tạo tệp `.dev.vars` trong thư mục này và điền dòng `FOOTBALL_API_KEY=<key của bạn>`. Tệp nằm trong `.gitignore`. Wrangler đọc tệp làm Secret khi chạy cục bộ.

```sh
npx wrangler dev --local
curl -fsS http://localhost:8787/fixtures
curl -fsS http://localhost:8787/standings
curl -fsS http://localhost:8787/fixtures/c1
```

Khi cấu hình Worker trên Cloudflare, thêm một biến loại **Secret** trong phần **Variables and Secrets** với tên `FOOTBALL_API_KEY`.

Android vẫn đọc `/standings` và `/fixtures` khi Worker cũ chưa hỗ trợ `/fixtures/c1`. Route mới không suy nhánh từ BXH.
