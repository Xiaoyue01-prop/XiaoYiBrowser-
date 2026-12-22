package com.example.webedge

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Job
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Locale

/** V2: semantic AI proposals and conservative on-device validation; never automatic group mutation. */
internal class SmartOrganizerController(
    private val activity: Activity,
    private val tabs: TabManager,
    private val accent: Int,
    private val toast: (String) -> Unit,
    private val canAutoShow: () -> Boolean,
    private val onAutoApplied: () -> Unit
) {
    private data class Item(val id: Long, val fingerprint: String, val title: String, val host: String)
    private data class Suggested(var name: String, val ids: MutableList<Long>, var selected: Boolean = true)
    private data class Preview(val owner: String, val fingerprints: Map<Long, String>, val groups: MutableList<Suggested>,
                               val excluded: MutableSet<Long> = mutableSetOf(),
                               val original: Map<Long, String> = groups.flatMap { g -> g.ids.map { it to g.name } }.toMap(),
                               val localFallback: Boolean = false,
                               var autoOfferPending: Boolean = false)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val sheet = BrowserBottomSheet(activity, activity.resources.displayMetrics.density,
        { GlassSystem.isDarkPage() }, GlassSystem.pagePrimaryText(), accent, secureContent = true)
    private var pending: Preview? = null
    private var loaded = false
    private var busy = false
    private var destroyed = false
    private var redraw: (() -> Unit)? = null
    private var changed: (() -> Unit)? = null
    private var undo: TabManager.OrganizerUndo? = null
    private var undoOwner: String? = null
    private var error: String? = null
    private var policyLoaded = false
    private var auto = false
    private var learning = false
    private var first = 0L
    private var success = 0L
    private var attempt = 0L
    private var seen = emptySet<String>()
    private var rules = emptyList<OrganizerPolicy.Rule>()
    private var undoRules: Pair<List<OrganizerPolicy.Rule>, List<OrganizerPolicy.Rule>>? = null
    private var analysisJob: Job? = null
    private var automaticRequest = false
    private var previewMode = false
    private var foreground = false
    private val handler = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (!foreground || destroyed) return
            runCatching { checkAutomatic() }
            handler.postDelayed(this, 60_000L)
        }
    }
    // A persisted one-shot offer: only automated proposals arm this timer.
    private val offerTick = object : Runnable {
        override fun run() {
            val p = pending ?: return
            if (!foreground || destroyed || !auto || !p.autoOfferPending) return
            if (p.owner != AuthManager.account(activity)) return
            if (!busy && !sheet.isShowing && allowed() && canAutoShow()) {
                val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
                if (p.fingerprints.any { (id, hash) -> current[id]?.let(::fingerprint) != hash }) {
                    // Leave a stale proposal available for manual reanalysis; don't interrupt browsing.
                    consumeOffer(p)
                    return
                }
                try {
                    show(onAutoApplied, automatic = true)
                } catch (_: android.view.WindowManager.BadTokenException) {
                    sheet.dismiss(immediate = true)
                }
            }
            scheduleOffer()
        }
    }
    private fun scheduleOffer() {
        handler.removeCallbacks(offerTick)
        if (foreground && !destroyed && auto && pending?.autoOfferPending == true)
            handler.postDelayed(offerTick, 2_000L)
    }
    private fun consumeOffer(p: Preview) {
        if (!p.autoOfferPending) return
        p.autoOfferPending = false
        save()
        handler.removeCallbacks(offerTick)
    }
    private var observedOwner = AuthManager.account(activity)
    private val stopObserve = AuthManager.observeAccount(activity) {
        val owner = AuthManager.account(activity)
        if (owner == observedOwner) return@observeAccount
        observedOwner = owner
        handler.removeCallbacks(offerTick)
        analysisJob?.cancel()
        policyLoaded = false; auto = false; learning = false; first = 0L; success = 0L; attempt = 0L
        seen = emptySet(); rules = emptyList(); undoRules = null
        runCatching { OrganizerStore.clear(activity, settings = true) }
        if (pending?.owner != AuthManager.account(activity)) {
            pending = null
            runCatching { OrganizerStore.clear(activity) }
        }
        if (undoOwner != AuthManager.account(activity)) { undo = null; undoOwner = null }
        if (sheet.isShowing) sheet.dismiss(immediate = true)
        error = null
    }
    init {
        tabs.onManualGroupMove = { moved, group ->
            if (allowed()) {
                loadPolicy()
                if (learning && AuthManager.account(activity) != null) {
                    moved.mapNotNull { item(it, mainOnly = false) }.forEach { remember(it, group) }
                    savePolicy()
                }
            }
        }
    }
    private fun dp(n: Int) = (n * activity.resources.displayMetrics.density + .5f).toInt()
    private fun allowed() = !destroyed && !activity.isFinishing && !activity.isDestroyed &&
        !tabs.isPrivateMode && BrowserLockPolicy.allowBrowserWindow(activity)
    private fun cleanName(s: String) = s.trim().replace(Regex("\\s+"), " ").take(24)
    private fun digest(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }
    private fun fingerprint(tab: TabManager.Tab): String = digest(JSONObject()
        .put("url", tab.webView?.url ?: tab.url).put("title", tab.webView?.title ?: tab.title)
        .put("group", tab.groupId.toString()).toString())

    /** Do not send full URLs, credentials, path/query, private or local pages. Titles are shown for consent. */
    private fun item(tab: TabManager.Tab, mainOnly: Boolean = true): Item? {
        if (tab.isPrivate || (mainOnly && tab.groupId != TabManager.MAIN_GROUP_ID)) return null
        val uri = runCatching { Uri.parse(tab.webView?.url ?: tab.url) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("https", "http") || uri.userInfo != null || HomePage.isHome(uri.toString())) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host == "appassets.androidplatform.net" || !host.matches(Regex("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*")) || host.length > 253 ||
            host.substringAfterLast('.') in setOf("local", "internal", "localhost", "lan", "test", "invalid", "onion")) return null
        val sensitive = Regex("(?i)(?:^|[./_-])(login|signin|sign-in|account|accounts|auth|oauth|password|checkout|payment|banking|webmail|mail|inbox|health|medical|private|admin)(?:$|[./_-])")
        if (sensitive.containsMatchIn(host) || sensitive.containsMatchIn(uri.path.orEmpty())) return null
        val url = tab.webView?.url ?: tab.url
        val raw = listOfNotNull(tab.webView?.title, tab.title).firstOrNull { it.isNotBlank() && it != url && it != "Tab mới" } ?: host
        val title = OrganizerPolicy.sanitizedTitle(raw)
        if (title.isBlank()) return null
        return Item(tab.id, fingerprint(tab), title, host)
    }

    private fun encode(p: Preview): JSONObject = JSONObject().put("owner", p.owner)
        .put("fingerprints", JSONObject().apply { p.fingerprints.forEach { (id, hash) -> put(id.toString(), hash) } })
        .put("groups", JSONArray().apply { p.groups.forEach { g -> put(JSONObject().put("name", g.name)
            .put("selected", g.selected).put("ids", JSONArray(g.ids.map { it.toString() }))) } })
        .put("excluded", JSONArray(p.excluded.map { it.toString() }))
        .put("localFallback", p.localFallback).put("autoOfferPending", p.autoOfferPending)
        .put("original", JSONObject().apply { p.original.forEach { (id, name) -> put(id.toString(), name) } })
    private fun decode(o: JSONObject): Preview? {
        val owner = o.optString("owner")
        if (owner.isBlank() || owner != AuthManager.account(activity)) return null
        val fp = o.getJSONObject("fingerprints")
        val hashes = fp.keys().asSequence().associate { it.toLong() to fp.getString(it) }
        val gs = o.getJSONArray("groups")
        val groups = MutableList(gs.length()) { i -> gs.getJSONObject(i).let { g ->
            val ids = g.getJSONArray("ids")
            Suggested(g.getString("name"), MutableList(ids.length()) { j -> ids.getString(j).toLong() }, g.optBoolean("selected", true))
        } }
        val ex = o.optJSONArray("excluded") ?: JSONArray()
        val original = o.optJSONObject("original")?.let { m -> m.keys().asSequence().associate { it.toLong() to m.getString(it) } }
            ?: groups.flatMap { g -> g.ids.map { it to g.name } }.toMap()
        return Preview(owner, hashes, groups, MutableList(ex.length()) { ex.getString(it).toLong() }.toMutableSet(), original, o.optBoolean("localFallback"), o.optBoolean("autoOfferPending", false))
    }
    private fun load() {
        if (loaded) return
        loaded = true
        try { pending = decode(OrganizerStore.read(activity)); if (pending == null) OrganizerStore.clear(activity) }
        catch (_: Exception) { error = "Không đọc được đề xuất đã lưu. Có thể phân tích lại." }
    }
    private fun save(): Boolean = try {
        val p = pending
        if (p == null) OrganizerStore.clear(activity) else OrganizerStore.write(activity, encode(p))
        true
    } catch (_: Exception) { toast("Không lưu được đề xuất trên thiết bị"); false }
    private fun loadPolicy() {
        if (policyLoaded) return
        val owner = AuthManager.account(activity) ?: return
        policyLoaded = true
        try {
            val o = OrganizerStore.read(activity, settings = true)
            if (o.optString("owner") == owner) {
                auto = o.optBoolean("auto"); learning = o.optBoolean("learning")
                first = o.optLong("first"); success = o.optLong("success"); attempt = o.optLong("attempt")
                val ss = o.optJSONArray("seen") ?: JSONArray()
                seen = (0 until ss.length()).map { ss.getString(it) }.toSet()
                val rr = o.optJSONArray("rules") ?: JSONArray()
                rules = (0 until rr.length()).map { i -> rr.getJSONObject(i).let {
                    OrganizerPolicy.Rule(it.getString("host"), it.getString("page"), it.getLong("group"))
                } }.takeLast(256)
            }
            if (first <= 0L) { first = System.currentTimeMillis(); savePolicy() }
        } catch (_: Exception) {
            auto = false; learning = false; rules = emptyList(); seen = emptySet()
            first = System.currentTimeMillis(); success = 0L; attempt = 0L
            error = "Không đọc được cài đặt Organizer. Hãy bật lại nếu muốn sử dụng."
        }
    }
    private fun savePolicy(): Boolean {
        val owner = AuthManager.account(activity) ?: return false
        return try {
            OrganizerStore.write(activity, JSONObject().put("owner", owner).put("auto", auto).put("learning", learning)
                .put("first", first).put("success", success).put("attempt", attempt).put("seen", JSONArray(seen.toList()))
                .put("rules", JSONArray().apply { rules.forEach { put(JSONObject().put("host", it.host).put("page", it.page).put("group", it.group)) } }), settings = true)
            true
        } catch (_: Exception) { auto = false; learning = false; rules = emptyList(); toast("Không lưu được cài đặt Organizer"); false }
    }
    private fun pageKey(i: Item) = digest(i.host + "\n" + i.title.lowercase(Locale.ROOT))
    private fun remember(i: Item, target: Long) {
        rules = OrganizerPolicy.remember(rules, OrganizerPolicy.Rule(digest(i.host), pageKey(i), target))
    }
    private fun personalized(p: Preview, items: List<Item>): Preview {
        if (!learning || rules.isEmpty()) return p
        val groups = tabs.getGroups().associateBy { it.id }
        val local = items.mapNotNull { i -> OrganizerPolicy.target(rules, digest(i.host), pageKey(i), groups.keys)?.let { i to it } }.toMap()
        if (local.isEmpty()) return p
        val corrected = local.keys.map { it.id }.toSet()
        val suggestions = p.groups.map { Suggested(it.name, it.ids.filterNot(corrected::contains).toMutableList()) }.filter { it.ids.isNotEmpty() }.toMutableList()
        local.forEach { (i, id) ->
            if (id == TabManager.MAIN_GROUP_ID) return@forEach
            val name = groups[id]?.name ?: return@forEach
            val target = suggestions.firstOrNull { it.name.equals(name, true) } ?: Suggested(name, mutableListOf()).also { suggestions.add(it) }
            target.ids.add(i.id)
        }
        val ids = suggestions.flatMap { it.ids }.toSet()
        return Preview(p.owner, items.filter { it.id in ids }.associate { it.id to it.fingerprint }, suggestions, localFallback = p.localFallback)
    }
    fun resume() {
        if (destroyed || foreground) return
        foreground = true
        handler.postDelayed(tick, 1_500L)
    }
    fun pause() { foreground = false; handler.removeCallbacks(tick); handler.removeCallbacks(offerTick) }
    private fun checkAutomatic() {
        if (!foreground || !allowed() || busy || sheet.isShowing) return
        val owner = AuthManager.account(activity) ?: return
        loadPolicy(); load()
        if (pending != null) { scheduleOffer(); return }
        if (!auto) return
        val items = tabs.getAll().mapNotNull { item(it) }
        if (items.size !in 2..100) return
        val now = System.currentTimeMillis()
        val changed = items.any { "${it.id}:${it.fingerprint}" !in seen }
        if (!OrganizerPolicy.due(now, first, success, attempt, changed)) return
        attempt = now
        if (savePolicy()) analyze(items, payload(items), owner, automatic = true)
    }
    fun menuStatus(): String? {
        if (!allowed()) return null
        load()
        return when {
            busy -> "Đang phân tích…"
            pending != null -> if (pending?.localFallback == true) "Có đề xuất cục bộ" else "Có đề xuất AI"
            else -> null
        }
    }
    fun hasUndo(): Boolean = undo != null && undoOwner == AuthManager.account(activity) && !tabs.isPrivateMode
    fun undoLast(onChanged: () -> Unit) {
        if (!allowed() || !hasUndo()) return
        val u = undo ?: return
        if (tabs.undoOrganizer(u)) {
            undoRules?.let { (before, after) -> if (learning && rules == after) { rules = before; savePolicy() } }
            undoRules = null; undo = null; undoOwner = null; onChanged(); toast("Đã hoàn tác sắp xếp")
        }
        else { undoRules = null; undo = null; undoOwner = null; toast("Các nhóm đã thay đổi; không thể hoàn tác an toàn") }
    }
    fun destroy() { destroyed = true; pause(); tabs.onManualGroupMove = null; sheet.dismiss(immediate = true); stopObserve(); scope.cancel(); redraw = null; changed = null }

    private fun parse(result: JSONObject, items: List<Item>, owner: String): Preview {
        val groups = result.getJSONArray("groups")
        require(groups.length() <= 50)
        val used = mutableSetOf<Int>(); val names = mutableSetOf<String>()
        val parsed = MutableList(groups.length()) { i ->
            val g = groups.getJSONObject(i); val originalName = g.getString("name"); val name = cleanName(originalName); val ids = g.getJSONArray("ids")
            require(originalName.length <= 24 && name.isNotBlank() &&
                name.none { c -> c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() } &&
                names.add(name.lowercase(Locale.ROOT)) && ids.length() >= 2)
            Suggested(name, MutableList(ids.length()) { j ->
                // The Worker emits canonical JSON integers. Do not truncate floats or coerce strings here.
                val index = when (val raw = ids.get(j)) {
                    is Int -> raw
                    is Long -> { require(raw in 0L..Int.MAX_VALUE.toLong()); raw.toInt() }
                    else -> throw IllegalArgumentException("Non-integer Organizer id")
                }
                require(index in items.indices && used.add(index)); items[index].id
            })
        }
        val refined = OrganizerPolicy.refineAiGroups(items.map { OrganizerPolicy.TopicTab(it.id, it.host, it.title) },
            parsed.map { it.name to it.ids.toList() })
        val refinedIds = refined.flatMap { it.second }.toSet()
        return Preview(owner, items.filter { it.id in refinedIds }.associate { it.id to it.fingerprint },
            refined.map { (name, ids) -> Suggested(name, ids.toMutableList()) }.toMutableList())
    }
    private fun analyze(items: List<Item>, payload: JSONObject, owner: String, automatic: Boolean = false) {
        if (!allowed() || busy || AuthManager.account(activity) != owner) return
        busy = true; automaticRequest = automatic; error = null; redraw?.invoke()
        analysisJob = scope.launch {
            try {
                val ai = try {
                    val result = AuthManager.request(activity, owner, "/v1/organizer/analyze", payload, interactive = !automatic)
                    // Parsing exceptions are scoped to this result; auth/transport failures remain explicit.
                    try { parse(result, items, owner) }
                    catch (_: IllegalArgumentException) { null }
                    catch (_: org.json.JSONException) { null }
                } catch (e: SummitCloud.Failure) {
                    if (e.code == "organizer_invalid_result" || e.code == "invalid_response") null else throw e
                }
                if (destroyed || AuthManager.account(activity) != owner || (automatic && !auto)) return@launch
                val base = if (ai == null || ai.groups.isEmpty()) {
                    val groups = OrganizerPolicy.topicGroups(items.map { OrganizerPolicy.TopicTab(it.id, it.host, it.title) }).map { (name, ids) ->
                        Suggested(name, ids.toMutableList())
                    }.toMutableList()
                    val ids = groups.flatMap { it.ids }.toSet()
                    Preview(owner, items.filter { it.id in ids }.associate { it.id to it.fingerprint }, groups, localFallback = true)
                } else ai
                val p = personalized(base, items)
                // An invalid result without safe local suggestions must not discard a previous pending preview
                // or mark the analysis as successful. The existing retry/backoff policy still applies.
                if (ai == null && p.groups.isEmpty()) throw SummitCloud.Failure("organizer_invalid_result")
                p.autoOfferPending = automatic
                pending = p.takeIf { it.groups.isNotEmpty() }; save()
                success = System.currentTimeMillis(); attempt = success
                seen = items.map { "${it.id}:${it.fingerprint}" }.toSet(); savePolicy()
                if (pending != null && foreground && allowed() && sheet.isShowing) {
                    // If Organizer was opened manually during an automated request, leave
                    // its current screen intact; the new result is available right there.
                    if (!automatic) previewMode = true
                    consumeOffer(p)
                }
                if (pending == null) error = "Chưa tìm thấy nhóm phù hợp."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                val code = (e as? SummitCloud.Failure)?.code
                error = when (code) {
                    "not_found", "http_404" -> "Worker chưa hỗ trợ Smart Organizer. Cần cập nhật Worker (404)."
                    "ai_unavailable" -> "Cloudflare AI chưa trả được kết quả (ai_unavailable)."
                    "organizer_invalid_result" -> "AI trả kết quả không hợp lệ (organizer_invalid_result). Hãy thử lại."
                    "organizer_invalid_input" -> "Worker từ chối dữ liệu tab (organizer_invalid_input)."
                    else -> if (e is IllegalArgumentException || e is org.json.JSONException) "Kết quả phân loại không đúng định dạng." else SummitCloud.message(e)
                } + " · ${items.size} tab đủ điều kiện"
                if (!automatic && foreground) toast(error.orEmpty())
            } finally {
                busy = false; automaticRequest = false
                if (allowed() && sheet.isShowing) redraw?.invoke()
                scheduleOffer()
            }
        }
    }
    private fun payload(items: List<Item>): JSONObject = JSONObject().put("tabs", JSONArray().apply { items.forEachIndexed { i, it ->
        put(JSONObject().put("id", i).put("title", it.title).put("host", it.host))
    } })
    private fun requestConsent() {
        if (!allowed() || busy) return
        val owner = AuthManager.account(activity) ?: return toast("Đăng nhập Google trong Menu Summit trước")
        val items = tabs.getAll().mapNotNull { item(it) }
        if (items.size < 2) {
            val total = tabs.getAll().count { !it.isPrivate && it.groupId == TabManager.MAIN_GROUP_ID }
            error = "Chỉ có ${items.size}/$total tab trong nhóm Chính đủ điều kiện. Cần ít nhất 2 tab web công khai."
            toast(error.orEmpty()); redraw?.invoke(); return
        }
        if (items.size > 100) return toast("Một lần phân tích hỗ trợ tối đa 100 tab; hãy sắp xếp bớt tab trước")
        val payload = payload(items)
        val replaceNotice = if (pending != null) " Đề xuất cũ sẽ được thay thế nếu phân tích thành công." else ""
        sheet.styledDialog("Phân tích bằng AI", "Gửi tiêu đề đã lọc và tên miền của ${items.size} tab đến Cloudflare AI. Tiêu đề có thể vẫn chứa thông tin cá nhân. Kiểm tra dữ liệu trước khi cho phép. Không gửi URL đầy đủ, cookie hay tab riêng tư.$replaceNotice",
            "Cho phép", detail = payload.toString(2), secure = true) {
            if (!allowed() || !sheet.isShowing || AuthManager.account(activity) != owner) return@styledDialog
            val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
            if (items.any { current[it.id]?.let(::fingerprint) != it.fingerprint }) { toast("Tab đã thay đổi. Hãy phân tích lại"); return@styledDialog }
            analyze(items, payload, owner)
        }
    }
    private fun apply(p: Preview) {
        if (!allowed() || pending !== p || AuthManager.account(activity) != p.owner) return
        val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
        val plan = p.groups.filter { it.selected }.map { g ->
            TabManager.OrganizerMove(cleanName(g.name), g.ids.filterNot { it in p.excluded }.toSet())
        }.filter { it.ids.isNotEmpty() }
        if (plan.isEmpty()) return toast("Chọn ít nhất một tab để sắp xếp")
        if (plan.flatMap { it.ids }.any { id -> current[id]?.let(::fingerprint) != p.fingerprints[id] }) return toast("Các tab đã thay đổi. Hãy phân tích lại")
        val corrections = if (learning) plan.flatMap { move -> move.ids.mapNotNull { id ->
            if (p.original[id]?.equals(move.name, true) != false) null else current[id]?.let { item(it) }
        } } else emptyList()
        val u = tabs.applyOrganizer(plan) ?: return toast("Tên nhóm trống, trùng hoặc tab đã thay đổi")
        val before = rules
        corrections.forEach { i -> u.moved[i.id]?.let { remember(i, it) } }
        undoRules = if (corrections.isNotEmpty() && savePolicy()) before to rules else null
        undo = u; undoOwner = p.owner; pending = null; previewMode = false; save(); changed?.invoke()
        toast("Đã sắp xếp ${u.moved.size} tab · Có thể hoàn tác")
        redraw?.invoke()
    }

    fun show(onChanged: () -> Unit, automatic: Boolean = false) {
        if (!allowed() || sheet.isShowing) return
        load(); loadPolicy()
        if (automatic && (!foreground || !auto || pending?.autoOfferPending != true)) return
        previewMode = pending != null
        changed = onChanged
        val tones = mutableListOf<(Int?) -> Unit>()
        val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        val scroll = ScrollView(activity).apply { isFillViewport = false; isVerticalScrollBarEnabled = false }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(24)) }
        scroll.addView(body); page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(4), dp(18), dp(14))
            // A scrolling card behind the pinned action must not intercept its touches.
            isClickable = true
        }
        page.addView(footer, LinearLayout.LayoutParams(-1, -2))
        fun text(s: String, size: Float = 15f, secondary: Boolean = false) = TextView(activity).apply {
            text = s; textSize = size; setTextColor(if (secondary) GlassSystem.pageSecondaryText() else GlassSystem.pagePrimaryText())
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        fun action(parent: LinearLayout, label: String, primary: Boolean = false, run: () -> Unit): TextView {
            val density = activity.resources.displayMetrics.density
            val button = TextView(activity).apply {
                text = label; textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER; minimumHeight = dp(48)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                if (primary) {
                    // Match the standard Notify Me sheet control in both tones and enabled states.
                    GlassSystem.preserveForegroundPalette(this)
                    isForceDarkAllowed = false
                    backgroundTintList = null
                    val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())
                    var appliedDark: Boolean? = null
                    val update: (Int?) -> Unit = { color ->
                        val dark = GlassSystem.isDarkPage(color)
                        if (appliedDark != dark) {
                            val fill = ColorStateList(states, intArrayOf(
                                if (dark) Color.rgb(63, 65, 73) else Color.rgb(224, 225, 230),
                                if (dark) Color.WHITE else Color.rgb(25, 26, 30)))
                            background = GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill)
                            foreground = null
                            backgroundTintList = null
                            setTextColor(ColorStateList(states, intArrayOf(
                                if (dark) Color.rgb(202, 204, 212) else Color.rgb(82, 82, 88),
                                if (dark) Color.rgb(25, 26, 30) else Color.WHITE)))
                            refreshDrawableState()
                            appliedDark = dark
                        }
                    }
                    update(GlassSystem.currentPageBackground())
                    tones += update
                } else {
                    val update: (Int?) -> Unit = { color -> setTextColor(GlassSystem.pagePrimaryText(color)) }
                    update(GlassSystem.currentPageBackground())
                    tones += update
                    background = GlassSystem.sheetControlBackground(density)
                }
                AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                setOnClickListener { if (allowed()) run() }; isFocusable = true
            }
            val lp = if (parent.orientation == LinearLayout.HORIZONTAL) {
                LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (parent.childCount > 0) marginStart = dp(8)
                }
            } else LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) }
            parent.addView(button, lp)
            return button
        }
        fun render() {
            if (!allowed()) return
            tones.clear()
            body.removeAllViews(); footer.removeAllViews()
            val p = pending
            if (!previewMode || p == null) {
                previewMode = false
                fun toggle(label: String, checked: Boolean, set: (Boolean) -> Unit) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(58); setPadding(dp(10), dp(6), dp(10), dp(10))
                        clipChildren = false; clipToPadding = false
                    }
                    row.addView(text(label, 16f), LinearLayout.LayoutParams(0, -2, 1f))
                    val sw = GlassSystem.GlassSwitch(activity, activity.resources.displayMetrics.density,
                        GlassSystem.isDarkPage(), accent, checked, set).apply { contentDescription = label }
                    row.addView(sw, LinearLayout.LayoutParams(-2, -2))
                    row.setOnClickListener { sw.performClick() }
                    AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
                    body.addView(row, LinearLayout.LayoutParams(-1, -2))
                }
                toggle("Tự động phân loại", auto) { value ->
                    if (value) {
                        val consentOwner = AuthManager.account(activity)
                        if (consentOwner == null) { toast("Đăng nhập Google trước"); redraw?.invoke() }
                        else {
                            redraw?.invoke()
                            sheet.styledDialog("Tự động phân loại", "Sau mỗi 8 giờ, khi Summit đang mở và có tab mới hoặc nội dung thay đổi, cho phép gửi tiêu đề đã lọc và tên miền tab thường đến Cloudflare AI mà không hỏi lại. Tiêu đề vẫn có thể chứa thông tin cá nhân. Chỉ tạo đề xuất, không tự di chuyển tab.", "Bật", secure = true) {
                                if (allowed() && sheet.isShowing && AuthManager.account(activity) == consentOwner) { auto = true; savePolicy(); redraw?.invoke() }
                            }
                        }
                    } else {
                        auto = false
                        if (automaticRequest) analysisJob?.cancel()
                        pending?.let(::consumeOffer)
                        handler.removeCallbacks(offerTick)
                        if (!savePolicy()) redraw?.invoke()
                    }
                }
                toggle("Học từ cách sắp xếp", learning) { value ->
                    if (AuthManager.account(activity) == null) { toast("Đăng nhập Google trước"); redraw?.invoke() }
                    else { learning = value; if (!value) { rules = emptyList(); undoRules = null }; if (!savePolicy()) redraw?.invoke() }
                }
                if (!busy && p != null) action(body, "Xem đề xuất · ${p.groups.size} nhóm") { previewMode = true; consumeOffer(p); render() }
                else if (!busy && hasUndo()) action(body, "Hoàn tác lần sắp xếp trước") { undoLast(onChanged); render() }
                error?.let { body.addView(text(it, secondary = true)) }
                action(footer, if (busy) "Đang phân tích…" else "Phân loại ngay", true) {
                    if (!busy) requestConsent()
                }.apply {
                    isEnabled = !busy
                }
                return
            }
            val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
            val count = text("", 18f).apply { typeface = Typeface.DEFAULT_BOLD }
            body.addView(count)
            if (p.localFallback) body.addView(text("Đề xuất trên máy", 13f, true))
            // Only the two preview actions remain, side by side in the pinned row.
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            footer.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            action(actions, "Bỏ đề xuất /\nphân tích lại") {
                sheet.confirm("Bỏ đề xuất?", "Các tab hiện tại không bị thay đổi.", "Bỏ đề xuất") {
                    pending = null; previewMode = false; save(); error = null; render()
                }
            }
            val applyButton = action(actions, "Sắp xếp", true) { apply(p) }
            fun updateCount() {
                val chosen = p.groups.filter { it.selected }
                val selectedGroups = chosen.count { it.ids.any { id -> id !in p.excluded } }
                val selectedTabs = chosen.sumOf { it.ids.count { id -> id !in p.excluded } }
                count.text = "$selectedGroups nhóm · $selectedTabs tab"
                applyButton.isEnabled = selectedTabs > 0
            }
            p.groups.forEachIndexed { index, g ->
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = GradientDrawable().apply { cornerRadius = dp(20).toFloat(); setColor(SenseSheetStyle.cardColor()) }
                }
                val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                val check = CheckBox(activity).apply { isChecked = g.selected; buttonTintList = ColorStateList.valueOf(accent); contentDescription = "Chọn nhóm ${g.name}" }
                header.addView(check)
                val name = EditText(activity).apply {
                    setText(g.name); textSize = 16f; setTextColor(GlassSystem.pagePrimaryText()); setSingleLine(true)
                    filters = arrayOf(InputFilter.LengthFilter(24)); hint = "Tên nhóm"
                }
                header.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
                val expand = text("▾", 20f).apply {
                    contentDescription = "Mở hoặc thu gọn nhóm"; isFocusable = true
                    minWidth = dp(40); minHeight = dp(40); gravity = Gravity.CENTER
                    background = GlassSystem.sheetControlBackground(activity.resources.displayMetrics.density)
                    AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                }
                header.addView(expand); card.addView(header)
                val detail = text("", 13f, true)
                fun updateTarget() {
                    val existing = tabs.getGroups().firstOrNull { it.name.equals(cleanName(g.name), true) }
                    detail.text = "${g.ids.size} tab · " + when { existing?.id == TabManager.MAIN_GROUP_ID -> "Không thể dùng nhóm Chính"; existing != null -> "Nhóm hiện có"; else -> "Nhóm mới" }
                }
                card.addView(detail); updateTarget()
                val existingGroups = tabs.getGroups().filter { it.id != TabManager.MAIN_GROUP_ID }
                if (existingGroups.isNotEmpty()) {
                    card.addView(text("Chọn nhóm hiện có ›", 13f).apply {
                        GlassSystem.setGlassTextPalette(this)
                        minHeight = dp(44); gravity = Gravity.CENTER
                        background = GlassSystem.sheetControlBackground(activity.resources.displayMetrics.density)
                        AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                        setOnClickListener {
                            sheet.chooseMenu(this, "Nhóm hiện có", existingGroups.map { it.name }, -1) { j ->
                                existingGroups.getOrNull(j)?.let { name.setText(it.name) }
                            }
                        }
                    })
                }
                name.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { g.name = s.toString(); updateTarget() }
                    override fun afterTextChanged(s: Editable?) {}
                })
                val members = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = if (index == 0) View.VISIBLE else View.GONE }
                expand.setOnClickListener { members.visibility = if (members.visibility == View.VISIBLE) View.GONE else View.VISIBLE; expand.text = if (members.visibility == View.VISIBLE) "▾" else "▸" }
                expand.text = if (index == 0) "▾" else "▸"
                g.ids.toList().forEach { id ->
                    val tab = current[id]; val row = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
                    val tick = CheckBox(activity).apply { isChecked = id !in p.excluded; buttonTintList = ColorStateList.valueOf(accent); contentDescription = "Chọn tab" }
                    tick.setOnCheckedChangeListener { _, checked -> if (checked) p.excluded.remove(id) else p.excluded.add(id); updateCount() }
                    row.addView(tick)
                    val label = text(tab?.webView?.title ?: tab?.title ?: "Tab không còn mở", 14f).apply { maxLines = 2 }
                    row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                    label.setOnClickListener {
                        val others = p.groups.filter { it !== g }
                        if (others.isNotEmpty()) sheet.chooseMenu(label, "Chuyển tab sang nhóm", others.map { it.name.ifBlank { "Chưa đặt tên" } }, -1) { j ->
                            others.getOrNull(j)?.let { target -> g.ids.remove(id); target.ids.add(id); render() }
                        }
                    }
                    members.addView(row)
                }
                check.setOnCheckedChangeListener { _, checked -> g.selected = checked; updateCount() }
                card.addView(members); body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
            updateCount()
        }
        redraw = { render() }
        render()
        page.requestFocus()
        sheet.show("Smart Organizer", page, onDismiss = { if (pending != null) save(); redraw = null; changed = null; previewMode = false },
            onPageToneChanged = { color -> tones.toList().forEach { it(color) } },
            pinnedFooter = footer,
            onCloseRequest = { if (!automatic && previewMode) { save(); previewMode = false; render(); true } else false })
        if (sheet.isShowing && previewMode) pending?.let(::consumeOffer)
    }
}
