# Summit Android · Seabed Glass

Baseline `origin/summit-rebuild` tại thời điểm checkout là `f704116ae14826ecb5707788c752af4ee4ebe224`.

Bản thử bật trên pill địa chỉ, nút ba chấm, orb điều hướng và menu chính mở từ nút ba chấm. Shader dùng pháp tuyến của contour hiện tại để dời tọa độ lấy màu từ backdrop có sẵn. Màu tại tọa độ đó được tăng nhẹ độ bão hòa quanh toàn chu vi và giảm dần về mức gốc ở lõi. Đây là xấp xỉ hình học. Phần dựng chữ và icon vẫn dùng các lớp hiện có.

Dải bẻ tính từ mỗi mép vào bằng đúng 10% đường kính orb hoặc 10% cạnh ngắn thực tế của pill và menu. Trong lúc menu bung hoặc thu, phép tính dùng kích thước contour của khung hình hiện tại. Trần dịch chuyển vẫn là 3,8 dp. Hệ số an toàn trong công thức dịch chuyển vẫn áp dụng với dải hẹp.

## Đối chiếu cùng backdrop

`probe.py` chạy đúng chuỗi shader trong mã Kotlin bằng Skia raster trên máy để bàn. Chạy với Python có `skia-python`, `numpy` và `Pillow`.

```sh
python tools/seabed-glass/probe.py Summit-Seabed-Glass-AB.png
```

| Bề mặt thử | Dải bẻ mỗi mép | Dịch chuyển cực đại |
| --- | ---: | ---: |
| Orb 18 × 18 dp | 1,80 dp | 0,94 dp |
| Orb 36 × 36 dp | 3,60 dp | 1,87 dp |
| Pill 170 × 46 dp | 4,60 dp | 2,39 dp |
| Pill dài 290 × 46 dp | 4,60 dp | 2,39 dp |
| Menu 260 × 194 dp | 19,40 dp | 3,80 dp |
| Menu 320 × 280 dp hoặc 280 × 320 dp | 28,00 dp | 3,80 dp |

Trên Skia, các mẫu lõi khớp từng pixel với backdrop. Cam và xanh tăng độ bão hòa tại chỗ trên cả hai cạnh thẳng, và hai đầu bo lấy mẫu về phía trong. Với menu cạnh ngắn 280 dp, shader vẫn dịch chuyển mẫu gần mép trong của dải 28 dp và giữ nguyên mẫu ở lõi. Phép quét 469 kích thước mỗi chiều bung và thu khớp tỷ lệ 10% tại mọi mẫu. Shader A cho kết quả 8 bit giống bản trước ở cả năm cấu hình đối chiếu.

## Đối chiếu trong Summit debug

Dùng `backdrop.html` làm trang mở trong Summit. Có thể phục vụ tệp qua HTTP cục bộ và dùng `adb reverse` để mở trên thiết bị kiểm thử. Với bản debug, đặt tag dưới đây và khởi động lại Summit mỗi lần đổi A/B.

- A dùng shader baseline qua `adb shell setprop log.tag.SummitGlassBaseline D`.
- B dùng Seabed Glass qua `adb shell setprop log.tag.SummitGlassBaseline I`.

Giữ nguyên trang và mức cuộn giữa hai lượt. Xem pill thường và pill dài có cùng chiều cao, mở orb để xem nút nhỏ, rồi chạm nút ba chấm và đóng menu để xem dải trong chuyển động.
