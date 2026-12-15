package com.example.webedge

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import android.webkit.WebView

/** Exercises the production ownership transitions on an Android WebView provider. */
internal class TabWebViewOwnershipProbe(private val instrumentation: Instrumentation) {
    fun run() {
        val output = Bundle()
        var result: Result<Unit>? = null
        instrumentation.runOnMainSync { result = runCatching(::verifyTransitions) }
        val failure = checkNotNull(result).exceptionOrNull()
        output.putString("tab_webview_ownership", if (failure == null) "PASS" else "FAIL")
        if (failure != null) output.putString("failure", failure.toString())
        instrumentation.finish(if (failure == null) Activity.RESULT_OK else Activity.RESULT_CANCELED, output)
    }

    private fun verifyTransitions() {
        val manager = TabManager()
        val tab = checkNotNull(manager.getActive())
        val stages = mutableListOf<String>()
        var failProfile = true
        var failClient = true
        lateinit var lifecycle: TabWebViewLifecycleController
        val context = instrumentation.targetContext
        lifecycle = TabWebViewLifecycleController(
            createWebView = {
                object : WebView(context) {
                    override fun destroy() {
                        stages.add("destroy")
                        super.destroy()
                    }
                }
            },
            prepareWebView = { _, owner ->
                check(owner.webView == null)
                stages.add("prepare")
                if (failProfile) error("profile")
            },
            configureWebView = { view, owner ->
                check(owner.webView === view)
                check(lifecycle.obtain(owner) === view)
                stages.add("configure")
                if (failClient) error("configure")
            }
        )
        try {
            check(runCatching { lifecycle.obtain(tab) }.exceptionOrNull()?.message == "profile")
            check(tab.webView == null && stages == listOf("prepare", "destroy"))
            stages.clear()
            failProfile = false
            check(runCatching { lifecycle.obtain(tab) }.exceptionOrNull()?.message == "configure")
            check(tab.webView == null && stages == listOf("prepare", "configure", "destroy"))
            stages.clear()
            failClient = false
            val view = lifecycle.obtain(tab)
            check(lifecycle.obtain(tab) === view && stages == listOf("prepare", "configure"))
            tab.url = "https://example.org"
            tab.title = "Example"
            var revision = 0
            manager.setOnChangeListener { revision++ }
            manager.updateForWebView(view, tab.url, tab.title, documentBoundary = false)
            check(revision == 0)
            manager.updateForWebView(view, tab.url, tab.title)
            manager.updateForWebView(view, tab.url, "Updated", documentBoundary = false)
            check(revision == 2)
            lifecycle.destroyAll(manager)
            manager.updateForWebView(view, tab.url, tab.title)
            check(revision == 2)
            lifecycle.destroyAll(manager)
            check(tab.webView == null && stages == listOf("prepare", "configure", "destroy"))
        } finally {
            lifecycle.destroyAll(manager)
        }
    }
}
