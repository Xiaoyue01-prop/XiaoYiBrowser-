# Summit V3 · Lát triển khai

1. Xác minh V2.1, build/test độc lập và lưu hash engine/storage. Nếu patch có lỗi, sửa nhỏ trước khi làm lát phụ thuộc.
2. Khóa contract cho startup one-shot, deferred link, transition tab và menu state bằng JUnit logic với fake/mốc sự kiện. Giữ các probe thiết bị sẵn có.
3. Rút trạng thái callback startup/deferred open theo owner. Tách các kiểm tra lớp lifecycle khỏi logic Android, giữ thứ tự cửa sổ, auth và recovery.
4. Củng cố selection của TabManager và ownership khi giao giữa tab operations, Activity và WebView. Tách adapter settings/history theo bề mặt WebView. Thu nhỏ quyền host Toolbar và Menu theo use case, giữ mặt layout và lifecycle ở UI.
5. Tách pure menu list state và quy tắc lựa chọn đã được test. Giữ renderer, Smart Reach, hình học, mẫu và timing. Phân lớp cho các việc phải có thiết bị như rotate giữa morph và kill/restore.
6. Build từng lát khả dụng. Chạy full build/host sau cùng, kiểm tra hash, đi qua lỗi V2.1 và so dependency bằng cùng phương pháp. Đóng gói source và xác nhận replay patch trên tree sạch.
