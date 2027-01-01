package com.example.webedge

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.OneShotPreDrawListener
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurTarget

/**
 * Thanh tìm trong trang (thay thế thanh địa chỉ khi đang tìm).
 * Hai bước dựng như trước đây: [createBar] ở onCreate, [createContainer] khi đã có BlurTarget.
 */
class FindBarController(
    private val activity: Activity,
    private val web: () -> WebView,
    private val root: () -> View,
    private val foreground: () -> Int,
    private val muted: () -> Int,
    private val accent: Int,
    /** Ẩn Orb menu trước khi hiện bàn phím để Orb không nằm đè lên FindBar. */
    private val hideOrbTemporarily: () -> Unit,
    /** Cập nhật thanh dưới/vệt mờ sau khi trạng thái FindBar đổi. */
    private val onVisibilityChanged: () -> Unit
) {
    private lateinit var bar: LinearLayout
    lateinit var input: EditText
        private set
    private lateinit var count: TextView
    /** Cụm nút Lên / Xuống / Đóng, là một viên kính riêng nằm cạnh ô nhập. */
    lateinit var cluster: FrameLayout
        private set
    private lateinit var clusterRow: LinearLayout
    private var clusterAnim: android.animation.ValueAnimator? = null
    val hasCluster: Boolean get() = ::cluster.isInitialized
    lateinit var container: FrameLayout
        private set

    /** Trạng thái đích của FindBar (khác visibility vì lúc đang mờ dần view vẫn VISIBLE). */
    var isShown = false
        private set
    private var closing = false
    val ownsToolbar: Boolean get() = isShown || closing
    private var openingLayout: OneShotPreDrawListener? = null

    val hasInput: Boolean get() = ::input.isInitialized
    val hasContainer: Boolean get() = ::container.isInitialized

    fun setCount(text: String) {
        count.text = text
    }

    fun createBar() {
        val fg = foreground()
        input = EditText(activity)
        input.setSingleLine()
        input.hint = "Tìm trong trang"
        input.setTextColor(fg)
        input.setHintTextColor(Color.GRAY)
        input.textSize = 14f
        input.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL))
        input.minHeight = 0
        input.minimumHeight = 0
        input.setPadding(0, 0, 0, 0)
        input.setBackgroundColor(Color.TRANSPARENT)
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH
        input.setOnEditorActionListener { _, _, _ ->
            web().findNext(true)
            true
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString() ?: ""
                if (q.isEmpty()) {
                    web().clearMatches()
                    this@FindBarController.count.text = ""
                } else {
                    web().findAllAsync(q)
                }
            }
        })

        count = TextView(activity)
        count.textSize = 12f
        count.setTextColor(muted())
        count.setPadding(dp(8), 0, 0, 0)

        fun clusterButton(icon: String, onClick: () -> Unit, description: String) = ImageView(activity).apply {
            setImageDrawable(PathIcon(icon, fg))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            contentDescription = description
            setOnClickListener { onClick() }
            AnimationSystem.press(this, Constants.PRESS_SCALE_SMALL)
        }
        clusterRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(clusterButton(Icons.ARROW_UP, { web().findNext(false) }, "Kết quả trước"),
                LinearLayout.LayoutParams(dp(CLUSTER_BUTTON_DP), dp(CLUSTER_BUTTON_DP)))
            addView(clusterButton(Icons.ARROW_DOWN, { web().findNext(true) }, "Kết quả sau"),
                LinearLayout.LayoutParams(dp(CLUSTER_BUTTON_DP), dp(CLUSTER_BUTTON_DP)))
            addView(clusterButton(Icons.CLOSE, { close() }, "Đóng tìm trong trang"),
                LinearLayout.LayoutParams(dp(CLUSTER_BUTTON_DP), dp(CLUSTER_BUTTON_DP)))
        }

        bar = LinearLayout(activity)
        bar.orientation = LinearLayout.HORIZONTAL
        bar.gravity = Gravity.CENTER_VERTICAL
        bar.background = ColorDrawable(Color.TRANSPARENT)
        bar.setPadding(dp(18), 0, dp(16), 0)
        bar.addView(input, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
        bar.addView(count, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** Viên kính thứ hai chứa ba nút; Activity tự addView cạnh [container]. */
    fun createCluster(blurTarget: BlurTarget, density: Float, isNight: Boolean): FrameLayout {
        cluster = FrameLayout(activity)
        cluster.visibility = View.GONE
        val glass = GlassSystem.createBlurView(
            activity, blurTarget, GlassSystem.Preset.FIND_BAR, density, isNight
        ).apply {
            isClickable = false
            isFocusable = false
        }
        cluster.addView(glass, FrameLayout.LayoutParams(-1, -1))
        cluster.addView(clusterRow, FrameLayout.LayoutParams(-1, -1))
        return cluster
    }

    private fun showCluster() {
        if (!hasCluster) return
        clusterAnim?.cancel()
        cluster.visibility = View.VISIBLE
        val shift = -dp(36).toFloat()
        cluster.pivotX = 0f
        cluster.pivotY = dp(23).toFloat()
        cluster.alpha = 0f; cluster.scaleX = .7f; cluster.scaleY = .7f; cluster.translationX = shift
        // Đợi ô nhập bung ra một nhịp rồi cụm nút tách ra từ mép phải của nó.
        clusterAnim = AnimationSystem.floatTimeline(0f, 1f, 320L, android.view.animation.DecelerateInterpolator(1.6f)).apply {
            startDelay = 90L
            addUpdateListener {
                val f = it.animatedValue as Float
                cluster.alpha = f
                cluster.scaleX = .7f + .3f * f; cluster.scaleY = cluster.scaleX
                cluster.translationX = shift * (1f - f)
            }
            start()
        }
    }

    private fun hideCluster(done: Boolean) {
        if (!hasCluster) return
        clusterAnim?.cancel()
        if (done) {
            cluster.visibility = View.GONE
            cluster.alpha = 1f; cluster.scaleX = 1f; cluster.scaleY = 1f; cluster.translationX = 0f
            return
        }
        val from = cluster.alpha
        clusterAnim = AnimationSystem.floatTimeline(from, 0f, 140L, android.view.animation.AccelerateInterpolator()).apply {
            addUpdateListener {
                val f = it.animatedValue as Float
                cluster.alpha = f
                cluster.scaleX = .8f + .2f * f; cluster.scaleY = cluster.scaleX
            }
            start()
        }
    }

    /** Vỏ kính chứa thanh tìm; Activity tự addView vào root với LayoutParams phù hợp. */
    fun createContainer(blurTarget: BlurTarget, density: Float, isNight: Boolean): FrameLayout {
        container = object : FrameLayout(activity) {
            override fun dispatchTouchEvent(ev: MotionEvent): Boolean =
                this@FindBarController.isShown && super.dispatchTouchEvent(ev)
        }
        container.visibility = View.GONE
        val glass = GlassSystem.createBlurView(
            activity, blurTarget, GlassSystem.Preset.FIND_BAR, density, isNight
        ).apply {
            isClickable = false
            isFocusable = false
        }
        container.addView(glass, FrameLayout.LayoutParams(-1, -1))
        container.addView(bar, FrameLayout.LayoutParams(-1, -1))
        return container
    }

    fun open(origin: View?, source: android.graphics.RectF? = null) {
        if (isShown) return
        closing = false
        LiquidMotionEngine.cancel(container)
        // Hide OrbMenu before requesting the keyboard so neither its ring nor its sub-buttons
        // can remain visible/touchable over FindBar during the IME animation.
        isShown = true
        bar.animate().cancel(); bar.alpha = 1f
        container.visibility = View.VISIBLE
        showCluster()
        if (origin == null && source == null) {
            LiquidMotionEngine.enter(container, 16f, GlassSystem.Preset.FIND_BAR.radiusDp, LiquidMotionEngine.Preset.CAPSULE)
        } else {
            container.alpha = 0f
            openingLayout = OneShotPreDrawListener.add(container) {
                openingLayout = null
                if (isShown) {
                    container.alpha = 1f
                    LiquidMotionEngine.open(container, origin = origin, originRect = source,
                        endCornerRadiusPx = dp(GlassSystem.Preset.FIND_BAR.radiusDp).toFloat(),
                        glass = container.getChildAt(0), contentViews = { listOf(bar) },
                        preset = LiquidMotionEngine.Preset.CAPSULE, followLayout = true)
                }
            }
        }
        hideOrbTemporarily()
        onVisibilityChanged()
        input.requestFocus()
        WindowCompat.getInsetsController(activity.window, input).show(WindowInsetsCompat.Type.ime())
    }

    fun close() {
        if (!isShown) return
        web().clearMatches()
        input.setText("")
        isShown = false
        closing = true
        openingLayout?.removeListener()
        openingLayout = null
        root().requestFocus()
        WindowCompat.getInsetsController(activity.window, input).hide(WindowInsetsCompat.Type.ime())
        // Nội dung mờ nhanh trước, viên kính thu về sau: không để lại viên kính rỗng trôi một mình.
        bar.animate().cancel()
        bar.animate().alpha(0f).setDuration(90L).start()
        hideCluster(done = false)
        LiquidMotionEngine.close(container) {
            if (!closing) return@close
            closing = false
            container.alpha = 1f
            container.visibility = View.GONE
            bar.alpha = 1f
            hideCluster(done = true)
            onVisibilityChanged()
        }
    }
}

/** Kích thước một nút trong cụm Lên / Xuống / Đóng của thanh tìm trong trang. */
const val CLUSTER_BUTTON_DP = 40
