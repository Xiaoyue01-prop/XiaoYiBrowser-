# Summit Android · Seabed Glass

Baseline `origin/summit-rebuild` tại thời điểm checkout là `f704116ae14826ecb5707788c752af4ee4ebe224`.

Bản thử bật trên pill địa chỉ, nút ba chấm, orb điều hướng và menu chính mở từ nút ba chấm. Shader dùng pháp tuyến của contour hiện tại để dời tọa độ lấy màu từ backdrop có sẵn. Màu tại tọa độ đó được tăng nhẹ độ bão hòa quanh toàn chu vi và giảm dần về mức gốc ở lõi. Đây là xấp xỉ hình học. Phần dựng chữ và icon vẫn dùng các lớp hiện có.

Dải bẻ lấy 16% chiều ngắn của contour và đi vào trần 22 dp với độ dốc liên tục. Trần dịch chuyển là 3,8 dp. Hai thông số này được điều khiển riêng. Tại kích thước nhỏ vẫn có giới hạn theo bề rộng dải để thứ tự tọa độ lấy mẫu được giữ đúng.

## Đối chiếu cùng backdrop

`probe.py` chạy đúng chuỗi shader trong mã Kotlin bằng Skia raster trên máy để bàn. Chạy với Python có `skia-python`, `numpy` và `Pillow`.

```sh
python tools/seabed-glass/probe.py Summit-Seabed-Glass-AB.png
```

| Bề mặt thử | Dải bẻ | Dịch chuyển cực đại |
| --- | ---: | ---: |
| Orb 36 × 36 dp | 5,76 dp | 3,00 dp |
| Pill 170 × 46 dp | 7,36 dp | 3,80 dp |
| Pill dài 290 × 46 dp | 7,36 dp | 3,80 dp |
| Menu 260 × 194 dp | 22,00 dp | 3,80 dp |

Các mẫu lõi khớp từng pixel với backdrop. Cam và xanh tăng độ bão hòa tại chỗ trên cả hai cạnh thẳng. Hai đầu bo lấy mẫu về phía trong. Trong các mẫu quanh chỗ nối cạnh thẳng với cung pill, bước thay đổi tọa độ lấy mẫu lớn nhất do khúc xạ là 0,122 px ở mật độ 2 px/dp. Quét 297 kích thước mỗi chiều bung và thu cho kết quả đối xứng, với mức tăng dải lớn nhất 0,080 dp giữa hai mẫu liền kề. Shader A cũng đã được đối chiếu với shader của baseline, cho pixel 8 bit giống nhau ở cả năm cấu hình của hình A/B.

## Đối chiếu trong Summit debug

Dùng `backdrop.html` làm trang mở trong Summit. Có thể phục vụ tệp qua HTTP cục bộ và dùng `adb reverse` để mở trên thiết bị kiểm thử. Với bản debug, đặt tag dưới đây và khởi động lại Summit mỗi lần đổi A/B.

- A dùng shader baseline qua `adb shell setprop log.tag.SummitGlassBaseline D`.
- B dùng Seabed Glass qua `adb shell setprop log.tag.SummitGlassBaseline I`.

Giữ nguyên trang và mức cuộn giữa hai lượt. Xem pill thường và pill dài có cùng chiều cao, mở orb để xem nút nhỏ, rồi chạm nút ba chấm và đóng menu để xem dải trong chuyển động.
