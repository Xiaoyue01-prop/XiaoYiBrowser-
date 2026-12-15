package com.example.webedge

import android.content.Context

/**
 * Script chạy trong trang (assets/edge_script.js). Chế độ tràn viền: đẩy thanh menu cố định ở đầu trang
 * xuống dưới thanh trạng thái (hoặc chừa chỗ cho lớp phủ toàn màn hình) và báo màu thanh đó về app để
 * tô dải thanh trạng thái. Chế độ thường: chỉ đọc màu mép trên của trang.
 *
 * PageEdgeController điền thông số insets và vị trí toolbar vào mẫu JS.
 */
internal object EdgeScript {
    @Volatile private var cached: EdgeScriptTemplate? = null

    fun template(context: Context): EdgeScriptTemplate = cached ?: context.applicationContext.assets
        .open("edge_script.js").bufferedReader().use { EdgeScriptTemplate(it.readText()) }
        .also { cached = it }
}
