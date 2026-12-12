package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.webkit.WebView
import java.io.File

/** Run with -e echo_history 1 on a disposable installation. */
internal class EchoHistoryProbe(private val instrumentation: Instrumentation) {
    private val context = instrumentation.targetContext
    private val indexFile = File(context.noBackupFilesDir, "echo_history_v1.enc")
    private val webField = MainActivity::class.java.getDeclaredField("web").apply { isAccessible = true }
    private val switchMode = MainActivity::class.java.getDeclaredMethod("switchTabMode", Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }

    fun run() {
        var activity: MainActivity? = null
        val output = Bundle()
        val status = try {
            val store = onMain {
                Store.get(context).also {
                    check(it.list("history").isEmpty() && !indexFile.exists() && it.syncAccount == null) {
                        "Use an empty disposable installation"
                    }
                    it.firstRunPermissionsAsked = true
                }
            }
            val browser = instrumentation.startActivitySync(
                Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ) as MainActivity
            activity = browser
            await("Browser is ready") { webField.get(browser) is WebView }

            val url = "https://news.example.com/echo-fixture"
            val title = "Điểm tin doanh nghiệp"
            onMain { loadFixture(browser, url, title, "Công ty Đức SAP tăng đầu tư vào trí tuệ nhân tạo.") }
            await("SAP in article body") { find(store, "SAP").singleOrNull()?.url == url }
            await("Encrypted index is written") { indexFile.isFile && indexFile.length() > 0L }
            val sealed = indexFile.readText()
            check(sealed.startsWith(RecordCipher.PREFIX) && !sealed.contains("Công ty Đức SAP") && !sealed.contains(url))
            check(onMain { find(store, "ADONLYTOKEN").isEmpty() })
            check(onMain { find(store, "diem tin").singleOrNull()?.url == url })
            check(onMain { find(store, "echo-fixture").singleOrNull()?.url == url })

            val privateUrl = "https://news.example.com/echo-private"
            onMain {
                check(switchMode.invoke(browser, true) == true) { "Private WebView profile unavailable" }
                loadFixture(browser, privateUrl, "Bài riêng tư", "PRIVATEBODYTOKEN chỉ có trong tab riêng tư.")
            }
            await("Private article is loaded") {
                val view = webField.get(browser) as WebView
                view.progress == 100 && view.title == "Bài riêng tư"
            }
            instrumentation.waitForIdleSync()
            onMain {
                check(store.echoHistoryEntries().value.none { it.url == privateUrl })
                check(find(store, "PRIVATEBODYTOKEN").isEmpty())
                check(switchMode.invoke(browser, false) == true)
                store.remove("history", url)
            }
            await("A deleted visit loses its result and ciphertext") { find(store, "SAP").isEmpty() && !indexFile.exists() }

            onMain { loadFixture(browser, "$url-2", title, "SAP xuất hiện trong đoạn của bài thứ hai.") }
            await("Another article is indexed") { find(store, "SAP").isNotEmpty() && indexFile.isFile }
            onMain { store.clearHistory() }
            await("Clearing history erases results and ciphertext") { find(store, "SAP").isEmpty() && !indexFile.exists() }
            output.putString("stream", "PASS Echo History: body-only SAP, offline fixture, private tab, delete, clear and encryption")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            output.putString("stream", "FAIL Echo History: ${error.message ?: error.javaClass.simpleName}")
            Activity.RESULT_CANCELED
        } finally {
            activity?.let { onMain { it.finish() } }
        }
        instrumentation.finish(status, output)
    }

    private fun loadFixture(browser: MainActivity, url: String, title: String, text: String) {
        val view = webField.get(browser) as WebView
        view.settings.blockNetworkLoads = true
        val html = """
            <!doctype html><html lang="vi"><head><meta charset="UTF-8"><title>$title</title></head>
            <body><article><h1>$title</h1><p>$text</p>
            <aside><p>ADONLYTOKEN appeared in an advertisement.</p></aside></article></body></html>
        """.trimIndent()
        view.loadDataWithBaseURL(url, html, "text/html", "UTF-8", url)
    }

    private fun find(store: Store, query: String) =
        EchoHistorySearch.find(store.echoHistoryEntries().value, store.echoHistoryBodies.value, query)

    private fun await(description: String, condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000L
        while (SystemClock.elapsedRealtime() < deadline) {
            if (onMain(condition)) return
            SystemClock.sleep(100)
        }
        error(description)
    }

    private fun <T> onMain(action: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(action) }
        return checkNotNull(result).getOrThrow()
    }
}
