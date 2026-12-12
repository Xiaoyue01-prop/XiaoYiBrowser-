package com.example.webedge

import java.util.Locale

internal object SmartGripReport {
    data class Snapshot(val events: List<GripEvent>, val limited: Boolean, val realSwitches: Int = 0,
                        val deferrals: Map<String, Int> = emptyMap(), val liveReading: String? = null) {
        fun report(): String {
            val raw = StringBuilder()
            val reference = GripParameters()
            val metrics = SmartGripReplay.evaluate(events, reference,
                onEvent = { event ->
                    when (event) {
                        is GripEvent.Condition -> raw.appendLine(
                            "SGL event=LABEL t_ms=${event.time} hand=${event.value.hand} declared_dock=${event.value.dock}")
                        is GripEvent.Boundary -> raw.appendLine("SGL event=BOUNDARY t_ms=${event.time} reason=${event.reason}")
                        is GripEvent.Idle -> raw.appendLine(
                            "SGL event=IDLE t_ms=${event.time} rotation=${event.context.rotation} dock=${event.context.dock}")
                        is GripEvent.Sample -> Unit
                    }
                },
                onVote = { sample, vote, proposed ->
                    raw.append("SGL event=SAMPLE seq=${sample.index} t_ms=${sample.time}")
                    raw.append(" x=${sample.x} dy=${sample.dy ?: "-"} edge_dock=${sample.dockEdgeFraction}")
                    raw.append(" rotation=${sample.context.rotation} dock=${sample.context.dock}")
                    raw.append(" hand=${sample.condition.hand} declared_dock=${sample.condition.dock}")
                    raw.append(" result=${vote.rejection ?: "ACCEPT"}")
                    if (vote.rejection == null) {
                        raw.append(" decision=${vote.decision.side} proposal=$proposed vote=${vote.side}")
                        raw.append(" consistency=${vote.decision.consistency ?: "-"}")
                    }
                    raw.appendLine()
                },
                onSwitch = { checkpoint, change -> raw.appendLine(
                    "SGL event=SIMULATED_SWITCH t_ms=${checkpoint.time} to=${change.side} reversal=${change.reversal}") })
            return buildString {
                appendLine("Summit · Smart Grip Lab V0.1")
                appendLine("Trong phiên đo · đổi dock thật $realSwitches · lượt hoãn theo lý do $deferrals")
                liveReading?.let { appendLine(it) }
                appendLine("Cử chỉ đã ghi ${events.count { it is GripEvent.Sample }}")
                if (limited) appendLine("Đã dừng ở giới hạn bộ nhớ. Báo cáo gồm các sự kiện đã giữ.")
                appendLine("Vùng giữa 45–55%. Dải loại trừ tính riêng cho mỗi mép.")
                appendLine("Độ đúng tính trên quyết định có nhãn tay trái/phải. Coverage và UNKNOWN tính trên cử chỉ đạt lọc, kể cả dải không bỏ phiếu.")
                appendLine("Đổi sai tính trên lần đổi mô phỏng có nhãn một tay. Đảo lại là lần đổi tiếp theo trong cùng hướng xoay và dock thật.")
                appendLine("Thích ứng đếm cử chỉ đạt lọc và số phiếu từ lần đổi giữa hai nhãn một tay tới quyết định đúng đầu tiên. Dấu ≥ chỉ ca chưa đạt.")
                appendLine("Cột nhất quán so tỷ lệ phiếu đa số trong bộ đệm tại lúc quyết định với nhãn tay. Điểm nhất quán chỉ là tỷ lệ phiếu.")
                appendLine()
                appendLine("Tham chiếu N=${reference.size}, ngưỡng=${reference.threshold}, dải=dock+lề, reset=có, chuỗi nhanh=${if (reference.fastPath) GripParameters.FAST_STREAK else 0}")
                appendMetrics(metrics)
                appendLine()
                appendLine("Phát lại 96 cấu hình theo cửa sổ đầy (tắt chuỗi nhanh)")
                appendLine("N | ngưỡng | dải mỗi mép | reset phiên | đạt lọc | phiếu | coverage | UNKNOWN | đúng | đổi | đổi sai | đảo lại | thích ứng đã đạt")
                for (parameters in SmartGripReplay.sweep()) {
                    val m = SmartGripReplay.evaluate(events, parameters)
                    val c = m.overall
                    val reached = m.adaptations.filter { it.reached }
                    val adapt = if (reached.isEmpty()) "—" else format(reached.map { it.gestures }.average())
                    val edge = parameters.edgeFraction?.let { "${(it * 100).toInt()}%" } ?: "dock+lề"
                    appendLine("${parameters.size} | ${parameters.threshold} | $edge | ${parameters.resetOnBoundary} | " +
                        "${c.eligible} | ${c.valid} | ${ratio(c.decisions, c.eligible)} | ${ratio(c.eligible - c.decisions, c.eligible)} | " +
                        "${ratio(c.correct, c.labeled)} | ${m.applied} | ${wrongRate(m)} | ${m.reversals} | " +
                        "$adapt (${reached.size}/${m.adaptations.size})")
                    appendBreakdown(m)
                }
                appendLine()
                appendLine("Dữ liệu phiên · SGL")
                append(raw)
            }
        }
    }

    private fun StringBuilder.appendMetrics(m: SmartGripReplay.Metrics) {
        val c = m.overall
        appendLine("Đạt lọc ${c.eligible} · phiếu ${c.valid} · coverage ${ratio(c.decisions, c.eligible)} · UNKNOWN ${ratio(c.eligible - c.decisions, c.eligible)}" +
            " · đúng ${ratio(c.correct, c.labeled)} (${c.correct}/${c.labeled})")
        appendLine("Đổi mô phỏng ${m.applied} · đổi sai ${wrongRate(m)} · đảo lại ${m.reversals}")
        appendBreakdown(m)
    }

    private fun StringBuilder.appendBreakdown(m: SmartGripReplay.Metrics) {
        val domains = m.conditions.entries.sortedWith(compareBy({ it.key.hand.ordinal }, { it.key.dock.ordinal }))
        appendLine("  Dock thật × nhãn tay (phiếu trái/phải, coverage, đúng) " + domains.joinToString("; ") { (key, c) ->
            "${key.hand}/${key.dock}=${c.leftVotes}/${c.valid - c.leftVotes},${ratio(c.decisions, c.eligible)},${c.correct}/${c.labeled}"
        }.ifEmpty { "—" } + " · phiếu có nhãn dock lệch ${m.dockMismatches}")
        appendLine("  Thích ứng " + m.adaptations.joinToString("; ") {
            "${it.at}ms/${it.hand}=${if (it.reached) "" else "≥"}${it.gestures} cử chỉ / ${it.votes} phiếu"
        }.ifEmpty { "—" })
        val intervals = listOf(".50–.60", ".60–.70", ".70–.80", ".80–.90", ".90–1.00")
        appendLine("  Nhất quán (đa số đúng/có nhãn) " + intervals.zip(m.consistency).joinToString("; ") { (label, c) ->
            "$label=${c.correct}/${c.labeled}"
        })
    }

    private fun wrongRate(m: SmartGripReplay.Metrics): String =
        ratio(m.switches.labeled - m.switches.correct, m.switches.labeled)

    private fun ratio(num: Int, den: Int): String = if (den == 0) "—" else "${format(100.0 * num / den)}%"

    private fun format(value: Double): String = String.format(Locale.US, "%.1f", value)
}
