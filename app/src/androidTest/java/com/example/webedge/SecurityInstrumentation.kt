package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import java.util.UUID

/** Run on a disposable test install. */
class SecurityInstrumentation : Instrumentation() {
    private var renderCountersRequested = false
    private var opticalProbe: String? = null
    private var menuBackdropProbe = false
    private var v7Pixels = false
    private var morphSourceProbe = false
    private var affineControlsProbe: String? = null
    private var liveCapsuleProbe = false
    private var downloadArguments: Bundle? = null
    private var echoHistoryProbe = false
    private var previewDurabilityProbe = false
    private var tabWebViewOwnershipProbe = false

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        opticalProbe = arguments?.getString("optical_glass")
        morphSourceProbe = arguments?.getString("morph_source") == "1"
        menuBackdropProbe = arguments?.getString("menu_backdrop") == "1"
        affineControlsProbe = arguments?.getString("live_affine_controls")
        liveCapsuleProbe = arguments?.getString("live_capsule") == "1"
        downloadArguments = arguments?.takeIf { it.containsKey("download_probe") }
        echoHistoryProbe = arguments?.getString("echo_history") == "1"
        previewDurabilityProbe = arguments?.getString("preview_durability") == "1"
        tabWebViewOwnershipProbe = arguments?.getString("tab_webview_ownership") == "1"
        val debugTarget = targetContext.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
        v7Pixels = debugTarget && arguments?.getString("v7_pixels") == "1"
        val requested = arguments?.getString("v6_render_counters") == "1" ||
            arguments?.getString("v4_render_counters") == "1"
        renderCountersRequested = debugTarget && !v7Pixels && requested &&
            (opticalProbe in listOf("1", "native") || menuBackdropProbe ||
                affineControlsProbe in listOf("1", "layered") || morphSourceProbe || liveCapsuleProbe)
        start()
    }

    override fun finish(resultCode: Int, results: Bundle?) {
        if (!renderCountersRequested) {
            super.finish(resultCode, results)
            return
        }
        val report = results ?: Bundle()
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) {
            RenderingCounters.finish(report)
        } else {
            runOnMainSync { RenderingCounters.finish(report) }
        }
        super.finish(resultCode, report)
    }

    override fun onStart() {
        if (v7Pixels) {
            MenuBackdropProbe(this).run(compareLive = true)
            return
        }
        if (renderCountersRequested) runOnMainSync { RenderingCounters.start() }
        if (tabWebViewOwnershipProbe) {
            TabWebViewOwnershipProbe(this).run()
            return
        }
        if (previewDurabilityProbe) {
            PreviewDurabilityProbe(this).run()
            return
        }
        if (morphSourceProbe) {
            MorphSourceProbe(this).run()
            return
        }
        if (menuBackdropProbe || affineControlsProbe in listOf("1", "layered")) {
            MenuBackdropProbe(this).run(controls = !menuBackdropProbe, layered = affineControlsProbe == "layered" && !menuBackdropProbe)
            return
        }
        if (echoHistoryProbe) {
            EchoHistoryProbe(this).run()
            return
        }
        if (liveCapsuleProbe) {
            LiveCapsuleProbe(this).run()
            return
        }
        if (opticalProbe == "1" || opticalProbe == "native") {
            OpticalGlassProbe(this).run(nativeOnly = opticalProbe == "native")
            return
        }
        downloadArguments?.let {
            DownloadRuntimeProbe(this).run(it)
            return
        }
        val name = "summit_security_eval_" + UUID.randomUUID()
        val result = Bundle()
        val status = try {
            var privateProfileVerified = false
            var webCheck: Result<Unit>? = null
            runOnMainSync {
                webCheck = runCatching {
                    val manager = PrivateProfileManager()
                    val normal = WebView(targetContext)
                    val privateTab = WebView(targetContext)
                    val popup = WebView(targetContext)
                    try {
                        for (profile in WebViewProfile.entries) {
                            val candidate = WebView(targetContext)
                            try {
                                val settings = candidate.settings
                                settings.applySummitProfile(profile)
                                check(!settings.allowFileAccess && !settings.allowContentAccess)
                                check(settings.safeBrowsingEnabled)
                                check(settings.supportMultipleWindows() == profile.interactive)
                                check(settings.javaScriptCanOpenWindowsAutomatically == profile.interactive)
                                check(settings.mediaPlaybackRequiresUserGesture != profile.interactive)
                                check(settings.blockNetworkImage != profile.interactive)
                                val mixedContent = if (profile.interactive) {
                                    android.webkit.WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                } else android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
                                check(settings.mixedContentMode == mixedContent)
                            } finally {
                                candidate.destroy()
                            }
                        }
                        if (manager.isSupported) {
                            manager.applyProfile(privateTab, TabManager.Tab(isPrivate = true))
                            manager.applyProfileFromSource(popup, privateTab)
                            val name = WebViewCompat.getProfile(privateTab).name
                            check(WebViewCompat.getProfile(normal).name != name)
                            check(WebViewCompat.getProfile(popup).name == name)
                            privateProfileVerified = true
                        }
                    } finally {
                        popup.destroy()
                        privateTab.destroy()
                        normal.destroy()
                        manager.endSession()
                    }
                }
            }
            checkNotNull(webCheck).getOrThrow()
            result.putString("private_profile", if (privateProfileVerified) "PASS" else "NOT RUN (provider)")

            val prefs = targetContext.getSharedPreferences(name, Context.MODE_PRIVATE)
            check(!ProtectedRecords.failed)
            check(ProtectedRecords.readArray(prefs, "saved_tabs").length() == 0)
            check(ProtectedRecords.write(prefs, mapOf("saved_tabs" to "[{}]")))
            check(ProtectedRecords.readArray(prefs, "saved_tabs").length() == 1)
            check(prefs.edit().putString("saved_tabs", "{").commit())
            ProtectedRecords.readArray(prefs, "saved_tabs")
            check(ProtectedRecords.failed)
            check(!ProtectedRecords.write(prefs, mapOf("saved_tabs" to "[]")))
            check(prefs.getString("saved_tabs", null) == "{")
            result.putString("stream", "PASS local WebView access and saved-tab preservation")
            Activity.RESULT_OK
        } catch (error: Throwable) {
            result.putString("stream", "FAIL Summit Security Eval (" + error.javaClass.simpleName + ")")
            Activity.RESULT_CANCELED
        } finally {
            targetContext.deleteSharedPreferences(name)
        }
        finish(status, result)
    }
}
