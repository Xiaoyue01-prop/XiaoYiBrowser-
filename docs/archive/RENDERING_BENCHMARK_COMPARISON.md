# Summit V4 · Before/After

## Benchmark đã có trong ZIP V4 (V3 → V4 ban đầu)

Host: Linux container, OpenJDK 21.0.12.1, Kotlin CLI, JVM HotSpot; các lượt host đồng thời gây nhiễu. Raw logs in `docs/rendering/v4/geometry.log` and `backdrop.log`. Baseline geometry source exact apart from renamed object in test fixture; backdrop reference translates Android Color integer operations into shifts/OR, not Android rendering. These historical measurements do not represent APK, UI frame time, ART allocation, GPU, battery or Honor behavior.

| Host metric | V3 | V4 | Notes |
|---|---:|---:|---|
| Morph frame allocation | 144 B/call | 112 B/call | ThreadMXBean; 32 B/call lower (-22.2%), each measured round |
| Morph arithmetic median | 63.68 ns | 50.67 ns | 8 alternating rounds × 200k calls per variant after warm-up; range 52.55–136.08 vs 49.30–83.85 ns; noisy |
| Box blur r=1 | 1.235 ms | 1.034 ms | 256², two passes |
| r=2 | 2.482 ms | 1.137 ms | same |
| r=3 | 3.929 ms | 1.385 ms | same |
| r=4 | 6.073 ms | 3.074 ms | same |
| r=5 | 5.005 ms | 1.419 ms | same |
| r=6 | 5.068 ms | 1.257 ms | same |

Box blur: 6 alternating rounds × 30 two-pass calls per radius/variant, preallocated buffers, same random seeded input and checksum. No allocation reduction claimed. r=1 timings overlap (V3 1.041–1.476 ms, V4 0.750–1.153 ms); radius ≥2 favors V4 in these rounds, with host load variability. Algorithm reduces kernel reads for width W from W*(2r+1) to (2r+1)+2*(W-1) per row; output unchanged. r=6 at width 256: 3328 → 523 reads per row (not a CPU/GPU time estimate). No change in bitmap count, size, radii, snapshot count or ownership.


## V4 đầu vào → V4 tiếp tục

| Mục | Before | After |
|---|---|---|
| `LiquidGeometry` và rolling blur | Tối ưu đã đo ở bảng trên | Cùng byte, cùng thuật toán và số buffer; dùng số đo sẵn có của ZIP |
| Address affine | Một invert của destination, một setConcat, owner scratch | Cùng các phép toán và scratch, kiểm thử native Matrix |
| Glass tone và Orb | Native ValueAnimator; Orb có hai đường gỡ listener rồi cancel | Cùng ValueAnimator, easing và callback qua factory; native-host parity |
| Framework field BlurSync | Một lookup lazy trên mỗi instance được boost | Một lookup lazy trong mỗi process đã dùng BlurSync; 7 vị trí tạo instance theo source |
| Per-target invalidate, sampler draw, RenderEffect và AGSL | Theo từng owner/surface | Giữ hành vi mặc định. Patch counters để đo riêng fixture |
| Thời gian P50/P95/P99, jank, GPU, pin, Android allocation/GC | BLOCKED, thiếu thiết bị | BLOCKED, thiếu thiết bị |

Kích thước APK từ lượt build đã có nằm trong Verification nếu build tương ứng kết thúc. Chi phí reflection là phân tích số thao tác theo source, chưa có runtime trace. Các ngưỡng timing Chromium của hồi quy JS được báo riêng với kết quả chức năng. [Verification](VERIFICATION.md) · [Capture guide](PERFETTO_CAPTURE_GUIDE.md)
