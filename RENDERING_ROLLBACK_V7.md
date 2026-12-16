# Hoàn tác V7

## Trên máy, không cần Git

Dùng Menu → Cài đặt → Rendering V7. Dừng lượt đo trước khi đổi. Chạm mục mong muốn, chọn Áp dụng rồi mở lại surface để so cùng thao tác. Các lựa chọn chỉ tồn tại trong RAM của target. Chọn lại cùng mục cũng xóa lệnh, effect thử nghiệm và buộc vẽ lại.

| Triệu chứng | Thao tác cô lập |
|---|---|
| Hình đứng, lệch nền, biến mất khi đổi trang hoặc resume | Từ D chọn C để tắt giữ lệnh, từ B chọn A |
| Blur sai sau đổi kích thước, radius, theme, clip một frame | Từ D chọn B để tắt giữ effect, từ C chọn A |
| Chỉ D có vấn đề | So B và C riêng rồi trở về A |
| Nhiễu do thu số liệu | Dừng, dùng Áp dụng và trace ngoài app. Không chạy instrumentation đồng thời |
| Mất ổn định hoặc thấy dữ liệu cũ qua biên riêng tư | Dừng thử, thoát hẳn tiến trình và về A. Không thu ảnh hoặc chia sẻ trace có nội dung cá nhân |

Nếu không vào được menu, force-stop từ cài đặt Android rồi khởi động lại. Có thể dùng `adb shell am force-stop com.example.webedge` khi đã lưu công việc. Không cần xóa dữ liệu hay đổi FLAG_SECURE. Release dùng BlurView V6 cố định. Debug A còn lớp đo. Khi cần baseline tuyệt đối, dùng ZIP V6 gốc.

## Với source ZIP

Giải nén V6 vào thư mục **mới** cạnh V7, tránh ghi chồng vì file thêm mới có thể còn lại. SHA-256 V6 là `9b2c3be0b65560fbb297aa0d0bd073facc909fb8467b8005088fcb9b19a479f2`. Build từ Summit/ bằng cùng toolchain và khóa của bạn. Khác chữ ký có thể khiến Android từ chối cập nhật, tránh gỡ bản chứa dữ liệu thật.

Để giữ Lab nhưng khóa một nhánh trong bản chẩn đoán nội bộ, sửa riêng phép gán trong `app/src/debug/java/com/example/webedge/LabTarget.kt`, hàm `select`. Dùng `mode = value and 2` để chỉ cho phép effect, `mode = value and 1` để chỉ cho phép lệnh, `mode = 0` để khóa cả hai. Khi đó lựa chọn UI có thể bị giới hạn, báo cáo ghi chế độ thực. Khôi phục `mode = value` để mở lại. Không thay đổi shader hay cờ bảo mật.

## Hoàn nguyên chính xác bằng patch

Lưu thay đổi riêng trước. Từ **bên trong Summit/** của bản V7 sạch, đặt patch ngay bên ngoài thư mục này.

~~~sh
git apply --check -R ../Summit-Rendering-Optimization-V7.patch
git apply -R ../Summit-Rendering-Optimization-V7.patch
~~~

Để áp thuận trên V6 sạch, bỏ `-R` ở cả hai lệnh. Không áp trên ZIP V7 đã tích hợp. Nếu chỉ muốn bỏ Lab và giữ tài liệu, dùng V6 sạch cho cây app/ và bỏ fixture mới `tools/rendering-v6/android/LiveBlurCommandsTest.kt` vốn phụ thuộc Debug V7. Có thể giữ trang thử và trình đọc TXT trong tools/rendering-v7/. Sau khi hoàn nguyên, dùng lại các lệnh V6 và so cùng thiết bị, cùng kịch bản và trạng thái đầu.
