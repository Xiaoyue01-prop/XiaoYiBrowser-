# Summit — Liquid Segmented Control V2

Dựa trên Privacy Dashboard V2, bao gồm Elastic Scroll Physics V1.

- Viên kính giữ độ nở ngang 1,2 lần ô và cao 1,2 lần thanh. Phần tràn được vẽ trên overlay của cửa sổ theo ma trận của thanh. Backdrop vẫn ở vị trí cũ.
- Vị trí theo ngón tay, độ giãn và độ cong theo vận tốc có dấu. Dùng lại LiquidGeometry, LiquidContourPath và spring của AnimationSystem.
- Viền, nền và mặt nạ màu của chữ cùng icon dùng chung đường bao. Chỉ xác nhận lựa chọn khi thả. Xử lý hủy, chạm lại và trường hợp ứng dụng từ chối chuyển mục.
- Giữ kích thước nghỉ và màu của từng màn hình. Không thay đổi Glass Engine, top fade, MenuTabs hay logic lưu quyền.

## Kiểm thử

Chạy `:app:testDebugUnitTest`, `:app:assembleDebug`, `bash security-eval/run.sh` và `python3 -B -m unittest discover -s security-eval -p '*Test.py'`.

Các bài UI trong `tools/segmented-control` và `tools/privacy-dashboard` chạy bằng JUnit 4, Robolectric 4.16.1, Android SDK 36 với classpath debug của app. Bộ UI tách khỏi unit test Gradle. Bitmap chỉ dùng trong bài kiểm tra pixel. Cần xác nhận thêm độ mượt, BlurView và compositing GPU trên thiết bị thật.
