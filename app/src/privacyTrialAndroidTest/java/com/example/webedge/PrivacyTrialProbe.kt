package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.webkit.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/** Only the isolated Android test APK includes this runner. Loopback fixtures only. */
class PrivacyTrialProbe : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(targetContext.packageName == "com.example.webedge.privacytrial")
            val activity = startActivitySync(Intent().setClassName(targetContext.packageName, "android.app.Activity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            check(PrivacyTrial.AVAILABLE && PrivacyTrial.mode == 0)
            val ready = CountDownLatch(1)
            runOnMainSync {
                PrivacyTrial.select(activity, 1) {
                    if (PrivacyTrial.summary().startsWith("0 ")) ready.countDown()
                }
            }
            check(ready.await(20, TimeUnit.SECONDS)) { "rule loading" }
            for (test in listOf("observe", "block", "exception", "unbound", "forget", "off")) {
                val seen = CountDownLatch(1)
                val denied = AtomicBoolean()
                val prefs = object : WebRequestPreferences {
                    override val adBlockEnabled = false
                    override val youtubeAdBlockEnabled = false
                    override val linkProtectionEnabled = false
                    override fun isAdBlockDisabledFor(site: String) = test == "exception"
                }
                lateinit var web: WebView
                runOnMainSync {
                    PrivacyTrial.select(activity, when (test) { "off" -> 0; "observe" -> 1; else -> 2 }) {}
                    web = WebView(activity)
                    activity.setContentView(web)
                    web.settings.javaScriptEnabled = true
                    web.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
                            if (r.url.host == "www.facebook.com") {
                                denied.set(PrivacyTrial.block(v, r, prefs))
                                seen.countDown()
                            }
                            return WebResourceResponse("text/html", "utf-8", "<html><body>Local</body></html>".byteInputStream())
                        }

                        override fun onPageCommitVisible(v: WebView, url: String) {
                            if (test != "unbound") PrivacyTrial.commit(v, url)
                            if (test == "forget") PrivacyTrial.forget(v)
                            v.evaluateJavascript("new Image().src='https://www.facebook.com/tr/?id=lab'", null)
                        }
                    }
                    web.loadUrl("https://news.example.org/")
                }
                check(seen.await(10, TimeUnit.SECONDS)) { "missing callback $test" }
                check(denied.get() == (test == "block")) { "wrong decision $test" }
                if (test == "observe") check(PrivacyTrial.summary().contains("1 khớp"))
                runOnMainSync {
                    PrivacyTrial.forget(web)
                    activity.setContentView(android.view.View(activity))
                    web.destroy()
                }
                result.putString(test, "PASS")
            }
            val complete = CountDownLatch(1)
            val reply = object : android.os.ResultReceiver(null) {
                override fun onReceiveResult(resultCode: Int, resultData: Bundle?) {
                    result.putString("proxy", resultData?.getString("status") ?: "missing")
                    complete.countDown()
                }
            }
            // Marshal the framework receiver, never the instrumentation-only subclass.
            val parcel = android.os.Parcel.obtain()
            val remote = try {
                reply.writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                android.os.ResultReceiver.CREATOR.createFromParcel(parcel)
            } finally { parcel.recycle() }
            runOnMainSync { activity.startActivity(Intent().setClassName(targetContext.packageName,
                "com.example.webedge.ProxyTrialActivity").putExtra("reply", remote)) }
            check(complete.await(40, TimeUnit.SECONDS)) { "proxy timeout" }
            check(result.getString("proxy") == "PASS") { "proxy test failed" }
            runOnMainSync { activity.finish() }
            result.putString("privacyTrial", "PASS")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("failure", e.toString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
