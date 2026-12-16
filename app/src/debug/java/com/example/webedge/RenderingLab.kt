package com.example.webedge

import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.os.Debug
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import android.widget.Toast
import java.io.File

/** Owned by the browser target. Never traverses a tab or reads a web surface. */
internal class RenderingLab(private val target: LabTarget) {
    private val activity get() = target.owner
    private val handler = Handler(Looper.getMainLooper())
    private val labels = arrayOf("A · V6", "B · Giữ lệnh", "C · Giữ effect", "D · Cả hai")
    private var report = ""
    private var pending = false
    private var sample: FrameSample? = null
    private val timeout = Runnable { stop() }
    private val start = Runnable {
        pending = false
        if (!target.isAttachedToWindow || !target.isShown || RenderingCounters.sampling) {
            toast("Đã hủy đo")
        } else {
            val next = FrameSample(target.consumers.sumOf { it.estimatedBytes() })
            activity.window.addOnFrameMetricsAvailableListener(next, handler)
            sample = next
            RenderingCounters.start()
            handler.postDelayed(timeout, 20_000)
        }
    }

    private fun toast(text: String) = Toast.makeText(activity, text, Toast.LENGTH_SHORT).show()

    fun show(close: () -> Unit) {
        val running = pending || sample != null
        val dialog = AlertDialog.Builder(activity).setTitle("Rendering V7")
        if (running) {
            dialog.setMessage(if (pending) "Sắp đo" else "Đang đo · tự dừng sau 20 giây")
                .setPositiveButton("Dừng") { _, _ -> stop() }
                .setNegativeButton("Tiếp tục") { _, _ -> close() }
        } else {
            dialog.setSingleChoiceItems(labels, target.mode) { _, index -> target.select(index) }
                .setNegativeButton("Áp dụng") { _, _ -> close() }
                .setPositiveButton("Đo 20 giây") { _, _ ->
                    close()
                    toast("Bắt đầu sau 3 giây · tự dừng sau 20 giây")
                    pending = true
                    handler.postDelayed(start, 3_000)
                }
            if (report.isNotEmpty()) dialog.setNeutralButton("Kết quả") { _, _ -> results() }
        }
        dialog.show()
    }

    private fun stop(detached: Boolean = false) {
        handler.removeCallbacks(start)
        handler.removeCallbacks(timeout)
        pending = false
        val current = sample ?: return
        sample = null
        current.closed = true
        activity.window.removeOnFrameMetricsAvailableListener(current)
        val counters = Bundle().also(RenderingCounters::finish)
        if (detached) return
        report = current.export(labels[target.mode], counters, target.consumers.sumOf { it.estimatedBytes() })
        if (target.isShown) toast("Đã dừng · Rendering V7 → Kết quả")
    }

    private fun results() {
        AlertDialog.Builder(activity).setTitle("Lượt gần nhất").setMessage(report)
            .setNegativeButton("Đóng", null)
            .setPositiveButton("Xuất TXT") { _, _ ->
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                activity.startActivity(Intent.createChooser(send, "Xuất số đo Summit"))
            }.show()
    }

    fun detach() {
        stop(detached = true)
        report = ""
    }
}

internal class FrameSample(private val nodeBytesStart: Long) : Window.OnFrameMetricsAvailableListener {
    private val totals = LongArray(4096)
    private val draws = LongArray(totals.size)
    private val issues = LongArray(totals.size)
    private val gpu = LongArray(totals.size)
    private var frames = 0
    private var drops = 0
    private var overflow = 0
    private var deadlines = 0
    private var misses = 0
    private var first = -1L
    private val allocated = bytesAllocated()
    private val started = SystemClock.elapsedRealtimeNanos()
    var closed = false

    override fun onFrameMetricsAvailable(window: Window, frame: FrameMetrics, dropCountSinceLastInvocation: Int) {
        if (closed) return
        drops += dropCountSinceLastInvocation
        if (frames >= totals.size) { overflow++; return }
        val total = frame.getMetric(FrameMetrics.TOTAL_DURATION)
        val budget = frame.getMetric(FrameMetrics.DEADLINE)
        if (frames == 0) first = total
        totals[frames] = total
        draws[frames] = frame.getMetric(FrameMetrics.DRAW_DURATION)
        issues[frames] = frame.getMetric(FrameMetrics.COMMAND_ISSUE_DURATION)
        gpu[frames] = frame.getMetric(FrameMetrics.GPU_DURATION)
        if (budget > 0 && total >= 0) {
            deadlines++
            if (total > budget) misses++
        }
        frames++
    }

    private fun bytesAllocated() = Debug.getRuntimeStat("art.gc.bytes-allocated")?.toLongOrNull()

    fun export(label: String, counters: Bundle, nodeBytesEnd: Long): String {
        val duration = SystemClock.elapsedRealtimeNanos() - started
        val delta = allocated?.let { bytesAllocated()?.minus(it) }
        val highWater = runCatching {
            File("/proc/self/status").useLines { lines ->
                lines.firstOrNull { it.startsWith("VmHWM:") }?.substringAfter(':')?.trim()
            }
        }.getOrNull()
        return buildString {
            appendLine("Summit V7 $label")
            appendLine("elapsed_ns=$duration frames=$frames dropped_callbacks=$drops overflow=$overflow")
            appendLine("first_sample_ns=$first deadline_misses=$misses valid_deadlines=$deadlines")
            appendLine("extra_node_bytes_start=$nodeBytesStart extra_node_bytes_end=$nodeBytesEnd")
            appendLine("ART_alloc_bytes=${delta ?: "NA"} process_VmHWM=${highWater ?: "NA"}")
            fun stats(name: String, values: LongArray) {
                values.sort(0, frames)
                var start = 0
                while (start < frames && values[start] < 0L) start++
                val n = frames - start
                if (n == 0) { appendLine("$name=NA"); return }
                fun p(rank: Int) = values[start + (rank * n + 99) / 100 - 1]
                appendLine("${name}_ns n=$n p50=${p(50)} p95=${p(95)} p99=${p(99)}")
            }
            stats("total", totals)
            stats("draw", draws)
            stats("issue", issues)
            stats("gpu", gpu)
            for (key in counters.keySet().sorted()) appendLine("$key=${counters.getLong(key)}")
        }
    }
}
