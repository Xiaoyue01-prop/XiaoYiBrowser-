package com.example.webedge

import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Trial only. Register with the Activity before STARTED. No file until the user chooses one. */
internal class MenuTabsPanel(
    private val activity: ComponentActivity,
    private val allowed: () -> Boolean
) {
    private val create = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument("text/plain")
    ) { uri ->
        if (allowed()) {
            if (uri == null) notifyUser("Đã hủy lưu. Có thể xuất lại trong Chẩn đoán MenuTabs.")
            else save(uri)
        }
    }

    fun status() = when {
        MenuTabsTrace.recording -> "Đang đo"
        MenuTabsTrace.count > 0 -> "Có log"
        else -> "Tắt"
    }

    fun show() {
        if (!allowed()) return
        val running = MenuTabsTrace.recording
        val count = MenuTabsTrace.count
        val dialog = AlertDialog.Builder(activity)
            .setTitle("Chẩn đoán MenuTabs")
            .setNegativeButton("Đóng", null)
            .create()
        val dp = activity.resources.displayMetrics.density
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((22 * dp).toInt(), (12 * dp).toInt(), (22 * dp).toInt(), 0)
        }
        fun paragraph(value: String) {
            body.addView(TextView(activity).apply {
                text = value
                textSize = 15f
                setLineSpacing(0f, 1.14f)
                setPadding(0, 0, 0, (12 * dp).toInt())
            })
        }
        fun action(label: String, block: () -> Unit) {
            body.addView(Button(activity).apply {
                isAllCaps = false
                text = label
                setOnClickListener {
                    dialog.dismiss()
                    if (allowed()) block()
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        if (running) {
            paragraph("Đang đo · $count dòng\nSau khi chuyển tab, bấm nút bên dưới để lưu tệp .txt.")
        } else if (count > 0) {
            paragraph("Đã dừng · $count dòng\nLog còn trong bộ nhớ. Hãy lưu trước khi đo lại hoặc thoát ứng dụng.")
        } else {
            paragraph("Mở sẵn hai tab thường. Bấm bắt đầu, chuyển tab qua MenuTabs rồi quay lại đây để xuất log.")
        }
        paragraph("Tự dừng sau ${MenuTabsTrace.SECONDS} giây hoặc khi vào chế độ riêng tư. Chỉ giữ ${MenuTabsTrace.CAPACITY} dòng gần nhất trong RAM. Không ghi địa chỉ, nội dung trang hay thông tin nhận dạng.")
        if (running || count > 0) {
            action(if (running) "Dừng và xuất log" else "Xuất log (.txt)") {
                MenuTabsTrace.stop()
                if (MenuTabsTrace.count == 0) {
                    notifyUser("Chưa ghi nhận lượt chuyển tab nào. Hãy đo lại.")
                } else {
                    runCatching { create.launch("Summit-MenuTabs.txt") }
                        .onFailure { notifyUser("Không mở được trình lưu. Hãy dùng Sao chép.") }
                }
            }
        }
        if (!running && count > 0) {
            action("Sao chép") {
                val report = MenuTabsTrace.report() ?: return@action
                runCatching {
                    activity.getSystemService(ClipboardManager::class.java)
                        .setPrimaryClip(ClipData.newPlainText("Summit MenuTabs", report))
                }.onFailure { notifyUser("Không sao chép được. Hãy lưu tệp.") }
            }
            action("Xóa log trong RAM") {
                MenuTabsTrace.reset()
                show()
            }
        }
        if (!running) {
            action(if (count > 0) "Đo lại và xóa log cũ" else "Bắt đầu đo") {
                MenuTabsTrace.start()
                notifyUser("Đang đo MenuTabs. Hãy chuyển tab rồi quay lại để xuất log.")
            }
        }
        dialog.setView(ScrollView(activity).apply { addView(body) })
        dialog.show()
    }

    private fun save(uri: Uri) {
        val report = MenuTabsTrace.report()
        if (report == null || uri.scheme != "content") {
            notifyUser("Không thể lưu log. Hãy kiểm tra lại phiên đo.")
            return
        }
        activity.lifecycleScope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    checkNotNull(activity.contentResolver.openOutputStream(uri, "wt")).use {
                        it.write(report.toByteArray(Charsets.UTF_8))
                    }
                }.isSuccess
            }
            if (!allowed() || activity.isFinishing || activity.isDestroyed) return@launch
            if (!saved) {
                notifyUser("Không lưu được. Có thể xuất lại hoặc sao chép trong Chẩn đoán MenuTabs.")
                return@launch
            }
            AlertDialog.Builder(activity)
                .setTitle("Đã lưu log MenuTabs")
                .setMessage("Tệp .txt đã được lưu ở nơi bạn chọn.")
                .setNegativeButton("Xong", null)
                .setPositiveButton("Chia sẻ") { _, _ ->
                    if (allowed()) {
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            clipData = ClipData.newRawUri("Summit MenuTabs", uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        runCatching { activity.startActivity(Intent.createChooser(send, "Chia sẻ log MenuTabs")) }
                            .onFailure { notifyUser("Hãy chia sẻ tệp đã lưu từ ứng dụng Tệp.") }
                    }
                }
                .show()
        }
    }

    private fun notifyUser(text: String) = Toast.makeText(activity, text, Toast.LENGTH_LONG).show()
}
