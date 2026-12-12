package com.example.webedge

import java.util.Locale

/** Pure Kotlin bounded memory capture. No references to Activity, View or browsing data. */
internal class RotationCapture(private val session: Long, private val limit: Int = 12_000) {
    data class Event(val session: Long, val timeUs: Long, val name: String, val detail: String) {
        fun field(key: String): String? = detail.split(' ').firstOrNull { it.startsWith("$key=") }?.substringAfter('=')
        fun raw(): String = "SROT session=$session t_us=$timeUs event=$name $detail"
    }
    private val events = ArrayList<Event>()
    private var dropped = 0
    @Synchronized fun append(token: Long, timeUs: Long, name: String, detail: String) {
        if (token != session) return
        // Keep the initial data, including baseline; don't silently overwrite it.
        if (events.size >= limit) { dropped++; return }
        events.add(Event(session, timeUs, name, detail))
    }
    @Synchronized fun snapshot(): Snapshot = Snapshot(events.toList(), dropped)

    data class Snapshot(val events: List<Event>, val dropped: Int) {
        private fun delta(a: Event, b: Event): String = String.format(Locale.US, "%.1f ms", (a.timeUs - b.timeUs) / 1000.0)
        fun summary(maxRotations: Int = 8): String = buildString {
            if (events.isEmpty()) { append("Chưa có dữ liệu."); return@buildString }
            val rows = events.sortedBy { it.timeUs }
            appendLine("${rows.size} mốc · ${delta(rows.last(), rows.first())}")
            if (dropped > 0) appendLine("CẢNH BÁO: bỏ $dropped mốc do đầy bộ nhớ. Đo lại ngắn hơn.")
            val baseline = rows.firstOrNull { it.name == "START" }
            if (baseline != null) appendLine("Auto-rotate=${baseline.field("autoRotate")} · Sensor=${baseline.field("sensor")} · Hz=${baseline.field("refreshHz")}")
            val anchors = mutableListOf<Event>()
            var orientation = baseline?.field("config")
            for (row in rows) {
                val candidate = when (row.name) {
                    "DISPLAY_CALLBACK" -> true
                    "CONFIG_ENTER" -> {
                        val new = row.field("newConfig")
                        val changed = new != null && orientation != null && new != orientation
                        if (new != null) orientation = new
                        changed
                    }
                    else -> false
                }
                if (candidate && (anchors.isEmpty() || row.timeUs - anchors.last().timeUs > 700_000L)) anchors.add(row)
            }
            rows.lastOrNull { it.name == "STOP" }?.let { appendLine("Dừng: ${it.field("reason")}") }
            appendLine("Lần đổi hướng quan sát được: ${anchors.size}")
            var windowStart = 0
            var windowEnd = 0
            for (i in 0 until minOf(anchors.size, maxRotations)) {
                val anchor = anchors[i]
                val lo = anchor.timeUs - 1_000_000L
                val hi = minOf(anchor.timeUs + 700_000L, (anchors.getOrNull(i + 1)?.timeUs ?: Long.MAX_VALUE) - 1)
                while (windowStart < rows.size && rows[windowStart].timeUs < lo) windowStart++
                windowEnd = maxOf(windowStart, windowEnd)
                while (windowEnd < rows.size && rows[windowEnd].timeUs <= hi) windowEnd++
                val window = rows.subList(windowStart, windowEnd)
                appendLine("\n#${i + 1} · 0 = ${anchor.name}")
                val sensor = window.lastOrNull { it.name == "SENSOR" && it.timeUs <= anchor.timeUs }
                if (sensor != null) appendLine("Sensor gần nhất (${sensor.field("angle")}°): ${delta(sensor, anchor)}")
                for (name in listOf("DISPLAY_CALLBACK", "CONFIG_ENTER", "CONFIG_EXIT", "DISMISS_ENTER", "DISMISS_EXIT", "DOCK_EDGE", "ROOT_LAYOUT_EXIT", "PRE_DRAW", "FRAME_COMMIT")) {
                    window.firstOrNull { it.name == name && it.timeUs >= anchor.timeUs }?.let {
                        appendLine("$name: ${delta(it, anchor)}")
                    }
                }
            }
            if (anchors.size > maxRotations) appendLine("… ${anchors.size - maxRotations} lần nữa trong TXT.")
            val requests = mutableMapOf<String, Event>()
            val opened = mutableListOf<Double>()
            val closed = mutableListOf<Double>()
            var interrupted = 0
            for (row in rows) {
                val id = row.field("rail") ?: continue
                when (row.name) {
                    "RAIL_REQUEST" -> requests[id] = row
                    "RAIL_SETTLED", "RAIL_INTERRUPTED", "RAIL_SNAP" -> {
                        val start = requests.remove(id) ?: continue
                        if (row.name == "RAIL_SETTLED") {
                            val times = if (start.field("show") == "true") opened else closed
                            times.add((row.timeUs - start.timeUs) / 1000.0)
                        } else interrupted++
                    }
                }
            }
            fun stats(label: String, times: List<Double>) {
                if (times.isEmpty()) appendLine("$label: chưa có mẫu hoàn tất")
                else appendLine(String.format(Locale.US, "%s: n=%d · TB %.1f ms · min %.1f · max %.1f", label, times.size, times.average(), times.minOrNull()!!, times.maxOrNull()!!))
            }
            appendLine("\nRail (request → settled, chưa gồm stretch mở):")
            stats("Mở", opened); stats("Đóng", closed)
            appendLine("Gián đoạn/snap: $interrupted · chưa hoàn tất: ${requests.size}")
            append("Sensor → callback không phải lead time chắc chắn. FRAME_COMMIT không phải thời điểm hiển thị vật lý. Nhóm xoay giả định nghỉ ≥2 giây.")
        }
        fun report(): String = buildString {
            appendLine("Summit · Rotation Diagnostics V0.2")
            appendLine(summary(Int.MAX_VALUE))
            appendLine("\n--- RAW SROT (t_us = monotonic microseconds) ---")
            for (event in events.sortedBy { it.timeUs }) appendLine(event.raw())
        }
    }
}
