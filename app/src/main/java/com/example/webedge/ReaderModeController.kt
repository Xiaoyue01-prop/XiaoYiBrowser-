package com.example.webedge

import android.app.Activity
import android.view.MotionEvent
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Rect
import android.graphics.Typeface
import android.view.ActionMode
import android.view.Choreographer
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import android.util.Log
import androidx.core.view.doOnLayout
import androidx.dynamicanimation.animation.DynamicAnimation
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import org.json.JSONTokener
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

internal data class ReaderArticle(
    val title: String,
    val paragraphs: List<String>,
    val source: String,
    val author: String = "",
    val url: String = "",
    val languageTag: String = ""
)

/** Ảnh chụp tiến độ đọc để đẩy lên Live Update khi người dùng vuốt ra màn hình chính. */
internal data class ReadingSnapshot(val title: String, val host: String, val percent: Int)

/**
 * Reader Module: a separate reading surface attached to the active browser tab.
 * It never replaces or reloads the source WebView; closing it reveals the same page again.
 *
 * Thanh công cụ Reader: nút tròn Back ở ngoài cùng, viên thuốc Aa và ba chấm ở phía trong.
 * Bảng Aa và menu ba chấm bung ra từ chính nút được bấm,
 * phủ lên thanh công cụ, dùng đúng chuyển động morph của nút Tab ([LiquidMotionEngine]).
 * Mọi bề mặt kính đều đi qua [GlassSystem], tông kính theo màu giấy đọc (sáng / sepia / tối).
 */
internal class ReaderModeController(
    private val activity: Activity,
    private val root: FrameLayout,
    private val density: Float,
    private val topInset: () -> Int,
    private val bottomInset: () -> Int,
    private val leftInset: () -> Int,
    private val rightInset: () -> Int,
    private val dockEdge: () -> DockEdge,
    private val autoHide: () -> Boolean,
    private val toast: (String) -> Unit,
    /** Hộp thoại nhập chữ (dùng để xin API key dịch). onResult nhận null khi người dùng hủy. */
    private val askText: (title: String, message: String, current: String, onResult: (String?) -> Unit) -> Unit,
    private val onVisibilityChanged: (Boolean) -> Unit,
    private val speechAllowed: () -> Boolean = { false },
    private val selectionAllowed: () -> Boolean = { false },
    private val translateSelection: (String, String?) -> Unit = { _, _ -> },
    private val currencySelection: (String) -> Unit = {},
    private val unitSelection: (String) -> Unit = {},
    private val calculationSelection: (String) -> Unit = {},
    private val calendarSelection: (String) -> Unit = {},
    private val mapsSelection: (String) -> Unit = {},
    private val notesSelection: (String) -> Unit = {},
    private val searchSelection: (String) -> Unit = {},
    /** Gọi khi thoát Reader (chỉ khi bài còn đang mở): tiến độ đã đọc lúc thoát, để orb hiện lại cho tới khi rời trang. */
    private val onExited: (snapshot: ReadingSnapshot, articleUrl: String) -> Unit = { _, _ -> },
    private val initialGripSide: () -> GripSide = { GripSide.RIGHT },
    private val onGripTouch: (View, MotionEvent) -> Unit = { _, _ -> },
    private val onGripScroll: (View) -> Unit = {},
    private val onGripLayout: (View) -> Unit = {}
) {
    private enum class ReaderTheme(val label: String) { LIGHT("Sáng"), SEPIA("Sepia"), DARK("Tối") }
    private enum class SurfaceKind { OPTIONS, MENU }

    /** Một bề mặt kính đang mở (bảng Aa hoặc menu ba chấm) cùng lớp chắn chạm phía sau nó. */
    private class Surface(
        val kind: SurfaceKind,
        val scrim: View,
        val card: FrameLayout,
        val glass: BlurView,
        val content: LinearLayout,
        val origin: View,
        val fromStart: Boolean
    ) {
        var closing = false
        var started = false
    }

    private var overlay: FrameLayout? = null
    private var speechBanner: FrameLayout? = null
    private var closingSpeechBanner: FrameLayout? = null
    private var speechChoiceMenu: AnchoredChoiceMenu? = null
    private var speechDialog: GlassDialogController? = null
    private var readerToaster: ToastController? = null
    private var speechBannerLabel: TextView? = null
    private var speechBannerProgress: android.widget.ProgressBar? = null
    private val speechBannerHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val speechBannerTick = object : Runnable {
        override fun run() {
            val state = ReaderSpeechService.status
            if (overlay == null || !speechAllowed() || state?.preparing != true || state.url != article?.url) {
                removeSpeechBanner(animate = overlay != null && !exiting); return
            }
            updateSpeechBanner(state.progress)
            speechBannerHandler.postDelayed(this, 200L)
        }
    }

    // Reader uses the same Summit toolbar as web selection, but samples its own paper/text.
    private var readerSelection: SelectionPillController? = null
    fun closeSelection() { readerSelection?.close() }
    fun observeSelectionTouch(event: android.view.MotionEvent) { readerSelection?.observeTouch(event) }

    private var readerBlurTarget: BlurTarget? = null
    private var paperView: View? = null
    private var scrollContent: LinearLayout? = null
    private var scrollView: ScrollView? = null
    private var articleSource: TextView? = null
    private var articleTitle: TextView? = null
    // Summit uses platform Material themes and its own native selection ActionMode.
    // Keep the platform TextView; suppress only the AppCompat requirement for this class.
    @android.annotation.SuppressLint("AppCompatCustomView")
    private inner class ReaderBodyTextView : TextView(activity) {
        override fun startActionMode(callback: ActionMode.Callback): ActionMode? =
            startActionMode(callback, ActionMode.TYPE_FLOATING)

        override fun startActionMode(callback: ActionMode.Callback, type: Int): ActionMode? {
            if (type != ActionMode.TYPE_FLOATING) return null
            val wrapped = readerSelection?.wrap(this, callback) ?: return null
            return super.startActionMode(wrapped, type)?.also { mode ->
                runCatching { mode.hide(2000L) }
            }
        }
    }

    private var articleBody: TextView? = null
    private var articleMeta: TextView? = null
    private var article: ReaderArticle? = null
    private var followSpeech = true
    private var manualScrollUntil = 0L
    private var fingerDown = false
    private var highlighted: android.text.style.BackgroundColorSpan? = null
    private var highlightedView: TextView? = null
    private var highlightKey: Triple<String, Int, Int>? = null
    private var checkedTitle: CharSequence? = null
    private var checkedBody: CharSequence? = null
    private var lastAutoScroll = 0L
    private var displayedFingerprint = ""
    private val syncTick = object : Runnable {
        override fun run() {
            if (overlay == null || exiting) { clearSpeechHighlight(); return }
            syncSpeechHighlight()
            speechBannerHandler.postDelayed(this, if (ReaderSpeechService.status?.url == article?.url) 200L else 1000L)
        }
    }

    private fun clearSpeechHighlight() {
        val span = highlighted
        if (span != null) (highlightedView?.text as? android.text.Spannable)?.removeSpan(span)
        highlighted = null; highlightedView = null; highlightKey = null
    }

    private fun syncSpeechHighlight() {
        val state = ReaderSpeechService.status
        val title = articleTitle ?: return
        val body = articleBody ?: return
        val range = state?.sentence
        if (state == null || state.preparing || range == null || state.url != article?.url || !speechAllowed()) {
            clearSpeechHighlight(); return
        }
        val titleText = title.text; val bodyText = body.text
        if (titleText !== checkedTitle || bodyText !== checkedBody) {
            checkedTitle = titleText; checkedBody = bodyText
            displayedFingerprint = ReaderSpeechTimeline.fingerprint("$titleText\n\n$bodyText")
        }
        if (state.fingerprint != displayedFingerprint) { clearSpeechHighlight(); return }
        // Title and paragraphs are split before sentence synthesis.
        val offset = titleText.length + 2
        val target = if (range.end > offset) body else title
        val start = if (target === body) (range.start - offset).coerceAtLeast(0) else range.start
        val end = if (target === body) (range.end - offset).coerceAtMost(body.length()) else range.end.coerceAtMost(title.length())
        if (start !in 0 until end || end > target.length()) { clearSpeechHighlight(); return }
        val key = Triple(state.sessionKey, range.start, range.end)
        if (highlightKey != key || highlightedView !== target ||
            highlighted?.let { (target.text as? android.text.Spannable)?.getSpanStart(it) } != start) {
            clearSpeechHighlight()
            val spans = target.text as? android.text.Spannable ?: android.text.SpannableString(target.text).also {
                target.setText(it, TextView.BufferType.SPANNABLE)
            }
            val actual = target.text as? android.text.Spannable ?: spans
            val color = if (theme == ReaderTheme.DARK) Color.argb(95, 164, 133, 239) else Color.argb(75, 150, 112, 220)
            val span = android.text.style.BackgroundColorSpan(color)
            actual.setSpan(span, start, end, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            highlighted = span; highlightedView = target; highlightKey = key
        }
        val now = android.os.SystemClock.elapsedRealtime()
        if (!followSpeech || fingerDown || body.hasSelection() || surface != null || !activity.hasWindowFocus() ||
            now < manualScrollUntil || now - lastAutoScroll < 400L) return
        val scroll = scrollView ?: return
        val layout = target.layout ?: return
        val firstLine = layout.getLineForOffset(start)
        val lastLine = layout.getLineForOffset(end - 1)
        val top = (scrollContent?.top ?: 0) + target.top + target.totalPaddingTop + layout.getLineTop(firstLine)
        val bottom = (scrollContent?.top ?: 0) + target.top + target.totalPaddingTop + layout.getLineBottom(lastLine)
        val visibleTop = scroll.scrollY + scroll.paddingTop
        val visibleBottom = scroll.scrollY + scroll.height - scroll.paddingBottom
        if (top < visibleTop || (bottom > visibleBottom && top > visibleTop + (visibleBottom - visibleTop) / 2)) {
            val maxScroll = ((scroll.getChildAt(0)?.height ?: 0) - scroll.height + scroll.paddingTop + scroll.paddingBottom).coerceAtLeast(0)
            val destination = (top - scroll.paddingTop - dp(28)).coerceIn(0, maxScroll)
            if (kotlin.math.abs(destination - scroll.scrollY) > dp(8)) {
                lastAutoScroll = now
                scroll.smoothScrollTo(0, destination)
            }
        }
    }


    private var toolbar: FrameLayout? = null
    private var readerReach: ReaderReachFusion? = null
    var gripSide: GripSide = GripSide.RIGHT
        private set
    val gripSource: View? get() = scrollView
    val gripMoving: Boolean get() = readerReach?.moving == true
    val gripUiReady: Boolean get() = !exiting && surface == null &&
        readerSelection?.hasActiveSession != true && articleBody?.hasSelection() != true &&
        speechChoiceMenu?.isShowing != true && speechDialog?.isShowing != true &&
        overlay?.let { LiquidMotionEngine.acceptsInput(it) } == true &&
        toolbar?.let { it.isShown && it.isLaidOut && it.alpha >= .99f } == true

    fun cancelGripMove() { readerReach?.cancel() }

    fun moveGrip(side: GripSide, allowed: () -> Boolean, committed: () -> Unit) {
        if (!gripUiReady || gripMoving || side == gripSide || side == GripSide.UNKNOWN) return
        barCompactMotion?.cancel(); barCompactMotion = null
        barCompact = false; barCompactProgress = 0f; scrollAccum = 0
        pillFrame?.let { it.scaleX = 1f; it.scaleY = 1f }
        readerReach?.move(side, { gripUiReady && allowed() }) {
            gripSide = side
            committed()
        }
    }
    private var aaButton: TextView? = null
    private var moreButton: View? = null
    private var pillFrame: FrameLayout? = null
    private var barCompact = false
    private var barCompactProgress = 0f
    private var barCompactMotion: AnimationSystem.FloatSpringHandle? = null
    private var scrollAccum = 0

    private var surface: Surface? = null
    private val surfaceDividers = mutableListOf<View>()
    private val settingsOptionRows = mutableListOf<Pair<LinearLayout, () -> Int>>()

    // Dịch bài sang tiếng Việt. translated[0] = tiêu đề, translated[i + 1] = đoạn i; null = chưa dịch xong.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var translateJob: Job? = null
    private var translated: Array<String?>? = null
    private var showTranslated = false

    private var exiting = false
    // View (banner gợi ý) mà Reader đã bung ra từ đó; thoát thì thu ngược về đúng chỗ này nếu nó còn trên màn hình.
    private var openedFrom: WeakReference<View>? = null
    private var isSerif = false
    private var fontSizeSp = 18f
    private var widthMode = 1
    private var theme = ReaderTheme.LIGHT

    val isActive: Boolean get() = overlay != null
    val isSurfaceOpen: Boolean get() = surface != null

    /** [origin] khác null: Reader bung ra từ view đó ([LiquidMotionEngine]) thay vì thanh công cụ trượt lên. */
    fun show(value: ReaderArticle, origin: View? = null, originRect: android.graphics.RectF? = null, onOpened: (() -> Unit)? = null) {
        if (isActive) return
        surface = null
        exiting = false
        article = value
        gripSide = initialGripSide().let { if (it == GripSide.UNKNOWN) GripSide.RIGHT else it }
        isSerif = false
        fontSizeSp = 18f
        widthMode = 1
        theme = if (GlassSystem.isDarkPage()) ReaderTheme.DARK else ReaderTheme.LIGHT

        val layer = FrameLayout(activity).apply {
            setBackgroundColor(backgroundColor())
            isClickable = true
            isFocusable = true
        }
        overlay = layer
        buildArticleContent(layer, value)
        // Attach the Reader BlurTarget to the window before creating any BlurView.
        // BlurView needs an attached target to capture the live Reader text behind the glass.
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        buildToolbar(layer)
        applyPalette()
        onVisibilityChanged(true)
        followSpeech = true; manualScrollUntil = 0L; fingerDown = false
        speechBannerHandler.removeCallbacks(syncTick)
        speechBannerHandler.post(syncTick)
        if (ReaderSpeechService.status?.preparing == true) watchSpeechBanner()

        val morphOrigin = origin?.takeIf { it.isAttachedToWindow }
        fun opened() {
            if (overlay === layer && !exiting) onOpened?.invoke()
        }
        if (morphOrigin != null || originRect != null) {
            // Only a live banner is a valid return target; a dismissed library row is not.
            openedFrom = morphOrigin?.let { WeakReference(it) }
            // Chờ layout xong (có khung thật) rồi mới morph; layout chạy trước khi vẽ nên không lộ khung hình toàn màn hình.
            layer.doOnLayout {
                if (overlay !== layer || exiting) return@doOnLayout
                val started = LiquidMotionEngine.open(
                    layer,
                    origin = morphOrigin,
                    originRect = originRect,
                    onEnd = { opened() },
                    endCornerRadiusPx = 0f,
                    springSpec = AnimationSystem.MENU_MORPH,
                    // Vỏ giấy đặc ngay từ banner; chữ và thanh công cụ hiện muộn hơn để không bị bóp méo khi vỏ còn nhỏ.

                    contentViews = { listOfNotNull(readerBlurTarget, toolbar) },
                    contentStart = 0.15f,
                    contentSpan = 0.4f
                )
                if (!started) opened()
            }
            return
        }

        // Thanh công cụ trượt/hiện nhẹ lên đúng chỗ thanh địa chỉ của trình duyệt vừa nhường lại.
        val bar = toolbar ?: run { opened(); return }
        // Giữ thanh gần như vô hình cho tới khi BlurView vẽ xong khung hình mờ thật đầu tiên,
        // để không có vài khung hình kính trong chạy trước kính mờ.
        bar.alpha = 0.01f
        bar.translationY = dp(16).toFloat()
        afterFirstGlassFrame(pillFrame ?: bar) {
            if (overlay !== layer || exiting) return@afterFirstGlassFrame
            AnimationSystem.spring(bar, DynamicAnimation.TRANSLATION_Y, 0f, AnimationSystem.MENU_MORPH)
            AnimationSystem.fade(bar, 1f, AnimationSystem.QUICK)
            opened()
        }
    }

    /** Chạy [action] một lần, sau khi [anchor] vẽ khung hình đầu và thêm 2 nhịp vsync (có hạn chót phòng hờ). */
    private fun afterFirstGlassFrame(anchor: View, action: () -> Unit) {
        var done = false
        fun run() {
            if (done) return
            done = true
            action()
        }
        val choreographer = Choreographer.getInstance()
        val observer = anchor.viewTreeObserver
        if (observer.isAlive) {
            observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (anchor.viewTreeObserver.isAlive) anchor.viewTreeObserver.removeOnPreDrawListener(this)
                    choreographer.postFrameCallback { choreographer.postFrameCallback { run() } }
                    return true
                }
            })
        }
        anchor.postDelayed({ run() }, 160L)
    }

    /** Back first closes the open Aa/menu surface; a second Back exits the Reader Module. */
    fun handleBack(): Boolean {
        if (!isActive) return false
        if (speechDialog?.isShowing == true) { speechDialog?.cancelCurrent(); return true }
        if (speechChoiceMenu?.handleBack() == true) return true
        if (readerSelection?.hasActiveSession == true) { closeSelection(); return true }
        if (surface != null) {
            closeSurface()
        } else {
            exit()
        }
        return true
    }

    fun dismissMenusForRotation() {
        cancelGripMove()
        dismissSpeechChoices()
        closeSelection()
        closeSurface(immediate = true)
    }

    fun updateInsets() {
        val current = overlay ?: return
        val scroll = scrollView ?: return
        scroll.setPadding(leftInset(), topInset() + dp(22), rightInset(), bottomInset() + dp(96))
        toolbar?.let { view ->
            (view.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                applyBarMargins(lp)
                view.layoutParams = lp
            }
        }
        surface?.let { s ->
            (s.card.layoutParams as? FrameLayout.LayoutParams)?.let { lp ->
                applySurfaceMargins(lp, s.origin, current)
                s.card.layoutParams = lp
            }
        }
        current.requestLayout()
    }

    /** Phần trăm bài đã cuộn qua (0..100), tính theo toàn bộ quãng cuộn của bài. */
    fun readingPercent(): Int {
        val scroll = scrollView ?: return 0
        val child = scroll.getChildAt(0) ?: return 0
        val range = child.height + scroll.paddingTop + scroll.paddingBottom - scroll.height
        if (range <= 0) return 100
        return (scroll.scrollY * 100f / range).roundToInt().coerceIn(0, 100)
    }

    fun readingSnapshot(): ReadingSnapshot? {
        if (!isActive) return null
        val current = article ?: return null
        return ReadingSnapshot(current.title, current.source, readingPercent())
    }

    fun exit(immediate: Boolean = false) {
        val layer = overlay ?: return
        if (exiting) return
        cancelGripMove()
        closeSelection()
        dismissSpeechChoices()
        readerToaster?.clear(); readerToaster = null
        if (surface != null) closeSurface(immediate = true)
        val bar = toolbar
        if (immediate || bar == null || !layer.isLaidOut) {
            finishExit(layer)
            return
        }
        exiting = true
        val from = openedFrom?.get()
        if (from != null && from.isAttachedToWindow) {
            // Thu ngược về đúng banner đã bung ra.
            LiquidMotionEngine.close(layer, AnimationSystem.MENU_MORPH_CLOSE) {
                if (overlay === layer) finishExit(layer)
            }
            return
        }
        // Thanh công cụ hạ xuống và cả lớp đọc mờ đi, để lộ lại thanh địa chỉ của trình duyệt ở đúng chỗ cũ.
        AnimationSystem.spring(bar, DynamicAnimation.TRANSLATION_Y, dp(12).toFloat(), AnimationSystem.MENU_MORPH_CLOSE)
        AnimationSystem.fade(layer, 0f, AnimationSystem.QUICK) {
            if (overlay === layer) finishExit(layer)
        }
    }

    fun destroy() {
        cancelGripMove()
        closeSelection()
        dismissSpeechChoices()
        readerToaster?.clear(); readerToaster = null
        removeSpeechBanner()
        val layer = overlay ?: return
        surface?.let { LiquidMotionEngine.cancel(it.card) }
        LiquidMotionEngine.cancel(layer)
        AnimationSystem.cancel(layer)
        toolbar?.let(AnimationSystem::cancel)
        root.removeView(layer)
        clearViews()
    }

    private fun finishExit(layer: FrameLayout) {
        if (overlay !== layer) return
        LiquidMotionEngine.cancel(layer)
        AnimationSystem.cancel(layer)
        toolbar?.let(AnimationSystem::cancel)
        // Chụp tiến độ trước khi gỡ view (sau clearViews thì không tính được nữa).
        val snapshot = readingSnapshot()
        val articleUrl = article?.url.orEmpty()
        root.removeView(layer)
        clearViews()
        onVisibilityChanged(false)
        if (snapshot != null) onExited(snapshot, articleUrl)
    }

    private fun clearViews() {
        cancelGripMove()
        readerReach = null
        closeSelection()
        readerSelection = null
        dismissSpeechChoices()
        readerToaster?.clear(); readerToaster = null
        speechBannerHandler.removeCallbacks(syncTick)
        clearSpeechHighlight()
        checkedTitle = null; checkedBody = null; displayedFingerprint = ""; lastAutoScroll = 0L
        removeSpeechBanner()
        translateJob?.cancel()
        translateJob = null
        translated = null
        showTranslated = false
        // Trả tông kính về nền của trang web đang xem.
        GlassSystem.overrideTone(null)
        overlay = null
        openedFrom = null
        readerBlurTarget = null
        paperView = null
        scrollContent = null
        scrollView = null
        articleSource = null
        articleTitle = null
        articleBody = null
        articleMeta = null
        article = null
        toolbar = null
        aaButton = null
        moreButton = null
        pillFrame = null
        barCompactMotion?.cancel()
        barCompactMotion = null
        barCompactProgress = 0f
        barCompact = false
        scrollAccum = 0
        surface = null
        surfaceDividers.clear()
        settingsOptionRows.clear()
        exiting = false
    }

    // ---------------------------------------------------------------------------------------------
    // Nội dung bài
    // ---------------------------------------------------------------------------------------------

    private fun buildArticleContent(layer: FrameLayout, value: ReaderArticle) {
        val scroll = object : ScrollView(activity) {
            // TextView asks its parents to reveal the moving selection line. Reduce only
            // that logical viewport, leaving the paper, padding and text drawing intact.
            override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect): Int {
                val normal = super.computeScrollDeltaToGetChildRectOnScreen(rect)
                if (readerSelection?.hasActiveSession != true || articleBody?.hasSelection() != true ||
                    rect.top <= scrollY || rect.height() >= height) return normal

                val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
                val gestures = rootWindowInsets?.getInsets(WindowInsets.Type.mandatorySystemGestures())
                val reserve = SelectionSmoothPolicy.reservePx(resources.displayMetrics.density,
                    height, gestures?.bottom ?: 0, landscape)
                var visibleBottom = height - bottomInset() - reserve
                if (!landscape) toolbar?.takeIf { it.isShown && it.isLaidOut }?.let {
                    visibleBottom = minOf(visibleBottom, it.y.toInt())
                }
                // Keep the entire line visible even at large font sizes.
                val delta = rect.bottom - scrollY - maxOf(visibleBottom, rect.height())
                return if (delta > 0) maxOf(normal, delta) else normal
            }

            override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
                when (ev.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> fingerDown = true
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                        fingerDown = false
                        manualScrollUntil = android.os.SystemClock.elapsedRealtime() + 8000L
                    }
                }
                onGripTouch(this, ev)
                return super.dispatchTouchEvent(ev)
            }
        }.apply {
            isFillViewport = false
            clipToPadding = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(leftInset(), topInset() + dp(22), rightInset(), bottomInset() + dp(96))
        }
        scrollView = scroll
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(horizontalPadding(), dp(14), horizontalPadding(), dp(24))
        }
        scrollContent = content

        val source = TextView(activity).apply {
            text = value.source.uppercase()
            textSize = 11f
            letterSpacing = 0.12f
            setTextColor(secondaryColor())
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        }
        articleSource = source
        content.addView(source, LinearLayout.LayoutParams(-1, -2))

        val title = ReaderBodyTextView().apply {
            text = value.title
            textSize = 29f
            setTextColor(primaryColor())
            typeface = Typeface.create("sans-serif", Typeface.BOLD)
            includeFontPadding = false
            setLineSpacing(dp(3).toFloat(), 1.02f)
            setTextIsSelectable(true)
        }
        articleTitle = title
        val titleLp = LinearLayout.LayoutParams(-1, -2)
        titleLp.topMargin = dp(12)
        content.addView(title, titleLp)

        if (value.author.isNotBlank()) {
            val meta = TextView(activity).apply {
                text = value.author
                textSize = 12.5f
                setTextColor(secondaryColor())
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            articleMeta = meta
            val metaLp = LinearLayout.LayoutParams(-1, -2)
            metaLp.topMargin = dp(12)
            content.addView(meta, metaLp)
        }

        val body = ReaderBodyTextView().apply {
            text = value.paragraphs.joinToString("\n\n")
            textSize = fontSizeSp
            setTextColor(primaryColor())
            typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            includeFontPadding = false
            setLineSpacing(dp(6).toFloat(), 1.16f)
            setTextIsSelectable(true)
        }
        articleBody = body
        val bodyLp = LinearLayout.LayoutParams(-1, -2)
        bodyLp.topMargin = dp(24)
        content.addView(body, bodyLp)

        scroll.addOnLayoutChangeListener { view, l, t, r, b, ol, ot, or, ob ->
            if (l != ol || t != ot || r != or || b != ob) onGripLayout(view)
        }
        scroll.addView(content, FrameLayout.LayoutParams(-1, -2))
        // Reader owns a target around its scrolling article so the glass blurs the text directly beneath it.
        // Lớp giấy nằm TRONG target (dưới ScrollView) để ảnh mờ có màu nền thật như WebView ở trình duyệt,
        // nếu không kính sẽ trong suốt và lộ thanh công cụ nằm dưới thẻ bung.
        val target = BlurTarget(activity)
        readerBlurTarget = target
        readerSelection = SelectionPillController(
            activity = activity, root = { layer }, blurTarget = { target }, density = density,
            liveAffine = true,
            allowed = { candidate ->
                (candidate === articleBody || candidate === articleTitle) && overlay === layer &&
                    candidate.isShown && !exiting && surface == null && selectionAllowed()
            },
            translate = translateSelection, openCurrency = currencySelection, openUnit = unitSelection, openCalculation = calculationSelection, openCalendar = calendarSelection, openMaps = mapsSelection, openNotes = notesSelection, search = searchSelection, message = toast
        )
        val paper = View(activity).apply { setBackgroundColor(backgroundColor()) }
        paperView = paper
        target.addView(paper, FrameLayout.LayoutParams(-1, -1))
        target.addView(scroll, FrameLayout.LayoutParams(-1, -1))
        layer.addView(target, FrameLayout.LayoutParams(-1, -1))
        applyPalette()
    }

    // ---------------------------------------------------------------------------------------------
    // Thanh công cụ Reader: [‹] [Aa ⋯]  ↔  [Aa ⋯] [‹]
    // ---------------------------------------------------------------------------------------------

    private fun buildToolbar(layer: FrameLayout) {
        val glassTarget = readerBlurTarget ?: return
        val barHeight = Constants.BOTTOM_BAR_HEIGHT_DP

        val back = glassCircle(
            glassTarget, GlassSystem.Preset.TOOLBAR_BUTTON, Icons.ARROW_BACK, 13, "Thoát Reader"
        ) { exit() }
        // Giữ nguyên preset kính của viên thuốc cũ, chỉ đổi kích thước và nội dung.
        val pill = FrameLayout(activity).apply {
            background = roundedDrawable(GlassSystem.Preset.ADDRESS_BAR.radiusDp * density, Color.TRANSPARENT)
            clipToOutline = true
            clipChildren = true
        }
        pillFrame = pill
        pill.addView(
            GlassSystem.createBlurView(
                activity, glassTarget, GlassSystem.Preset.ADDRESS_BAR, density, GlassSystem.isDarkPage()
            ).apply {
                isClickable = false
                isFocusable = false
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        val pillRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), 0, dp(4), 0)
        }
        val aa = TextView(activity).apply {
            text = "Aa"
            contentDescription = "Kiểu hiển thị"
            gravity = Gravity.CENTER
            textSize = 16f
            typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
            GlassSystem.setGlassTextPalette(this)
            background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 2f, 3f)
            isClickable = true
            isFocusable = true
            setOnClickListener { _ -> openOptions() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_PILL)
        }
        aaButton = aa
        pillRow.addView(aa, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        val more = FrameLayout(activity).apply {
            contentDescription = "Mở menu Reader"
            isClickable = true
            isFocusable = true
            background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 2f, 3f)
            addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.MORE_HORIZ, ICON_BASE))
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.CENTER))
            setOnClickListener { _ -> openMenu() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_PILL)
        }
        moreButton = more
        pillRow.addView(more, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        pill.addView(pillRow, FrameLayout.LayoutParams(-1, -1))

        val bar = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
        }
        toolbar = bar
        val sampler = GlassSystem.createRailFusionBlurView(activity, glassTarget, density).apply {
            visibility = View.INVISIBLE
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val pad = dp(12)
        // Extra sampler margin keeps the lens/rim inside its render bounds on both edges.
        bar.addView(sampler, FrameLayout.LayoutParams(-1, dp(barHeight) + 2 * pad, Gravity.LEFT or Gravity.CENTER_VERTICAL).apply {
            leftMargin = -pad; rightMargin = -pad
        })
        bar.addView(back, FrameLayout.LayoutParams(dp(barHeight), dp(barHeight), Gravity.LEFT or Gravity.CENTER_VERTICAL))
        bar.addView(pill, FrameLayout.LayoutParams(dp(112), dp(barHeight), Gravity.LEFT or Gravity.CENTER_VERTICAL))
        readerReach = ReaderReachFusion(bar, back, pill, sampler, dp(8), density, gripSide)

        val barLp = FrameLayout.LayoutParams(-1, dp(barHeight), Gravity.BOTTOM)
        applyBarMargins(barLp)
        layer.addView(bar, barLp)

        // Thu nhỏ tại chỗ khi cuộn, không làm mất các nút điều khiển.
        scrollView?.setOnScrollChangeListener { view, _, scrollY, _, oldScrollY ->
            onGripScroll(view)
            if (gripMoving) cancelGripMove()
            val dy = scrollY - oldScrollY
            if (scrollY <= dp(24)) {
                scrollAccum = 0
                setBarCompact(false)
            } else if (dy > 0) {
                scrollAccum = maxOf(scrollAccum, 0) + dy
                if (scrollAccum > dp(24)) setBarCompact(true)
            } else if (dy < 0) {
                scrollAccum = minOf(scrollAccum, 0) + dy
                if (scrollAccum < -dp(24)) setBarCompact(false)
            }
        }
    }

    /** Thu gọn thanh Reader bằng liquid fusion: hút nút Back vào viên thuốc và nhả ngược ra khi cuộn lên. */
    private fun setBarCompact(compact: Boolean) {
        if (exiting || surface != null || gripMoving) return
        if (compact && !autoHide()) return
        val target = if (compact) 1f else 0f
        if (compact == barCompact && (barCompactMotion?.isRunning == true ||
                kotlin.math.abs(barCompactProgress - target) < .001f)) return
        val pill = pillFrame ?: return
        if (pill.width == 0) return
        barCompact = compact
        barCompactMotion?.cancel()
        val spec = if (compact) LiquidFusionGeometry.COMPACT_SPEC else LiquidFusionGeometry.EXPAND_SPEC
        fun applyProgress(value: Float) {
            val p = value.coerceIn(0f, 1f)
            barCompactProgress = p
            val reach = readerReach
            if (reach != null) {
                reach.applyCompact(p)
            } else {
                val scale = 1f - .14f * p
                pill.pivotX = if (gripSide == GripSide.LEFT) 0f else pill.width.toFloat()
                pill.pivotY = pill.height / 2f
                pill.scaleX = scale
                pill.scaleY = scale
            }
        }
        applyProgress(barCompactProgress)
        val frameRateOwner = Any()
        AnimationSystem.boostFrameRate(pill, frameRateOwner)
        barCompactMotion = AnimationSystem.springFloat(
            from = barCompactProgress, to = target, spec = spec,
            minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
            onUpdate = { applyProgress(it) },
            onEnd = { canceled, _, _ ->
                AnimationSystem.releaseFrameRate(pill, frameRateOwner)
                if (!canceled) applyProgress(target)
            }
        )
    }

    /** Nút tròn kính giống nút quay lại / nút ba chấm của thanh dưới trình duyệt. */
    private fun glassCircle(
        target: BlurTarget,
        preset: GlassSystem.Preset,
        iconPath: String,
        iconPaddingDp: Int,
        description: String,
        onClick: () -> Unit
    ): FrameLayout {
        val button = FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            clipChildren = true
            clipToPadding = true
            background = roundedDrawable(preset.radiusDp * density, Color.TRANSPARENT)
            clipToOutline = true
            contentDescription = description
        }
        button.addView(
            GlassSystem.createBlurView(activity, target, preset, density, GlassSystem.isDarkPage()).apply {
                isClickable = false
                isFocusable = false
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        button.addView(
            ImageView(activity).apply {
                setImageDrawable(PathIcon(iconPath, ICON_BASE))
                setPadding(dp(iconPaddingDp), dp(iconPaddingDp), dp(iconPaddingDp), dp(iconPaddingDp))
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        button.setOnClickListener { _ -> onClick() }
        AnimationSystem.press(button, Constants.PRESS_SCALE_BTN)
        return button
    }

    private fun applyBarMargins(lp: FrameLayout.LayoutParams) {
        lp.leftMargin = leftInset() + dp(14)
        lp.rightMargin = rightInset() + dp(14)
        lp.bottomMargin = bottomInset() + dp(10)
        lp.gravity = Gravity.BOTTOM or Gravity.LEFT
        lp.width = -1
    }

    private fun readerDockEdge(): DockEdge = if (gripSide == GripSide.LEFT) DockEdge.LEFT else DockEdge.RIGHT

    private fun applySurfaceMargins(lp: FrameLayout.LayoutParams, origin: View, layer: View) {
        val left = leftInset() + dp(14)
        val right = layer.width - rightInset() - dp(14)
        val box = LiquidMotionEngine.boundsOnScreen(origin)
        val loc = IntArray(2).also(layer::getLocationOnScreen)
        val fromLeft = readerDockEdge() == DockEdge.LEFT
        val x = if (fromLeft) box?.left?.toInt()?.minus(loc[0]) ?: left
            else box?.right?.toInt()?.minus(loc[0])?.minus(lp.width) ?: (right - lp.width)
        lp.gravity = Gravity.BOTTOM or Gravity.LEFT
        lp.leftMargin = x.coerceIn(left, (right - lp.width).coerceAtLeast(left))
        lp.rightMargin = 0
        lp.bottomMargin = bottomInset() + dp(10)
    }

    // ---------------------------------------------------------------------------------------------
    // Bề mặt kính bung ra từ nút (dùng chung chuyển động morph của nút Tab)
    // ---------------------------------------------------------------------------------------------

    private fun openSurface(
        kind: SurfaceKind,
        origin: View,
        fromStart: Boolean,
        widthDp: Int,
        build: (LinearLayout) -> Unit
    ) {
        val layer = overlay ?: return
        val glassTarget = readerBlurTarget ?: return
        if (surface != null || exiting || gripMoving) return
        // The morph engine expects an unscaled parent for its real-source bounds.
        // Restore the small pill before opening either panel, without touching its glass.
        barCompactMotion?.cancel()
        barCompactMotion = null
        barCompact = false
        barCompactProgress = 0f
        scrollAccum = 0
        pillFrame?.let { it.scaleX = 1f; it.scaleY = 1f }
        closeSelection()
        val preset = GlassSystem.Preset.MENU_CARD

        // Lớp chắn chạm nằm trên thanh công cụ: chạm ra ngoài thì đóng, nút bên dưới không bấm xuyên được.
        val scrim = View(activity).apply {
            isClickable = true
            setOnClickListener { _ -> closeSurface() }
        }
        layer.addView(scrim, FrameLayout.LayoutParams(-1, -1))

        val card = FrameLayout(activity).apply {
            background = roundedDrawable(preset.radiusDp * density, Color.TRANSPARENT)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
            isClickable = true
            isFocusable = true
            foreground = GlassSystem.createBorder(preset.radiusDp, density, GlassSystem.isDarkPage())
            // Giữ gần như vô hình cho tới khi BlurView vẽ xong khung hình thật đầu tiên.
            alpha = 0.01f
        }
        val glass = GlassSystem.createBlurView(
            activity, glassTarget, preset, density, GlassSystem.isDarkPage(), rim = false, liveAffine = true
        ).apply {
            isClickable = false
            isFocusable = false
        }
        card.addView(glass, FrameLayout.LayoutParams(-1, -1))

        val content = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        surfaceDividers.clear()
        settingsOptionRows.clear()
        build(content)
        // V3 adds two Reader actions. Measure once to cap the menu on compact/landscape screens.
        val maxMenuHeight = ((if (layer.height > 0) layer.height else root.height) - topInset() - bottomInset() - dp(32)).coerceAtLeast(dp(96))
        val menuScroll = ScrollView(activity).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = false
            addView(content, FrameLayout.LayoutParams(-1, -2))
        }
        val available = (if (layer.width > 0) layer.width else root.width) - leftInset() - rightInset() - dp(28)
        val width = minOf(dp(widthDp), available).coerceAtLeast(1)
        content.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        if (content.measuredHeight <= maxMenuHeight) {
            menuScroll.removeView(content)
            card.addView(content, FrameLayout.LayoutParams(-1, -2))
        } else card.addView(menuScroll, FrameLayout.LayoutParams(-1, maxMenuHeight))
        val lp = FrameLayout.LayoutParams(
            width, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM or (if (fromStart) Gravity.START else Gravity.END)
        )
        applySurfaceMargins(lp, origin, layer)
        layer.addView(card, lp)
        card.bringToFront()

        val state = Surface(kind, scrim, card, glass, content, origin, fromStart)
        surface = state
        recolorSurface()

        val sync = GlassSystem.BlurSync(glassTarget, glass)
        sync.hold(300)

        fun start() {
            if (surface !== state || state.started || state.closing) return
            if (card.width <= 0 || card.height <= 0) return
            state.started = true
            sync.hold(250)
            // Giống nút Tab: nút nảy lên trước rồi thẻ mới nở ra từ đó, cùng spring mặc định.
            val canPop = origin.isShown && origin.alpha > 0.9f
            val opened = LiquidMotionEngine.open(
                card,
                origin,
                endCornerRadiusPx = preset.radiusDp * density,
                springSpec = AnimationSystem.MENU_OPEN,

                // Ảnh blur được bù transform để luôn khớp toạ độ bài đọc phía sau, không bị phóng theo vỏ thẻ.
                glass = glass,
                contentViews = { listOf<View>(content) },
                contentStart = 0f,
                contentSpan = 0.25f,
                popScale = if (canPop) Constants.MENU_POP_SCALE else 1f,
                popTowardTarget = if (canPop) Constants.MENU_POP_TOWARD else 0f,
                popDelayMs = if (canPop) Constants.MENU_POP_DELAY_MS else 0L,
                popMaxDistancePx = dp(Constants.TAB_POP_MAX_DP).toFloat()
            )
            if (!opened) AnimationSystem.enter(card)
        }

        // Nền thẻ đã đặc nên không cần chờ BlurView: bung ngay khi có kích thước, như nút Tab.
        card.post { start() }
        val observer = card.viewTreeObserver
        if (observer.isAlive) {
            observer.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
                override fun onPreDraw(): Boolean {
                    if (card.viewTreeObserver.isAlive) card.viewTreeObserver.removeOnPreDrawListener(this)
                    card.post { start() }
                    return true
                }
            })
        }
        card.postDelayed({ start() }, 120L)
    }

    private fun closeSurface(immediate: Boolean = false) {
        val state = surface ?: return
        if (immediate) {
            removeSurface(state)
            return
        }
        if (state.closing) return
        state.closing = true
        GlassSystem.BlurSync(readerBlurTarget ?: state.card, state.glass).hold(250)
        // Thu ngược về nút đã bấm với spring đóng của menu ba chấm.
        LiquidMotionEngine.close(state.card, AnimationSystem.MENU_MORPH_CLOSE) { removeSurface(state) }
    }

    private fun removeSurface(state: Surface) {
        if (surface !== state) return
        LiquidMotionEngine.cancel(state.card)
        AnimationSystem.cancel(state.card)
        overlay?.removeView(state.card)
        overlay?.removeView(state.scrim)
        surface = null
        surfaceDividers.clear()
        settingsOptionRows.clear()
    }

    // ---------------------------------------------------------------------------------------------
    // Bảng Aa: kiểu hiển thị
    // ---------------------------------------------------------------------------------------------

    private fun openOptions() {
        val origin = aaButton ?: return
        openSurface(SurfaceKind.OPTIONS, origin, fromStart = false, widthDp = 320) { body ->
            body.setPadding(dp(18), dp(16), dp(18), dp(16))

            val sizeRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            sizeRow.addView(panelText("Cỡ chữ", 13f, true), LinearLayout.LayoutParams(0, -2, 1f))
            val sizeLabel = panelText("${fontSizeSp.toInt()}", 12f, false, secondary = true).apply { gravity = Gravity.CENTER }
            fun updateSize() {
                sizeLabel.text = "${fontSizeSp.toInt()}"
                articleBody?.textSize = fontSizeSp
            }
            sizeRow.addView(chip(Icons.MINUS, "Giảm cỡ chữ") {
                fontSizeSp = (fontSizeSp - 1f).coerceAtLeast(14f)
                updateSize()
            }, LinearLayout.LayoutParams(dp(36), dp(34)))
            sizeRow.addView(sizeLabel, LinearLayout.LayoutParams(dp(54), -2))
            sizeRow.addView(chip(Icons.PLUS, "Tăng cỡ chữ") {
                fontSizeSp = (fontSizeSp + 1f).coerceAtMost(28f)
                updateSize()
            }, LinearLayout.LayoutParams(dp(36), dp(34)))
            body.addView(sizeRow)

            addGap(body, 14)
            body.addView(panelText("Phông chữ", 13f, true))
            val fontRow = optionRow(
                listOf("Sans-serif", "Serif"),
                selectedProvider = { if (isSerif) 1 else 0 }
            ) { index ->
                isSerif = index == 1
                applyFont()
            }
            val fontLp = LinearLayout.LayoutParams(-1, dp(38))
            fontLp.topMargin = dp(7)
            body.addView(fontRow, fontLp)

            addGap(body, 14)
            body.addView(panelText("Màu nền", 13f, true))
            val themeRow = optionRow(
                listOf("Sáng", "Sepia", "Tối"),
                selectedProvider = { theme.ordinal }
            ) { index ->
                theme = ReaderTheme.values()[index]
                applyPalette()
            }
            val themeLp = LinearLayout.LayoutParams(-1, dp(38))
            themeLp.topMargin = dp(7)
            body.addView(themeRow, themeLp)

            addGap(body, 14)
            body.addView(panelText("Độ rộng nội dung", 13f, true))
            val widthRow = optionRow(
                listOf("Hẹp", "Vừa", "Rộng"),
                selectedProvider = { widthMode }
            ) { index ->
                widthMode = index
                applyWidth()
            }
            val widthLp = LinearLayout.LayoutParams(-1, dp(38))
            widthLp.topMargin = dp(7)
            body.addView(widthRow, widthLp)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Menu ba chấm: hàng nút nhanh + danh sách, như menu trang của Safari
    // ---------------------------------------------------------------------------------------------

    private fun openMenu() {
        val origin = moreButton ?: return
        openSurface(SurfaceKind.MENU, origin, fromStart = false, widthDp = 270) { body ->
            body.setPadding(dp(8), dp(10), dp(8), dp(8))

            val quick = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            quick.addView(menuAction(Icons.SHARE, "Chia sẻ") {
                closeSurface()
                shareArticle()
            }, LinearLayout.LayoutParams(0, dp(60), 1f))
            quick.addView(menuAction(Icons.COPY, "Sao chép") {
                closeSurface()
                copyLink()
            }, LinearLayout.LayoutParams(0, dp(60), 1f))
            quick.addView(menuAction(Icons.ARROW_UP, "Đầu bài") {
                closeSurface()
                scrollView?.smoothScrollTo(0, 0)
            }, LinearLayout.LayoutParams(0, dp(60), 1f))
            body.addView(quick, LinearLayout.LayoutParams(-1, -2))

            val speech = ReaderSpeechService.status
            val sameArticle = speech != null && speech.url == article?.url
            val showTranslate = shouldShowTranslateAction()
            val canUseSpeech = speechAllowed()
            if (showTranslate || canUseSpeech) addDivider(body)

            if (showTranslate) {
                body.addView(menuRow(Icons.TRANSLATE, translateLabel(), null) {
                    closeSurface()
                    onTranslateClicked()
                }, LinearLayout.LayoutParams(-1, dp(46)))
            }

            if (canUseSpeech) {
                val label = when {
                    !sameArticle -> "Nghe bài viết"
                    speech?.preparing == true -> "Hủy chuẩn bị"
                    speech?.playing == true -> "Tạm dừng đọc"
                    else -> "Tiếp tục đọc"
                }
                val primaryIcon = when {
                    !sameArticle -> Icons.HEADPHONES
                    speech?.preparing == true -> Icons.CLOSE
                    speech?.playing == true -> Icons.PAUSE_OUTLINE
                    else -> Icons.PLAY_OUTLINE
                }
                val listeningValue = if (sameArticle && speech != null && !speech.preparing)
                    panelText(ReaderSpeechService.speedLabel(speech.speed), 13f, false, secondary = true)
                else null
                body.addView(menuRow(primaryIcon, label, listeningValue) {
                    ReaderSpeechService.trace("ROW_CLICK")
                    if (surface?.closing == true || exiting) {
                        ReaderSpeechService.trace("ROW_IGNORED_CLOSING")
                        return@menuRow
                    }
                    Log.i("SummitReaderSpeech", "RS_TOUCH: listen row clicked")
                    try {
                        if (!speechAllowed()) {
                            ReaderSpeechService.trace("PROTECTED_SESSION")
                            speechFeedback("Không thể đọc nền trong phiên duyệt được bảo vệ")
                        } else if (sameArticle && ReaderSpeechService.status?.url == article?.url) {
                            if (ReaderSpeechService.status?.preparing == true) ReaderSpeechService.stop(activity)
                            else ReaderSpeechService.toggle(activity)
                        } else {
                            startSpeech()
                        }
                    } catch (error: Exception) {
                        ReaderSpeechService.trace("RS09: ${error.javaClass.simpleName}")
                        Log.w("SummitReaderSpeech", "RS09: reader action ${error.javaClass.simpleName}")
                        speechFeedback("Không thể bắt đầu đọc bài viết (RS09)")
                    } finally {
                        closeSurface()
                    }
                }, LinearLayout.LayoutParams(-1, dp(46)))

                if (sameArticle && speech != null && !speech.preparing) {
                    val row1 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    row1.addView(menuCompactAction(Icons.SPEED, "Tốc độ", ReaderSpeechService.speedLabel(speech.speed)) {
                        showReaderSpeechSpeedPicker(this, speech.sessionKey, ::showSpeechChoices)
                    }, LinearLayout.LayoutParams(0, dp(62), 1f))
                    val minutesLeft = readerSpeechTimerMinutesLeft(speech.timerDeadline)
                    val timerLabel = if (minutesLeft > 0) "Còn $minutesLeft phút" else "Tắt"
                    row1.addView(menuCompactAction(Icons.TIMER, "Hẹn giờ", timerLabel) {
                        showReaderSpeechTimerPicker(this, speech.sessionKey, ::showSpeechChoices)
                    }, LinearLayout.LayoutParams(0, dp(62), 1f))
                    row1.addView(menuCompactAction(Icons.AUTO_SCROLL, "Tự cuộn", if (followSpeech) "Bật" else "Tắt") {
                        followSpeech = !followSpeech
                        manualScrollUntil = 0L
                        closeSurface()
                    }, LinearLayout.LayoutParams(0, dp(62), 1f))
                    val row1Lp = LinearLayout.LayoutParams(-1, -2)
                    row1Lp.topMargin = dp(2)
                    body.addView(row1, row1Lp)

                    val row2 = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    row2.addView(menuCompactAction(Icons.BOOKMARK_OUTLINE, "Nghe sau", null) {
                        val item = article
                        if (item != null && speechAllowed() && ListeningSpaceStore.addLater(activity, item.url, item.title)) {
                            speechFeedback("Đã có trong Listening Space")
                        } else speechFeedback("Không lưu được bài nghe")
                        closeSurface()
                    }, LinearLayout.LayoutParams(0, dp(56), 1f))
                    row2.addView(menuCompactAction(Icons.STOP_OUTLINE, "Dừng đọc", null) {
                        if (ReaderSpeechService.status?.sessionKey == speech.sessionKey) ReaderSpeechService.stop(activity)
                        closeSurface()
                    }, LinearLayout.LayoutParams(0, dp(56), 1f))
                    val spacer = Space(activity)
                    row2.addView(spacer, LinearLayout.LayoutParams(0, dp(56), 1f))
                    val row2Lp = LinearLayout.LayoutParams(-1, -2)
                    row2Lp.topMargin = dp(2)
                    body.addView(row2, row2Lp)
                } else {
                    body.addView(menuRow(Icons.BOOKMARK_OUTLINE, "Nghe sau", null) {
                        closeSurface()
                        val item = article
                        if (item != null && speechAllowed() && ListeningSpaceStore.addLater(activity, item.url, item.title)) {
                            speechFeedback("Đã có trong Listening Space")
                        } else speechFeedback("Không lưu được bài nghe")
                    }, LinearLayout.LayoutParams(-1, dp(46)))
                }
            }

        }
    }

    private fun shouldShowTranslateAction(): Boolean {
        if (translated != null || isTranslating) return true
        val current = article ?: return false
        return !TranslateApi.looksVietnamese(current.paragraphs.take(6).joinToString(" "))
    }

    private fun menuCompactAction(iconPath: String, label: String, value: String?, onClick: View.() -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setPadding(dp(6), dp(6), dp(6), dp(6))
            background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 3f, 2f)
            addView(
                ImageView(activity).apply {
                    setImageDrawable(PathIcon(iconPath, ICON_BASE))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(20), dp(20))
            )
            val text = panelText(label, 12f, false)
            text.gravity = Gravity.CENTER
            val textLp = LinearLayout.LayoutParams(-2, -2)
            textLp.topMargin = dp(4)
            addView(text, textLp)
            if (!value.isNullOrBlank()) {
                val sub = panelText(value, 11f, false, secondary = true)
                sub.gravity = Gravity.CENTER
                addView(sub, LinearLayout.LayoutParams(-2, -2))
            }
            setOnClickListener { _ -> onClick() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_CELL)
        }

    private fun menuAction(iconPath: String, label: String, onClick: () -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = label
            background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 4f, 2f)
            addView(
                ImageView(activity).apply {
                    setImageDrawable(PathIcon(iconPath, ICON_BASE))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(24), dp(24))
            )
            val text = panelText(label, 11f, false)
            text.gravity = Gravity.CENTER
            val textLp = LinearLayout.LayoutParams(-2, -2)
            textLp.topMargin = dp(5)
            addView(text, textLp)
            setOnClickListener { _ -> onClick() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_CELL)
        }

    private fun menuRow(iconPath: String, label: String, valueView: TextView?, onClick: View.() -> Unit): LinearLayout =
        LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(12), 0, dp(12), 0)
            background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 4f, 1f)
            addView(
                ImageView(activity).apply {
                    setImageDrawable(PathIcon(iconPath, ICON_BASE))
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                LinearLayout.LayoutParams(dp(22), dp(22))
            )
            val text = panelText(label, 15f, false)
            val textLp = LinearLayout.LayoutParams(0, -2, 1f)
            textLp.leftMargin = dp(14)
            addView(text, textLp)
            if (valueView != null) addView(valueView, LinearLayout.LayoutParams(-2, -2))
            setOnClickListener { _ -> onClick() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_ROW)
        }

    private fun addDivider(parent: LinearLayout) {
        val line = View(activity).apply { setBackgroundColor(GlassSystem.pageDividerColor()) }
        surfaceDividers.add(line)
        val lp = LinearLayout.LayoutParams(-1, maxOf(1, (density * 0.75f).toInt()))
        lp.setMargins(dp(10), dp(6), dp(10), dp(6))
        parent.addView(line, lp)
    }

    // ---------------------------------------------------------------------------------------------
    // Dịch sang tiếng Việt (Gemini)
    // ---------------------------------------------------------------------------------------------

    private val isTranslating: Boolean get() = translateJob?.isActive == true

    private fun translateLabel(): String = when {
        isTranslating -> "Dừng dịch"
        translated == null -> "Dịch sang tiếng Việt"
        showTranslated -> "Xem bản gốc"
        else -> "Xem bản dịch"
    }

    private fun onTranslateClicked() {
        if (article == null) return
        when {
            isTranslating -> {
                translateJob?.cancel()
                toast("Đã dừng dịch")
            }
            translated == null -> beginTranslation()
            else -> {
                showTranslated = !showTranslated
                renderArticleText()
            }
        }
    }

    private fun beginTranslation() {
        val current = article ?: return
        if (TranslateApi.looksVietnamese(current.paragraphs.take(6).joinToString(" "))) {
            toast("Bài này đã là tiếng Việt")
            return
        }
        translateJob = scope.launch {
            val key = try { TranslateSettings.apiKey(activity) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (_: Exception) {
                if (article === current) requestGeminiKey(current, replacing = true)
                return@launch
            }
            if (article !== current) return@launch
            if (key.isBlank()) {
                requestGeminiKey(current, replacing = false)
                return@launch
            }
            translateWithKey(current, key)
        }
    }

    private fun requestGeminiKey(current: ReaderArticle, replacing: Boolean) {
        askText(
            "Dịch bằng Gemini",
            if (replacing) "Không đọc được key bảo mật. Nhập key mới để thay thế; hủy để giữ key cũ."
            else "Dán API key lấy ở aistudio.google.com/apikey. Key được mã hóa trên máy này.",
            ""
        ) { value ->
            val clean = value?.trim().orEmpty()
            if (clean.isNotBlank() && article === current) {
                translateJob = scope.launch {
                    try { TranslateSettings.setApiKey(activity, clean) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (_: Exception) { toast("Không lưu được key Gemini bảo mật"); return@launch }
                    if (article === current) translateWithKey(current, clean)
                }
            }
        }
    }

    private suspend fun translateWithKey(current: ReaderArticle, key: String) {
        val texts = listOf(current.title) + current.paragraphs
        val out = arrayOfNulls<String>(texts.size)
        translated = out
        showTranslated = true
        toast("Đang dịch…")
        val model = TranslateSettings.model(activity)
        run {
            try {
                TranslateApi.translateAll(key, model, texts) { indices, results ->
                    if (article !== current) return@translateAll
                    indices.forEachIndexed { n, idx -> if (idx < out.size) out[idx] = results.getOrNull(n) }
                    renderArticleText()
                }
                if (article === current) toast("Đã dịch xong")
            } catch (e: TranslateApiException) {
                if (article !== current) return@run
                // Chưa có đoạn nào dịch được thì quay về bản gốc để lần sau thử lại từ đầu.
                if (out.all { it == null }) {
                    translated = null
                    showTranslated = false
                }
                toast(
                    when (e.kind) {
                        TranslateApiException.Kind.AUTH -> {
                            try { TranslateSettings.setApiKey(activity, ""); "API key không hợp lệ, hãy nhập lại" }
                            catch (e: kotlinx.coroutines.CancellationException) { throw e }
                            catch (_: Exception) { "Không xóa được key Gemini; thử lại" }
                        }
                        TranslateApiException.Kind.QUOTA -> "Hết hạn mức dịch hôm nay"
                        TranslateApiException.Kind.RATE -> "Gemini đang giới hạn tốc độ, thử lại sau ít phút"
                        TranslateApiException.Kind.NETWORK -> "Không kết nối được tới Gemini"
                        TranslateApiException.Kind.BLOCKED -> "Google từ chối dịch một phần nội dung"
                        TranslateApiException.Kind.OTHER -> "Dịch lỗi: ${e.message}"
                    }
                )
            }
        }
    }

    /** Vẽ lại tiêu đề và thân bài: bản dịch nếu đang bật (đoạn nào chưa dịch thì giữ bản gốc), không thì bản gốc. */
    private fun renderArticleText() {
        val current = article ?: return
        closeSelection()
        val t = translated
        if (!showTranslated || t == null) {
            articleTitle?.text = current.title
            articleBody?.text = current.paragraphs.joinToString("\n\n")
            return
        }
        articleTitle?.text = t[0] ?: current.title
        articleBody?.text = current.paragraphs.indices.joinToString("\n\n") { t[it + 1] ?: current.paragraphs[it] }
    }

    private fun shareArticle() {
        val current = article ?: return
        val link = current.url.ifBlank { current.source }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, current.title)
            putExtra(Intent.EXTRA_TEXT, link)
        }
        runCatching { activity.startActivity(Intent.createChooser(send, null)) }
    }

    private fun copyLink() {
        val current = article ?: return
        val link = current.url.ifBlank { current.source }
        val clipboard = activity.getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("Liên kết", link))
        toast("Đã sao chép liên kết")
    }

    // ---------------------------------------------------------------------------------------------
    // Giao diện đọc
    // ---------------------------------------------------------------------------------------------

    // Reader feedback samples the Reader paper, rather than the WebView under it.
    private fun speechFeedback(message: String) {
        val layer = overlay
        val target = readerBlurTarget
        if (layer == null || target == null || exiting || !layer.isAttachedToWindow) {
            Toast.makeText(activity.applicationContext, message, Toast.LENGTH_LONG).show()
            return
        }
        val toaster = readerToaster ?: ToastController(activity, { layer }, { target },
            { primaryColor() }, { density }, { theme == ReaderTheme.DARK }, topInset,
            { speechBanner?.height?.let { it + dp(8) } ?: 0 }, dockEdge).also { readerToaster = it }
        toaster.show(message)
    }

    private fun watchSpeechBanner() {
        speechBannerHandler.removeCallbacks(speechBannerTick)
        speechBannerHandler.post(speechBannerTick)
    }

    private fun showSpeechChoices(anchor: View, heading: String, labels: List<String>, selected: Int, onChoice: (Int) -> Unit) {
        val layer = overlay ?: return
        val target = readerBlurTarget ?: return
        val state = surface ?: return
        if (exiting || state.closing || !LiquidMotionEngine.acceptsInput(state.card)) return

        val menu = speechChoiceMenu ?: AnchoredChoiceMenu(layer, target, density).also { speechChoiceMenu = it }
        val shown = menu.show(anchor, heading, labels, selected) { index ->
            closeSurface()
            onChoice(index)
        }
        if (shown) return

        closeSurface()
        val dialog = speechDialog ?: GlassDialogController(activity, layer, target, density,
            { theme == ReaderTheme.DARK }, primaryColor(), Theme.safariButtonBlue(theme == ReaderTheme.DARK))
            .also { speechDialog = it }
        dialog.choose(heading, labels, selected, onChoice)
    }

    fun dismissSpeechChoices() {
        speechChoiceMenu?.dismiss()
        speechChoiceMenu = null
        speechDialog?.cancelAll()
        speechDialog = null
    }

    private fun clearClosingSpeechBanner() {
        closingSpeechBanner?.let { card ->
            closingSpeechBanner = null
            LiquidMotionEngine.cancel(card)
            (card.parent as? ViewGroup)?.removeView(card)
        }
    }

    private fun removeSpeechBanner(animate: Boolean = false) {
        speechBannerHandler.removeCallbacks(speechBannerTick)
        if (!animate) clearClosingSpeechBanner()
        val card = speechBanner
        speechBanner = null; speechBannerLabel = null; speechBannerProgress = null
        if (card == null) return
        GlassSystem.removePageToneObserver(card)
        val parent = card.parent as? ViewGroup
        if (animate && card.isAttachedToWindow) {
            clearClosingSpeechBanner()
            closingSpeechBanner = card
            LiquidMotionEngine.close(card) {
                if (closingSpeechBanner === card) closingSpeechBanner = null
                parent?.removeView(card)
            }
        } else {
            LiquidMotionEngine.cancel(card)
            parent?.removeView(card)
        }
    }

    private fun updateSpeechBanner(progress: Int) {
        val layer = overlay ?: return
        val target = readerBlurTarget ?: return
        if (speechBanner == null) {
            clearClosingSpeechBanner()
            val card = GlassSystem.createBannerCard(activity, target, density, theme == ReaderTheme.DARK)
            val content = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(10), dp(14), dp(12))
            }
            val heading = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
            heading.addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.HEADPHONES, Color.rgb(190, 166, 250)))
            }, LinearLayout.LayoutParams(dp(24), dp(24)))
            val labels = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL; setPadding(dp(10), 0, 0, 0)
            }
            labels.addView(TextView(activity).apply {
                text = "Đang chuẩn bị bài đọc"; textSize = 15f; setTypeface(typeface, Typeface.BOLD)
                GlassSystem.setGlassTextPalette(this)
            })
            val label = TextView(activity).apply { textSize = 12f; GlassSystem.setGlassTextPalette(this, secondary = true) }
            labels.addView(label)
            heading.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
            heading.addView(ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.CLOSE, if (theme == ReaderTheme.DARK) Color.WHITE else Color.BLACK))
                setPadding(dp(13), dp(13), dp(13), dp(13)); contentDescription = "Hủy chuẩn bị bài đọc"
                isClickable = true; isFocusable = true
                setOnClickListener {
                    if (!LiquidMotionEngine.acceptsInput(card)) return@setOnClickListener
                    ReaderSpeechService.stop(activity); removeSpeechBanner(animate = true)
                }
            }, LinearLayout.LayoutParams(dp(48), dp(48)))
            content.addView(heading, LinearLayout.LayoutParams(-1, -2))
            val bar = android.widget.ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
                max = 100; isIndeterminate = false
                progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(190, 166, 250))
            }
            content.addView(bar, LinearLayout.LayoutParams(-1, dp(5)))
            card.addView(content, FrameLayout.LayoutParams(-1, -2))
            layer.addView(card, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply {
                leftMargin = dp(14) + leftInset(); rightMargin = dp(14) + rightInset(); topMargin = topInset() + dp(12)
            })
            CompactBanner.bind(layer, card, dockEdge, dp(14))
            speechBanner = card; speechBannerLabel = label; speechBannerProgress = bar
            LiquidMotionEngine.enter(card, offsetDp = -52f, preset = LiquidMotionEngine.Preset.BANNER)
        }
        speechBannerLabel?.text = "$progress%"
        speechBannerProgress?.progress = progress
    }

    internal fun playFromListeningSpace(expectedFingerprint: String?) {
        val current = article ?: return
        if (!speechAllowed() || exiting) return
        val title = articleTitle?.text?.toString().orEmpty().ifBlank { current.title }
        val text = articleBody?.text?.toString().orEmpty().ifBlank { current.paragraphs.joinToString("\n\n") }
        val fingerprint = ReaderSpeechTimeline.fingerprint("$title\n\n$text")
        if (!expectedFingerprint.isNullOrBlank() && fingerprint != expectedFingerprint) {
            speechFeedback("Nội dung hoặc ngôn ngữ đã đổi. Bấm Nghe bài viết để bắt đầu lại.")
            return
        }
        val state = ReaderSpeechService.status
        if (state != null && state.url == current.url && state.fingerprint == fingerprint && !state.preparing) {
            if (!state.playing) ReaderSpeechService.toggle(activity)
        } else if (state == null || state.url != current.url || !state.preparing) startSpeech()
    }

    private fun startSpeech() {
        ReaderSpeechService.trace("ARTICLE_PREPARE")
        val current = article ?: run { speechFeedback("Không tìm thấy bài viết"); return }
        if (!speechAllowed()) { speechFeedback("Không thể đọc nền trong phiên duyệt được bảo vệ"); return }
        val title = articleTitle?.text?.toString().orEmpty().ifBlank { current.title }
        val text = articleBody?.text?.toString().orEmpty().ifBlank { current.paragraphs.joinToString("\n\n") }
        if (text.isBlank()) { speechFeedback("Bài viết không có văn bản để đọc"); return }
        val hint = if (showTranslated && translated?.all { it != null } == true) "vi"
            else if (!showTranslated) current.languageTag else ""
        speechFeedback("Đang chuẩn bị giọng đọc…")
        if (!ReaderSpeechService.start(activity, ReaderSpeechService.Request(current.url, title, "$title\n\n$text", hint))) {
            speechFeedback("Không thể khởi động dịch vụ đọc bài viết (RS01)")
        } else watchSpeechBanner()
    }

    private fun applyWidth() {
        scrollContent?.setPadding(horizontalPadding(), dp(14), horizontalPadding(), dp(24))
    }

    private fun horizontalPadding(): Int = when (widthMode) {
        0 -> dp(38)
        2 -> dp(16)
        else -> dp(25)
    }

    private fun applyFont() {
        val body = articleBody
        val title = articleTitle
        if (isSerif) {
            body?.let { SummitFonts.markExempt(it); it.typeface = Typeface.SERIF }
            title?.let { SummitFonts.markExempt(it); it.typeface = Typeface.create("serif", Typeface.BOLD) }
        } else {
            body?.typeface = SummitFonts.regular(activity)
            title?.typeface = SummitFonts.bold(activity)
        }
    }

    private fun applyPalette() {
        val layer = overlay ?: return
        clearSpeechHighlight()
        val paper = backgroundColor()
        layer.setBackgroundColor(paper)
        paperView?.setBackgroundColor(paper)
        // Kính, viền, icon và chữ của toolbar/menu đổi tông theo giấy đọc qua hệ kính chung của app.
        GlassSystem.overrideTone(paper)
        articleSource?.setTextColor(secondaryColor())
        articleTitle?.setTextColor(primaryColor())
        articleBody?.setTextColor(primaryColor())
        articleMeta?.setTextColor(secondaryColor())
        aaButton?.let { GlassSystem.setGlassTextPalette(it) }
        recolorSurface()
    }

    private fun recolorSurface() {
        val state = surface ?: return
        recolorTree(state.content)
        surfaceDividers.forEach { it.setBackgroundColor(GlassSystem.pageDividerColor()) }
        refreshSettingsSelections()
    }

    private fun recolorTree(group: ViewGroup) {
        for (i in 0 until group.childCount) {
            val child = group.getChildAt(i)
            if (child is TextView) {
                GlassSystem.setGlassTextPalette(child, secondary = child.tag == TAG_SECONDARY)
            }
            if (child is ViewGroup) recolorTree(child)
        }
    }

    private fun backgroundColor(): Int = when (theme) {
        ReaderTheme.LIGHT -> Color.rgb(250, 249, 246)
        ReaderTheme.SEPIA -> Color.rgb(242, 231, 210)
        ReaderTheme.DARK -> Color.rgb(23, 24, 28)
    }

    private fun primaryColor(): Int = if (theme == ReaderTheme.DARK) Color.rgb(240, 240, 244) else Color.rgb(34, 33, 30)
    private fun secondaryColor(): Int = if (theme == ReaderTheme.DARK) Color.rgb(170, 172, 180) else Color.rgb(112, 108, 99)

    private fun panelText(value: String, size: Float, strong: Boolean, secondary: Boolean = false): TextView =
        TextView(activity).apply {
            text = value
            textSize = size
            tag = if (secondary) TAG_SECONDARY else null
            GlassSystem.setGlassTextPalette(this, secondary = secondary)
            typeface = Typeface.create("sans-serif", if (strong) Typeface.BOLD else Typeface.NORMAL)
            gravity = Gravity.CENTER_VERTICAL
        }

    private fun addGap(parent: LinearLayout, heightDp: Int) {
        parent.addView(View(activity), LinearLayout.LayoutParams(-1, dp(heightDp)))
    }

    private fun chip(path: String, description: String, onClick: () -> Unit): ImageView = ImageView(activity).apply {
        setImageDrawable(PathIcon(path, ICON_BASE))
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(10), dp(9), dp(10), dp(9))
        contentDescription = description
        background = activity.roundedPressBackground(GlassSystem.isDarkPage(), PILL_RADIUS_DP.toFloat(), 1f, 1f)
        setOnClickListener { _ -> onClick() }
        AnimationSystem.press(this, Constants.PRESS_SCALE_ROW)
    }

    private fun optionRow(
        labels: List<String>,
        selectedProvider: () -> Int,
        onSelect: (Int) -> Unit
    ): LinearLayout {
        val selected = selectedProvider()
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = roundedDrawable(
                pillRadiusPx(),
                if (theme == ReaderTheme.DARK) Color.argb(55, 255, 255, 255) else Color.argb(24, 80, 80, 88)
            )
            setPadding(dp(3), dp(3), dp(3), dp(3))
        }
        labels.forEachIndexed { index, label ->
            val option = TextView(activity).apply {
                text = label
                textSize = 12f
                gravity = Gravity.CENTER
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                GlassSystem.setGlassTextPalette(this, secondary = index != selected)
                background = optionBackground(index == selected)
                setOnClickListener { _ ->
                    onSelect(index)
                    refreshSettingsSelections()
                }
                isClickable = true
            }
            row.addView(option, LinearLayout.LayoutParams(0, -1, 1f))
        }
        settingsOptionRows.add(row to selectedProvider)
        return row
    }

    private fun optionBackground(selected: Boolean): android.graphics.drawable.Drawable =
        if (selected) GlassSystem.localControlBackground(
            density, PILL_RADIUS_DP,
            if (theme == ReaderTheme.DARK) Color.argb(70, 255, 255, 255) else Color.argb(220, 255, 255, 255)
        ) else ColorDrawableCompat.transparent()

    private fun refreshSettingsSelections() {
        settingsOptionRows.forEach { (row, selectedProvider) ->
            val selected = selectedProvider()
            // Nền của track phụ thuộc giấy đọc nên dựng lại khi đổi nền.
            row.background = roundedDrawable(
                pillRadiusPx(),
                if (theme == ReaderTheme.DARK) Color.argb(55, 255, 255, 255) else Color.argb(24, 80, 80, 88)
            )
            for (index in 0 until row.childCount) {
                val option = row.getChildAt(index) as? TextView ?: continue
                option.background = optionBackground(index == selected)
                GlassSystem.setGlassTextPalette(option, secondary = index != selected)
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    companion object {
        private const val TAG_SECONDARY = "reader_secondary"
        // Màu gốc của icon kính: tối trung tính, hệ kính tự đổi sang trắng khi tông là tối.
        private val ICON_BASE = Color.rgb(18, 18, 20)

        val EXTRACTION_SCRIPT: String = extractionScript(history = false)
        val HISTORY_EXTRACTION_SCRIPT: String = extractionScript(history = true)

        /** Background capture is stricter than opening Reader on demand. */
        private fun extractionScript(history: Boolean): String = """
            (function() {
              const history = $history;
              const clean = value => (value || '').replace(/\s+/g, ' ').trim();
              const articleSel = '[itemprop="articleBody"], article, .article__body, .article-body, .article-content, .cms-body, .detail-content, .content-detail, .fck_detail, .singular-content, .detail-cmain, .post-content, .post-body, .entry-content, .entry-body, .story-body, .news-content';
              const semanticSel = articleSel + ', main, [role="main"], .main-content';
              const junkSel = 'aside, nav, footer, form, script, style, noscript, template, iframe, svg, figcaption, [hidden], [aria-hidden="true"], [role="navigation"], [role="complementary"], [role="banner"], [role="contentinfo"], [class*="related" i], [id*="related" i], [class*="recommend" i], [id*="recommend" i], [class*="trending" i], [class*="most-read" i], [class*="newsletter" i], [class*="share" i], [class*="social" i], [class*="comment" i], [id*="comment" i], [class*="sidebar" i], [id*="sidebar" i], [class*="breadcrumb" i], [class*="article__source" i], [class*="author-box" i], [data-ad], [data-ad-slot], .ad, .ads, .ad-container, .advertisement, .rennab, .sda_middle, [class*="sponsor" i], [id*="sponsor" i], [class*="advert" i], [id*="advert" i], [class*="promo" i], [class*="paywall" i]';
              const historyJunkSel = junkSel + ', header';
              const positiveRe = /article.?body|cms-body|fck_detail|detail-content|content-detail|singular-content|detail-cmain|entry-content|post-content|story-body|article-content|main-content|prose/i;
              const negativeRe = /related|recommend|story-list|box-news|sidebar|comment|footer|nav|menu|widget|trending|most-read|promo|sponsor|advert|banner|share|social|tags/i;
              const boilerplateRe = /^(tin liên quan|xem thêm|đọc thêm|chia sẻ|bình luận|từ khóa|theo dõi|quảng cáo|advertisement|related|read more|share|comments?)\s*:?$/i;

              if (history && (location.protocol !== 'https:' ||
                  document.querySelector('input[type="password" i], [autocomplete="one-time-code" i]'))) return null;

              const isVisible = node => {
                try {
                  if (!node || !node.getClientRects) return false;
                  if (node.getClientRects().length === 0) return false;
                  const style = getComputedStyle(node);
                  return style.visibility !== 'hidden' && style.display !== 'none';
                } catch (_) { return true; }
              };

              const linkDensity = node => {
                const total = clean(node && node.innerText).length;
                if (!total) return 1;
                let linked = 0;
                try {
                  node.querySelectorAll('a').forEach(a => { linked += clean(a.innerText).length; });
                } catch (_) {}
                return Math.min(1, linked / total);
              };

              const activeJunkSel = history ? historyJunkSel : junkSel;
              const inJunk = (node, stopAt) => {
                try {
                  const box = node.closest(activeJunkSel);
                  if (!box) return false;
                  if (stopAt && (box === stopAt || !stopAt.contains(box))) return false;
                  return true;
                } catch (_) { return false; }
              };

              // 1) Readability-style scoring: gom ứng viên từ cả semantic selectors lẫn cha/ông của các đoạn văn thật.
              const scoreMap = new Map();
              const addCandidate = (el, delta) => {
                if (!el || el === document.body || el === document.documentElement) return;
                if (el.matches && el.matches(activeJunkSel)) return;
                if (inJunk(el, null)) return;
                if (history && !isVisible(el)) return;
                scoreMap.set(el, (scoreMap.get(el) || 0) + delta);
              };

              try {
                Array.from(document.querySelectorAll(semanticSel)).slice(0, 60).forEach(el => addCandidate(el, 25));
              } catch (_) {}

              const allDocParagraphs = Array.from(document.querySelectorAll('p')).slice(0, 400);
              for (const p of allDocParagraphs) {
                if (!isVisible(p) || p.closest('a') || inJunk(p, null)) continue;
                const text = clean(p.innerText);
                if (text.length < 30) continue;
                if (linkDensity(p) > 0.45) continue;
                const commas = (text.match(/[,.;:!?，。；]/g) || []).length;
                const weight = 1 + Math.min(commas, 6) * 1.5 + Math.min(text.length / 70, 5);
                const parent = p.parentElement;
                if (parent) {
                  addCandidate(parent, weight * 100);
                  if (parent.parentElement) {
                    addCandidate(parent.parentElement, weight * 45);
                    if (parent.parentElement.parentElement) {
                      addCandidate(parent.parentElement.parentElement, weight * 18);
                    }
                  }
                }
              }

              const evaluateCandidate = node => {
                const base = scoreMap.get(node) || 0;
                const ps = node.querySelectorAll ? Array.from(node.querySelectorAll('p')).slice(0, 200) : [];
                let proseChars = 0;
                let proseCount = 0;
                for (const p of ps) {
                  if (!isVisible(p) || p.closest('a') || inJunk(p, node)) continue;
                  const t = clean(p.innerText);
                  if (t.length < 25) continue;
                  if (linkDensity(p) > 0.5) continue;
                  proseChars += t.length;
                  proseCount++;
                }
                if (proseCount === 0 && base < 50) return 0;
                const hint = ((node.className && typeof node.className === 'string' ? node.className : '') + ' ' + (node.id || ''));
                let mult = 1.0;
                if (node.getAttribute && node.getAttribute('itemprop') === 'articleBody') mult *= 1.45;
                if (positiveRe.test(hint)) mult *= 1.25;
                if (negativeRe.test(hint)) mult *= 0.15;
                const ld = linkDensity(node);
                const densityFactor = Math.max(0.08, 1 - Math.min(ld, 0.92));
                return (base + proseChars + proseCount * 140) * mult * densityFactor;
              };

              let candidates = Array.from(scoreMap.keys());
              if (history) {
                const eligible = candidates.filter(el => el.matches && el.matches(semanticSel));
                if (!eligible.length) return null;
                candidates = eligible;
              }
              candidates.sort((a, b) => evaluateCandidate(b) - evaluateCandidate(a));
              const root = (candidates.length && evaluateCandidate(candidates[0]) > 0) ? candidates[0] : (history ? null : document.body);
              if (!root) return null;

              const isJunkNode = node => {
                try {
                  if (node.closest('a')) return true;
                  if (inJunk(node, root)) return true;
                  if (!isVisible(node)) return true;
                  if (history && node.querySelector(historyJunkSel)) return true;
                } catch (_) {}
                const total = clean(node.innerText).length;
                if (!total) return true;
                if (boilerplateRe.test(clean(node.innerText))) return true;
                return linkDensity(node) > 0.55;
              };

              if (history) {
                const allParagraphs = Array.from(root.querySelectorAll ? root.querySelectorAll('p') : []);
                const paragraphs = [];
                let remaining = 12000;
                for (const node of allParagraphs.slice(0, 240)) {
                  if (remaining <= 0 || paragraphs.length >= 120) break;
                  if (isJunkNode(node)) continue;
                  const text = clean(node.innerText);
                  if (text.length < 12) continue;
                  const piece = text.slice(0, remaining);
                  paragraphs.push(piece);
                  remaining -= piece.length + 1;
                }
                const isArticle = (root.matches && root.matches(articleSel)) ||
                  document.querySelector('meta[property="og:type"][content="article" i]');
                if (!paragraphs.length || (!isArticle && (paragraphs.length < 2 || remaining > 11840))) return null;
                return JSON.stringify({ url: location.href, paragraphs: paragraphs });
              }

              const titleNode = document.querySelector('article h1, main h1, .article__title, .detail-title, .title-detail, h1');
              const ogTitle = document.querySelector('meta[property="og:title"]');
              const title = clean(titleNode && titleNode.innerText) || clean(ogTitle && ogTitle.getAttribute('content')) || clean(document.title) || 'Bài viết';
              const authorNode = document.querySelector('[rel="author"], [itemprop="author"], .article__source .author, .author-name, .author, .byline');
              const metaAuthor = document.querySelector('meta[name="author"]');
              const author = clean(authorNode && authorNode.innerText) || clean(metaAuthor && metaAuthor.getAttribute('content'));

              const blockNodes = Array.from(root.querySelectorAll ? root.querySelectorAll('p, h2, h3, h4, blockquote, li') : [])
                .filter(node => {
                  // Tránh lặp khi blockquote hoặc li chứa thẻ p con bên trong.
                  if ((node.tagName === 'BLOCKQUOTE' || node.tagName === 'LI') && node.querySelector('p')) return false;
                  return true;
                });
              const keptNodes = blockNodes.filter(node => !isJunkNode(node));
              const useNodes = keptNodes.length >= 2 ? keptNodes : blockNodes;

              const seen = new Set();
              if (title) seen.add(title.toLowerCase());
              if (author) seen.add(author.toLowerCase());

              const paragraphs = [];
              // Lấy thêm đoạn sapo/lead nằm ngay phía trên thân bài (phổ biến trên báo Việt & báo quốc tế).
              const sapoSel = '.article__sapo, .sapo, [class*="sapo" i], .cms-desc, .detail-sapo, .singular-sapo, .lead, .standfirst, .article-summary, [itemprop="description"]';
              let scope = root.parentElement;
              for (let depth = 0; depth < 2 && scope && scope !== document.body; depth++, scope = scope.parentElement) {
                const sapo = scope.querySelector(sapoSel);
                if (sapo && !root.contains(sapo) && isVisible(sapo) && !inJunk(sapo, scope) && linkDensity(sapo) < 0.3) {
                  const sapoText = clean(sapo.innerText);
                  if (sapoText.length >= 30 && sapoText.length <= 1000 && !seen.has(sapoText.toLowerCase())) {
                    seen.add(sapoText.toLowerCase());
                    paragraphs.push(sapoText);
                    break;
                  }
                }
              }

              for (const node of useNodes) {
                const text = clean(node.innerText);
                if (!text) continue;
                const tag = node.tagName;
                const isHeading = tag === 'H2' || tag === 'H3' || tag === 'H4' ||
                  (tag === 'P' && node.children.length === 1 && (node.children[0].tagName === 'B' || node.children[0].tagName === 'STRONG'));
                const minLen = isHeading ? 8 : 20;
                if (text.length < minLen) continue;
                const key = text.toLowerCase();
                if (seen.has(key)) continue;
                seen.add(key);
                paragraphs.push(text);
                if (paragraphs.length >= 120) break;
              }

              if (paragraphs.length < 2) {
                const lines = (root.innerText || '').split(/\n{1,}/).map(clean).filter(text => text.length >= 40 && !boilerplateRe.test(text));
                for (const line of lines) {
                  const key = line.toLowerCase();
                  if (seen.has(key)) continue;
                  seen.add(key);
                  paragraphs.push(line);
                  if (paragraphs.length >= 120) break;
                }
              }

              return JSON.stringify({
                title: title,
                author: author,
                source: location.hostname || '',
                language: (root.closest('[lang]') || document.documentElement).getAttribute('lang') || '',
                paragraphs: paragraphs.slice(0, 120)
              });
            })();
        """.trimIndent()

        fun parseHistoryText(raw: String?, url: String): String? = runCatching {
            if (raw.isNullOrBlank() || raw.length > 160_000) return null
            val decoded = JSONTokener(raw).nextValue() as? String ?: return null
            val json = JSONObject(decoded)
            if (json.optString("url") != url) return null
            val paragraphs = json.getJSONArray("paragraphs")
            require(paragraphs.length() in 1..120)
            List(paragraphs.length()) { index -> paragraphs.getString(index) }
                .joinToString("\n").take(12_000).takeIf { it.isNotBlank() }
        }.getOrNull()

        fun parseJavascriptResult(raw: String?, fallbackUrl: String): ReaderArticle? = runCatching {
            if (raw.isNullOrBlank() || raw == "null") return null
            val decoded = JSONTokener(raw).nextValue() as? String ?: raw
            val json = JSONObject(decoded)
            val title = json.optString("title").ifBlank { "Bài viết" }
            val paragraphs = json.optJSONArray("paragraphs") ?: return null
            val content = buildList {
                for (index in 0 until paragraphs.length()) {
                    val value = paragraphs.optString(index).trim()
                    if (value.length >= 8) add(value)
                }
            }
            if (content.isEmpty()) return null
            val source = json.optString("source").ifBlank {
                runCatching { android.net.Uri.parse(fallbackUrl).host ?: "SUMMIT READER" }.getOrDefault("SUMMIT READER")
            }
            ReaderArticle(title, content, source, json.optString("author"), fallbackUrl, json.optString("language").take(64))
        }.getOrNull()
    }
}

/** Tiny transparent drawable holder without adding a dependency on framework internals. */
private object ColorDrawableCompat {
    fun transparent(): android.graphics.drawable.Drawable = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
}
