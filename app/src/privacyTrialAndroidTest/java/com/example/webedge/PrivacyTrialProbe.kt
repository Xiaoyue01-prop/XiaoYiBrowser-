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
    private data class Combo(
        val name: String,
        val adOn: Boolean,
        val trialMode: Int,
        val expectAd: Boolean,
        val expectShared: Boolean,
        val expectPath: Boolean,
        val expectAdCount: Long,
        val expectTrialSummary: String
    )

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
            // Verify source separation between AdBlocker (ads) and PrivacyTrial (EasyPrivacy trackers)
            // across all 4 toggle combinations plus Observe mode, with zero double-counting and
            // automatic fallback to legacy AdBlocker when PrivacyTrial is off or unbound.
            AdBlocker.init(activity)
            val targets = setOf("googlesyndication.com", "0stats.com", "www.facebook.com")
            val combos = listOf(
                Combo("adOff_trialOff", false, 0, false, false, false, 0L, "Đang tắt"),
                Combo("adOn_trialOff", true, 0, true, true, false, 2L, "Đang tắt"),
                Combo("adOff_trialBlock", false, 2, false, true, true, 0L, "3 yêu cầu đã xét · 2 đã chặn"),
                Combo("adOn_trialBlock", true, 2, true, true, true, 1L, "2 yêu cầu đã xét · 2 đã chặn"),
                Combo("adOn_trialObserve", true, 1, true, false, false, 1L, "2 yêu cầu đã xét · 2 khớp quy tắc")
            )
            for (c in combos) {
                val seen = CountDownLatch(targets.size)
                val seenHosts = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
                val blockedByHost = java.util.concurrent.ConcurrentHashMap<String, Boolean>()
                val prefs = object : WebRequestPreferences {
                    override val adBlockEnabled = c.adOn
                    override val youtubeAdBlockEnabled = false
                    override val linkProtectionEnabled = false
                    override fun isAdBlockDisabledFor(site: String) = false
                }
                lateinit var web: WebView
                runOnMainSync {
                    AdBlocker.resetStats()
                    PrivacyTrial.select(activity, c.trialMode) {}
                    web = WebView(activity)
                    activity.setContentView(web)
                    web.settings.javaScriptEnabled = true
                    web.webViewClient = object : WebViewClient() {
                        override fun shouldInterceptRequest(v: WebView, r: WebResourceRequest): WebResourceResponse {
                            val host = r.url.host
                            if (host != null && host in targets && seenHosts.add(host)) {
                                val adsOnly = PrivacyTrial.AVAILABLE && PrivacyTrial.handlesTrackers(v)
                                val adBlocked = prefs.adBlockEnabled &&
                                    AdBlocker.shouldBlock(r, v, prefs::isAdBlockDisabledFor, adsOnly)
                                val trialBlocked = !adBlocked && PrivacyTrial.block(v, r, prefs)
                                blockedByHost[host] = adBlocked || trialBlocked
                                seen.countDown()
                            }
                            return WebResourceResponse("text/html", "utf-8", "<html><body>Local</body></html>".byteInputStream())
                        }

                        override fun onPageCommitVisible(v: WebView, url: String) {
                            AdBlocker.onMainFrameNavigation(v, url)
                            PrivacyTrial.commit(v, url)
                            check(PrivacyTrial.handlesTrackers(v) == (c.trialMode != 0)) { "handlesTrackers ${c.name}" }
                            v.evaluateJavascript(
                                "new Image().src='https://googlesyndication.com/ad.js';" +
                                "new Image().src='https://0stats.com/ping.gif';" +
                                "new Image().src='https://www.facebook.com/tr/?id=lab';",
                                null
                            )
                        }
                    }
                    web.loadUrl("https://news.example.org/")
                }
                check(seen.await(10, TimeUnit.SECONDS)) { "missing combo callback ${c.name}" }
                check(blockedByHost["googlesyndication.com"] == c.expectAd) { "ad verdict ${c.name}" }
                check(blockedByHost["0stats.com"] == c.expectShared) { "shared verdict ${c.name}" }
                check(blockedByHost["www.facebook.com"] == c.expectPath) { "path verdict ${c.name}" }
                check(AdBlocker.stats().blockedRequests == c.expectAdCount) {
                    "ad count ${c.name}: ${AdBlocker.stats().blockedRequests} != ${c.expectAdCount}"
                }
                val summary = PrivacyTrial.summary()
                check(summary.startsWith(c.expectTrialSummary)) {
                    "trial summary ${c.name}: '$summary' !~ '${c.expectTrialSummary}'"
                }
                runOnMainSync {
                    AdBlocker.forget(web)
                    check(!PrivacyTrial.handlesTrackers(web)) { "fallback after forget ${c.name}" }
                    activity.setContentView(android.view.View(activity))
                    web.destroy()
                }
            }
            result.putString("combos", "PASS")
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
