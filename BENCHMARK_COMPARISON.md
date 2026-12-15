# Summit V2 · So sánh benchmark

V1 `b8283a5` và V2 dùng Cloud x86-64 giới hạn 2 CPU, Temurin 21.0.13.1 và JVM host. Android build dùng cùng SDK 37, Gradle Wrapper và release ABI ARM64. Kết quả JVM, mô hình tải và kích thước artifact được ghi theo nguồn dữ liệu của chúng.

## PSL · JVM

Benchmark nạp bản text làm đáp án tham chiếu V1 và đọc index do chính build V2 sinh ra. Cold dùng năm JVM mới cho mỗi biến thể, chạy xen kẽ. Warm-up 10 lần nạp và 15 batch tra cứu. Mỗi hàng warm có 35 mẫu. Lookup dùng 10.599 host sinh từ danh sách ghim. Phần IDN canonicalize từng request của Android và HTTP/WebView renderer nằm ngoài phép đo này.

| Chỉ số | V1 | V2 |
| --- | ---: | ---: |
| Lần nạp đầu, median và khoảng 5 lần (ms) | 145,81 [121,34–184,05] | 32,88 [31,77–42,35] |
| Byte cấp phát thread gọi, lần đầu, median | 15.552.704 | 2.309.888 |
| Nạp warm P50 / P95 / P99 (µs) | 7.100 / 16.213 / 18.207 | 105 / 205 / 473 |
| Byte cấp phát thread gọi, warm, median | 8.207.672 | 322.936 |
| Lookup batch P50 / P95 / P99 (µs) | 7.092 / 9.888 / 11.013 | 2.903 / 3.314 / 3.785 |
| Byte cấp phát trên một batch, median | 16.034.056 | 680.440 |
| Throughput suy từ P50 batch (triệu lookups/s) | 1,49 | 3,65 |
| Retained heap mỗi index, median (byte ước tính JVM) | 1.009.078 | 293.904 |
| Peak heap tăng trong lần nạp warm, median (byte ước tính JVM) | 8.208.440 | 323.576 |
| PSL raw trong APK (byte trước nén) | 352.550 | 352.550 |
| Index và rules fallback theo platform (byte trước nén) | 0 | 293.823 |

`ThreadMXBean` đo byte được cấp phát trên thread gọi. Số đối tượng cấp phát và chi phí Android ART, WebView, GPU hoặc RenderThread chưa được đo. Phép đo chính xác trên Android cần chạy trên thiết bị, bao gồm trường hợp IDN được Android chấp nhận nhưng JDK build chuyển sang dữ liệu bổ sung.

### Tái lập

```sh
./gradlew :app:generatePublicSuffixIndex
kotlinc app/src/main/java/com/example/webedge/{UrlIdentity,IndexedPublicSuffixRules}.kt \
  tools/runtime-v2/PublicSuffixBenchmark.kt -include-runtime -d /tmp/summit-psl.jar
PSL=app/src/main/assets/public_suffix_list.dat
INDEX=app/build/generated/publicSuffix
java -Xms256m -Xmx256m -jar /tmp/summit-psl.jar "$PSL" "$INDEX/public_suffix_index.bin" "$INDEX/public_suffix_platform.dat"
```

Thêm `v1` hoặc `v2` làm đối số cuối để đo cold trong JVM mới. Dùng `heap-v1` hoặc `heap-v2` với `-XX:+UseSerialGC -XX:-UseTLAB -Xms256m -Xmx256m`. Năm process xen kẽ cho mỗi biến thể. Retained heap lấy chênh lệch sau GC khi giữ mười resolver đã làm nóng rồi chia cho mười. Peak heap dùng mức lớn hơn giữa heap sau nạp và tổng peak của các heap pool. Đây là xấp xỉ JVM và các pool có thể đạt peak tại thời điểm khác nhau. GC cưỡng bức chỉ dùng trong process benchmark.

## Persistence · Mô hình writer bận và đếm thao tác từ mã

`tools/thumbnail-persistence/Benchmark.kt` giữ worker 15 ms bằng latch. Publisher V1 mô hình hóa monitor dùng chung trong mã nguồn V1. Publisher V2 dùng lớp `TabSnapshotWriter` thực tế. 60 mẫu mỗi bên sau 10 warm-up. Thời gian gồm scheduling OS. Tác động JPEG/Keystore/đồng bộ lifecycle của Android cần thiết bị để đo.

| Chỉ số | V1 | V2 |
| --- | ---: | ---: |
| Submit khi writer đang giữ, P50 (µs) | 15.295,7 | 0,85 |
| P95 (µs) | 37.395,9 | 4,11 |
| P99 (µs) | 48.596,0 | 6,35 |
| Main khi JPEG/IO đang thực hiện | Cùng monitor của writer | Chỉ monitor mailbox |

| Số tab có ảnh | Copy V1 khi mọi ảnh mới hoặc writer đang bận | Copy V2 | Pixel byte cấp phát do copy V1 → V2* | Probe trên main, V1 khi mọi ảnh ổn định và writer rảnh → V2 |
| ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 0 | 518.400 → 0 | 1 → 0 |
| 10 | 10 | 0 | 5.184.000 → 0 | 10 → 0 |
| 30 | 30 | 0 | 15.552.000 → 0 | 30 → 0 |
| 100 | 100 | 0 | 51.840.000 → 0 | 100 → 0 |

\* Ước tính `360 × 720 × 2` byte/bitmap RGB_565 với mật độ 2 và tỷ lệ 1:2, không tính stride/overhead. V1 với toàn bộ ảnh ổn định cũng có thể copy 0. V2 vẫn capture bitmap theo đúng các sự kiện hiện hành và có thể giữ ảnh cũ lâu hơn tới khi writer/Activity thay thế bỏ reference. Đo bitmap peak, thời gian JPEG + IO, GC, allocation count thiết bị và frame time để xác nhận tổng chi phí.

```sh
kotlinc app/src/main/java/com/example/webedge/TabSnapshotWriter.kt \
  tools/thumbnail-persistence/Benchmark.kt -include-runtime -d /tmp/summit-mailbox.jar
java -jar /tmp/summit-mailbox.jar
```

## AdBlock · So sánh cache thử nghiệm

Mô hình host-only dùng danh sách domain và chuỗi yêu cầu cố định, 24.000 lượt mỗi batch, 35 batch sau warm-up, đo riêng single-thread và bốn worker. Cache exact-match V1 có `ConcurrentHashMap` và clear-all ở 2.000 phần tử. Các prototype thử dùng bucket cố định với tag là host gốc để collision chỉ đổi hit rate. Latency dưới đây theo µs/batch. Ví dụ với 24.000 request, P50 489 µs tương đương khoảng 49 triệu cache lookups/s trong mô hình, bên ngoài HTTP/WebView và site exception.

| Host | V1 P50 / P95 / P99 | Direct map P50 / P95 / P99 | V1 → Direct map byte thread, median |
| ---: | ---: | ---: | ---: |
| 96 | 489 / 698 / 717 | 4.612 / 4.944 / 5.039 | 56 → 236.056 |
| 2.200 | 2.001 / 4.660 / 4.784 | 1.771 / 3.995 / 7.901 | 3.109.464 → 2.121.784 |
| 6.000 | 2.429 / 4.112 / 4.791 | 2.534 / 5.265 / 6.527 | 3.392.024 → 3.029.464 |

| Host | V1 single P50, hai JVM | Hai bucket single P50, hai JVM | V1 → hai bucket byte thread, median |
| ---: | ---: | ---: | ---: |
| 96 | 660 / 701 | 733 / 712 | 56 → 56 |
| 2.200 | 2.406 / 2.641 | 1.754 / 7.646 | 3.109.464 → 1.266.312 |
| 6.000 | 3.025 / 2.155 | 2.549 / 2.409 | 3.392.024 → 2.962.392 |

Ví dụ ở 2.200 host, bốn worker có P50 lần lượt 2.149/2.309 µs trên V1 và 1.373/1.448 µs với hai bucket. Cùng phép thử, hai bucket từng đạt P95 single-thread 34.658 µs trong một process. Kết quả không đủ nhất quán để thay eviction đang phát hành. Hai prototype đã bị loại. Chênh lệch trong mã bàn giao có thể đếm trực tiếp: mỗi request bị chặn bỏ một lần lowercase/trim trùng, mỗi phản hồi bỏ một mảng byte rỗng, mỗi Edge payload có geometry hợp lệ bỏ hai `IntArray(2)`. Đường hot path thật cần kiểm tra throughput khi có Android.

## APK · Byte thực tế

| APK | V1 | V2 | Chênh lệch |
| --- | ---: | ---: | ---: |
| Debug | 97.529.734 | 97.542.029 | +12.295 |
| Release ARM64 có R8 | 23.133.682 | 23.231.413 | +97.731 (+0,42%) |
| Debug instrumentation | 192.480 | 192.480 | 0 |
| PSL asset nén thêm trong release (byte ZIP, ngoài header) | 0 | 97.454 |

## Edge · Chromium host

Bộ đánh giá đọc trực tiếp cùng JavaScript và cùng corpus ở V1/V2. APK release cũng chứa bản minify trùng SHA-256 với V1. Bốn lượt chạy riêng theo thứ tự V1, V2, V2, V1 sau khi Gradle và host suite hoàn tất.

| Phép đo (ms) | V1 lượt 1 / lượt 2 | V2 lượt 1 / lượt 2 | Ngưỡng |
| --- | ---: | ---: | ---: |
| `__edgeRun` trung bình, 6.000 node | 19,1 / 16,3 | 21,5 / 21,8 | ≤ 20 |
| Scroll frame trung bình | 15,9 / 16,4 | 17,2 / 16,0 | ≤ 18 |
| Fixed / sticky / safety | 10 / 10 / 0 lỗi ở cả hai lượt | 10 / 10 / 0 lỗi ở cả hai lượt | Giữ nguyên |

Hai lượt V2 báo FAIL ở ngưỡng `__edgeRun`. Cả bốn lượt chạy cùng byte JavaScript trong Chromium host, không gọi Kotlin hay WebView Android. Một lượt ban đầu V2 chạy cùng Gradle đạt 39,7 ms và 17,4 ms. Kết quả này ghi nhận biến động và ngưỡng chưa đạt của fixture. Frame pacing và chi phí renderer của app cần đo trên thiết bị.

## Chỉ số cần thiết bị

| Chỉ số | V1 | V2 | Trạng thái |
| --- | --- | --- | --- |
| TTID, TTFD, first navigation, main CPU time | Chưa đo | Chưa đo | BLOCKED, cần startup trace trên cùng Android/Honor. |
| APK runtime peak memory, allocation count, GC và bytes của bitmap | Chưa đo | Chưa đo | BLOCKED, cần ART/Perfetto. |
| GPU, RenderThread, frame P50/P95/P99 | Chưa đo | Chưa đo | BLOCKED, cần Honor và đủ frame trace. |
| Background wakeups, pin, năng lượng | Chưa đo | Chưa đo | BLOCKED, cần test cùng thiết bị và cấu hình. |
