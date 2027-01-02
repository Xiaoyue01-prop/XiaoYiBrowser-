package com.example.webedge

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * Trợ lý AI của Summit (v1: Notify Me + Dư âm).
 *
 * Người dùng có thể kéo sheet xuống để đọc báo tiếp: mọi tác vụ tìm kiếm / phân tích ngầm
 * tiếp tục chạy trong [lifecycleScope], cập nhật icon gyroscope trên Orb qua [LiveEventHub],
 * và tự đẩy thông báo từ Orb khi có danh sách 5–10 web hoặc khi theo dõi thành công.
 */
internal class SummitAssistantController(
    private val activity: ComponentActivity,
    private val store: Store,
    private val density: Float,
    private val isNight: () -> Boolean,
    private val foreground: Int,
    private val accent: Int,
    private val isPrivate: () -> Boolean,
    private val toast: (String) -> Unit,
    private val openUrl: (String) -> Unit,
    private val onAutoNotifyOrb: (key: String) -> Unit,
) {
    private enum class Phase { IDLE, SEARCHING, PICK_WEB, FOLLOWING, FOLLOWED, ECHO_RESULTS, REPLY, ERROR }

    private data class EchoHit(val title: String, val url: String, val host: String, val snippet: String)

    private val sheet = BrowserBottomSheet(activity, density, isNight, foreground, accent, allowSecureDestinationGlass = true)
    private var phase = Phase.IDLE
    private var statusTitle = "Trợ lý Summit"
    private var statusDetail = "Tìm & theo dõi phim/truyện (Notify Me) hoặc tra cứu nội dung đã đọc trong Dư âm."
    private var searchHits: List<SummitAssistantEngine.SearchHit> = emptyList()
    private var echoHits: List<EchoHit> = emptyList()
    private var activeJob: Job? = null
    private var clearLiveJob: Job? = null
    private var redrawCallback: (() -> Unit)? = null

    private fun dp(v: Int) = (v * density + .5f).toInt()

    val isShowing: Boolean get() = sheet.isShowing

    fun dismiss() {
        redrawCallback = null
        sheet.dismiss(immediate = true)
    }

    private fun postOrbLive(title: String, subtitle: String, progress: Float?, preparing: Boolean = false) {
        clearLiveJob?.cancel()
        LiveEventHub.post(
            LiveEvent(
                key = LIVE_KEY,
                kind = LiveKind.ASSISTANT,
                title = title,
                subtitle = subtitle,
                progress = progress,
                preparing = preparing
            )
        )
    }

    private fun scheduleClearOrbLive(delayMs: Long) {
        clearLiveJob?.cancel()
        clearLiveJob = activity.lifecycleScope.launch {
            delay(delayMs)
            if (phase == Phase.FOLLOWED || phase == Phase.IDLE || phase == Phase.ERROR) {
                LiveEventHub.remove(LIVE_KEY)
            }
        }
    }

    private fun notifyOrbIfSheetClosed() {
        if (!sheet.isShowing) {
            onAutoNotifyOrb(LIVE_KEY)
        }
    }

    fun show() {
        if (activity.isFinishing || activity.isDestroyed) return
        if (isPrivate()) {
            toast("Trợ lý Summit không hoạt động trong tab ẩn danh")
            return
        }
        sheet.dismiss(immediate = true)
        var tone: Int? = null
        val root = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(22))
        }

        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(4), dp(6), dp(4))
        }
        val input = EditText(activity).apply {
            hint = "VD: Tìm và follow Đấu Phá Thương Khung…"
            textSize = 14.5f
            isSingleLine = true
            background = null
            imeOptions = EditorInfo.IME_ACTION_SEND
            setPadding(0, dp(10), dp(8), dp(10))
        }
        val sendBtn = FrameLayout(activity).apply {
            val icon = ImageView(activity).apply {
                setImageDrawable(PathIcon(Icons.ARROW_FORWARD, Color.WHITE))
                setPadding(dp(9), dp(9), dp(9), dp(9))
            }
            addView(icon, FrameLayout.LayoutParams(-1, -1))
            contentDescription = "Gửi yêu cầu"
            AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
        }
        inputRow.addView(input, LinearLayout.LayoutParams(0, -2, 1f))
        inputRow.addView(sendBtn, LinearLayout.LayoutParams(dp(38), dp(38)))
        root.addView(inputRow, LinearLayout.LayoutParams(-1, -2))

        fun submitInput() {
            val text = input.text?.toString()?.trim().orEmpty()
            if (text.isEmpty()) return
            (activity.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .hideSoftInputFromWindow(input.windowToken, 0)
            input.setText("")
            startPrompt(text)
        }
        sendBtn.setOnClickListener { submitInput() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                submitInput()
                true
            } else false
        }

        // Quick suggestions row
        val chipsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10), 0, dp(4))
        }
        fun addChip(label: String, prefill: String) {
            val chip = TextView(activity).apply {
                text = label
                textSize = 12.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                setOnClickListener {
                    input.setText(prefill)
                    input.setSelection(prefill.length)
                    input.requestFocus()
                }
                AnimationSystem.press(this, Constants.PRESS_SCALE_PILL)
            }
            chipsRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(8) })
        }
        addChip("Tìm & Follow", "Tìm và follow ")
        addChip("Tìm Dư âm", "Tìm trong Dư âm ")
        root.addView(chipsRow, LinearLayout.LayoutParams(-1, -2))

        // Dynamic body container
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, 0)
        }
        root.addView(body, LinearLayout.LayoutParams(-1, -2))

        fun fillBg(color: Int, radiusDp: Int) = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(color)
        }

        fun renderBody() {
            val primary = GlassSystem.pagePrimaryText(tone)
            val secondary = GlassSystem.pageSecondaryText(tone)
            val cardBg = SenseSheetStyle.cardColor(tone)
            inputRow.background = fillBg(cardBg, 24)
            input.setTextColor(primary)
            input.setHintTextColor(secondary)
            sendBtn.background = fillBg(accent, 19)
            for (i in 0 until chipsRow.childCount) {
                (chipsRow.getChildAt(i) as? TextView)?.apply {
                    background = fillBg(cardBg, 16)
                    setTextColor(primary)
                }
            }

            body.removeAllViews()
            // Status card
            val statusCard = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                background = fillBg(cardBg, 18)
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }
            statusCard.addView(TextView(activity).apply {
                text = statusTitle
                textSize = 14.5f
                typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                setTextColor(primary)
            })
            statusCard.addView(TextView(activity).apply {
                text = statusDetail
                textSize = 13f
                setTextColor(secondary)
                setPadding(0, dp(4), 0, 0)
            })
            body.addView(statusCard, LinearLayout.LayoutParams(-1, -2))

            // Compact web cards (5-10 results) for user to pick their favorite site
            if (phase == Phase.PICK_WEB && searchHits.isNotEmpty()) {
                body.addView(TextView(activity).apply {
                    text = "Chọn trang bạn muốn theo dõi (${searchHits.size} kết quả)"
                    textSize = 12.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(secondary)
                    setPadding(dp(4), dp(12), dp(4), dp(6))
                })
                for (hit in searchHits) {
                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        background = fillBg(cardBg, 16)
                        setPadding(dp(13), dp(10), dp(10), dp(10))
                        setOnClickListener { onUserPickedWeb(hit) }
                        AnimationSystem.press(this, Constants.PRESS_SCALE_CARD)
                    }
                    val texts = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
                    texts.addView(TextView(activity).apply {
                        text = hit.title
                        textSize = 13.5f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(primary)
                    })
                    texts.addView(TextView(activity).apply {
                        text = hit.host
                        textSize = 11.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(secondary)
                        setPadding(0, dp(2), 0, 0)
                    })
                    val badge = TextView(activity).apply {
                        text = "Follow"
                        textSize = 12f
                        typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                        setTextColor(Color.WHITE)
                        background = fillBg(accent, 14)
                        setPadding(dp(11), dp(6), dp(11), dp(6))
                    }
                    card.addView(texts, LinearLayout.LayoutParams(0, -2, 1f).apply { rightMargin = dp(10) })
                    card.addView(badge, LinearLayout.LayoutParams(-2, -2))
                    body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                }
            }

            // Compact Echo Sense result cards
            if (phase == Phase.ECHO_RESULTS && echoHits.isNotEmpty()) {
                body.addView(TextView(activity).apply {
                    text = "Tìm thấy trong Dư âm (${echoHits.size})"
                    textSize = 12.5f
                    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
                    setTextColor(secondary)
                    setPadding(dp(4), dp(12), dp(4), dp(6))
                })
                for (hit in echoHits) {
                    val card = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        background = fillBg(cardBg, 16)
                        setPadding(dp(13), dp(10), dp(13), dp(10))
                        setOnClickListener {
                            sheet.dismiss()
                            openUrl(hit.url)
                        }
                        AnimationSystem.press(this, Constants.PRESS_SCALE_CARD)
                    }
                    card.addView(TextView(activity).apply {
                        text = hit.title
                        textSize = 13.5f
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                        setTextColor(primary)
                    })
                    card.addView(TextView(activity).apply {
                        text = hit.host
                        textSize = 11.5f
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setTextColor(secondary)
                        setPadding(0, dp(2), 0, 0)
                    })
                    if (hit.snippet.isNotBlank()) {
                        card.addView(TextView(activity).apply {
                            text = hit.snippet
                            textSize = 12.5f
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setTextColor(secondary)
                            setPadding(0, dp(4), 0, 0)
                        })
                    }
                    body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(7) })
                }
            }
        }

        redrawCallback = ::renderBody
        renderBody()
        val scroll = ElasticScrollView(activity).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            clipChildren = false
            addView(root, FrameLayout.LayoutParams(-1, -2))
        }
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        sheet.show(
            title = "Trợ lý Summit",
            content = page,
            onDismiss = { redrawCallback = null },
            onPageToneChanged = { nextTone ->
                tone = nextTone
                renderBody()
            }
        )
    }

    private fun startPrompt(userMessage: String) {
        val account = AuthManager.account(activity)
        if (account == null) {
            phase = Phase.ERROR
            statusTitle = "Cần đăng nhập Google"
            statusDetail = "Đăng nhập tài khoản Google trong Menu Summit để dùng Trợ lý AI & Notify Me."
            redrawCallback?.invoke()
            return
        }
        activeJob?.cancel()
        searchHits = emptyList()
        echoHits = emptyList()
        phase = Phase.SEARCHING
        statusTitle = "Đang tìm kiếm..."
        statusDetail = "Đang phân tích yêu cầu \"$userMessage\" (bạn có thể kéo sheet xuống để đọc báo tiếp)."
        postOrbLive("Đang tìm kiếm...", userMessage, progress = 0.2f, preparing = true)
        redrawCallback?.invoke()

        activeJob = activity.lifecycleScope.launch {
            try {
                val res = AuthManager.request(
                    activity,
                    account,
                    "/v1/assistant",
                    JSONObject().put("stage", "initial").put("message", userMessage)
                )
                val action = res.optString("action", "reply")
                val query = res.optString("query").trim()
                val reply = res.optString("reply").trim()
                when (action) {
                    "search_follow" -> {
                        statusTitle = "Đang tìm kiếm..."
                        statusDetail = reply.ifBlank { "Đang tìm các trang cho \"$query\"..." }
                        postOrbLive("Đang tìm kiếm...", query, progress = 0.35f, preparing = true)
                        redrawCallback?.invoke()

                        val hits = SummitAssistantEngine.searchWeb(query, limit = 10)
                        if (hits.isEmpty()) {
                            phase = Phase.ERROR
                            statusTitle = "Không tìm thấy trang phù hợp"
                            statusDetail = "Thử nhập rõ hơn tên phim/truyện hoặc kèm tên trang bạn thích."
                            postOrbLive("Không tìm thấy kết quả", query, progress = null)
                            scheduleClearOrbLive(5_000L)
                            redrawCallback?.invoke()
                            return@launch
                        }
                        searchHits = hits
                        phase = Phase.PICK_WEB
                        statusTitle = "Chọn web muốn follow"
                        statusDetail = "Đã tìm thấy ${hits.size} trang cho \"$query\". Chạm vào trang bạn thích để phân tích ngầm."
                        postOrbLive("Chọn web muốn follow", "${hits.size} trang cho \"$query\"", progress = 0.55f)
                        redrawCallback?.invoke()
                        notifyOrbIfSheetClosed()
                    }
                    "search_echo" -> {
                        statusTitle = "Đang tìm trong Dư âm..."
                        statusDetail = reply.ifBlank { "Đang tra cứu lịch sử cục bộ cho \"$query\"..." }
                        postOrbLive("Đang tìm trong Dư âm...", query, progress = 0.45f, preparing = true)
                        redrawCallback?.invoke()

                        val matches = searchEchoLocal(query)
                        echoHits = matches
                        phase = Phase.ECHO_RESULTS
                        statusTitle = if (matches.isEmpty()) "Không thấy trong Dư âm" else "Kết quả Dư âm"
                        statusDetail = if (matches.isEmpty()) {
                            "Chưa có trang đã đọc nào khớp \"$query\"."
                        } else {
                            "Tìm thấy ${matches.size} trang đã đọc khớp \"$query\"."
                        }
                        postOrbLive(statusTitle, statusDetail, progress = 1f)
                        scheduleClearOrbLive(8_000L)
                        redrawCallback?.invoke()
                        if (matches.isNotEmpty()) notifyOrbIfSheetClosed()
                    }
                    else -> {
                        phase = Phase.REPLY
                        statusTitle = "Trợ lý Summit"
                        statusDetail = reply.ifBlank { "Mình hiện hỗ trợ tìm & theo dõi phim/truyện (Notify Me) và tìm nội dung đã đọc trong Dư âm." }
                        LiveEventHub.remove(LIVE_KEY)
                        redrawCallback?.invoke()
                    }
                }
            } catch (err: Throwable) {
                phase = Phase.ERROR
                statusTitle = "Không hoàn thành yêu cầu"
                statusDetail = SummitCloud.message(err)
                postOrbLive("Trợ lý gặp lỗi", statusDetail, progress = null)
                scheduleClearOrbLive(5_000L)
                redrawCallback?.invoke()
            }
        }
    }

    private fun onUserPickedWeb(hit: SummitAssistantEngine.SearchHit) {
        val account = AuthManager.account(activity) ?: return
        activeJob?.cancel()
        phase = Phase.FOLLOWING
        statusTitle = "Following..."
        statusDetail = "Đang phân tích ngầm ${hit.host}. Bạn có thể kéo sheet xuống đọc báo tiếp."
        postOrbLive("Following...", hit.title, progress = 0.25f, preparing = true)
        redrawCallback?.invoke()

        activeJob = activity.lifecycleScope.launch {
            try {
                // Xác nhận URL đã chọn qua Worker assistant rồi chạy phân tích ngầm trên máy.
                AuthManager.request(
                    activity,
                    account,
                    "/v1/assistant",
                    JSONObject()
                        .put("stage", "url_selected")
                        .put("selectedUrl", hit.url)
                        .put("selectedTitle", hit.title)
                )
                val followed = SummitAssistantEngine.followInBackground(
                    activity = activity,
                    account = account,
                    url = hit.url,
                    fallbackTitle = hit.title
                ) { stepText, progress ->
                    statusDetail = stepText
                    postOrbLive("Following...", "${hit.host} · $stepText", progress = progress)
                    redrawCallback?.invoke()
                }
                phase = Phase.FOLLOWED
                searchHits = emptyList()
                val latestPart = followed.latestLabel.takeIf { it.isNotBlank() }?.let { " · Mới nhất: $it" }.orEmpty()
                statusTitle = "Đã theo dõi thành công"
                statusDetail = "${followed.title}$latestPart"
                postOrbLive("Đã theo dõi thành công", statusDetail, progress = 1f)
                redrawCallback?.invoke()
                notifyOrbIfSheetClosed()
                scheduleClearOrbLive(12_000L)
            } catch (err: Throwable) {
                phase = Phase.ERROR
                statusTitle = "Chưa theo dõi được trang này"
                statusDetail = "${SummitCloud.message(err)} — Bạn có thể chọn trang khác trong danh sách."
                // Giữ lại searchHits để người dùng thử nguồn khác nếu muốn
                if (searchHits.isNotEmpty()) phase = Phase.PICK_WEB
                postOrbLive("Chưa theo dõi được", hit.host, progress = null)
                scheduleClearOrbLive(6_000L)
                redrawCallback?.invoke()
            }
        }
    }

    private suspend fun searchEchoLocal(query: String): List<EchoHit> = withContext(Dispatchers.Default) {
        val history = store.echoHistoryEntries().first()
        val index = store.echoHistoryPresentation.value
        val words = EchoHistorySearch.tokens(query)
        if (words.isEmpty()) return@withContext emptyList()
        val ranked = EchoHistorySearch.ranked(history, index.folded, words)
        ranked.take(8).map { match ->
            val entry = match.entry
            val host = match.host.removePrefix("www.").ifBlank { entry.url }
            val body = index.original[EchoHistorySearch.visit(entry)].orEmpty()
            val snippet = EchoResultText.snippetFor(body, words)?.text.orEmpty()
            EchoHit(
                title = entry.title.ifBlank { host },
                url = entry.url,
                host = host,
                snippet = snippet
            )
        }
    }

    companion object {
        const val LIVE_KEY = "summit_assistant"
    }
}
