package com.example.webedge

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.os.ResultReceiver
import android.view.Gravity
import android.webkit.*
import android.widget.TextView
import androidx.webkit.ProxyConfig
import androidx.webkit.ProxyController
import androidx.webkit.WebViewFeature
import java.net.*
import java.util.UUID
import java.util.concurrent.*
import java.util.concurrent.atomic.*

/** Trial APK only. Never install a process-wide override in the browser. */
class ProxyTrialActivity : Activity() {
    companion object {
        private val busy = AtomicBoolean()
        private val storage by lazy { WebView.setDataDirectorySuffix("proxytrial") }
    }

    private lateinit var label: TextView
    private var stage = "startup"

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        check(Application.getProcessName() == "$packageName:proxytrial")
        label = TextView(this).apply {
            gravity = Gravity.CENTER
            textSize = 18f
            setPadding(48, 48, 48, 48)
            setBackgroundColor(0xff121921.toInt())
            setTextColor(0xffedf6ff.toInt())
        }
        setContentView(label)
        if (!busy.compareAndSet(false, true)) {
            label.text = "Đang có phép thử khác. Hãy quay lại sau ít giây."
            return
        }
        val reply = intent.getParcelableExtra("reply", ResultReceiver::class.java)
        Thread {
            val result = try {
                runProbe()
                "PASS"
            } catch (e: Exception) {
                "$stage / ${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName}"
            } finally {
                busy.set(false)
            }
            android.util.Log.i("ProxyTrial", "Result $result receiver=${reply != null}")
            runOnUiThread {
                label.text = if (result == "PASS")
                    "Đạt · Proxy cục bộ\n\nWorker đã đi qua proxy. Sau khi gỡ proxy, yêu cầu gửi muộn bị chặn. Máy chủ thử nhận 0 yêu cầu ngoài đối chứng.\n\nPhép thử chỉ chạy trên máy."
                else "Chưa xác nhận được\n\n$result\n\nQuay lại và thử lại với WebView đã cập nhật."
                reply?.send(0, Bundle().apply { putString("status", result) })
                if (reply != null) finish()
            }
        }.start()
    }

    private fun <T> ui(block: () -> T): T {
        val task = FutureTask(Callable { block() })
        runOnUiThread(task)
        return task.get(6, TimeUnit.SECONDS)
    }

    private fun step(name: String, title: String) {
        android.util.Log.i("ProxyTrial", name)
        stage = name
        ui {
            check(!isDestroyed && !isFinishing)
            label.text = "Proxy cục bộ\n\n$title…\n\nChỉ dùng dữ liệu thử trên máy."
        }
    }

    private fun overridePort(port: Int?) {
        val done = CountDownLatch(1)
        ui {
            val proxy = ProxyController.getInstance()
            val executor = Executor { it.run() }
            val complete = Runnable { done.countDown() }
            if (port == null) proxy.clearProxyOverride(executor, complete)
            else proxy.setProxyOverride(ProxyConfig.Builder().addProxyRule("127.0.0.1:$port")
                .removeImplicitRules().build(), executor, complete)
        }
        check(done.await(5, TimeUnit.SECONDS))
    }

    private fun runProbe() {
        step("provider", "Kiểm tra WebView")
        ui {
            storage
            check(WebViewFeature.isFeatureSupported(WebViewFeature.PROXY_OVERRIDE))
        }
        val key = UUID.randomUUID().toString()
        val direct = AtomicInteger()
        val before = AtomicInteger()
        val control = CountDownLatch(1)
        val queued = CountDownLatch(1)
        val late = CountDownLatch(1)
        val closed = AtomicBoolean()
        val cleared = AtomicBoolean()
        Fixture { path ->
            if (path == "/$key/control") control.countDown() else if (path != "/favicon.ico") direct.incrementAndGet()
            "text/plain" to "control"
        }.use { origin ->
            val base = "http://127.0.0.1:${origin.port}/$key/"
            Fixture { url ->
                when (url) {
                    base -> "text/html" to PAGE
                    base + "worker.js" -> "application/javascript" to WORKER
                    base + "before" -> {
                        before.incrementAndGet()
                        "text/plain" to "ok"
                    }
                    else -> null
                }
            }.use { proxy ->
                var web: WebView? = null
                var installed = false
                try {
                    step("control", "Kiểm tra đường kết nối trực tiếp")
                    ui {
                        val view = WebView(this)
                        web = view
                        view.settings.allowFileAccess = false
                        view.settings.allowContentAccess = false
                        view.settings.javaScriptEnabled = true
                        view.webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(v: WebView, r: WebResourceRequest) = true
                        }
                        view.webChromeClient = object : WebChromeClient() {
                            override fun onReceivedTitle(v: WebView, title: String?) {
                                if (title == key) queued.countDown()
                            }
                        }
                        ServiceWorkerController.getInstance().setServiceWorkerClient(
                            WorkerGuard(base, closed, cleared, late))
                        view.loadUrl(base + "control")
                    }
                    check(control.await(5, TimeUnit.SECONDS))
                    step("proxy", "Gửi yêu cầu qua proxy")
                    installed = true
                    overridePort(proxy.port)
                    ui { web!!.loadUrl(base) }
                    check(queued.await(9, TimeUnit.SECONDS) && before.get() == 1)
                    step("close", "Đóng phiên và gỡ proxy")
                    closed.set(true)
                    proxy.close()
                    ui { web!!.destroy(); web = null }
                    overridePort(null)
                    installed = false
                    cleared.set(true)
                    step("worker", "Kiểm tra yêu cầu gửi muộn")
                    check(late.await(6, TimeUnit.SECONDS))
                    Thread.sleep(1000)
                    stage = "origin"
                    check(direct.get() == 0)
                } finally {
                    closed.set(true)
                    try { ui { web?.destroy() } } finally { if (installed) overridePort(null) }
                }
            }
        }
    }
}

// Retain the deny policy after destruction without retaining the Activity.
private class WorkerGuard(
    private val base: String, private val closed: AtomicBoolean,
    private val cleared: AtomicBoolean, private val late: CountDownLatch
) : ServiceWorkerClient() {
    override fun shouldInterceptRequest(request: WebResourceRequest): WebResourceResponse? {
        val url = request.url.toString()
        if (!closed.get() && (url == base + "before" || url == base + "worker.js")) return null
        if (closed.get() && cleared.get() && url == base + "after") late.countDown()
        return WebResourceResponse("text/plain", "UTF-8", 403, "Closed",
            mapOf("Cache-Control" to "no-store"), "".byteInputStream())
    }
}

private const val PAGE = """<!doctype html><script>
navigator.serviceWorker.onmessage = () => document.title = location.pathname.split('/')[1];
navigator.serviceWorker.register('worker.js').then(() => navigator.serviceWorker.ready)
  .then(reg => reg.active.postMessage('start'));
</script>"""

private const val WORKER = """
self.onmessage = event => event.waitUntil((async () => {
  try {
    if ((await (await fetch('before')).text()) !== 'ok') return;
    event.source.postMessage('queued');
    await new Promise(resolve => setTimeout(resolve, 2400));
    await fetch('after');
  } finally { await self.registration.unregister(); }
})());
"""

/** Fixed responses only. No outbound sockets, DNS resolution of input, or CONNECT. */
private class Fixture(val response: (String) -> Pair<String, String>?) : java.io.Closeable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    val port = server.localPort
    init {
        Thread {
            while (!server.isClosed) {
                try {
                    server.accept().use { socket ->
                        socket.soTimeout = 1200
                        val input = socket.getInputStream().buffered()
                        val line = StringBuilder()
                        var end = 0
                        for (i in 1..16384) {
                            val c = input.read()
                            if (c < 0) return@use
                            if ('\n' !in line && line.length < 512) line.append(c.toChar())
                            end = (end shl 8) or c
                            if (end == 0x0d0a0d0a) break
                        }
                        if (end != 0x0d0a0d0a) return@use
                        val request = line.toString().trim().split(' ')
                        val data = if (request.size == 3 && request.first() == "GET") response(request[1]) else null
                        val status = if (data == null) "403 Forbidden" else "200 OK"
                        val body = data?.second.orEmpty().toByteArray()
                        socket.getOutputStream().apply {
                            write(("HTTP/1.1 $status\r\nContent-Type: ${data?.first ?: "text/plain"}\r\n" +
                                "Cache-Control: no-store\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n").toByteArray())
                            write(body)
                        }
                    }
                } catch (_: java.io.IOException) { /* Closed listener or incomplete request. */ }
            }
        }.start()
    }
    override fun close() = server.close()
}
