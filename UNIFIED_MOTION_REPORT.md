# Unified Motion · PARTIAL

`AnimationSystem` tiếp tục sở hữu native SpringAnimation, SpringSpec/FloatSpringHandle, retarget và helpers enter/exit/reflow. `ElasticPull` và `ElasticPullPhysics` giữ gesture, velocity và publish affine. `LiquidMotionEngine` điều phối morph/source, còn renderer giữ optics. Smart Reach và Smart Grip chọn vị trí.

`floatTimeline` tạo native ValueAnimator chưa start. Glass tone giữ 600 ms và PathInterpolator cũ. Orb giữ LinearInterpolator, duration theo quãng morph và easing trong draw. Caller vẫn sở hữu listener, start, end state và handoff. Hai đường thay thế/hủy Orb dùng chung `discardTimeline`, gỡ animation listener rồi update listener trước khi cancel. Native spring, damping, velocity, solver, thời điểm scheduling và renderer giữ theo ZIP V4.

Bộ parity lấy mẫu native timeline forward/reverse tại timestamp mô phỏng 60/90/120 Hz, kiểm tra cancel/end và silent disposal. Các mẫu timestamp được gán trực tiếp trong test, nên chỉ kiểm tra nội suy và callback. SheetChoiceNavigation có patch chuyển factory với duration 300 ms, đường Path, callback và state cũ. Cần kiểm tra disabled animation scale, rapid cancel/back, recreation, handoff và nhịp frame trước khi dùng patch Sheet mặc định. Các native View animator và các timeline khác giữ owner hiện có. [Verification](VERIFICATION.md) · [Candidate](docs/rendering/v4/EXPERIMENTS.md)
