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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.doOnLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.IdentityHashMap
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
        { GlassSystem.isDarkPage() }, GlassSystem.pagePrimaryText(), accent, secureContent = true, allowSecureDestinationGlass = true)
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
        // Suggested is mutable: identity, rather than its name/member hash, keys expansion.
        val expandedGroups = IdentityHashMap<Suggested, Boolean>()
        var expandedFor: Preview? = null
        var renderEpoch = 0
        val page = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            clipChildren = false
            clipToPadding = false
        }
        val scroll = ScrollView(activity).apply {
            isFillViewport = false
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(24))
            clipChildren = false
            clipToPadding = false
        }
        // Measure the entire list at wrap-content height inside a bounded viewport.
        scroll.addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))
        page.addView(scroll, LinearLayout.LayoutParams(-1, -1))
        fun text(s: String, size: Float = 15f, secondary: Boolean = false) = TextView(activity).apply {
            text = s; textSize = size; setTextColor(if (secondary) GlassSystem.pageSecondaryText() else GlassSystem.pagePrimaryText())
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        fun action(parent: LinearLayout, label: String, primary: Boolean = false, run: () -> Unit): TextView {
            val density = activity.resources.displayMetrics.density
            val paired = parent.orientation == LinearLayout.HORIZONTAL
            val button = (if (paired) TextView(activity) else SheetActionButton(activity)).apply {
                text = label; textSize = 15f
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                gravity = Gravity.CENTER; minimumHeight = dp(48)
                if (paired) setPadding(dp(12), dp(10), dp(12), dp(10))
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
                            setActionSurface(GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill))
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
                    setActionSurface(GlassSystem.sheetControlBackground(density))
                }
                AnimationSystem.press(this, Constants.PRESS_SCALE_BTN)
                setOnClickListener { if (allowed()) run() }; isFocusable = true
            }
            val lp = if (paired) {
                LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (parent.childCount > 0) marginStart = dp(8)
                }
            } else sheetActionParams().apply { topMargin = dp(10) }
            parent.addView(button, lp)
            return button
        }
        fun render() {
            if (!allowed()) return
            val p = pending
            val keepPosition = previewMode && p != null && expandedFor === p
            val scrollPosition = if (keepPosition) scroll.scrollY else 0
            val epoch = ++renderEpoch
            if (!keepPosition) {
                expandedGroups.clear()
                expandedFor = if (previewMode) p else null
            }
            tones.clear()
            body.removeAllViews()
            if (!previewMode || p == null) {
                scroll.scrollTo(0, 0)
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
                action(body, if (busy) "Đang phân tích…" else "Phân loại ngay", true) {
                    if (!busy) requestConsent()
                }.apply {
                    isEnabled = !busy
                }
                return
            }
            val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
            val count = text("", 14f, true).apply {
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            }
            body.addView(count)
            if (p.localFallback) body.addView(text("Đề xuất trên máy", 13f, true))
            lateinit var applyButton: TextView
            fun updateCount() {
                val chosen = p.groups.filter { it.selected }
                val selectedGroups = chosen.count { it.ids.any { id -> id !in p.excluded } }
                val selectedTabs = chosen.sumOf { it.ids.count { id -> id !in p.excluded } }
                count.text = "$selectedGroups nhóm · $selectedTabs tab"
                applyButton.isEnabled = selectedTabs > 0
            }
            fun proposalActive() = allowed() && sheet.isShowing && previewMode && pending === p
            fun observeTone(update: (Int?) -> Unit) {
                update(GlassSystem.currentPageBackground())
                tones += update
            }
            fun glyph(path: String, color: Int): ImageView = ImageView(activity).apply {
                setImageDrawable(PathIcon(path, color))
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
            fun titleLabel(value: String, size: Float, secondary: Boolean = false) = TextView(activity).apply {
                text = value
                textSize = size
                ellipsize = TextUtils.TruncateAt.END
                maxLines = 2
                if (!secondary) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                observeTone { color -> setTextColor(if (secondary) GlassSystem.pageSecondaryText(color) else GlassSystem.pagePrimaryText(color)) }
            }
            p.groups.forEachIndexed { index, g ->
                val cardSurface = GradientDrawable().apply { cornerRadius = dp(22).toFloat() }
                val card = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(6), dp(10), dp(6))
                    background = cardSurface
                    GlassSystem.preserveForegroundPalette(this)
                }
                observeTone { color -> cardSurface.setColor(SenseSheetStyle.cardColor(color)) }

                val header = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(64)
                }
                val nameArea = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    isFocusable = true
                }
                val topic = glyph(OrganizerPresentation.topicIcon(g.name), GlassSystem.pagePrimaryText()).apply {
                    setPadding(dp(2), dp(2), dp(2), dp(2))
                }
                nameArea.addView(topic, LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(10) })
                val nameColumn = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(4), 0, dp(4))
                }
                val name = titleLabel(g.name, 16f)
                val detail = titleLabel("", 13f, true).apply { maxLines = 2 }
                nameColumn.addView(name, LinearLayout.LayoutParams(-1, -2))
                nameColumn.addView(detail, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
                nameArea.addView(nameColumn, LinearLayout.LayoutParams(0, -2, 1f))
                header.addView(nameArea, LinearLayout.LayoutParams(0, -2, 1f))
                val check = OrganizerSelectionMark(activity, g.selected)
                observeTone { color -> check.setTone(color) }
                header.addView(check, LinearLayout.LayoutParams(dp(48), dp(48)))
                val chevron = glyph(Icons.ARROW_DOWN, GlassSystem.pageSecondaryText()).apply {
                    setPadding(dp(14), dp(14), dp(14), dp(14))
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                    isFocusable = true
                }
                observeTone { color -> chevron.setImageDrawable(PathIcon(Icons.ARROW_DOWN, GlassSystem.pageSecondaryText(color))) }
                header.addView(chevron, LinearLayout.LayoutParams(dp(48), dp(48)))
                card.addView(header, LinearLayout.LayoutParams(-1, -2))

                fun updateTarget() {
                    name.text = g.name
                    check.contentDescription = "Chọn nhóm ${g.name}"
                    val existing = tabs.getGroups().firstOrNull { it.name.equals(cleanName(g.name), true) }
                    detail.text = "${g.ids.size} tab" + when {
                        existing?.id == TabManager.MAIN_GROUP_ID -> " · Không thể dùng nhóm Chính"
                        existing != null -> " · Nhóm hiện có"
                        else -> ""
                    }
                    nameArea.contentDescription = "Đổi tên nhóm ${g.name}, ${detail.text}"
                    topic.setImageDrawable(PathIcon(OrganizerPresentation.topicIcon(g.name), GlassSystem.pagePrimaryText()))
                }
                observeTone { color ->
                    topic.setImageDrawable(PathIcon(OrganizerPresentation.topicIcon(g.name), GlassSystem.pagePrimaryText(color)))
                }
                updateTarget()

                fun rename(value: String) {
                    if (!proposalActive()) return
                    val normalized = value.trim().replace(Regex("\\s+"), " ")
                    if (normalized.isBlank() || normalized.length > 24 ||
                        normalized.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) {
                        toast("Tên nhóm cần từ 1 đến 24 ký tự")
                        return
                    }
                    g.name = normalized
                    updateTarget()
                }
                nameArea.setOnClickListener {
                    if (!proposalActive()) return@setOnClickListener
                    val existingGroups = tabs.getGroups().filter { it.id != TabManager.MAIN_GROUP_ID }
                    val useExisting: (() -> Unit)? = if (existingGroups.isEmpty()) null else ({
                        if (proposalActive()) {
                            sheet.choosePage("Nhóm hiện có", existingGroups.map { it.name },
                                existingGroups.indexOfFirst { it.name.equals(g.name, true) }) { j ->
                                existingGroups.getOrNull(j)?.let { rename(it.name) }
                            }
                        }
                    })
                    sheet.prompt("Đổi tên nhóm", "Tối đa 24 ký tự.", g.name,
                        neutral = if (useExisting != null) "Nhóm hiện có" else null,
                        onNeutral = useExisting, onConfirm = ::rename)
                }
                AnimationSystem.press(nameArea, Constants.PRESS_SCALE_ROW)

                val members = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    clipChildren = true
                    clipToPadding = true
                    setPadding(0, 0, 0, dp(4))
                }
                val divider = View(activity).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                observeTone { color -> divider.setBackgroundColor(GlassSystem.pageDividerColor(color)) }
                members.addView(divider, LinearLayout.LayoutParams(-1, dp(1)).apply { bottomMargin = dp(4) })
                g.ids.toList().forEach { id ->
                    val tab = current[id]
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        minimumHeight = dp(48)
                        setPadding(dp(2), 0, 0, 0)
                    }
                    val icon = ImageView(activity).apply {
                        scaleType = ImageView.ScaleType.FIT_CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }
                    val favicon = tab?.let { runCatching { it.organizerFavicon() }.getOrNull() }
                    if (favicon != null) {
                        icon.setImageBitmap(favicon)
                        icon.setPadding(dp(2), dp(2), dp(2), dp(2))
                    } else {
                        val placeholder = GradientDrawable().apply { cornerRadius = dp(8).toFloat() }
                        icon.background = placeholder
                        icon.setPadding(dp(5), dp(5), dp(5), dp(5))
                        observeTone { color ->
                            placeholder.setColor(GlassSystem.pageSheetButtonColor(color))
                            icon.setImageDrawable(PathIcon(Icons.ORGANIZER_GLOBE, GlassSystem.pageSecondaryText(color)))
                        }
                    }
                    row.addView(icon, LinearLayout.LayoutParams(dp(26), dp(26)).apply { marginEnd = dp(10) })
                    val title = tab?.webView?.title?.takeIf { it.isNotBlank() }
                        ?: tab?.title?.takeIf { it.isNotBlank() } ?: if (tab != null) "Tab" else "Tab không còn mở"
                    val label = titleLabel(title, 14f).apply { setPadding(0, dp(5), 0, dp(5)); typeface = Typeface.DEFAULT }
                    row.addView(label, LinearLayout.LayoutParams(0, -2, 1f))
                    val tick = OrganizerSelectionMark(activity, id !in p.excluded, compact = true).apply {
                        contentDescription = "Chọn tab ${label.text}"
                        alpha = if (g.selected) 1f else .45f
                    }
                    observeTone { color -> tick.setTone(color) }
                    tick.setOnClickListener {
                        if (!proposalActive()) return@setOnClickListener
                        tick.toggle()
                        if (tick.isChecked()) p.excluded.remove(id) else p.excluded.add(id)
                        updateCount()
                    }
                    AnimationSystem.press(tick, Constants.PRESS_SCALE_ROW)
                    row.addView(tick, LinearLayout.LayoutParams(dp(48), dp(48)))
                    if (p.groups.size > 1) {
                        row.contentDescription = "Chuyển tab ${label.text} sang nhóm"
                        row.isFocusable = true
                        row.setOnClickListener {
                            if (!proposalActive()) return@setOnClickListener
                            val others = p.groups.filter { it !== g }
                            if (others.isNotEmpty()) sheet.chooseMenu(row, "Chuyển tab sang nhóm",
                                others.map { it.name.ifBlank { "Chưa đặt tên" } }, -1) { j ->
                                if (proposalActive()) others.getOrNull(j)?.let { target ->
                                    if (g.ids.remove(id)) {
                                        target.ids.add(id)
                                        render()
                                    }
                                }
                            }
                        }
                        AnimationSystem.press(row, Constants.PRESS_SCALE_ROW)
                    }
                    members.addView(row, LinearLayout.LayoutParams(-1, -2))
                }
                check.setOnClickListener {
                    if (!proposalActive()) return@setOnClickListener
                    check.toggle()
                    g.selected = check.isChecked()
                    for (i in 0 until members.childCount) {
                        val row = members.getChildAt(i) as? LinearLayout ?: continue
                        (row.getChildAt(row.childCount - 1) as? OrganizerSelectionMark)?.alpha = if (g.selected) 1f else .45f
                    }
                    updateCount()
                }
                AnimationSystem.press(check, Constants.PRESS_SCALE_ROW)
                card.addView(members, LinearLayout.LayoutParams(-1, -2))
                val initiallyExpanded = expandedGroups[g] ?: (index == 0)
                expandedGroups[g] = initiallyExpanded
                val expansion = OrganizerGroupExpansion(members, chevron, initiallyExpanded) { open ->
                    expandedGroups[g] = open
                }
                chevron.setOnClickListener { if (proposalActive()) expansion.toggle() }
                AnimationSystem.press(chevron, Constants.PRESS_SCALE_ROW)
                body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            }
            // Đặt 2 nút hành động ở dưới cùng danh sách cuộn giống Notify Me để đồng bộ top fade và hành vi cuộn.
            val actions = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            body.addView(actions, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
            action(actions, "Bỏ đề xuất") {
                sheet.confirm("Bỏ đề xuất?", "Các tab hiện tại không bị thay đổi.", "Bỏ đề xuất") {
                    pending = null; previewMode = false; save(); error = null; render()
                }
            }
            applyButton = action(actions, "Sắp xếp", true) { apply(p) }
            // A move rebuilds the same proposal: keep the user's expanded cards and
            // list position rather than jumping back to the top.
            scroll.doOnLayout {
                scroll.post {
                    if (renderEpoch == epoch && pending === p && previewMode && sheet.isShowing)
                        scroll.scrollTo(0, scrollPosition)
                }
            }
            updateCount()
        }
        redraw = { render() }
        render()
        page.requestFocus()
        sheet.show("Smart Organizer", page, onDismiss = { if (pending != null) save(); redraw = null; changed = null; previewMode = false },
            onPageToneChanged = { color -> tones.toList().forEach { it(color) } },
            onCloseRequest = { if (!automatic && previewMode) { save(); previewMode = false; render(); true } else false })
        if (sheet.isShowing && previewMode) pending?.let(::consumeOffer)
    }
}
