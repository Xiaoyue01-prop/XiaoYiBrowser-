# Summit R3 — Báo cáo audit hiệu năng (DeepSeek)

- **Ngày audit:** 2026-12-23
- **Kho mã:** `/data/data/com.termux/files/home/Summit`
- **Nhánh / HEAD:** `summit-rebuild` / `45545d5`
- **Trạng thái R2:** 9 thay đổi đang staged, chưa commit; `HEAD` chưa chứa R2. Các tệp: `PERFORMANCE-R2-vi.md`, `app/src/main/assets/edge_script.js`, `TabGridPacking.kt`, `TabSwitcherController.kt`, `HistoryBatchTest.kt`, `IsolatedStoreTest.kt`, `TabGridReuseTest.kt`, `edge-compare.cjs`, `edge-refresh.cjs`.
- **Phạm vi lần này:** chỉ đọc mã, báo cáo và probe hiện có; không sửa mã production, không build, không commit/push. Tài liệu này là tệp mới chưa được theo dõi.
- **Bằng chứng:** mọi kết luận đều được gắn nhãn **[Đã đo]**, **[Suy ra từ mã]** hoặc **[Giả thuyết]**. Không có kết quả FPS, FrameTimeline, PSS, heap sau GC hay thời gian thực thi trên thiết bị Android thật trong kho mã tính đến thời điểm audit.

---

## 1. Tóm tắt điều hành — thứ tự ưu tiên R3

| Ưu tiên | Nút thắt | Vì sao xếp hạng | Bằng chứng hiện có | Hướng R3 chính |
|---|---|---|---|---|
| **#1** | Khôi phục tab lạnh: đọc/giải mã metadata và toàn bộ preview, giải mã Keystore, decode JPEG trên main thread; giữ toàn bộ bitmap trong heap | Nằm trước frame giao diện đầu tiên; ảnh hưởng mọi lần khởi động có tab đã lưu; tác động cả độ trễ lẫn bộ nhớ | **[Suy ra từ mã]** đường thực thi đồng bộ, tuần tự; **[Giả thuyết]** độ trễ/ANR/heap trên thiết bị; tài liệu xác nhận chưa đo Android | Tách metadata khỏi preview; nạp/giải mã preview ngoài main có kiểm soát; cache khóa; lazy loading theo vùng nhìn thấy |
| **#2** | Cùng lúc mở bảng tab/chuyển tab: `web.draw(canvas)` chụp thumbnail đồng bộ trên main và dựng toàn bộ thẻ kết quả khi mở lưới | Cùng một đường tương tác chịu hai chi phí nặng; lặp lại khi chuyển tab, mở/đóng lưới, vuốt, đổi dark mode; rủi ro tăng theo số tab tới 100 | **[Đã đo]** R2 chỉ đếm đối tượng thẻ trên Robolectric (173 → 59 ở 30 tab; giữ 100 thẻ ở 100 tab); **[Giả thuyết]** frame time/GC/cấp phát ảnh trên thiết bị | Giảm số lần chụp, tránh chụp đồng bộ lặp; bàn giao bitmap an toàn; đo rồi mới virtual hóa/tái chế thẻ lưới |
| **#3** | WebView sống/giải phóng lặp lại, tải lại trang khi mở lại tab, tiêm JS trùng lặp và trích xuất bài viết cho lịch sử tìm kiếm | Giới hạn 6 WebView (2 khi low-memory) gây evict/reload; mỗi trang thường chịu nhiều lần gọi JS và một lần trích xuất DOM nặng; chi phí PSS/reload chưa biết | **[Đã đo]** R2 Chromium desktop: chuỗi burst 20,8 → 1,5 ms nhưng một lần tách khung vẫn 18,8 ms; **[Giả thuyết]** PSS/reload/jank trên WebView Android | Khử JS trùng lặp, trì hoãn/tách trích xuất khỏi main; đo PSS so với độ trễ tải lại trước khi đổi kích thước pool |

**Ngoài top 3 đáng theo dõi:** ghi `ProtectedRecords`/lịch sử đồng bộ trên main (`Store.addHistory`, `Store.flush`), khởi tạo `AdBlocker`/PSL đồng bộ lúc cold start, và chi phí GPU/blur của Seabed Glass. Các mục này được ghi chi tiết ở mục 4; chưa đủ bằng chứng để đẩy lên top 3, nhưng cần có trong trace baseline R3.

---

## 2. Ranh giới bằng chứng và những gì đã biết

### 2.1 Đã đo (host/Robolectric/Chromium)

- **Lưới tab R2:** với 30 tab và 6 lần đổi truy vấn, số đối tượng thẻ được tạo giảm **173 → 59**; với 100 tab, 100 đối tượng thẻ được giữ nguyên qua các lần lọc. Đây là số đối tượng View trên Robolectric API 36, không phải thời gian frame (`PERFORMANCE-R2-vi.md:18-31`; `tools/performance/android/TabGridReuseTest.kt:59-82`, `:129-149`).
- **R2 vẫn dựng toàn bộ thẻ khi mở lưới:** báo cáo R2 ghi rõ điều này (`PERFORMANCE-R2-vi.md:14`) và khuyến nghị đo thiết bị 10/30/100 tab trước khi tái chế (`:78`).
- **R2/Chromium cho `edge_script.js`:** chuỗi 30 lần gọi liên tiếp từ **20,8 ms xuống 1,5 ms**; nhưng một lần gọi đầy đủ khi tách 30 khung hình vẫn **18,8 ms** (`PERFORMANCE-R2-vi.md:43-50`). Đây là Chromium desktop trên trang 6.000 dòng, **không phải WebView Android**, không đo `MEDIA_JS` hay `HISTORY_EXTRACTION_SCRIPT`.
- **Chính sách copy preview R2:** benchmark host chỉ đo quyết định copy và file probe; P95 190 µs cho 100 tab, **không gồm** cấp phát Bitmap, JPEG, Android Keystore hay rendering (`docs/architecture/PERFORMANCE_AUDIT.md:5-16`).
- **Lịch sử/xóa hàng loạt R1 (host JVM):** 300 mục, ví dụ xóa lịch sử đồng bộ 23,166 ms → 0,369 ms, cấp phát 37,828 MB → 0,376 MB (`PERFORMANCE-V2.4.1-vi.md:7-13`). Đây là JVM host, không gồm đặc thù Keystore/IO Android.
- **Chưa có thiết bị/AVD:** `PERFORMANCE-R2-vi.md:57` và `PERFORMANCE-V2.4.1-vi.md:74` xác nhận chưa đo FPS, FrameTimeline, PSS, heap sau GC, WebView renderer hoặc GPU trên Android thật.

### 2.2 Nguyên tắc đọc báo cáo

- Mọi con số **ms, MB, % cải thiện** không lấy trực tiếp từ phép đo trong kho đều được ghi là **tính toán lý thuyết** hoặc **giả thuyết**.
- Các đường thực thi trong mã là **suy ra từ mã**, không đồng nghĩa đã xác nhận mức độ ảnh hưởng trên mọi thiết bị.
- Mọi thay đổi R3 phải giữ nguyên: mã gói/quyền, định dạng lưu và mã hóa (`ProtectedRecords`, `ThumbnailStorage`, `ThumbnailCipher`), cách ly tab riêng tư (không lưu/không chụp/không đưa vào lịch sử), Seabed Glass, chuyển động/hiệu ứng và các tính năng hiện có.

---

## 3. Ba nút thắt ưu tiên R3

## 3.1. Ưu tiên #1 — Khôi phục tab lạnh làm I/O, Keystore và decode JPEG trên main thread, giữ toàn bộ preview trong heap

**Mức độ ưu tiên:** #1. **Loại:** main-thread I/O + CPU + heap retention. **Độ tin cậy về đường thực thi:** cao; **mức độ ảnh hưởng định lượng:** chưa đo trên thiết bị.

### Vị trí mã

- `app/src/main/java/com/example/webedge/MainActivity.kt:1488-1501` — trong `onCreate`, sau `AdBlocker.init`, tạo `BrowserTabSession` rồi gọi `session.restore` trong `browserStartupTrace` **trước khi** WebView/UI gốc được tạo (WebView đầu tiên được tạo ở `MainActivity.kt:1603-1607`).
- `app/src/main/java/com/example/webedge/BrowserTabSession.kt:13-18` — `fun restore` gọi `persistence.restore()` đồng bộ ngay trên main.
- `app/src/main/java/com/example/webedge/TabPersistenceController.kt:18-26` — `store.pendingTabSnapshot()` hoặc `store.loadTabs()` + `store.loadTabGroups()`; sau đó `tabManager.restoreTabs(...)`.
- `app/src/main/java/com/example/webedge/Store.kt:344-370` — `loadTabs()` có `@MainThread`; đọc mảng `saved_tabs` qua `ProtectedRecords.readArray`, duyệt từng tab; `:356-358` gọi `thumbnails.load(...)` cho từng tab có `id > 0`.
- `app/src/main/java/com/example/webedge/Store.kt:372-...` — `loadTabGroups()` cũng đọc/giải mã `ProtectedRecords` trên main.
- `app/src/main/java/com/example/webedge/ProtectedRecords.kt:55-79` — `readLocked`/`read`/`readArray` đều nằm trong `synchronized(lock)`, giải mã `RecordCipher.open(key(sp), ...)` và chạy `RecordSchema.validate(...)`; `:36-48` lấy khóa qua `AdaptiveSecurity.unwrapRecordsKey` nếu cache không hợp lệ.
- `app/src/main/java/com/example/webedge/ThumbnailRepository.kt:18-37` — mỗi preview: đọc byte đã mã hóa, decode bounds (`:21-23`), tính `inSampleSize` (`:25-30`), rồi decode pixel thật với `RGB_565` (`:31-36`); giới hạn `MAX_PREVIEW_WIDTH_PX = 420`, `MAX_PREVIEW_HEIGHT_PX = 900` (`:58-61`).
- `app/src/main/java/com/example/webedge/ThumbnailStorage.kt:27-35` — đọc `AtomicFile` bằng `ThumbnailCipher.readBounded`; **mỗi lần `load` gọi `key(false)`**, tức `KeyStore.getInstance("AndroidKeyStore").load(null)` và `store.getKey(ALIAS, null)`.
- `app/src/main/java/com/example/webedge/ThumbnailStorage.kt:50-56` — ưu tiên bản versioned rồi fallback bản legacy; mỗi nhánh có thể đọc file và giải mã AES-GCM.
- `app/src/main/java/com/example/webedge/ThumbnailCipher.kt:31-40` — khởi tạo `Cipher` AES/GCM, kiểm tra AAD, `doFinal`, kiểm tra magic JPEG; `:41-50` đọc file vào bộ đệm tối đa 16 MiB.
- `app/src/main/java/com/example/webedge/TabManager.kt:302-357` — `restoreTabs` nhận danh sách đã có bitmap; `:319` cắt còn tối đa `TabSnapshot.LIMIT`; `:327-343` gán `thumbnail = item.thumbnail` vào từng `Tab`.
- `app/src/main/java/com/example/webedge/TabManager.kt:30` — `Tab.thumbnail: Bitmap?` là tham chiếu mạnh được giữ trên đối tượng tab; `:87-101` `sharePreview()` chỉ ghi `WeakReference`, không thay đổi việc tab vẫn giữ bitmap.
- `app/src/main/java/com/example/webedge/TabSnapshot.kt:10-12` — `LIMIT = 100`.

### Đường thực thi đầy đủ

`MainActivity.onCreate` → `BrowserTabSession.restore` → `TabPersistenceController.restore` → `Store.loadTabs` → `ProtectedRecords.readArray` (giải mã + validate) → vòng lặp từng tab → `ThumbnailRepository.load` → `ThumbnailStorage.load` → `ThumbnailCipher.open` (Keystore + AES/GCM) → `BitmapFactory.decodeByteArray` hai lần cho mỗi preview → `TabManager.restoreTabs` gán bitmap vào `Tab` → sau đó mới tạo WebView/UI gốc.

### Nguyên nhân gốc

1. **Không tách metadata khỏi preview:** `Store.loadTabs()` vừa giải mã/validate metadata vừa nạp và decode toàn bộ thumbnail ngay trong cùng hàm `@MainThread`, trước khi UI có frame đầu tiên.
2. **Không có hàng đợi nền hoặc phân trang:** tất cả tab được xử lý tuần tự; không có placeholder, lazy load theo thẻ hiển thị hay ưu tiên tab đang active.
3. **Lặp lại truy cập Android Keystore cho từng ảnh:** `ThumbnailStorage.key(false)` gọi `KeyStore.getInstance(...).load(null)` và `getKey` ở mỗi lần `load`, thay vì tái sử dụng khóa trong phạm vi tiến trình (vẫn phải giữ kiểm tra fail-closed khi khóa thiếu/hỏng).
4. **Decode hai lần mỗi ảnh:** đọc bounds rồi decode pixel; cộng thêm đọc file, giải mã AES-GCM và cấp phát byte array cho từng preview.
5. **Giữ toàn bộ bitmap suốt phiên:** các `Tab` thường mang `Bitmap` đã decode, kể cả thẻ không hiển thị; không có ngân sách bộ nhớ/LRU cho preview.

### Bằng chứng và ước lượng

- **[Suy ra từ mã]** Toàn bộ chuỗi trên chạy trên main thread, không có `withContext`, executor hay callback trong đường `restore → loadTabs → ThumbnailRepository.load`; `MainActivity` gọi nó trước khi tạo root/WebView.
- **[Đã đo — gián tiếp]** R1/R2 xác nhận chưa có phép đo startup/PSS/Keystore/JPEG trên Android (`PERFORMANCE-R2-vi.md:57`; `PERFORMANCE-V2.4.1-vi.md:74`; `docs/architecture/PERFORMANCE_AUDIT.md:16,25`). Benchmark copy preview R2 chỉ đo file probe và quyết định copy, loại trừ JPEG/Keystore/bitmap/rendering.
- **[Giả thuyết — ước lượng bộ nhớ lý thuyết]** Nếu 100 tab đều có preview decode tới trần `420 × 900` RGB_565 và không bị giảm bởi `inSampleSize`, bitmap danh nghĩa tối đa:
  `100 × 420 × 900 × 2 byte = 75.600.000 byte ≈ 75,6 MB`.
  Đây **không phải số đo**; giá trị thực tế phụ thuộc kích thước ảnh gốc, `inSampleSize`, số tab có preview, row stride/alignment của từng thiết bị và thời điểm GC. Ngoài bitmap còn có đệm đọc/giải mã tạm thời và `Bitmap` cũ nếu còn tham chiếu.
- **[Giả thuyết — tác động]** Startup chậm, nguy cơ jank/ANR khi Keystore hoặc decode chậm trên máy yếu; áp lực heap/GC kéo dài, đặc biệt khi có 100 tab hoặc ảnh lớn. Chưa thể gán ms hay % nếu chưa đo thiết bị.

### Tối ưu đề xuất cho R3

1. **Tách hai pha:** pha 1 chỉ đọc/validate metadata (`saved_tabs`, `tab_groups`) và dựng danh sách tab + placeholder; pha 2 nạp preview bất đồng bộ. Frame đầu tiên không chờ Keystore/JPEG decode.
2. **Chuyển đọc/giải mã/decode preview ra luồng nền có giới hạn:** một executor/Dispatcher riêng với 1–2 worker, ưu tiên tab active rồi các thẻ sắp vào vùng nhìn thấy; hủy tác vụ khi tab đóng, đổi nhóm hoặc Activity hủy; dùng token/version để tránh ghi đè preview mới bằng kết quả cũ.
3. **Lazy load theo vùng nhìn thấy hoặc theo yêu cầu của lưới tab:** chỉ decode ảnh cho thẻ sắp hiển thị; các tab còn lại giữ metadata + `thumbnailVersion` và dùng placeholder hiện có (`TabSwitcherController.kt:802-823`).
4. **Cache khóa thiết bị một lần cho mỗi tiến trình:** giữ `SecretKey` sau lần lấy đầu tiên thay vì `KeyStore.load(null)` + `getKey` cho từng preview; vẫn kiểm tra alias/tính toàn vẹn và không tự tạo khóa khi đã có ciphertext không đọc được (`ThumbnailStorage.kt:36-40`).
5. **Giữ nguyên định dạng và bảo mật:** không ghi plaintext, giữ AAD `id:version`, `AtomicFile`, schema validation, cơ chế prune sau commit metadata; không áp dụng cho tab riêng tư (hiện tab riêng tư không được lưu/khôi phục từ `Store`).
6. **Cân nhắc ngân sách bộ nhớ/LRU:** nếu đo thấy heap vẫn cao, giải phóng bitmap ngoài vùng nhìn thấy hoặc giảm kích thước decode; mọi thay đổi giải phóng phải phối hợp với tham chiếu đang hiển thị của `ImageView`/`sharePreview` để tránh recycle bitmap còn dùng.

### Rủi ro và ràng buộc cần bảo toàn

- **Tính nhất quán phiên bản:** preview nạp xong có thể lỗi thời nếu tab vừa chụp ảnh mới hoặc vừa bị prune; phải so `thumbnailVersion`/URL trước khi gán.
- **Khóa và mã hóa:** cache khóa không được che giấu lỗi khóa bị mất/không đọc được; không fallback plaintext; giữ `synchronized(lock)` cho các thao tác khóa/ghi nhạy cảm để không phá cơ chế migration/atomicity.
- **Vòng đời:** tác vụ nền phải hủy khi Activity/tab bị hủy; tránh giữ `Activity`/`View` trong callback; giữ nguyên thứ tự tab, tab active, nhóm và trạng thái chọn.
- **Riêng tư:** không đưa tab riêng tư vào metadata/preview lưu bền; tab riêng tư vẫn bắt đầu rỗng sau khi Activity khởi động lại (`TabManager.kt:301-304`).
- **Chất lượng hiển thị:** không thay đổi đột ngột tỷ lệ/độ sắc nét preview; cần placeholder ổn định để tránh nhảy chiều cao thẻ.
- **Hiệu năng ngược:** quá nhiều tác vụ decode song song có thể tranh CPU/GC; giới hạn worker và ưu tiên là bắt buộc.

### Benchmark tái lập

**Mục tiêu:** chứng minh thời gian main-thread của pha restore giảm rõ rệt và heap preview sau GC không tăng, trong khi durability/mã hóa không đổi.

1. **Chuẩn bị dữ liệu:** trên thiết bị test sạch, tạo 10/30/100 tab thường có preview riêng biệt qua đường lưu thật (AndroidKeyStore + `ThumbnailStorage` + JPEG), không dùng dữ liệu duyệt web thật hay tab riêng tư.
2. **Đo cold start:** `adb shell am force-stop com.example.webedge` trước mỗi lượt; chạy 3 warm-up + 10 cặp trước/sau xen kẽ cho từng mức 10/30/100 tab trên cùng thiết bị, WebView, tần số quét. Ghi `adb shell am start -W`, FrameTimeline frame đầu và `dumpsys meminfo com.example.webedge`.
3. **Trace chi tiết:** thêm marker R3 (chỉ trong nhánh thí nghiệm) quanh `ProtectedRecords.readArray`, `ThumbnailStorage.key`, `ThumbnailStorage.load`, `ThumbnailCipher.open`, `BitmapFactory bounds`, `BitmapFactory pixels`, `TabManager.restoreTabs`; ghi Perfetto theo `PERFETTO_CAPTURE_GUIDE.md:6-16`.
4. **Bộ nhớ/GC:** so `dumpsys meminfo` (Java Heap, Native Heap, Graphics, PSS) trước/sau khi chờ ổn định và sau GC; ghi số bitmap sống ở từng mức tab. Không kết luận từ một lần đo duy nhất.
5. **Kiểm tra hồi quy chức năng:** chạy probe durability hiện có:
   ```sh
   adb shell am instrument -w -e preview_durability 1 \
     com.example.webedge.test/com.example.webedge.SecurityInstrumentation
   ```
   `PreviewDurabilityProbe.kt:9-48` chỉ kiểm tra durability/version/AEAD với một preview nhỏ; **không** phải benchmark hiệu năng. Cần mở rộng probe/benchmark riêng cho nhiều preview nếu muốn tự động hóa số liệu.
6. **Tiêu chí R3 đề xuất (chưa phải số đã đo):** không có slice Keystore/JPEG decode đồng bộ nào chặn frame đầu; p95 thời gian restore trên main giảm đáng kể ở 100 tab; heap preview sau GC không vượt baseline ngoài ngân sách đã định; toàn bộ kiểm thử durability/riêng tư vẫn đạt.

---

## 3.2. Ưu tiên #2 — Mở bảng tab/chuyển tab: chụp thumbnail đồng bộ trên main và dựng toàn bộ thẻ lưới

**Mức độ ưu tiên:** #2. **Loại:** main-thread CPU + cấp phát bitmap + View inflation/layout + memory churn. **Độ tin cậy về đường thực thi:** cao; **mức độ ảnh hưởng định lượng:** chưa đo trên thiết bị.

### 3.2.A. Chụp thumbnail bằng `web.draw(canvas)` đồng bộ

#### Vị trí mã

- `app/src/main/java/com/example/webedge/TabManager.kt:421-431` — `saveState` lưu URL/title/readingPosition; nếu `captureContent && !tab.isPrivate && withThumbnail` thì gọi `captureThumbnail(tab, web)` (`:425-429`).
- `app/src/main/java/com/example/webedge/TabManager.kt:435-438` — `refreshThumbnail` gọi thẳng `captureThumbnail`.
- `app/src/main/java/com/example/webedge/TabManager.kt:440-460` — `captureThumbnail`:
  - `:445-447`: tính `targetWidth = 180dp × density`, `targetHeight` theo tỷ lệ WebView, cấp phát bitmap mới `Bitmap.Config.RGB_565`.
  - `:448-451`: tạo `Canvas`, tô trắng, scale và translate.
  - `:452`: **`web.draw(canvas)` ngay trên luồng gọi**.
  - `:454-456`: gán bitmap mới vào `tab.thumbnail`, cập nhật `thumbnailUrl`, `thumbnailVersion`; không recycle bitmap cũ ngay tại đây (chú thích `:453` nêu thẻ đang hiển thị có thể còn giữ bitmap trước).
- `app/src/main/java/com/example/webedge/TabManager.kt:76-101` — `publishedPreview` là `WeakReference<Bitmap>`; `releasePreview()` chỉ recycle khi bitmap không còn là preview đã publish và chưa bị recycle (`:94-100`).

#### Các đường kích hoạt đã xác nhận trong mã

- **Mở lưới tab:** `TabSwitcherController.kt:337-338` gọi `captureActiveTab()` ngay đầu `show()`; lưới sau đó mới dựng thẻ (`:1677`).
- **Chuyển tab / mở tab trước cảnh / đóng tab đang xem:** `TabOperationsController.kt:19-25` (`activateExistingTab` → `captureActiveTab()` ở `:21`), `:33-39` (`openInForeground` → `:34`), `:68-74` (`closeInternal` khi tab active → `:72`).
- **Bắt đầu vuốt chuyển tab:** `TabSwipeController.kt:192-206` gọi `tabManager.refreshThumbnail(web)` ở `:206`, trước khi WebView trượt ra ngoài (chú thích `:204-205` nêu lý do nghiệp vụ: chụp lúc trang còn hiện đủ để tránh ảnh trắng).
- **Đổi dark mode / đổi mode tab:** `MainActivity.kt:2674-2690` (`rebuildWebViewsForDarkMode` gọi `captureActiveTab()` ở `:2680`), `MainActivity.kt:2697-2714` (`switchTabMode` gọi `:2703`).
- **Rời nền / lưu trạng thái Activity:** `MainActivity.kt:3184-3186` (`onPause` → `enqueueActiveTabSave`) và `MainActivity.kt:3192-3195` (`onSaveInstanceState` → `enqueueActiveTabSave`); `TabPersistenceController.kt:40-45` mặc định `captureContent = true`, gọi `captureActiveTab` không truyền `withThumbnail` nên dùng mặc định `true` (`:35-37`), sau đó `saveState` chụp đồng bộ. Nếu hệ thống gọi cả hai callback trong cùng vòng đời, có thể chụp lặp; không khẳng định xoay màn hình luôn tái tạo vì `AndroidManifest.xml:58-64` khai báo `configChanges` và `MainActivity.kt:1318-1339` xử lý `onConfigurationChanged` tại chỗ — cần đo riêng.
- **Điểm phụ:** `MainActivity.kt:80` cũng gọi `captureActiveTab()` trong `maybeOpenHomeAfterIdle`; mọi đường đều đi qua `MainActivity.kt:2482-2488` → `TabPersistenceController.captureActiveTab` → `TabManager.saveState`.
- **Bảo vệ riêng tư hiện có:** `TabManager.kt:426` chỉ chụp thumbnail khi `!tab.isPrivate`; các đường capture phải giữ nguyên điều kiện này.

#### Nguyên nhân gốc

1. `web.draw(canvas)` là lệnh vẽ WebView đồng bộ do ứng dụng chủ động gọi, chạy trên main thread nếu `captureThumbnail` được gọi từ UI callback; nó có thể kéo theo chi phí raster/display-list phụ thuộc nội dung trang và kích thước WebView.
2. Mỗi lần chụp cấp phát bitmap mới và `Canvas`, không có pool/tái sử dụng; đường thay thế không recycle ngay bitmap cũ vì có thể còn được thẻ lưới/`publishedPreview` tham chiếu → tăng cấp phát và áp lực GC.
3. Chụp lặp ở nhiều điểm trong cùng một tương tác (ví dụ mở lưới ngay sau khi chuyển tab/mở tab; hoặc cả `onPause` và `onSaveInstanceState`; hoặc đổi dark mode gọi capture rồi tạo lại WebView), không có throttle/khử trùng theo URL/nội dung.
4. Việc chụp nằm trên đường mở lưới trước khi thẻ được dựng, nên độ trễ chụp cộng trực tiếp vào thời gian mở bảng cùng với chi phí dựng thẻ ở mục 3.2.B.

#### Bằng chứng và ước lượng

- **[Đã đo]** Chưa có phép đo `captureThumbnail`, `web.draw`, FPS, FrameTimeline hay allocation trên Android thật (`PERFORMANCE-R2-vi.md:57`); R2 không thay đổi cơ chế chụp (`PERFORMANCE-V2.4.1-vi.md:59`).
- **[Suy ra từ mã]** Mọi đường kể trên gọi `TabManager.saveState`/`refreshThumbnail` đồng bộ; riêng `TabSwitcherController.show` gọi `captureActiveTab()` trước khi dựng toàn bộ lưới.
- **[Giả thuyết — tính toán cấp phát]** Với màn hình 1080 × 2400, density 3, WebView có tỷ lệ xấp xỉ toàn màn hình:
  `targetWidth = 180 × 3 = 540`; `targetHeight ≈ 540 × 2400 / 1080 = 1200`;
  bitmap RGB_565 ≈ `540 × 1200 × 2 = 1.296.000 byte ≈ 1,30 MB` cho **mỗi lần chụp**. Đây là phép tính danh nghĩa, không phải số đo; kích thước WebView thực tế thay đổi theo thanh địa chỉ/insets/desktop mode.
- **[Giả thuyết — tác động]** Jank khi mở tab/mở lưới/vuốt trên trang nặng hoặc nhiều tab; tăng GC do bitmap tạm; nguy cơ giật khi xoay/đổi dark mode. Mức độ chưa định lượng.

#### Tối ưu đề xuất cho R3

1. **Giảm số lần chụp trước khi tối ưu cách chụp:** rà soát các đường gọi trùng; ví dụ tránh chụp lại ngay khi mở lưới nếu vừa chụp lúc rời tab, hoặc gộp `onPause`/`onSaveInstanceState` thành một lần theo phiên bản nội dung; chỉ chụp khi URL/nội dung/thumbnailVersion thực sự cần cập nhật.
2. **Đưa việc chụp ra khỏi frame nhạy cảm:** đề xuất dùng `PixelCopy` bất đồng bộ cho WebView đang hiển thị (kiểm tra khả dụng theo API/thiết bị, vùng crop chính xác, overlay/secure flag), rồi scale/encode ngoài main; nếu cần fallback `web.draw(canvas)`, chỉ chạy sau khi frame ổn định và không chạy trong cùng frame mở lưới. **Không** dời việc chụp sang sau khi WebView đã trượt ra ngoài ở luồng vuốt, vì chú thích `TabSwipeController.kt:204-205` cho biết ảnh sẽ bị trắng/thiếu; luồng vuốt cần giữ ảnh chụp trước hoặc dùng preview ổn định trước đó.
3. **Pool/tái sử dụng bitmap có kiểm soát:** dùng bitmap pool hoặc tái sử dụng vùng đệm theo kích thước; chỉ recycle khi không còn `ImageView`/`publishedPreview`/writer tham chiếu (có thể dùng ref-count hoặc bàn giao ownership), không recycle bitmap đang hiển thị.
4. **Giữ chất lượng và nghiệp vụ:** kích thước 180dp, `RGB_565`, tỷ lệ crop, nền trắng, `thumbnailVersion`/URL và cập nhật lên lưới giữ nguyên; việc nén JPEG/ghi file vẫn ở writer nền (`Store.kt:307-313` → `ThumbnailRepository.kt:40-54`).
5. **Chỉ chụp tab thường:** giữ `!tab.isPrivate`; nếu dùng PixelCopy, không để lọt nội dung màn hình khóa/private vào thumbnail lưu bền.

#### Rủi ro và ràng buộc cần bảo toàn

- **PixelCopy sai ngữ cảnh:** có thể chụp cả overlay/thanh địa chỉ hoặc ảnh đen với surface bảo vệ/private; cần crop từ tọa độ WebView trong cửa sổ và kiểm tra trên nhiều API/WebView.
- **Sai thời điểm:** trang đang tải, đang chuyển cảnh hoặc WebView đã rời khỏi vị trí → ảnh trắng/lệch; đặc biệt luồng vuốt yêu cầu chụp trước khi di chuyển.
- **Recycle bitmap còn dùng:** gây crash `Canvas: trying to use a recycled bitmap` hoặc thumbnail trắng trên thẻ; phải xử lý ownership giữa `Tab.thumbnail`, `ImageView`, `sharePreview`, writer.
- **Mất cập nhật:** throttle quá mức làm thumbnail cũ khi người dùng mở lưới; cần có cờ dirty và lần chụp bù khi trang ổn định.
- **Riêng tư:** không chụp/không lưu tab riêng tư, không chụp khi UI khóa, giữ nguyên `canCaptureTabContent` (`MainActivity.kt:2486-2488`) và các điều kiện private hiện có.
- **Chuyển động/hiệu ứng:** không làm thay đổi animation enter/exit, press scale hay thời điểm lưới phản hồi thao tác.

#### Benchmark tái lập

1. **Workload thiết bị:** trang loopback tổng hợp (một trang đơn giản, một trang dài/nhiều ảnh), 10/30/100 tab thường; không dùng dữ liệu/riêng tư thật.
2. **Kịch bản:** mỗi mức tab chạy 20 lần mở/đóng lưới, 20 lần chuyển tab, 10 lần vuốt chuyển tab, 10 lần bật/tắt dark mode, 10 lần `onPause`/`onSaveInstanceState` (dùng nút Home hoặc instrumentation; xoay thử riêng); 3 warm-up + 10 cặp trước/sau xen kẽ.
3. **Trace:** đặt marker quanh `MainActivity.captureActiveTab`, `TabManager.saveState`, `TabManager.captureThumbnail`, phần cấp phát bitmap, `web.draw` (hoặc `PixelCopy.request`) và callback hoàn tất; dùng Perfetto `tools/rendering-v4/perfetto.pbtxt` + `tools/rendering-v4/frame-summary.sql` theo `PERFETTO_CAPTURE_GUIDE.md:6-16,30-42`.
4. **Số đo cần lấy:** p50/p95/p99 thời gian main-thread cho từng slice; FrameTimeline jank% và longest frame; số lần `captureThumbnail` theo kịch bản; số bitmap cấp phát/GC; `dumpsys meminfo` trước/sau; `dumpsys gfxinfo reset` + `framestats`.
5. **Kiểm tra hồi quy chức năng:** chạy lại `TabGridReuseTest` (bảo đảm reuse/selection/private isolation) và kiểm tra thủ công thumbnail sau khi chuyển tab, vuốt, xoay, dark mode, trang lỗi/khóa màn hình.

### 3.2.B. Dựng toàn bộ thẻ lưới khi mở

#### Vị trí mã

- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:321-338` — `show()` gọi `captureActiveTab()` (`:338`), sau đó dựng container/lưới.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:1677` — gọi `renderCards()` ngay trong `show()`.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:743-755` — điều kiện tái sử dụng chỉ khi `filterChanged && !selection.active && closingIds.isEmpty() && cardViews.isNotEmpty()` (`:746`); nếu không, tháo toàn bộ cột, hủy enter, xóa `cardViews` (`:748-755`).
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:758-769` — lấy toàn bộ `tabManager.getCurrentTabs()`, duyệt và lọc theo tiêu đề/URL.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:770-872` — với mỗi tab khớp, tạo `TabCard` và dựng đầy đủ cây con: background `GradientDrawable`, preview `FrameLayout`, `ImageView`/placeholder `TextView`, nút đóng `ImageView`, tiêu đề và URL `TextView`; gán click/press listener.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:901-909` — đặt alpha 0 và `postDelayed` lịch chạy enter cho **từng thẻ**.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:911-913` — xóa thẻ stale và gọi `placeCards(allTabs)`.
- `app/src/main/java/com/example/webedge/TabSwitcherController.kt:915` — đổi truy vấn mới gọi `renderCards(filterChanged = true)` (đường được R2 tối ưu).
- `app/src/main/java/com/example/webedge/TabSnapshot.kt:10-12` — trần 100 tab thường; `TabSwitcherController.kt:759` xử lý cả trạng thái tab riêng tư.

#### Nguyên nhân gốc

1. Không có virtual hóa/lazy inflation cho lưới: mọi tab khớp đều được tạo đầy đủ View, drawable và listener trong một lượt main-thread khi mở bảng.
2. Cơ chế tái sử dụng R2 chỉ áp dụng cho thay đổi bộ lọc; lần mở đầu, đổi nhóm, đổi mode, vào/thoát chế độ chọn hoặc đóng thẻ vẫn teardown và dựng lại toàn bộ.
3. Toàn bộ thẻ được lên lịch enter animation bằng `postDelayed` ngay cả khi nằm ngoài vùng nhìn thấy, tạo thêm công việc UI/Choreographer khi cuộn/mở với danh sách lớn.
4. Kết hợp với `captureActiveTab()` ở cùng thời điểm `show()`: chi phí chụp WebView và chi phí dựng 100 thẻ cộng dồn trước khi người dùng thấy lưới ổn định.

#### Bằng chứng và ước lượng

- **[Đã đo — host/Robolectric]** R2 giảm số thẻ tạo mới khi lọc 30 tab từ **173 xuống 59** (`PERFORMANCE-R2-vi.md:20-31`); test 100 tab xác nhận giữ đủ 100 đối tượng thẻ và thứ tự qua 20 thay đổi truy vấn (`PERFORMANCE-R2-vi.md:31`; `TabGridReuseTest.kt:129-149`). Đây là số đối tượng, không phải thời gian dựng/layout/draw.
- **[Suy ra từ mã]** Lần mở đầu với 100 tab tạo 100 thẻ đầy đủ ngay trong `renderCards()`; R2 không thay đổi hành vi này (`PERFORMANCE-R2-vi.md:14`).
- **[Giả thuyết]** Chi phí inflation/layout/draw và bộ nhớ View tăng tuyến tính theo số tab khớp, cao nhất ở 100 tab; mức jank/GC thực tế chưa biết. R2 khuyến nghị đo p50/p95 ở 10/30/100 tab và PSS/số View sau 20 lần mở/đóng (`PERFORMANCE-R2-vi.md:78`).

#### Tối ưu đề xuất cho R3

1. **Chỉ virtual hóa sau khi có trace xác nhận:** đo baseline 10/30/100 tab trước; nếu phần lớn chi phí frame nằm ở `renderCards`/inflation/layout, triển khai lưới theo vùng nhìn thấy hoặc dựng theo lô nhỏ sau frame đầu.
2. **Hai pha khi mở:** dựng sheet + các thẻ trong viewport trước để phản hồi ngay; các thẻ ngoài viewport dựng dần khi cuộn/idle, tôn trọng thứ tự và cách xếp cột của `TabGridPacking`.
3. **Tái chế thẻ theo kiểu View/recycler pool:** giữ reuse key theo `tab.id`/thuộc tính hiển thị, tái sử dụng cả khi mở/đóng lưới nếu vòng đời cho phép; vẫn giữ fast-path R2 cho lọc.
4. **Trì hoãn/giới hạn enter animation cho thẻ ngoài viewport:** giữ hiệu ứng cho thẻ thực sự xuất hiện, tránh xếp lịch `postDelayed` cho toàn bộ 100 thẻ.
5. **Không thay đổi nghiệp vụ:** giữ trạng thái chọn, chế độ riêng tư, nhóm, tìm kiếm, đóng có xác nhận/undo, vị trí cuộn, chiều cao preview, hiệu ứng đóng và `dismissForRotation`; nếu cần thay đổi cấu trúc dữ liệu, tách commit khỏi thay đổi capture.

#### Rủi ro và ràng buộc cần bảo toàn

- **Sai bố cục và chiều cao:** `TabGridPacking`/`placeCards` dựa trên danh sách và chiều cao preview; virtual hóa phải tính đúng chiều cao/placeholder để tránh nhảy vị trí khi cuộn hoặc lọc.
- **Vỡ test/hành vi hiện tại:** `TabGridReuseTest` đang assert 30 thẻ/100 thẻ hiện diện ngay sau khi mở và kiểm tra tham chiếu thẻ; test cần được điều chỉnh có chủ đích nếu chuyển sang lazy, đồng thời bổ sung kiểm tra cuộn/selection/private.
- **Hiệu ứng:** enter/exit, đóng nhiều thẻ, hoàn tác và `closingIds` có thể phụ thuộc thẻ đã tồn tại; cần giữ animation mượt và không bỏ sót thẻ đang đóng.
- **Riêng tư:** preview riêng tư không được lưu bền hoặc tái sử dụng nhầm sang tab thường; giữ các test cách ly hiện có (`TabGridReuseTest.kt:106-127`).
- **Tương tác:** accessibility, thứ tự focus, keyboard/IME, vùng cuộn và thao tác kéo phải giữ nguyên.

#### Benchmark tái lập

1. **Thiết bị:** cùng quy trình release/device/WebView/tần số quét; 3 warm-up + 10 cặp trước/sau; dữ liệu giả.
2. **Workload:** 10/30/100 tab; mở lưới lần đầu, đóng/mở 20 lần, gõ nhanh truy vấn tiếng Việt, xóa 1/30/100 ký tự, đổi nhóm, vào/thoát chế độ chọn, xoay ngang/dọc.
3. **Trace:** Perfetto FrameTimeline + main thread; marker quanh `TabSwitcherController.show`, `renderCards`, `placeCards`; đếm số `TabCard` tạo mới/mỗi frame; ghi thời gian dựng từng thẻ và p95/p99 frame; `dumpsys meminfo` trước/sau 20 lần mở/đóng; kiểm tra số View còn sống bằng heap dump sau GC nếu nghi rò rỉ.
4. **Kiểm tra host/Robolectric:** chạy bộ R2 (`PERFORMANCE-R2-vi.md:62-76`) trước và sau; đặc biệt `tools/performance/android/TabGridReuseTest.kt` cho reuse, selection, private isolation và giới hạn 100 tab. Nếu thêm virtual hóa, bổ sung test cuộn tới cuối danh sách 100 tab và đối chiếu thứ tự/thẻ hiển thị.

---

## 3.3. Ưu tiên #3 — WebView pool/eviction/tải lại và công việc JS/trích xuất bài viết lặp lại

**Mức độ ưu tiên:** #3. **Loại:** bộ nhớ WebView/renderer, độ trễ tải lại, main-thread JS/callback và DOM extraction. **Độ tin cậy về đường thực thi:** cao; **mức độ ảnh hưởng định lượng:** chưa đo trên Android.

### 3.3.A. Giới hạn WebView sống, evict/reload và dựng lại toàn bộ khi đổi dark mode

#### Vị trí mã

- `app/src/main/java/com/example/webedge/UiKit.kt:71-73` — `MAX_LIVE_WEBVIEWS = 6`, `LOW_MEMORY_LIVE_WEBVIEWS = 2`.
- `app/src/main/java/com/example/webedge/MainActivity.kt:2665` — sau mỗi lần kích hoạt tab gọi `trimBackgroundTabs()`.
- `app/src/main/java/com/example/webedge/MainActivity.kt:2914-2925` — `trimBackgroundTabs(max = MAX_LIVE_WEBVIEWS)`; `onLowMemory()` gọi `trimBackgroundTabs(LOW_MEMORY_LIVE_WEBVIEWS)` (`:2923`).
- `app/src/main/java/com/example/webedge/TabManager.kt:269-276` — `staleLiveTabs(max)` gom tab thường + riêng tư có `webView != null`, loại tab active, sắp xếp theo `lastActiveAt` tăng dần và lấy phần vượt mức.
- `app/src/main/java/com/example/webedge/TabWebViewLifecycleController.kt:102-104` — `trim` gọi `evict` cho từng tab stale.
- `app/src/main/java/com/example/webedge/TabWebViewLifecycleController.kt:91-100` — `evict` lưu URL/title/favicon, xóa `tab.webView`, gọi `destroy`.
- `app/src/main/java/com/example/webedge/TabWebViewLifecycleController.kt:79-89` — `destroy`: `stopLoading`, gỡ callback, `onPause`, remove khỏi parent, `loadUrl("about:blank")`, `removeAllViews`, `destroy`.
- `app/src/main/java/com/example/webedge/TabWebViewLifecycleController.kt:18-39` — `obtain`: nếu `tab.webView == null`, tạo WebView mới, `prepareWebView`, gán chủ sở hữu, gọi `configureWebView`; lỗi cấu hình sẽ destroy và ném lại.
- `app/src/main/java/com/example/webedge/MainActivity.kt:2670-2690` — `rebuildWebViewsForDarkMode`: chụp active, gom toàn bộ WebView hiện có, gán `tab.webView = null`, gọi `activateTab(active)` (tạo/tải lại WebView active) rồi `destroy` toàn bộ WebView cũ (`:2689`).
- `app/src/main/java/com/example/webedge/MainActivity.kt:2566-2579`, `:2649-2652` — `activateTab` attach WebView; nếu URL rỗng thì tải trang mới; tab bị evict mở lại sẽ đi qua `obtain` + `load`.
- `app/src/main/java/com/example/webedge/MainActivity.kt:1603-1607` — WebView của tab đầu tiên cũng được tạo trong lúc dựng UI.

#### Nguyên nhân gốc

1. Giới hạn 6 WebView là đánh đổi có chủ đích giữa PSS và độ trễ; khi người dùng mở hơn 6 tab hoặc low-memory, tab nền bị evict hoàn toàn. Lần mở lại phải tạo WebView mới, cấu hình lại profile/client/script và tải lại trang từ URL.
2. `destroy` còn thực hiện `loadUrl("about:blank")` trước khi `destroy()`; chi phí của bước này trên WebView thật chưa được đo, có thể là công việc bổ sung trên main thread trong lúc evict.
3. `rebuildWebViewsForDarkMode` hủy **tất cả** WebView sống rồi dựng lại/tải lại tab active, thay vì chỉ xử lý tối thiểu; đây là đường nặng khi người dùng đổi dark mode với nhiều tab.
4. Chưa có số liệu thực nghiệm để chọn kích thước pool hợp lý (3/4/6) hoặc chính sách evict; `lastActiveAt` hiện là LRU theo thời gian, chưa xét RAM/trạng thái tải của tab.

#### Bằng chứng và ước lượng

- **[Suy ra từ mã]** Mỗi tab vượt giới hạn bị `destroy` và `tab.webView = null`; mở lại chắc chắn đi qua `obtain` tạo mới.
- **[Đã đo — gián tiếp]** Không có số đo PSS, số WebView/process renderer, thời gian reload hay FrameTimeline WebView Android. R2 chỉ có phép đo Chromium desktop cho `edge_script.js` (xem 3.3.B), không đo lifecycle WebView.
- **[Giả thuyết]** Với 10/30 tab, việc evict/reload làm tăng thời gian chuyển tab, mất trạng thái cuộn/JS tạm thời (chỉ còn URL/title/favicon), tăng số lần tải mạng/CPU/GC; giữ 6 WebView làm tăng PSS và số tiến trình renderer. Mức tối ưu chưa biết.

### 3.3.B. Tiêm JS trùng lặp và trích xuất bài viết cho lịch sử tìm kiếm

#### Vị trí mã

- `app/src/main/java/com/example/webedge/TabWebViewConfigurator.kt:151-180` — cấu hình WebView; `:175-180` đăng ký `MEDIA_JS`, `LONG_PRESS_JS` ở document-start và cập nhật script YouTube (`YouTubeAdBlocker.updateDocumentStart(...)`).
- `app/src/main/java/com/example/webedge/BrowserWebViewClient.kt:264-276` — `onPageCommitVisible`: gọi `AdBlocker.HIDE_CSS` (`:273`), `YouTubeAdBlocker.sync` (`:274`), `evaluateJavascript(MEDIA_JS)` (`:275`).
- `app/src/main/java/com/example/webedge/BrowserWebViewClient.kt:295-313` — `onPageFinished`: lặp lại **cùng ba việc** `AdBlocker.HIDE_CSS` (`:303`), `YouTubeAdBlocker.sync` (`:304`), `evaluateJavascript(MEDIA_JS)` (`:305`); sau đó gọi `captureEchoHistory(view)` (`:309`).
- `app/src/main/java/com/example/webedge/BrowserWebViewClient.kt:321-334` — `captureEchoHistory`: `evaluateJavascript(ReaderModeController.HISTORY_EXTRACTION_SCRIPT)` (`:326`); callback nhận chuỗi kết quả, gọi `ReaderModeController.parseHistoryText(raw, load.url)` (`:331`) rồi `host.visitHistory.indexHistoryArticle(entry, text)` (`:332`).
- `app/src/main/java/com/example/webedge/BrowserWebViewClient.kt:336-341` — điều kiện `canCapture`: chỉ tab thường đang mount/hiển thị, không phải private, không lỗi, còn khớp lượt tải và visit; tuy nhiên nội dung trả về/parse vẫn chạy trên callback của WebView cho các tab đủ điều kiện.
- `app/src/main/java/com/example/webedge/ReaderModeController.kt:1772-1854` — script trích xuất DOM cho chế độ history (chỉ áp dụng trang HTTPS, quét article/main/body, lọc junk, `innerText`, tối đa 240 đoạn/120 đoạn, tối đa 12.000 ký tự, trả JSON).
- `app/src/main/java/com/example/webedge/ReaderModeController.kt:1856-1865` — `parseHistoryText`: từ chối raw rỗng hoặc dài hơn 160.000 ký tự; `JSONTokener`, `JSONObject`, đọc mảng đoạn, nối tối đa 12.000 ký tự.
- `app/src/main/java/com/example/webedge/Store.kt:105-107` — `indexHistoryArticle` chỉ gọi `echoHistoryIndex.add`; `EchoHistoryIndex.kt:59-61` gửi thay đổi qua `Channel` (`trySend`); phần đọc/ghi file của `EchoHistoryIndex` chạy trong coroutine `Dispatchers.IO` (`EchoHistoryIndex.kt:51-53,63+`, `:153-175`). Vì vậy điểm nóng chính ở đây là **evaluateJavascript + callback parse trên phía WebView/main**, không phải phần ghi file index.

#### Nguyên nhân gốc

1. **Tiêm trùng:** `MEDIA_JS`, `HIDE_CSS`, `YouTubeAdBlocker.sync` được gọi ở cả `onPageCommitVisible` và `onPageFinished`, trong khi `MEDIA_JS`/`LONG_PRESS_JS` đã được đăng ký document-start (`TabWebViewConfigurator.kt:175-180`). Mỗi navigation có thể trả chi phí chuẩn bị/đánh giá script hai lần; `YouTubeAdBlocker.sync` và `HIDE_CSS` cũng bị lặp.
2. **Trích xuất lịch sử mặc định trên trang đủ điều kiện:** sau `onPageFinished`, ứng dụng tiêm một script quét DOM khá nặng cho mọi tab thường đủ điều kiện, rồi parse JSON trên callback; người dùng có thể chưa từng mở tính năng tìm kiếm lịch sử.
3. **Cả hai tác vụ nằm trên đường tải trang:** dù script chạy trong WebView, chi phí tiêm/đánh giá DOM, kích thước kết quả JSON và parse callback ảnh hưởng trực tiếp main thread/bộ nhớ và cạnh tranh với việc render trang.
4. **Pool/evict không có ngân sách theo PSS:** chính sách hiện tại chỉ dựa trên số lượng WebView, không dựa trên RAM thiết bị hay chi phí renderer thực tế.

#### Bằng chứng và ước lượng

- **[Đã đo — host/Chromium]** R2 cho thấy một lần gọi đầy đủ `edge_script.js` tách khung vẫn **18,8 ms**, vượt ngân sách 16,7 ms ở 60 Hz; chuỗi burst giảm còn 1,5 ms (`PERFORMANCE-R2-vi.md:43-50`). Phép đo này **không** đo `MEDIA_JS`, `HISTORY_EXTRACTION_SCRIPT`, WebView Android hay renderer; chỉ là bằng chứng cho thấy một script đơn lẻ có thể vượt ngân sách frame trên host.
- **[Suy ra từ mã]** `MEDIA_JS`, `HIDE_CSS`, `YouTubeAdBlocker.sync` bị gọi trùng ở hai callback; `captureEchoHistory` chạy sau `onPageFinished` cho tab thường đủ điều kiện và parse chuỗi tới 160.000 ký tự.
- **[Giả thuyết]** Chi phí JS/trích xuất làm tăng thời gian tải trang, jank cuộn/đọc bài dài, nhất là trang nhiều DOM và trên thiết bị yếu; evict/reload làm tăng thời gian quay lại tab cũ và PSS dao động. Chưa có số liệu PSS, số renderer, tap-to-first-frame hay jank%.

### Tối ưu đề xuất cho R3

1. **Khử gọi JS trùng lặp có kiểm chứng:** xác định script nào cần document-start, script nào cần chạy một lần sau commit, script nào cần chạy lại khi SPA đổi URL/title (đặc biệt YouTube). Tối thiểu tránh gọi lại `MEDIA_JS`/`HIDE_CSS`/`YouTubeAdBlocker.sync` ở cả hai callback nếu không có lý do trạng thái; giữ hành vi chặn quảng cáo/media/YouTube bằng test hồi quy.
2. **Trì hoãn và tách trích xuất lịch sử:** không chạy trích xuất nặng ngay sau `onPageFinished` trên trang đang hiển thị; chỉ chạy khi tab rảnh, sau khi trang ổn định, có thể bỏ qua trang quá nặng/không phải bài viết, hoặc chỉ bật khi tính năng tìm kiếm lịch sử được dùng; parse JSON ngoài main thread nếu API callback cho phép chuyển dữ liệu; hủy khi điều hướng/rời trang. Nếu giữ mặc định, giới hạn kích thước/độ dài và đo chi phí trên trang dài.
3. **Đo PSS và độ trễ trước khi đổi pool:** giữ nguyên 6/2 ở bước đầu; sau baseline, A/B có kiểm soát các mức pool (ví dụ 3/4/6) và chính sách evict; cân nhắc giữ thêm tab gần đây/active, tránh `loadUrl("about:blank")` nếu đo thấy nó tốn kém và vẫn đảm bảo giải phóng tài nguyên.
4. **Giảm chi phí rebuild dark mode:** đo trước; nếu trace xác nhận `rebuildWebViewsForDarkMode` chiếm thời gian lớn, tìm cách chỉ tái tạo WebView thật sự cần, giữ trạng thái/tab nền; không phá cách ly profile và không làm mất nội dung đang xem.
5. **Giữ nguyên bảo mật/riêng tư:** `canCapture` phải tiếp tục loại tab private, UI khóa, trang lỗi; không log URL/nội dung bài viết; không đưa dữ liệu private vào lịch sử hay index tìm kiếm.

### Rủi ro và ràng buộc cần bảo toàn

- **Mất chức năng chặn quảng cáo/media:** bỏ lần tiêm thứ hai có thể làm hỏng YouTube/iframe/SPA nếu script cần chạy sau khi DOM thay đổi; phải kiểm tra ma trận trang tĩnh, SPA, YouTube, trang có iframe.
- **Mất lịch sử tìm kiếm:** trì hoãn/bỏ trích xuất có thể làm thiếu bài trong tìm kiếm lịch sử; cần nêu rõ hành vi sản phẩm và kiểm thử tìm kiếm sau khi tải trang, xóa lịch sử, tab private.
- **Rò rỉ/riêng tư:** parse hoặc cache nội dung bài viết không được ghi log, không lưu cho tab private, không giữ chuỗi sau khi hủy; giữ `canCapture` chặt chẽ.
- **Tăng PSS hoặc giảm trải nghiệm:** tăng pool giữ nhiều renderer hơn, dễ OOM trên máy yếu; giảm pool làm chậm quay lại tab và tăng tải mạng. Phải chọn theo số đo, không theo cảm tính.
- **Vòng đời WebView:** tránh callback đến WebView đã destroy; giữ `detachCallbacks`, profile selection trước khi công khai WebView, và cách ly cookie/profile giữa tab thường/riêng tư.

### Benchmark tái lập

1. **Fixture:** server loopback cục bộ (ví dụ `adb reverse tcp:8765 tcp:8765` cùng fixture theo `tools/menu-backdrop/DEVICE-TEST.md` / `PERFETTO_CAPTURE_GUIDE.md:7`), gồm trang ngắn đơn giản và trang bài viết dài nhiều đoạn; không dùng tài khoản/URL thật.
2. **Kịch bản pool/reload:** mở 10/30 tab thường; chuyển tuần tự qua hơn 6 tab để kích hoạt evict, rồi quay lại các tab đã evict theo thứ tự; lặp 20 vòng; ghi số lần tạo/hủy WebView, thời gian từ tap đến frame đầu/`onPageFinished`, `dumpsys meminfo` (PSS từng process, kể cả tiến trình WebView renderer) sau 60 giây idle và sau GC; dùng Perfetto `tools/rendering-v4/perfetto.pbtxt` với FrameTimeline, main, RenderThread, WebView renderer.
3. **Kịch bản JS/trích xuất:** so sánh trang ngắn với trang bài viết dài, trang tĩnh với SPA/YouTube fixture; đặt marker quanh `onPageCommitVisible`, `onPageFinished`, `evaluateJavascript`/callback `captureEchoHistory`, `parseHistoryText`; đếm số lần gọi từng script (dùng test instrumentation hoặc bản build thí nghiệm, không log nội dung); đo thời gian callback trên main và thời gian JS trên renderer nếu trace hỗ trợ.
4. **Kiểm tra chức năng/riêng tư:** chạy probe ownership hiện có:
   ```sh
   adb shell am instrument -w -e tab_webview_ownership 1 \
     com.example.webedge.test/com.example.webedge.SecurityInstrumentation
   ```
   `TabWebViewOwnershipProbe.kt:20-77` kiểm tra thứ tự prepare/configure/destroy và callback ownership; chưa đo hiệu năng hay PSS. Bổ sung kiểm tra thủ công: chặn quảng cáo, YouTube, media, tìm kiếm lịch sử sau khi tải trang dài, tab private không xuất hiện trong lịch sử/index.
5. **A/B pool:** chỉ thực hiện sau baseline; so sánh 3/4/6 WebView trên cùng workload, ghi cả PSS lẫn p95 độ trễ quay lại tab/tải trang; chọn ngưỡng theo thiết bị/ngân sách bộ nhớ thay vì giả định một con số tối ưu.

---

## 4. Các phát hiện khác đã kiểm tra (ngoài top 3)

## 4.1. Ghi/đọc `ProtectedRecords` và lịch sử đồng bộ có thể chặn main thread

### Vị trí mã

- `app/src/main/java/com/example/webedge/ProtectedRecords.kt:36-48` — lấy khóa dữ liệu qua `AdaptiveSecurity.unwrapRecordsKey` nếu cache không khớp envelope; `AdaptiveSecurity.kt:77-81` gọi Keystore đồng bộ trong `synchronized(lock)`.
- `app/src/main/java/com/example/webedge/ProtectedRecords.kt:98-128` — `write` giữ `synchronized(lock)` trong suốt quá trình: kiểm tra binding, unwrap khóa, validate toàn bộ record cũ (`:110`), validate + mã hóa từng record (`:113-115`), rồi `editor.commit()` nếu `durableTabs` hoặc `editor.apply()` (`:119-126`).
- `app/src/main/java/com/example/webedge/RecordWritePolicy.kt:13-18` — `sealVerified` không chỉ mã hóa mà còn `RecordCipher.open` lại để so sánh plaintext trước khi trả ciphertext; chi phí mã hóa + giải mã xác minh nằm trên luồng gọi.
- `app/src/main/java/com/example/webedge/Store.kt:424-441` — `addHistory` chạy từ `BrowserWebViewClient.kt:295-301` (`onPageFinished`): cập nhật cache, `mutateSync` (`:435`), đặt `historyDirty`, hẹn `persistHistory` sau 2 giây (`:436-438`), `notifyEchoHistory` (`:439`).
- `app/src/main/java/com/example/webedge/Store.kt:147-160` — `mutateSync` (khi có tài khoản đồng bộ) gọi `ProtectedRecords.write` cho `sync_state_v1`, tức mã hóa + xác minh đồng bộ ngay trong callback `onPageFinished`.
- `app/src/main/java/com/example/webedge/Store.kt:186-190`, `:405-414` — `flush()` gọi `writeList("history")` → `ProtectedRecords.write`; `handler` của `Store` dùng `Looper.getMainLooper()` (`Store.kt:182-184`), nên cả timeout 2 giây lẫn `onPause` đều có thể thực hiện mã hóa/ghi trên main.
- `app/src/main/java/com/example/webedge/MainActivity.kt:3183` — `onPause` gọi `store.flush()` trực tiếp trên main.
- `app/src/main/java/com/example/webedge/Store.kt:53-59`, `:67-81`, `:288-342` — `saveTabs` chạy trên executor `tab-persist`; `durableTabs = true` dùng `commit()` (`ProtectedRecords.kt:119-123`) và ghi thumbnail/JPEG cũng trên luồng này, nên đây là chi phí writer (không phải trực tiếp main), nhưng có thể kéo dài hàng đợi snapshot.

### Nguyên nhân gốc

- `ProtectedRecords` được thiết kế fail-closed với một lock chung và xác minh seal bằng decrypt lại; mọi thao tác ghi đều validate record cũ trước khi thay thế.
- `addHistory` và `flush` được gọi từ callback WebView/lifecycle trên main; khi bật đồng bộ, `mutateSync` thêm một lần ghi mã hóa khác trong cùng callback.
- R2 tối ưu việc gom/xóa hàng loạt nhưng **chưa** chuyển các lần mã hóa/ghi lịch sử khỏi main; tài liệu cũng nêu rõ JSON, xác thực dữ liệu và Keystore vẫn có thể chặn main (`PERFORMANCE-V2.4.1-vi.md:57`; `docs/architecture/PERFORMANCE_AUDIT.md:25,29`).

### Bằng chứng và ước lượng

- **[Đã đo — host]** R1 JVM đo 300 mục xóa lịch sử đồng bộ giảm từ 23,166 ms → 0,369 ms và cấp phát 37,828 MB → 0,376 MB (`PERFORMANCE-V2.4.1-vi.md:9-13`); đây không phải phép đo Android Keystore/IO.
- **[Suy ra từ mã]** Các thao tác trên thực sự nằm trên luồng gọi; `addHistory`/`flush` có thể chạy trên main; `ProtectedRecords.write` không có chuyển luồng nội bộ.
- **[Giả thuyết]** Khi bật đồng bộ hoặc danh sách lịch sử dài, các thao tác này tạo spike p95/p99 khi tải trang, rời app hoặc xóa lịch sử; mức độ chưa đo. Vì không phải đường bắt buộc cho mọi người dùng như #1 và chưa có baseline, tạm xếp sau top 3; vẫn nên đưa vào trace R3 để quyết định.

### Tối ưu đề xuất (chỉ sau khi đo)

- Gom thay đổi lịch sử vào hàng đợi writer tuần tự (single writer) và mã hóa/validate ngoài main, trong khi vẫn cập nhật cache UI ngay; giữ thứ tự thao tác và flush/commit khi rời app.
- Tránh ghi `sync_state_v1` hai lần cho cùng một thao tác nếu có thể gộp transaction với `history` mà vẫn giữ tính nguyên tử và định dạng lưu.
- Không thay đổi `ProtectedRecords` lock/fail-closed, không ghi plaintext, không bỏ xác minh seal; giữ `durableTabs` trên writer và cơ chế chống mất dữ liệu khi tiến trình bị kill.
- Tối ưu vòng đời `echoHistoryIndex`/`EchoHistoryIndex` (đã chạy IO) chỉ sau khi tách xong phần callback parse ở #3.

### Rủi ro

- Mất hoặc ghi trùng lịch sử khi tiến trình bị kill giữa hàng đợi; đồng bộ đa tài khoản và xóa đồng thời có thể race với UI.
- Đổi thứ tự ghi `history` và `sync_state_v1` có thể phá tính nhất quán của nhật ký đồng bộ; phải giữ transaction/versioning hiện có.
- Khóa/khởi tạo Keystore phải tiếp tục fail-closed, không tự tạo khóa mới khi ciphertext đã tồn tại.

### Benchmark

- Thiết bị: bật/tắt đồng bộ, thêm 100/300 lượt truy cập, xóa 1/30/300 URL, gọi `onPause`/`flush`; ghi marker quanh `ProtectedRecords.write`, `RecordWritePolicy.sealVerified`, `unwrapRecordsKey`, `commit`/`apply`; đo main-thread p95/p99 và FrameTimeline.
- Kiểm tra không mất dữ liệu sau `am force-stop` rồi mở lại; chạy `HistoryBatchTest` (`tools/performance/android/HistoryBatchTest.kt:18-55`) để giữ hành vi gom/xóa hàng loạt và không tác động mục không chọn.

## 4.2. Khởi tạo `AdBlocker`/PSL đồng bộ lúc cold start

### Vị trí mã

- `app/src/main/java/com/example/webedge/MainActivity.kt:1488` — `browserStartupTrace("Summit filter initialization") { AdBlocker.init(this) }` chạy trong `onCreate`, trước `session.restore`.
- `app/src/main/java/com/example/webedge/AdBlocker.kt:69-86` — `init`: đọc các tệp asset danh sách domain qua `assets.open(...).bufferedReader().forEachLine`, sau đó `WebSiteIdentity.initialize(context.assets)`, gán `blockedDomains`, xóa cache.
- `docs/architecture/PERFORMANCE_AUDIT.md:23` — ghi nhận PSL loading thêm thời gian parse đồng bộ vào khởi tạo hiện có; probe JVM độc lập đo 9 lần đọc đầy đủ asset qua `PublicSuffixRules`: **545,0 ms lần đầu**, **140,5 ms trung vị** trên host chia sẻ (gồm IO, khởi tạo lớp/JIT trong khoảng đo); cần xác minh bằng cold trace Android.

### Đánh giá

- **[Đã đo — host]** Số liệu trên là host/JVM, không phải thời gian cold start Android.
- **[Suy ra từ mã]** `AdBlocker.init` chạy đồng bộ trước khi session restore và trước frame đầu; khối lượng đọc asset/parse PSL có thể là một phần chi phí startup độc lập với #1.
- **[Giả thuyết]** Trên thiết bị yếu, cold start có thể bị kéo dài thêm; chưa có trace cold start Android để tách thời gian `AdBlocker.init` khỏi `session.restore` và phần khởi tạo khác.
- **Đề xuất:** đưa `AdBlocker.init` vào trace startup R3; đo riêng thời gian đọc asset/parse; nếu chiếm tỷ trọng đáng kể, cân nhắc parse/chuẩn bị dữ liệu nền hoặc dạng nén/precomputed, nhưng phải bảo đảm chặn quảng cáo cho request đầu tiên không bị trễ và không đổi chính sách chặn. Không ráp nối mù quáng vì cần fail-safe cho quyền riêng tư/quảng cáo.

### Rủi ro

- Chuyển parse sang nền có thể khiến request quảng cáo đầu tiên lọt qua trước khi danh sách sẵn sàng; nếu chặn mù sẽ làm hỏng trang.
- Thay đổi định dạng asset/PSL cần giữ kết quả chặn tương đương với test hiện có; tránh log URL/người dùng.

## 4.3. Blur/Seabed Glass và backdrop (chưa đủ bằng chứng để xếp top 3)

### Vị trí mã đã kiểm tra

- `app/src/main/java/com/example/webedge/LiquidGlassBlurView.kt:180-236` — `updateOpticalEffect`: tạo `RuntimeShader` (AGSL refraction/Seabed), cập nhật uniform contour/gain/size/center/corner, cài `RenderEffect.createRuntimeShaderEffect` (`:222-225`), điều chỉnh blur radius.
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt:218-239` — `dispatchDraw`: nếu có `snapshot` hợp lệ và phủ đủ mẫu thì vẽ cache overscan (`canvas.drawBitmap`), ngược lại vẽ live affine sampling (`super.dispatchDraw`).
- `app/src/main/java/com/example/webedge/MenuGlassBackdropView.kt:335-439` — yêu cầu `web.postVisualStateCallback`, chờ frame commit rồi capture overscan texture bằng `HardwareRenderer`/`ImageReader`/`RenderNode`; `:365-367` và `:446` cho thấy capture chỉ xảy ra khi `activeSource` là `http://127.0.0.1:8765/summit-glass-grid.html` (`STATIC_FIXTURE`) và không có contour chuyển động.
- `docs/architecture/PERFORMANCE_AUDIT.md:24` — ghi rõ BlurSync, surface invalidation, MenuTabs reflow, khởi động và PiP vẫn cần đo thiết bị; kết quả CPU host không đo shader/GPU.

### Đánh giá

- **[Đã đo]** Chưa có FrameTimeline/RenderThread/GPU timing hay PSS trên thiết bị cho blur/glass; không có bằng chứng đây là nút thắt lớn hơn #1–#3.
- **[Suy ra từ mã]** Production dùng live affine sampling cho hầu hết trường hợp (capture overscan bị giới hạn ở fixture), còn `LiquidGlassBlurView` cài AGSL/`RenderEffect`; chi phí phụ thuộc GPU thiết bị và số lớp kính cùng lúc.
- **Đề xuất:** không tối ưu mù trước khi có trace. Trong trace R3, tách riêng lane RenderThread/GPU cho Home, mở/đóng menu, MenuTabs, morph, vuốt; nếu thấy chi phí chiếm ưu thế, mới cân nhắc giảm số lớp blur/effect hoặc cache ổn định hơn, nhưng phải giữ nguyên Seabed Glass, chất lượng thị giác và animation.

### Rủi ro

- Thay đổi shader/blur làm giảm chất lượng hoặc khác giao diện Seabed Glass; fallback không đúng có thể làm mất hiệu ứng kính.
- Tối ưu theo GPU một thiết bị có thể làm chậm thiết bị khác; cần đo đa thiết bị/đa mức RAM.

### Benchmark

- Dùng `tools/rendering-v4/perfetto.pbtxt`, `tools/rendering-v4/frame-summary.sql` và quy trình `PERFETTO_CAPTURE_GUIDE.md:6-42`; chạy `MenuBackdropProbe`/các probe glass trên thiết bị theo lệnh trong `PERFETTO_CAPTURE_GUIDE.md:30-37` (ví dụ `menu_backdrop`, `live_affine_controls`, `optical_glass`, `morph_source`).
- Đo p50/p95/p99 FrameTimeline, RenderThread/GPU time, jank% cho các workload ở `PERFETTO_CAPTURE_GUIDE.md:18-23`; tách khỏi workload #1–#3 để tránh nhiễu.

## 4.4. Các điểm đã kiểm tra nhưng chưa nâng thành nút thắt R3

- **Chụp/publish snapshot trên main:** `TabPersistenceController.scheduleSave` (`:29-33`), `submitSnapshot` (`:47-49`) và `TabManager.snapshotForPersistence` (`:281-285`) vẫn duyệt danh sách tab trên main để tạo `TabSnapshot`, nhưng R2 đã loại bỏ việc copy bitmap không cần thiết; `sharePreview` dùng `WeakReference` (`TabManager.kt:76-101`). Chi phí vòng lặp metadata tối đa 100 tab nên chưa xếp ngang #1/#2; vẫn nên có marker trong trace mở/đóng và `onPause`.
- **Ghi thumbnail/JPEG và metadata tab:** `Store.saveTabs` (`:288-342`) chạy trên `tab-persist` (`Store.kt:53-59,67-81`), không chạy trực tiếp main; rủi ro là hàng đợi writer/độ trễ commit nếu nhiều ảnh thay đổi, cần đo trong trace và không đưa lại lên main.
- **Rò rỉ bộ nhớ chưa xác nhận:** R2 đã hủy callback enter/exit và có test tham chiếu `EntryListSheet`/grid; nhưng chưa có heap dump Patch trên thiết bị sau nhiều lần mở/đóng. Không kết luận không còn rò rỉ nếu chưa có heap dump sau GC (`PERFORMANCE-R2-vi.md:57`; `PERFORMANCE-V2.4.1-vi.md:72-74`).
- **Các kiểm thử/kiểm chứng R2:** R2 đã build APK debug/test/release và đạt 250/250 ca Gradle trong dự án, 252/252 ở lượt đối chiếu, các bộ chấm layout/edge đạt; 38 bộ Python có 27 đạt/11 lỗi đã biết trên mã gốc (`PERFORMANCE-R2-vi.md:54-57`). Đây là kiểm chứng hồi quy trên host, không thay thế phép đo hiệu năng Android.

---

## 5. Khung benchmark chung và thứ tự thực hiện đề xuất

### 5.1. Nguyên tắc đo chung

- Dùng **cùng thiết bị Android thật** (khuyến nghị Android 16/API 36 trở lên, cùng phiên bản Android System WebView), cùng variant release, cùng tần số quét, cùng độ sáng/chế độ pin/nhiệt độ và cùng bộ dữ liệu giả; không so debug với release, không dùng dữ liệu duyệt web thật.
- **3 lượt warm-up + tối thiểu 10 cặp trước/sau xen kẽ** cho mỗi workload; báo cáo p50/p95/p99, jank%, longest frame, số frame, PSS và heap; không kết luận từ một lượt.
- Dùng Perfetto theo `PERFETTO_CAPTURE_GUIDE.md:6-16` với `tools/rendering-v4/perfetto.pbtxt`; đọc FrameTimeline bằng `tools/rendering-v4/frame-summary.sql`; tách riêng main, RenderThread, WebView renderer, GPU và IO.
- Không chạy screen recording hoặc `PixelCopy` instrumentation trong cùng lượt đo frame; tắt các debug counter/log ồn ào khi đo hiệu năng chính thức.
- Kiểm tra app ở cả trạng thái thường và các điều kiện biên: 0/1/10/30/100 tab, trang đơn giản/trang dài, dark/light, xoay, low-memory (`adb shell am send-trim-memory` nếu phù hợp), rời nền/quay lại; riêng tab private chỉ kiểm tra cách ly, không chụp/không ghi dữ liệu thật.
- Không log URL, tiêu đề, nội dung trang hoặc dữ liệu private ra log/trace công khai; trace có metadata process/window nên lọc trước khi chia sẻ.

### 5.2. Lệnh mẫu

```sh
# Kiểm tra môi trường
adb devices
adb shell dumpsys webviewupdate
adb shell dumpsys meminfo com.example.webedge

# Ghi/tổng hợp frame (theo PERFETTO_CAPTURE_GUIDE.md)
adb push tools/rendering-v4/perfetto.pbtxt /data/local/tmp/summit-r3.pbtxt
adb shell perfetto --txt -c /data/local/tmp/summit-r3.pbtxt \
  -o /data/misc/perfetto-traces/summit-r3.pftrace
adb pull /data/misc/perfetto-traces/summit-r3.pftrace ./summit-r3.pftrace

# Reset và lấy framestats phía app
adb shell dumpsys gfxinfo com.example.webedge reset
# ... chạy workload ...
adb shell dumpsys gfxinfo com.example.webedge framestats

# Probe hồi quy có sẵn (không phải benchmark hiệu năng)
adb shell am instrument -w -e preview_durability 1 \
  com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e tab_webview_ownership 1 \
  com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

Các lệnh build/kiểm thử host R2 tham khảo `PERFORMANCE-R2-vi.md:62-74`; không cần build lại toàn bộ chỉ để đọc báo cáo này.

### 5.3. Thứ tự triển khai R3 đề xuất

1. **Baseline đo trước:** bổ sung trace marker R3 (chỉ trong nhánh thí nghiệm) cho #1, #2A/2B, #3, lịch sử/ProtectedRecords, `AdBlocker.init`; chạy bộ workload 10/30/100 tab và WebView pool. Lưu baseline có version thiết bị/WebView.
2. **#1 trước:** tách metadata/preview, cache khóa, lazy decode; xác nhận không chặn frame đầu và heap giảm/ổn định; chạy lại durability probe.
3. **#2A rồi #2B:** trước hết giảm capture lặp và tránh chụp đồng bộ trên đường mở lưới (giữ đúng luồng vuốt); đo lại. Nếu trace cho thấy dựng thẻ vẫn chiếm phần lớn, mới triển khai virtual hóa/tái chế thẻ; giữ test lưới/riêng tư.
4. **#3A rồi #3B/#pool:** khử JS trùng lặp và trì hoãn/tách trích xuất; đo lại trước khi A/B kích thước pool WebView. Không giảm pool chỉ vì giả định PSS.
5. **Mục 4 sau khi có trace:** xử lý `ProtectedRecords`/lịch sử main, `AdBlocker.init` và blur/GPU theo mức chiếm dụng thực tế trong FrameTimeline/PSS; giữ các gate bảo mật và durability.

### 5.4. Tiêu chí nghiệm thu gợi ý cho R3

- Không còn slice đồng bộ Keystore/JPEG decode hoặc `web.draw` không kiểm soát trên frame đầu/mở lưới/chuyển tab trong trace mục tiêu.
- p95/p99 frame của các workload trọng tâm cải thiện so với baseline trên cùng thiết bị; không tăng jank ở chiều ngược lại (ví dụ lazy load gây nhảy thẻ hoặc reload WebView).
- PSS/heap sau GC ổn định sau 20 lần mở/đóng, không tăng tuyến tính; không có ANR/OOM mới trong kịch bản 100 tab.
- Toàn bộ test chức năng/riêng tư/durability hiện có đạt; không đổi hành vi lưu trữ, mã hóa, private isolation, Seabed Glass hay animation ngoài phạm vi tối ưu đã đo.

---

## 6. Danh mục tệp và bằng chứng chính

- Báo cáo R2: `PERFORMANCE-R2-vi.md` (`:14`, `:18-31`, `:43-50`, `:54-57`, `:62-78`).
- Báo cáo R1: `PERFORMANCE-V2.4.1-vi.md` (`:7-13`, `:57-60`, `:64-74`).
- Audit nền và benchmark host: `docs/architecture/PERFORMANCE_AUDIT.md` (`:5-16`, `:23-25`, `:27-29`).
- Hướng dẫn Perfetto/thiết bị: `PERFETTO_CAPTURE_GUIDE.md` (`:3`, `:6-16`, `:18-28`, `:30-42`).
- Mã chính: `app/src/main/java/com/example/webedge/MainActivity.kt`, `BrowserTabSession.kt`, `TabPersistenceController.kt`, `Store.kt`, `ProtectedRecords.kt`, `RecordWritePolicy.kt`, `ThumbnailRepository.kt`, `ThumbnailStorage.kt`, `ThumbnailCipher.kt`, `TabManager.kt`, `TabSwitcherController.kt`, `TabOperationsController.kt`, `TabSwipeController.kt`, `TabWebViewLifecycleController.kt`, `TabWebViewConfigurator.kt`, `BrowserWebViewClient.kt`, `ReaderModeController.kt`, `EchoHistoryIndex.kt`, `AdBlocker.kt`, `LiquidGlassBlurView.kt`, `MenuGlassBackdropView.kt`.
- Probe/test: `app/src/androidTest/java/com/example/webedge/PreviewDurabilityProbe.kt`, `TabWebViewOwnershipProbe.kt`, `MenuBackdropProbe.kt`; `tools/performance/android/TabGridReuseTest.kt`, `HistoryBatchTest.kt`, `IsolatedStoreTest.kt`.
