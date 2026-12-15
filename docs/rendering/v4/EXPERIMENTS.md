# Summit V4 · Patch thử nghiệm trên thiết bị

Mỗi patch áp độc lập lên source V4 tiếp tục đã bàn giao. Chạy `git apply --check <patch>` trên checkout thử nghiệm riêng rồi áp. Build Debug và APK instrumentation của đúng checkout. Rollback bằng revert commit thử nghiệm, hoặc `git apply -R <patch>` nếu chưa commit và cây sạch. Frame-Coordination và Optics có thể chồng hunk với Rendering-Measurements; dùng ba-way apply hoặc cherry-pick đã resolve khi cần đo một biến thể kết hợp. So sánh từng biến thể với một control có cùng bộ đếm. Source mặc định giữ các patch này bên ngoài.

| Patch | Phạm vi thực thi | Cổng nghiệm thu trên Honor |
|---|---|---|
| `Unified-Live-Affine-candidate.patch` | Menu dùng chung phép ghép edge và mapping. Explicit pull vẫn lấy từ card; giữ hai inversion và thời điểm pre-draw/dispatchDraw. | Pixel của `menu_backdrop`, control/layered, ancestor cuộn, đổi pull giữa pre-draw và draw, orientation/reattach, CSS/video/canvas dưới kính và fallback |
| `Unified-Motion-candidate.patch` | SheetChoiceNavigation dùng native timeline factory; giữ 300 ms, PathInterpolator và callback; thêm một native-host test cho đường forward/reverse của Sheet. | Source/destination visibility, Back/close nhanh, mở lại, disable animation scale và recreation |
| `Frame-Coordination-candidate.patch` | Weak Window map và owner token thuần. Floor lấy max các hold, trả 0 khi hold cuối kết thúc. Giữ category của View, callback và lệnh invalidate. | Hai scope trùng thời điểm trên cùng Window, hai Window độc lập, kết thúc cùng frame, detach/rotation, WebView động/60 Hz video, idle và power |
| `Optics-candidate.patch` | Khởi tạo ba uniform bất biến `density`, `contentPass`, `contentScale` một lần mỗi shader refraction, mỗi View một shader. Giữ dynamic uniforms, effect installation, fallback, fusion và AGSL. | Sai số pixel với contour chuyển động, attach, resize, dark/light, tinted/opaque fallback và rail hai shape. Cần đo trên HWUI trước khi hợp nhất |
| `Rendering-Measurements-candidate.patch` | Bộ đếm tổng hợp main thread và async trace marker cho fixture instrumentation. | So overhead với cùng fixture không bật đếm. Kiểm tra số đo và scope trên thiết bị trước khi dùng để đánh giá patch khác |

Fixture thuần `tools/rendering-v4/FrameVotesParity.kt` kiểm tra max trong overlap, duplicate release, Window độc lập và trả floor cuối. Vòng đời Window thật và View-vote khi chia sẻ cùng target vẫn cần trace. Với optics, source trước/sau cho ba JNI uniform writes bất biến từ mỗi refraction update hợp lệ xuống một lần trên tuổi thọ shader. Tác động runtime, uniform lifetime và ảnh thực là cổng thiết bị.

Chạy pixel/gesture probes từ [hướng dẫn Menu](../../../tools/menu-backdrop/DEVICE-TEST.md). Ví dụ khi áp patch Measurements lên checkout kiểm thử:

```sh
adb shell am instrument -w -e menu_backdrop 1 -e v4_render_counters 1 \
  com.example.webedge.test/com.example.webedge.SecurityInstrumentation
adb shell am instrument -w -e optical_glass 1 -e v4_render_counters 1 \
  com.example.webedge.test/com.example.webedge.SecurityInstrumentation
```

`summit_v4_*` xuất qua instrumentation Bundle ở cuối fixture. `BLUR_INVALIDATE` đếm yêu cầu, `MENU_DRAW` đếm lần vào dispatchDraw, `MORPH_DRAW` đếm lượt vào renderer. `MENU_CAPTURE_*` chỉ quan sát sampler overscan chẩn đoán; `TAB_BACKDROP_PUBLISHED` đếm lần publish, không đo toàn bộ pipeline capture. Shader attempt, effect install và effect clear là các mốc độc lập; số tổng hợp không đại diện GPU draws. Async section dùng tên cố định và không thu URL, tab ID, cookie hoặc pixel. Dùng profile thử nghiệm. [Perfetto](../../../PERFETTO_CAPTURE_GUIDE.md)
