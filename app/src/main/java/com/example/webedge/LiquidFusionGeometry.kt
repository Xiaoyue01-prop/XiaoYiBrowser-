package com.example.webedge

/**
 * Thông số hình học và nhịp vật lý dùng chung cho hiệu ứng hợp nhất / tách giọt kính lỏng
 * (liquid fusion) giữa nút tròn (orb) và viên thuốc (pill/capsule) trên toàn app.
 *
 * Dùng chung cho [BottomPillFusion], [ReaderReachFusion] và bất kỳ thanh/nút nào muốn gắn
 * cầu kính lỏng sau này — chỉnh thông số tại đây sẽ đồng bộ toàn bộ.
 */
internal object LiquidFusionGeometry {

    /** Nhịp spring khi hút nút tròn vào viên thuốc (đủ chậm để mắt nhìn rõ cổ đồng hồ cát). */
    val COMPACT_SPEC = AnimationSystem.SpringSpec(0.56f, 0.88f)

    /** Nhịp spring khi nhả nút tròn tách khỏi viên thuốc (kéo giãn giọt rồi bung êm). */
    val EXPAND_SPEC = AnimationSystem.SpringSpec(0.60f, 0.82f)

    /** Kết quả hình học tại một frame (theo đơn vị pixel, không cấp phát lại). */
    class Bridge {
        var bridge = 0f
            internal set
        /** Độ kéo dãn ngang của giọt nước hướng về mép viên thuốc (px). */
        var stretchPx = 0f
            internal set
        /** Tỷ lệ ép nhẹ theo trục vuông góc để bảo toàn thể tích giọt nước. */
        var pinchScale = 1f
            internal set
        /** Bán kính làm mịn smooth-union truyền vào shader AGSL (px). */
        var smoothingPx = 1f
            internal set
    }

    /** Hàm làm mượt bậc 3 (Hermite smoothstep) trong đoạn [0, 1]. */
    fun smooth(value: Float): Float {
        val t = value.coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /** Tiến độ thu nhỏ viên thuốc: giữ mép pill ở đoạn đầu để giọt nước chạm vào kéo cầu trước. */
    fun pillShrink(progress: Float): Float = smooth((progress - 0.14f) / 0.86f)

    /** Tỷ lệ kích thước nút tròn: giữ gần nguyên bán kính qua khe hở, rồi thu gọn khi chìm vào pill. */
    fun orbScale(progress: Float): Float = 1f - 0.46f * ((progress - 0.48f) / 0.52f).coerceIn(0f, 1f)

    /** Độ mờ của icon bên trong nút tròn khi bị hút vào viên thuốc. */
    fun iconAlpha(progress: Float): Float = 1f - ((progress - 0.18f) / 0.42f).coerceIn(0f, 1f)

    /**
     * Tính thông số cầu kính lỏng giữa hai giọt nước theo khoảng hở mép-tới-mép [edgeGapInRadii]
     * (tính theo đơn vị bán kính nút tròn [orbRadiusPx]).
     */
    fun evaluate(edgeGapInRadii: Float, orbRadiusPx: Float, out: Bridge) {
        val approach = smooth(1f - (edgeGapInRadii + 0.05f) / 0.72f)
        val inside = smooth((edgeGapInRadii + 0.75f) / 0.55f)
        val b = approach * inside
        out.bridge = b
        out.stretchPx = orbRadiusPx * 0.24f * b
        out.pinchScale = 1f - 0.04f * b
        out.smoothingPx = (orbRadiusPx * (0.10f + 0.88f * b)).coerceAtLeast(1f)
    }
}
