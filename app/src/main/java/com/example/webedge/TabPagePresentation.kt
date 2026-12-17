package com.example.webedge

import android.os.Handler
import android.view.View
import android.webkit.WebView
import androidx.core.view.OneShotPreDrawListener
import java.util.WeakHashMap
import org.json.JSONObject

/** Holds a cold tab behind a native surface until its document has submitted a frame. */
internal class TabPagePresentation(
    private val handler: Handler,
    private val isCurrent: (WebView) -> Boolean,
    private val overlayIsOpen: () -> Boolean,
    private val showSurface: (Surface, (() -> Unit)?) -> Unit,
    private val onPagePresented: (WebView) -> Unit,
    private val onExposedFrame: (WebView) -> Unit,
    private val awaitFrame: (WebView, () -> Unit) -> (() -> Unit) = ::awaitWebViewFrame
) {
    enum class Surface { NONE, LOADING, SLOW, FAILED }

    private class Selection(
        val view: WebView,
        val retry: () -> Unit,
        val trace: MenuTabsTrace?,
        var reading: TabReadingPosition?,
        var covered: Boolean
    ) {
        var document = 0L
        var url: String? = null
        var requested = false
        var exposed = false
        var recovery = false
        var finished = false
        var cancelFrame: (() -> Unit)? = null
        var appliedScroll: Pair<Int, Int>? = null
        var probe: Runnable? = null
        var attachProbe: Runnable? = null
        var deadline: Runnable? = null
        val accessibility = view.importantForAccessibility
    }

    private val readyViews = WeakHashMap<WebView, Unit>()
    private var active: Selection? = null
    val hasSurface get() = active?.covered == true
    fun waitsForPage(view: WebView) = active?.let { it.view === view && it.covered } == true
    fun canSample(view: WebView) = active?.let { it.view === view && it.exposed } ?: true
    fun canCapture(view: WebView) = active?.view !== view || (!waitsForPage(view) && readyViews.containsKey(view))

    fun select(view: WebView, reading: TabReadingPosition?, trace: MenuTabsTrace?,
        coverCold: Boolean = true, retry: () -> Unit
    ) {
        cancel()
        val cold = !readyViews.containsKey(view)
        val selection = Selection(view, retry, trace, reading.takeIf { cold }, cold && coverCold)
        active = selection
        if (trace != null) trace.mark("page_handoff cold=$cold")
        if (selection.covered) {
            view.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            showSurface(Surface.LOADING, null)
            startDeadline(selection)
        } else if (!cold) {
            onPagePresented(view)
            overlayClosed()
        }
    }

    fun documentStarted(view: WebView) {
        val wasReady = readyViews.remove(view) != null
        val selection = active?.takeIf { it.view === view } ?: return
        invalidateDocument(selection)
        if (wasReady) selection.reading = null
        selection.appliedScroll = null
        // In-page navigation keeps the existing visibility transition and starts a new sample gate.
        selection.exposed = false
    }

    fun documentAvailable(view: WebView, url: String, finished: Boolean) {
        val selection = active?.takeIf { it.view === view && isCurrent(view) && view.url == url } ?: return
        if (finished) {
            if (selection.url != url) return
            selection.finished = true
            if (readyViews.containsKey(view)) {
                restoreAfterLoad(selection, url)
                return
            }
        } else {
            if (selection.url != null && selection.url != url) invalidateDocument(selection)
            selection.url = url
        }
        if (!readyViews.containsKey(view)) requestDocumentFrame(selection)
    }

    fun locationChanged(view: WebView, url: String) {
        val selection = active?.takeIf { it.view === view && it.url != null && view.url == url } ?: return
        if (selection.url == url || readyViews.containsKey(view)) return
        invalidateDocument(selection)
        selection.url = url
        requestDocumentFrame(selection)
    }

    fun failed(view: WebView) {
        val selection = active?.takeIf { it.view === view && it.covered && isCurrent(view) } ?: return
        showRecovery(selection, Surface.FAILED)
    }

    private fun startDeadline(selection: Selection) {
        selection.deadline?.let(handler::removeCallbacks)
        selection.deadline = Runnable {
            if (current(selection, selection.document) && selection.covered) showRecovery(selection, Surface.SLOW)
        }.also { handler.postDelayed(it, 2_500L) }
    }

    private fun showRecovery(selection: Selection, surface: Surface) {
        selection.recovery = true
        selection.trace?.mark(if (surface == Surface.SLOW) "page_wait_slow" else "page_wait_failed")
        selection.deadline?.let(handler::removeCallbacks)
        selection.deadline = null
        showSurface(surface) {
            if (active === selection && selection.covered && isCurrent(selection.view)) {
                invalidateDocument(selection)
                selection.recovery = false
                showSurface(Surface.LOADING, null)
                startDeadline(selection)
                selection.retry()
            }
        }
    }

    private fun requestDocumentFrame(selection: Selection) {
        if (selection.requested) return
        val url = selection.url ?: return
        val view = selection.view
        val document = selection.document
        if (!view.isAttachedToWindow) {
            if (selection.attachProbe == null) {
                selection.attachProbe = Runnable {
                    selection.attachProbe = null
                    if (current(selection, document)) requestDocumentFrame(selection)
                }.also(view::post)
            }
            return
        }
        selection.requested = true
        // CommitVisible can refer to Chromium's clear frame. Require a laid-out main
        // document before asking Chromium for the state of its next drawable frame.
        val script = """(() => {
            const root = document.body || document.documentElement;
            const bounds = root?.getBoundingClientRect();
            return location.href === ${JSONObject.quote(url)} && document.readyState !== 'loading' &&
                !!bounds && bounds.width > 0 && (bounds.height > 0 || document.readyState === 'complete');
        })()"""
        try {
            view.evaluateJavascript(script) { result ->
                if (!current(selection, document)) return@evaluateJavascript
                if (view.url != url) {
                    selection.requested = false
                    return@evaluateJavascript
                }
                if (result != "true") {
                    selection.requested = false
                    if (selection.probe == null && !selection.recovery) {
                        selection.probe = Runnable {
                            selection.probe = null
                            if (current(selection, document)) requestDocumentFrame(selection)
                        }.also { handler.postDelayed(it, 100L) }
                    }
                    return@evaluateJavascript
                }
                requestVisualState(selection, document)
            }
        } catch (_: IllegalStateException) {
            selection.requested = false
            failed(view)
        }
    }

    private fun requestVisualState(selection: Selection, document: Long) {
        val view = selection.view
        selection.trace?.mark("visual_request")
        try {
            view.postVisualStateCallback(document, object : WebView.VisualStateCallback() {
                override fun onComplete(requestId: Long) {
                    if (!current(selection, requestId)) {
                        selection.trace?.mark("visual_callback stale=true")
                        return
                    }
                    selection.trace?.mark("visual_callback stale=false")
                    selection.cancelFrame = awaitFrame(view) firstFrame@{
                        if (!current(selection, requestId)) return@firstFrame
                        selection.cancelFrame = null
                        val before = view.scrollX to view.scrollY
                        selection.reading?.takeIf { it.url == view.url }?.let {
                            view.scrollTo(it.x, it.y)
                            selection.appliedScroll = view.scrollX to view.scrollY
                            if (selection.finished || selection.appliedScroll == (it.x to it.y)) selection.reading = null
                        }
                        if (selection.appliedScroll != null && selection.appliedScroll != before) {
                            selection.cancelFrame = awaitFrame(view) {
                                if (current(selection, requestId)) {
                                    selection.cancelFrame = null
                                    present(selection)
                                }
                            }
                        } else present(selection)
                    }
                }
            })
        } catch (_: RuntimeException) {
            selection.requested = false
            failed(view)
        }
    }

    private fun present(selection: Selection) {
        readyViews[selection.view] = Unit
        selection.deadline?.let(handler::removeCallbacks)
        selection.deadline = null
        if (selection.covered) {
            selection.covered = false
            selection.view.importantForAccessibility = selection.accessibility
            showSurface(Surface.NONE, null)
        }
        selection.trace?.mark("page_presented")
        onPagePresented(selection.view)
        overlayClosed()
    }

    fun overlayClosed() {
        val selection = active ?: return
        if (selection.covered || selection.exposed || !readyViews.containsKey(selection.view) ||
            selection.cancelFrame != null || overlayIsOpen()) return
        val document = selection.document
        selection.cancelFrame = awaitFrame(selection.view) submitted@{
            if (!current(selection, document)) return@submitted
            selection.cancelFrame = null
            if (!overlayIsOpen()) {
                selection.exposed = true
                selection.trace?.mark("page_sample_eligible")
                onExposedFrame(selection.view)
            }
        }
    }

    private fun restoreAfterLoad(selection: Selection, url: String) {
        val wanted = selection.reading?.takeIf { it.url == url } ?: return
        val applied = selection.appliedScroll ?: return
        selection.reading = null
        selection.appliedScroll = null
        val view = selection.view
        if (view.scrollX == applied.first && view.scrollY == applied.second) view.scrollTo(wanted.x, wanted.y)
    }

    private fun current(selection: Selection, document: Long) = active === selection &&
        selection.document == document && selection.view.isAttachedToWindow && isCurrent(selection.view)

    private fun invalidateDocument(selection: Selection) {
        selection.document++
        selection.url = null
        selection.requested = false
        selection.finished = false
        selection.probe?.let(handler::removeCallbacks)
        selection.probe = null
        selection.attachProbe?.let(selection.view::removeCallbacks)
        selection.attachProbe = null
        selection.cancelFrame?.invoke()
        selection.cancelFrame = null
    }

    fun cancel() {
        val selection = active ?: return
        active = null
        invalidateDocument(selection)
        selection.deadline?.let(handler::removeCallbacks)
        if (selection.covered) {
            selection.view.importantForAccessibility = selection.accessibility
            showSurface(Surface.NONE, null)
        }
    }
}

private fun awaitWebViewFrame(view: WebView, onFrame: () -> Unit): () -> Unit {
    val commit = Runnable(onFrame)
    val renderCommit = Runnable { view.post(commit) }
    var registered = false
    val observer = view.viewTreeObserver
    val preDraw = OneShotPreDrawListener.add(view) {
        if (view.isHardwareAccelerated && observer.isAlive) {
            observer.registerFrameCommitCallback(renderCommit)
            registered = true
        } else {
            view.post(commit)
        }
    }
    view.invalidate()
    return {
        preDraw.removeListener()
        if (registered && observer.isAlive) observer.unregisterFrameCommitCallback(renderCommit)
        view.removeCallbacks(commit)
    }
}
