# Summit — Elastic Scroll Physics V1

- Dùng ElasticScrollView cho lưới MenuTabs, menu chính, PageMenu, panel submenu và hai cách hiển thị menu nhóm thẻ. Giữ nguyên sheet thẻ đã đóng.
- Giữ native fling. Chỉ dịch chuyển view con khi kéo quá biên. Khi đổi hướng, trừ quãng kéo dư trước khi cuộn tiếp. Dùng AnimationSystem.DISMISS để hồi và cho phép kéo lại giữa spring.
- Phân hướng theo touch slop, ưu tiên cuộn khi dọc bằng hoặc lớn hơn ngang trên danh sách dài. Hàng đã nhận nhấn giữ chặn parent lấy gesture. Giữ nguyên top fade, các lớp kính, backdrop và chuyển cảnh.

## Xác minh

- Gradle 9.7.0, JDK 21, SDK 37. assembleDebug thành công, testDebugUnitTest đạt 170/170, gồm 6 test vật lý. Python security-eval đạt 69/69.
- Robolectric 4.16.1, Android 16, 8/8 ca trong tools/elastic-scroll/ElasticTouchTest.java. Chạy riêng bằng JUnit 4 với các class debug của app, R.jar và AndroidX DynamicAnimation. Không thêm dependency vào app. Để chạy lại trong bản sao dự án, chép file vào app/src/test/java/com/example/webedge, thêm testImplementation("org.robolectric:robolectric:4.16.1") vào dependencies của app và chạy Gradle :app:testDebugUnitTest --tests com.example.webedge.ElasticTouchTest.
- Mô phỏng khung 300×600 và 600×260, hai biên, đổi hướng, kéo lại giữa spring, fling chạm biên và ngắt fling, nội dung ngắn, ElasticPull tám hướng, vuốt ngang và nhấn giữ. Chưa kiểm tra xoay thiết bị thật, từng menu hoàn chỉnh, thao tác swipe thực tế, pixel backdrop/top fade hay hiệu năng GPU.
