# Thử V7 trên Honor Magic 7 Pro

Dùng **Debug từ Summit-Rendering-Optimization-V7-source.zip**. Cả bốn chế độ có trong một APK. Release luôn đi đường V6. Android 17 / MagicOS 11 là cấu hình được báo trước đây. Ghi lại phiên bản thực tế. Dùng hồ sơ giả, cùng WebView, độ sáng, pin, chế độ nguồn, mức nhiệt, dữ liệu, hướng màn hình và Hz thực tế. Giữ FLAG_SECURE. Nếu chữ ký khác, dùng hồ sơ hoặc máy thử riêng để bảo toàn dữ liệu.

## Trên điện thoại

1. Mở **Menu → Cài đặt → Rendering V7**. Chạm A (V6), B (giữ lệnh), C (giữ blur effect) hoặc D (cả hai). Chạm lựa chọn có hiệu lực ngay, kể cả chọn lại cùng mục để xóa node thử nghiệm. **Áp dụng** đóng menu để thử không đo. A cũng giải phóng node. Khởi động tiến trình mới luôn về A.
2. Chạy nóng ba lần riêng, đưa giao diện về cùng tab, vị trí cuộn và trạng thái nghỉ. Vào lại Lab, **Đo 20 giây**, menu đóng, đợi 3 giây rồi thử. Mỗi lần đo tạo lại bộ đếm. Để đo ổn định, giữ lựa chọn sau warm-up. Để đo khởi tạo, chọn lại chế độ và dùng trace từ trước khi mở surface lần đầu. Mẫu đầu của Lab có thể đến sau khởi tạo.
3. Chờ tự dừng hoặc vào lại Lab → **Dừng** (có chi phí mở menu). Mở **Kết quả → Xuất TXT**, chọn ứng dụng lưu văn bản trong bảng chia sẻ Android. Báo cáo gần nhất ở RAM bị thay khi lượt tiếp theo kết thúc, mất khi target bị tháo. Không có ảnh hay định danh tab. Đo background/resume trong cùng lượt 20 giây. Nếu Activity bị hủy, dùng trace ngoài app.
4. Với mỗi kịch bản, so A/B, A/C và A/D riêng. Tối thiểu ba cặp cho mỗi so sánh, ví dụ A1 B1 B2 A2 A3 B3. Giữa lượt, chọn lại chế độ, lặp warm-up, chờ nhiệt độ trở về cùng dải. Đừng xóa dữ liệu trình duyệt. Đối chiếu A với Debug V6 sạch cùng chữ ký, đặc biệt khi callback đo hoặc kiểm tra owner gây nhiễu.

## Ba thao tác đầu

- Home ở cả hai bên. Kéo theo tám hướng, thả chậm và nhanh, chạm lại khi spring đang nảy. Nhìn viền, bóng, độ bám và nền sát cạnh.
- Mở/đóng PageMenu liên tiếp trên lưới, đổi submenu cao/thấp khi resize. Theo dõi giao điểm lưới qua kính, rim kép, clip, lóe hoặc mất effect một frame.
- Trên nền động, đổi bên Smart Reach liên tục qua fusion rail/nút tìm kiếm và Reader. Xoay ngang trái, ngang phải rồi về dọc. Kiểm tra nền vẫn chạy, cả khi không cuộn.

## Hoàn tất ma trận

- Trong kịch bản Menu, thêm segmented control, sheet kính, header cục bộ và sheet đặc. So nhãn theo từng tint, vùng nhô, bóng và màu sáng/tối.
- Mở MenuTabs, chuyển tab rồi đóng trước khi WebView sẵn sàng. Đổi giữa tab thường và riêng tư giả với hai mẫu khác nhau. Kiểm tra freeze, hiển thị nền cũ, đổi chế độ và khóa màn hình. Dừng thử nghiệm nếu có lộ nền.
- Chạy CSS, canvas, video lúc đứng và cuộn. Kiểm tra Selection, Search Pill, Smart Action, neo khi IME đổi, clip PillClip và vị trí lúc hủy/đảo chiều.
- Đổi tone, background/resume, detach/attach, nhiều chuyển động cùng lúc, rồi idle Home và trang tĩnh. Tách trang động khỏi idle. So BLUR_CALLBACK và BLUR_INVALIDATE sau settle.
- So cùng geometry, hướng, theme và trạng thái đầu/giữa/cuối. So lưới tĩnh trực tiếp trên máy. Chỉ dùng probe ảnh với fixture giả được phép. Không tắt bảo vệ cửa sổ để lấy ảnh.

## Máy tính và ADB

Từ Summit/ với JDK 21, SDK 37 và Node. Debug, Release có cùng package. Không cài đè lên hồ sơ chính nếu chưa có bản sao an toàn.

~~~sh
./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
adb devices -l
adb shell dumpsys webviewupdate
adb shell dumpsys display
adb shell dumpsys thermalservice
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb shell setprop log.tag.SummitGlassLegacy INFO
adb shell setprop log.tag.SummitGlassOverscan INFO
adb reverse tcp:8765 tcp:8765
python3 -m http.server 8765 --bind 127.0.0.1 --directory tools/rendering-v7
~~~

Mở http://127.0.0.1:8765/fixture.html?grid và chọn Lưới, Sọc hoặc Động → Bật video mẫu. Video lấy từ canvas tổng hợp. Kiểm tra riêng video giải mã phần cứng bằng clip thử cục bộ có sẵn trên máy. Nếu stream không chạy, đánh dấu thiếu dữ liệu. Không dùng nội dung cá nhân.

Chạy instrumentation riêng, khi Lab đã dừng. Probe V6 dùng target fixture riêng để kiểm tra hồi quy. Probe v7_pixels dùng Activity trống và họa tiết tổng hợp, kiểm tra cả vùng card 260×232 px trước và sau đổi nền, rồi quay về A. Kỳ vọng v7_pixels=PASS, sai lệch tối đa 2 đơn vị mỗi kênh RGB, hit đúng nhóm và không rơi về V6 khi thử B/C/D. Đây là ngưỡng bắt lỗi của fixture. Vẫn cần so bằng mắt và thử trong MainActivity với tab thật của hồ sơ giả.

~~~sh
runner=com.example.webedge.test/com.example.webedge.SecurityInstrumentation
for probe in v7_pixels menu_backdrop optical_glass morph_source live_capsule; do
  adb shell am instrument -w -e "$probe" 1 -e v6_render_counters 1 "$runner"
done
adb shell am instrument -w -e live_affine_controls layered -e v6_render_counters 1 "$runner"
~~~

Với timing chính, chọn chế độ và **Áp dụng**, để Lab tắt đo. Đặt tên trace riêng theo kịch bản, Hz và lượt.

~~~sh
run=home-A1
adb shell perfetto --query
adb push tools/rendering-v4/perfetto.pbtxt /data/local/tmp/summit-v7.pbtxt
adb shell perfetto --txt -c /data/local/tmp/summit-v7.pbtxt -o /data/misc/perfetto-traces/$run.pftrace
adb pull /data/misc/perfetto-traces/$run.pftrace
trace_processor_shell -q tools/rendering-v4/frame-summary.sql "$run.pftrace"
adb shell dumpsys meminfo com.example.webedge
python3 tools/rendering-v7/pairs.py A1.txt B1.txt B2.txt A2.txt A3.txt B3.txt
~~~

## Đọc kết quả

- TXT ghi số frame và ns. Chia 1.000.000 để ra ms. So median, min–max và chênh lệch từng cặp. Trị số âm của delta thời gian là nhanh hơn. Nếu drop callback, overflow, thiếu frame hay khác thời lượng đáng kể, chạy lại. Nếu thiếu GPU, ghi N/A.
- Kiểm tra RECORD_HIT và EFFECT_HIT đúng nhóm, FALLBACK_* và V6_ALIGNED_BLUR. Nếu mọi mẫu đều fallback hoặc không có hit, lượt đó chưa chứng minh lợi ích. BROWSER_AREA và ALIGNED_AREA là px logic tích lũy. [Chi tiết đo](RENDERING_BENCHMARK_V6_VS_V7.md)
- FrameTimeline cho jank và deadline của compositor. Xem track main, RenderThread, GPU nếu driver cấp, mode panel và expected/actual. Chỉ ghi input-to-presentation khi nối được event với frame phản hồi và lúc trình bày, hoặc dùng camera tốc độ cao trên fixture. Đo peak PSS/graphics bằng cách lấy nhiều mẫu meminfo trong lượt riêng. Ghi lỗi kèm chế độ, bước tái hiện, hướng, số lượt và đặc điểm quan sát.
