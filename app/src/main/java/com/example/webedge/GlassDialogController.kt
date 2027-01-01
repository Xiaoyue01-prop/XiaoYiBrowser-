package com.example.webedge

import android.app.Activity
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.text.InputType
import android.text.TextUtils
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import eightbitlab.com.blurview.BlurTarget

/**
 * Hộp thoại kính mờ dùng chung (xin quyền camera/micro/vị trí, alert/confirm/prompt của trang web).
 *
 * Không dùng Dialog: Dialog là cửa sổ riêng nên blur dễ bị trong suốt khi quay lại app.
 * Ở đây hộp thoại là một lớp phủ nằm trong [root], cùng cửa sổ với trang nên blur luôn đúng.
 * Nhiều yêu cầu đến cùng lúc sẽ xếp hàng và hiện lần lượt.
 */
class GlassDialogController(
    private val activity: Activity,
    private val root: FrameLayout,
    private val blurTarget: BlurTarget,
    private val d: Float,
    private val isNight: () -> Boolean,
    private val fg: Int,
    private val accent: Int,
    private val overlayTarget: () -> BlurTarget? = { null },
    private val inputWindow: () -> android.view.Window = { activity.window },
    private val onSecureChanged: (Boolean) -> Unit = {}
) {
    private class Request(
        val title: String?,
        val message: String,
        val positive: String,
        val negative: String?,
        val defaultInput: String?,
        val neutral: String?,
        val onNeutral: (() -> Unit)?,
        val onResult: (confirmed: Boolean, input: String?) -> Unit,
        /** Khác null: hộp đăng nhập (hai ô tên người dùng/mật khẩu), kết quả trả qua đây thay cho [onResult]. */
        val onCredentials: ((confirmed: Boolean, user: String, password: String) -> Unit)? = null,
        val detail: String? = null,
        val selectable: Boolean = false,
        val destructive: Boolean = false,
        val choices: List<String>? = null,
        val selectedIndex: Int = -1,
        val onChoice: ((Int) -> Unit)? = null,
        val secure: Boolean = false,
        val permissionPrompt: Boolean = false
    )

    private val queue = ArrayDeque<Request>()
    private var active: Request? = null
    private var activeLayer: FrameLayout? = null
    private var activeCard: View? = null
    private var activeInput: EditText? = null
    private var activePassword: EditText? = null
    private var finishing = false

    val isShowing: Boolean get() = active != null

    /**
     * Hiện hộp thoại. [negative] = null thì chỉ có một nút. [defaultInput] != null thì hiện ô nhập (prompt).
     * [neutral] != null thì thêm nút thứ ba (vd. "Chỉ lần này") và ba nút xếp dọc; bấm nút này chạy [onNeutral].
     * [onResult] hoặc [onNeutral] luôn được gọi đúng một lần: confirmed = true khi bấm nút khẳng định,
     * false khi bấm nút còn lại, chạm ra ngoài hoặc bấm Back; input chỉ có giá trị khi confirmed.
     */
    fun show(
        title: String?,
        message: String,
        positive: String,
        negative: String? = null,
        defaultInput: String? = null,
        neutral: String? = null,
        onNeutral: (() -> Unit)? = null,
        permissionPrompt: Boolean = false,
        onResult: (confirmed: Boolean, input: String?) -> Unit
    ) {
        queue.addLast(Request(title, message, positive, negative, defaultInput, neutral, onNeutral, onResult, permissionPrompt = permissionPrompt))
        if (active == null) showNext()
    }

    /** Product dialogs share the existing card, palette, scrim and animation. */
    fun showStyled(
        title: String?, message: String, positive: String, negative: String? = null,
        detail: String? = null, selectable: Boolean = false, destructive: Boolean = false,
        neutral: String? = null, onNeutral: (() -> Unit)? = null, secure: Boolean = false,
        onResult: (Boolean) -> Unit
    ) {
        queue.addLast(Request(title, message, positive, negative, null, neutral, onNeutral,
            { ok, _ -> onResult(ok) }, detail = detail, selectable = selectable, destructive = destructive, secure = secure))
        if (active == null) showNext()
    }

    fun choose(title: String, labels: List<String>, selectedIndex: Int, onChoice: (Int) -> Unit) {
        if (labels.isEmpty()) return
        queue.addLast(Request(title, "", "Hủy", null, null, null, null, { _, _ -> },
            choices = labels.toList(), selectedIndex = selectedIndex, onChoice = onChoice))
        if (active == null) showNext()
    }

    /**
     * Hộp đăng nhập (HTTP Auth): ô tên người dùng và ô mật khẩu ẩn ký tự. [onResult] được gọi đúng một lần;
     * user/password chỉ có giá trị khi confirmed = true.
     */
    fun showCredentials(
        title: String?,
        message: String,
        positive: String,
        negative: String,
        onResult: (confirmed: Boolean, user: String, password: String) -> Unit
    ) {
        queue.addLast(
            Request(title, message, positive, negative, "", null, null, { _, _ -> }, onResult)
        )
        if (active == null) showNext()
    }

    /** Back hệ thống hoặc chạm ra ngoài: tính như chọn phương án phủ định. */
    fun cancelCurrent() = finish(false)

    /** Gọi khi Activity bị hủy: trả lời mọi yêu cầu còn treo để trang web không bị đơ. */
    fun cancelAll() {
        val pending = ArrayList<Request>()
        active?.let { if (!finishing) pending.add(it) }
        pending.addAll(queue)
        queue.clear()
        active = null
        val layer = activeLayer
        layer?.let {
            GlassSystem.removePageToneObserver(it)
            runCatching { root.removeView(it) }
        }
        activeLayer = null
        activeCard = null
        activeInput = null
        activePassword = null
        onSecureChanged(false)
        for (r in pending) {
            runCatching {
                val creds = r.onCredentials
                if (creds != null) creds(false, "", "") else r.onResult(false, null)
            }
        }
    }


    private fun ripple(): android.graphics.drawable.Drawable = activity.roundedPressBackground(GlassSystem.isDarkPage())

    private fun showNext() {
        val req = queue.removeFirstOrNull() ?: return
        active = req
        finishing = false
        onSecureChanged(req.secure)
        val night = if (overlayTarget() != null) GlassSystem.isDarkPage() else GlassBackdropSensor.defaultDark()
        val initialTone = GlassBackdropSensor.toneColor(night)
        val primaryTexts = mutableListOf<TextView>()
        val secondaryTexts = mutableListOf<TextView>()
        val inputShells = mutableListOf<FrameLayout>()
        val hintInputs = mutableListOf<EditText>()

        // Lớp phủ KHÔNG có padding để lớp tối phủ kín cả mép trên/dưới (thanh trạng thái, vùng cử chỉ).
        // Padding chừa chỗ cho thẻ nằm ở [holder] riêng.
        val layer = FrameLayout(activity).apply {
            isClickable = true
            isFocusable = true
            clipChildren = false
            clipToPadding = false
        }
        val holder = FrameLayout(activity).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(24), 0, dp(10))
        }
        // Căn đáy hộp thoại thẳng hàng với đáy toolbar (systemBars/IME + 10dp); khi bàn phím hiện tự đẩy lên trên bàn phím.
        ViewCompat.setOnApplyWindowInsetsListener(layer) { _, insets ->
            val sys = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime()).bottom
            holder.setPadding(0, sys.top + dp(16), 0, maxOf(sys.bottom, ime) + dp(10))
            insets
        }

        val scrim = View(activity).apply {
            setBackgroundColor(Color.argb(if (night) 120 else 80, 0, 0, 0))
            alpha = 0f
            setOnClickListener { cancelCurrent() }
        }
        layer.addView(scrim, FrameLayout.LayoutParams(-1, -1))
        layer.addView(holder, FrameLayout.LayoutParams(-1, -1))

        // Vỏ bo góc, BlurView và viền dùng chung với thẻ menu.
        val card = FrameLayout(activity).apply {
            background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, d, night)
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
            isClickable = true
            foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, d, night)
        }
        card.addView(
            GlassSystem.createBlurView(
                activity, overlayTarget() ?: blurTarget, GlassSystem.Preset.MENU_CARD, d, night, rim = false, liveAffine = true
            ).apply {
                isClickable = false
                isFocusable = false
            },
            FrameLayout.LayoutParams(-1, -1)
        )

        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        val titleFont = SummitFonts.bold(activity)
        val bodyFont = SummitFonts.medium(activity)
        val detailFont = SummitFonts.regular(activity)
        val linkFont = SummitFonts.semiBold(activity)
        val actionFont = SummitFonts.bold(activity)

        if (!req.title.isNullOrBlank()) {
            if (req.choices != null) {
                content.addView(TextView(activity).apply {
                    text = req.title
                    textSize = 13f
                    typeface = linkFont
                    setTextColor(GlassSystem.pageSecondaryText(initialTone))
                    secondaryTexts += this
                    gravity = Gravity.START
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(dp(20), dp(14), dp(20), dp(4))
                })
            } else {
                content.addView(TextView(activity).apply {
                    text = req.title
                    textSize = 17f
                    typeface = titleFont
                    setTextColor(GlassSystem.pagePrimaryText(initialTone))
                    primaryTexts += this
                    gravity = Gravity.CENTER
                    setPadding(dp(22), dp(20), dp(22), 0)
                })
            }
        }

        // Nội dung dài (alert của trang) cuộn được thay vì tràn khỏi màn hình.
        val messageView = TextView(activity).apply {
            text = req.message
            if (req.selectable) setTextIsSelectable(true)
            textSize = 14f
            setTextColor(GlassSystem.pagePrimaryText(initialTone))
            primaryTexts += this
            typeface = bodyFont
            gravity = Gravity.CENTER
            val top = if (!req.title.isNullOrBlank()) dp(8) else dp(22)
            val bottom = if (req.defaultInput != null) dp(12) else dp(18)
            setPadding(dp(22), top, dp(22), bottom)
        }
        if (req.choices == null && req.detail == null) {
            val scroll = ScrollView(activity)
            scroll.addView(messageView)
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        } else if (req.choices == null) {
            val scroll = ScrollView(activity)
            val messages = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            messages.addView(messageView)
            req.detail?.let { raw ->
                val details = TextView(activity).apply {
                    text = raw
                    textSize = 12f
                    typeface = detailFont
                    gravity = Gravity.START
                    setPadding(dp(22), dp(8), dp(22), dp(14))
                    setTextIsSelectable(true)
                    setTextColor(GlassSystem.pagePrimaryText(initialTone))
                    primaryTexts += this
                    visibility = View.GONE
                    alpha = 0f
                }
                var expanded = false
                var detailAnim: AnimationSystem.FloatSpringHandle? = null
                details.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) = Unit
                    override fun onViewDetachedFromWindow(v: View) {
                        detailAnim?.cancel()
                        detailAnim = null
                        AnimationSystem.cancel(v)
                    }
                })
                val toggle = TextView(activity).apply {
                    text = "Xem dữ liệu gửi đi"
                    textSize = 14f
                    typeface = linkFont
                    gravity = Gravity.CENTER
                    minHeight = dp(44)
                    setTextColor(accent)
                    background = ripple()
                    setOnClickListener {
                        expanded = !expanded
                        text = if (expanded) "Ẩn dữ liệu gửi đi" else "Xem dữ liệu gửi đi"
                        detailAnim = AnimationSystem.springDisclosure(details, expanded, detailAnim) { expanded }
                    }
                    AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                }
                messages.addView(toggle, LinearLayout.LayoutParams(-1, -2))
                messages.addView(details, LinearLayout.LayoutParams(-1, -2))
            }
            scroll.addView(messages)
            content.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }

        activeInput = null
        activePassword = null
        if (req.defaultInput != null) {
            val creds = req.onCredentials != null
            fun field(initial: String, hintText: String?, password: Boolean, last: Boolean): EditText {
                val input = EditText(activity).apply {
                    setSingleLine()
                    if (password) inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                    setText(initial)
                    setSelectAllOnFocus(true)
                    setTextColor(GlassSystem.pagePrimaryText(initialTone))
                    primaryTexts += this
                    if (hintText != null) {
                        hint = hintText
                        setHintTextColor(androidx.core.graphics.ColorUtils.setAlphaComponent(GlassSystem.pagePrimaryText(initialTone), 110))
                        hintInputs += this
                    }
                    if (creds) {
                        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
                        imeOptions = if (last) EditorInfo.IME_ACTION_DONE else EditorInfo.IME_ACTION_NEXT
                        if (last) {
                            setOnEditorActionListener { _, actionId, _ ->
                                if (actionId == EditorInfo.IME_ACTION_DONE) { finish(true); true } else false
                            }
                        }
                    }
                    typeface = bodyFont
                    textSize = 15f
                    setPadding(dp(14), 0, dp(14), 0)
                    background = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
                }
                val inputGlass = FrameLayout(activity).apply {
                    clipToOutline = true
                    background = GlassSystem.create(12, d, night)
                    addView(GlassSystem.createInputBlurView(activity, overlayTarget() ?: blurTarget, d), FrameLayout.LayoutParams(-1, -1))
                    addView(input, FrameLayout.LayoutParams(-1, -1))
                }
                inputShells += inputGlass
                content.addView(
                    inputGlass,
                    LinearLayout.LayoutParams(-1, dp(44)).apply { setMargins(dp(22), 0, dp(22), if (last) dp(18) else dp(10)) }
                )
                return input
            }
            if (creds) {
                activeInput = field("", "Tên người dùng", password = false, last = false)
                activePassword = field("", "Mật khẩu", password = true, last = true)
            } else {
                activeInput = field(req.defaultInput, null, password = false, last = true)
            }
        }

        val secondaryPills = mutableListOf<Triple<TextView, GradientDrawable, Boolean>>()
        fun pillButton(label: String, primary: Boolean, destructive: Boolean = false, onClick: () -> Unit): TextView {
            val surface = GradientDrawable().apply {
                cornerRadius = pillRadiusPx()
                setColor(
                    when {
                        primary && destructive -> Theme.DANGER_RED
                        primary -> accent
                        else -> GlassSystem.dialogSecondaryButtonColor(night)
                    }
                )
            }
            val b = TextView(activity).apply {
                text = label
                textSize = 15f
                typeface = actionFont
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(dp(14), 0, dp(14), 0)
                GlassSystem.preserveForegroundPalette(this)
                when {
                    primary -> setTextColor(Color.WHITE)
                    destructive -> setTextColor(Theme.DANGER_RED)
                    else -> setTextColor(GlassSystem.dialogSecondaryButtonTextColor(night))
                }
                background = surface
                isClickable = true
                isFocusable = true
                setOnClickListener { if (LiquidMotionEngine.acceptsInput(card)) onClick() }
            }
            if (!primary) secondaryPills += Triple(b, surface, destructive)
            AnimationSystem.press(b, Constants.PRESS_SCALE_BTN)
            return b
        }

        fun choiceRow(label: String, selected: Boolean, onClick: () -> Unit): LinearLayout {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(20), 0, dp(18), 0)
                background = ripple()
                isClickable = true
                isFocusable = true
                setOnClickListener { if (LiquidMotionEngine.acceptsInput(card)) onClick() }
            }
            val labelView = TextView(activity).apply {
                text = label
                textSize = 15f
                typeface = if (selected) actionFont else bodyFont
                setTextColor(GlassSystem.pagePrimaryText(initialTone))
                primaryTexts += this
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            row.addView(labelView, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            if (selected) {
                val check = TextView(activity).apply {
                    text = "✓"
                    textSize = 16f
                    typeface = actionFont
                    setTextColor(accent)
                    gravity = Gravity.CENTER
                    setPadding(dp(12), 0, 0, 0)
                }
                row.addView(check, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
            return row
        }

        if (req.choices != null) {
            val rowHeight = dp(44)
            val padTop = if (req.title.isNullOrBlank()) dp(8) else dp(4)
            val padBottom = dp(8)
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, padTop, 0, padBottom)
            }
            req.choices.forEachIndexed { index, label ->
                val selected = index == req.selectedIndex
                column.addView(choiceRow(label, selected) {
                    finish(false, choice = index)
                }, LinearLayout.LayoutParams(-1, rowHeight))
            }
            val totalHeight = req.choices.size * rowHeight + padTop + padBottom
            val maxListHeight = (activity.resources.displayMetrics.heightPixels * 0.42f).toInt().coerceAtLeast(dp(180))
            val listHeight = minOf(totalHeight, maxListHeight)
            val options = ScrollView(activity).apply {
                isVerticalScrollBarEnabled = false
                addView(column)
                if (req.selectedIndex > 0) {
                    post {
                        val target = (padTop + req.selectedIndex * rowHeight - listHeight / 2 + rowHeight / 2).coerceAtLeast(0)
                        scrollTo(0, target)
                    }
                }
            }
            content.addView(options, LinearLayout.LayoutParams(-1, listHeight))
        } else if (req.neutral != null) {
            // Ba lựa chọn xếp dọc dạng nút viên thuốc iOS 26: khẳng định, chỉ lần này, từ chối.
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                clipChildren = false
                clipToPadding = false
                setPadding(dp(16), 0, dp(16), dp(16))
            }
            column.addView(pillButton(req.positive, primary = true, destructive = req.destructive) { finish(true) }, LinearLayout.LayoutParams(-1, dp(48)))
            column.addView(View(activity), LinearLayout.LayoutParams(1, dp(8)))
            column.addView(pillButton(req.neutral, primary = false) { finish(false, neutral = true) }, LinearLayout.LayoutParams(-1, dp(48)))
            if (req.negative != null) {
                column.addView(View(activity), LinearLayout.LayoutParams(1, dp(8)))
                column.addView(pillButton(req.negative, primary = false) { finish(false) }, LinearLayout.LayoutParams(-1, dp(48)))
            }
            content.addView(column, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        } else {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                setPadding(dp(16), 0, dp(16), dp(16))
            }
            if (req.negative != null) {
                row.addView(pillButton(req.negative, primary = false) { finish(false) }, LinearLayout.LayoutParams(0, dp(48), 1f))
                row.addView(View(activity), LinearLayout.LayoutParams(dp(10), 1))
            }
            row.addView(pillButton(req.positive, primary = true, destructive = req.destructive) { finish(true) }, LinearLayout.LayoutParams(0, dp(48), 1f))
            content.addView(row, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))
        }

        card.addView(content, FrameLayout.LayoutParams(-1, -2))

        val width = if (req.choices != null) {
            minOf(dp(232), activity.resources.displayMetrics.widthPixels - dp(48))
        } else {
            minOf(dp(340), activity.resources.displayMetrics.widthPixels - dp(28))
        }
        holder.addView(card, FrameLayout.LayoutParams(width, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        // Nổi trên mọi lớp phủ có elevation (vd. bảng tab) để hộp thoại không bị che.
        layer.elevation = dp(32).toFloat()
        root.addView(layer, FrameLayout.LayoutParams(-1, -1))
        activeLayer = layer
        var cardDark = night
        GlassBackdropSensor.attach(
            surface = card,
            window = inputWindow(),
            scrimAlpha = { (if (cardDark) 120f else 80f) / 255f }
        ) { dark ->
            if (dark != cardDark) {
                cardDark = dark
                val tone = GlassBackdropSensor.toneColor(dark)
                scrim.setBackgroundColor(Color.argb(if (dark) 120 else 80, 0, 0, 0))
                card.background = GlassSystem.create(GlassSystem.Preset.MENU_CARD, d, dark)
                card.foreground = GlassSystem.createBorder(GlassSystem.Preset.MENU_CARD.radiusDp, d, dark)
                val primary = GlassSystem.pagePrimaryText(tone)
                val secondary = GlassSystem.pageSecondaryText(tone)
                val hintColor = androidx.core.graphics.ColorUtils.setAlphaComponent(primary, 110)
                primaryTexts.forEach { it.setTextColor(primary) }
                secondaryTexts.forEach { it.setTextColor(secondary) }
                hintInputs.forEach { it.setHintTextColor(hintColor) }
                inputShells.forEach { it.background = GlassSystem.create(12, d, dark) }
                val pillBg = GlassSystem.dialogSecondaryButtonColor(dark)
                val pillFg = GlassSystem.dialogSecondaryButtonTextColor(dark)
                secondaryPills.forEach { (btn, surface, destructive) ->
                    surface.setColor(pillBg)
                    if (!destructive) btn.setTextColor(pillFg)
                    btn.invalidate()
                }
            }
        }
        activeCard = card
        ViewCompat.requestApplyInsets(layer)

        AnimationSystem.fade(scrim, 1f, AnimationSystem.SETTLE)
        card.alpha = 0f
        LiquidMotionEngine.enter(card, offsetDp = 56f, radiusDp = GlassSystem.Preset.MENU_CARD.radiusDp,
            preset = LiquidMotionEngine.Preset.DIALOG)

        activeInput?.let { input ->
            input.post {
                input.requestFocus()
                WindowCompat.getInsetsController(inputWindow(), input).show(WindowInsetsCompat.Type.ime())
            }
        }
    }

    private fun finish(confirmed: Boolean, neutral: Boolean = false, choice: Int? = null) {
        val req = active ?: return
        if (finishing) return
        finishing = true
        val layer = activeLayer
        val input = activeInput
        val text = if (confirmed) input?.text?.toString() else null
        val password = if (confirmed) activePassword?.text?.toString().orEmpty() else ""
        if (input != null && layer != null) {
            WindowCompat.getInsetsController(inputWindow(), layer).hide(WindowInsetsCompat.Type.ime())
        }

        // Trả kết quả ngay để trang không phải chờ hiệu ứng đóng.
        runCatching {
            val creds = req.onCredentials
            when {
                choice != null -> req.onChoice?.invoke(choice)
                neutral -> req.onNeutral?.invoke()
                creds != null -> creds(confirmed, text.orEmpty(), password)
                else -> req.onResult(confirmed, text)
            }
        }

        if (active !== req) return
        if (layer == null) {
            active = null
            onSecureChanged(false)
            showNext()
            return
        }
        var done = false
        fun complete() {
            if (done) return
            done = true
            GlassSystem.removePageToneObserver(layer)
            runCatching { root.removeView(layer) }
            if (active === req) {
                active = null
                activeLayer = null
                activeCard = null
                activeInput = null
                activePassword = null
                onSecureChanged(false)
                showNext()
            }
        }
        // Lớp tối là con đầu của lớp phủ: mờ đi, còn thẻ thu nhỏ rồi gỡ ra.
        val card = activeCard
        val scrim = layer.getChildAt(0)
        AnimationSystem.fade(scrim, 0f)
        if (card == null) complete()
        else LiquidMotionEngine.close(card) { complete() }
        // Phòng hờ: nếu animation không báo kết thúc thì vẫn dọn để hàng đợi không bị kẹt.
        layer.postDelayed({ complete() }, 1800L)
    }
}
