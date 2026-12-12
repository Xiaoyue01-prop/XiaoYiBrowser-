# Summit · Liquid Fusion V1

Rail và nút kính lúp dùng một bề mặt kính chung trong giai đoạn hợp nhất và tách giọt. Khi đóng, nút kéo dài về phía rail, cổ giọt mở ra rồi contour thu lại và nút phình nhẹ trước khi về tròn. Khi mở, rail giãn từ nút, cổ giọt hẹp dần và nút co nhẹ khi hai bề mặt tách. Icon và vùng chạm của kính lúp vẫn do nút gốc vẽ và xử lý.

## Hình học và quang học

`LiquidContourPath` và `GlassMorphRenderer` mô tả viên kính gốc bằng hình chữ nhật bo góc, có thể biến dạng nhẹ. Cổ giọt cần contour lõm. Liquid Fusion dùng smooth minimum bậc hai của hai trường khoảng cách, một cho contour rail từ engine và một cho ellipse của kính lúp. Đường mức 0 là đường bao chung. Gradient liên tục ở chỗ trường trộn tiếp vào từng khối. Ước lượng khoảng cách bậc hai ở vùng gradient yếu giữ phản sáng tại đường bao khi hai pháp tuyến đối chiều gặp nhau trong cổ giọt.

AGSL dùng cùng trường khoảng cách và pháp tuyến để cắt bề mặt, vẽ viền, phản sáng và khúc xạ. Trong pha nối, một BlurView kích thước dock lấy nền từ BlurTarget hiện có. Hai lớp kính gốc được ẩn và tạm dừng cập nhật, còn icon vẫn ở lớp giao diện cũ. Shader dùng chung hàm thấu kính với các bề mặt Summit. RuntimeShader và dữ liệu hình học được tái sử dụng, còn RenderEffect nhận bộ uniform mới của mỗi frame theo API Android. Không có vòng lặp độc lập hay chụp bitmap riêng.

`LiquidMotionEngine` đưa contour, tiến độ và vận tốc hiện tại vào chế độ tùy chọn của rail. Lực kéo và độ rộng cổ giọt cập nhật theo khoảng cách thực giữa hai bề mặt. Đảo chiều giữ phiên spring hiện có. Spring, quỹ đạo, kích thước đích, fade icon và settle của rail giữ nguyên. Khi kết thúc, hủy, đổi layout hoặc detach, renderer trả lại hai bề mặt gốc. Khi hệ thống tắt animation, toolbar vẫn chuyển trạng thái tức thì. Thiết bị không khởi tạo được shader fusion dùng tiếp hiệu ứng rail hiện có.

## File thay đổi

| Thay đổi | File |
| --- | --- |
| Tùy chọn cho rail và truyền frame spring | `ToolbarController.kt`, `LiquidMotionEngine.kt`, `GlassMorphRenderer.kt` |
| Vật liệu và BlurView dùng chung | `GlassSystem.kt`, `LiquidGlassBlurView.kt` |
| Thêm hình học, tích hợp sampler và shader fusion | `RailFusionGeometry.kt`, `RailFusionRenderer.kt`, `RailFusionShader.kt` |
| Thêm unit test và báo cáo | `RailFusionGeometryTest.kt`, `LIQUID_FUSION_V1.md` |

## Kiểm chứng

- `assembleDebug` và `testDebugUnitTest` chạy thành công, gồm 110 unit test. Bốn test mới kiểm tra nối qua khe hở rồi tách, tính liên tục khi vận tốc đổi dấu, biên độ biến dạng và khôi phục trạng thái.
- Skia host biên dịch shader kính gốc và shader fusion. Shader kính gốc cho kết quả trùng từng pixel với bản trước trong 6 ca warp, clipping và khúc xạ nội dung. Shader fusion tạo một contour liền rồi hai contour rời ở ba chiều cao rail và hai chiều vận tốc. Mẫu bán trong suốt giữ nguyên alpha ở phần lõi chồng hình.
- Ảnh diagnostic Skia chạy chính shader trong source với hình học từ Kotlin và nền thử sáng/tối. Ảnh minh họa hình dáng từng frame. Việc tích hợp RenderEffect với HWUI, cách BlurView hòa vào trang thật, cảm giác đảo chiều và FPS vẫn cần kiểm chứng trên Android. ADB chưa thấy thiết bị kết nối.

## Checklist trên Android

- [ ] Vuốt ẩn và hiện rail trên dock Trái và Phải, ở giao diện sáng và tối. Quan sát viền cổ giọt và màu kính trên một trang có nền tương phản. Kiểm tra Orb và các icon theo đúng nhịp cũ.
- [ ] Đảo chiều ngay khi cổ bắt đầu hình thành, ngay trước khi tách và ngay sau khi tách. Lặp liên tục rồi chờ settle. Kiểm tra kính lúp vẫn bấm được và không còn contour hoặc lớp kính dư.
- [ ] Mở tìm kiếm và IME trong khi rail đang thu. Xoay máy, đổi cạnh dock, vào Reader, video toàn màn hình hoặc PiP khi animation đang chạy. Kiểm tra vị trí cuối, icon, tương tác và vùng chạm của kính lúp.
- [ ] Đặt Animator duration scale về 0 rồi thử ẩn và hiện rail. Kiểm tra trạng thái cuối tức thì. Khôi phục cài đặt sau khi thử.
- [ ] Kiểm tra MenuTabs, PageMenu, Selection Pill, Search Pill, Orb, toast, banner và dialog. Đo frame time trên máy thật nếu cần đánh giá chi phí của pass fusion.
