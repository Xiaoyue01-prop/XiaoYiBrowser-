package com.example.webedge

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Animatable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputFilter
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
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

/** V1: explicitly requested grouping, never background scanning or automatic mutation. */
internal class SmartOrganizerController(
    private val activity: Activity,
    private val tabs: TabManager,
    private val accent: Int,
    private val toast: (String) -> Unit
) {
    private data class Item(val id: Long, val fingerprint: String, val title: String, val host: String)
    private data class Suggested(var name: String, val ids: MutableList<Long>, var selected: Boolean = true)
    private data class Preview(val owner: String, val fingerprints: Map<Long, String>, val groups: MutableList<Suggested>,
                               val excluded: MutableSet<Long> = mutableSetOf())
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
    private var observedOwner = AuthManager.account(activity)
    private val stopObserve = AuthManager.observeAccount(activity) {
        val owner = AuthManager.account(activity)
        if (owner == observedOwner) return@observeAccount
        observedOwner = owner
        if (loaded && pending?.owner != AuthManager.account(activity)) {
            pending = null
            runCatching { OrganizerStore.clear(activity) }
        }
        if (undoOwner != AuthManager.account(activity)) { undo = null; undoOwner = null }
        if (sheet.isShowing) sheet.dismiss(immediate = true)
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
    private fun item(tab: TabManager.Tab): Item? {
        if (tab.isPrivate || tab.groupId != TabManager.MAIN_GROUP_ID) return null
        val uri = runCatching { Uri.parse(tab.webView?.url ?: tab.url) }.getOrNull() ?: return null
        if (uri.scheme !in setOf("https", "http") || uri.userInfo != null || HomePage.isHome(uri.toString())) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host == "appassets.androidplatform.net" || !host.matches(Regex("(?:[a-z0-9-]+\\.)+[a-z][a-z0-9-]*")) || host.length > 253 ||
            host.substringAfterLast('.') in setOf("local", "internal", "localhost", "lan", "test", "invalid", "onion")) return null
        val sensitive = Regex("(?i)(?:^|[./_-])(login|signin|sign-in|account|accounts|auth|oauth|password|checkout|payment|banking|webmail|mail|inbox|health|medical|private|admin)(?:$|[./_-])")
        if (sensitive.containsMatchIn(host) || sensitive.containsMatchIn(uri.path.orEmpty())) return null
        val raw = tab.webView?.title ?: tab.title
        if (raw.isBlank() || raw == (tab.webView?.url ?: tab.url)) return null
        val title = raw.replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), "[liên kết]")
            .replace(Regex("[\\w.+-]+@[\\w.-]+\\.[A-Za-z]{2,}"), "[email]")
            .replace(Regex("(?:\\d[ .()-]?){7,}"), "[số]")
            .replace(Regex("[A-Za-z0-9_-]{25,}"), "[ẩn]")
            .replace(Regex("[\\p{Cc}\\p{Cf}]"), " ").trim().take(120)
        if (title.isBlank()) return null
        return Item(tab.id, fingerprint(tab), title, host)
    }

    private fun encode(p: Preview): JSONObject = JSONObject().put("owner", p.owner)
        .put("fingerprints", JSONObject().apply { p.fingerprints.forEach { (id, hash) -> put(id.toString(), hash) } })
        .put("groups", JSONArray().apply { p.groups.forEach { g -> put(JSONObject().put("name", g.name)
            .put("selected", g.selected).put("ids", JSONArray(g.ids.map { it.toString() }))) } })
        .put("excluded", JSONArray(p.excluded.map { it.toString() }))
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
        return Preview(owner, hashes, groups, MutableList(ex.length()) { ex.getString(it).toLong() }.toMutableSet())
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
    fun menuLabel(): String { if (!tabs.isPrivateMode) load(); return when { busy -> "AI đang sắp xếp…"; pending != null -> "Xem đề xuất AI"; else -> "Sắp xếp thông minh" } }
    fun hasUndo(): Boolean = undo != null && undoOwner == AuthManager.account(activity) && !tabs.isPrivateMode
    fun undoLast(onChanged: () -> Unit) {
        if (!allowed() || !hasUndo()) return
        val u = undo ?: return
        if (tabs.undoOrganizer(u)) { undo = null; undoOwner = null; onChanged(); toast("Đã hoàn tác sắp xếp") }
        else { undo = null; undoOwner = null; toast("Các nhóm đã thay đổi; không thể hoàn tác an toàn") }
    }
    fun destroy() { destroyed = true; sheet.dismiss(immediate = true); stopObserve(); scope.cancel(); redraw = null; changed = null }

    private fun parse(result: JSONObject, items: List<Item>, owner: String): Preview {
        val groups = result.getJSONArray("groups")
        require(groups.length() <= 50)
        val used = mutableSetOf<Int>(); val names = mutableSetOf<String>()
        val parsed = MutableList(groups.length()) { i ->
            val g = groups.getJSONObject(i); val originalName = g.getString("name"); val name = cleanName(originalName); val ids = g.getJSONArray("ids")
            require(originalName.length <= 24 && name.isNotBlank() && names.add(name.lowercase(Locale.ROOT)) && ids.length() >= 2)
            Suggested(name, MutableList(ids.length()) { j ->
                val index = ids.getInt(j); require(index in items.indices && used.add(index)); items[index].id
            })
        }
        return Preview(owner, items.filterIndexed { i, _ -> i in used }.associate { it.id to it.fingerprint }, parsed)
    }
    private fun analyze(items: List<Item>, payload: JSONObject, owner: String) {
        if (!allowed() || busy || AuthManager.account(activity) != owner) return
        busy = true; error = null; redraw?.invoke()
        scope.launch {
            try {
                val result = AuthManager.request(activity, owner, "/v1/organizer/analyze", payload)
                if (destroyed || AuthManager.account(activity) != owner) return@launch
                val p = parse(result, items, owner)
                pending = p.takeIf { it.groups.isNotEmpty() }; save()
                if (pending == null) error = "Chưa tìm thấy nhóm phù hợp. Không có tab nào bị thay đổi."
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) {
                error = if ((e as? SummitCloud.Failure)?.code == "not_found") "Worker chưa hỗ trợ Smart Organizer. Cần cập nhật Worker." else SummitCloud.message(e)
            } finally { busy = false; if (allowed() && sheet.isShowing) redraw?.invoke() }
        }
    }
    private fun requestConsent() {
        if (!allowed() || busy) return
        val owner = AuthManager.account(activity) ?: return toast("Đăng nhập Google trong Menu Summit trước")
        val items = tabs.getAll().mapNotNull(::item)
        if (items.size < 2) return toast("Cần ít nhất 2 tab web phù hợp trong nhóm Chính")
        if (items.size > 100) return toast("Một lần phân tích hỗ trợ tối đa 100 tab; hãy sắp xếp bớt tab trước")
        val payload = JSONObject().put("tabs", JSONArray().apply { items.forEachIndexed { i, it ->
            put(JSONObject().put("id", i).put("title", it.title).put("host", it.host))
        } })
        sheet.styledDialog("Phân tích bằng AI", "Gửi tiêu đề đã lọc và tên miền của ${items.size} tab đến Cloudflare AI. Tiêu đề có thể vẫn chứa thông tin cá nhân. Kiểm tra dữ liệu trước khi cho phép. Không gửi URL đầy đủ, cookie hay tab riêng tư.",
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
        val u = tabs.applyOrganizer(plan) ?: return toast("Tên nhóm trống, trùng hoặc tab đã thay đổi")
        undo = u; undoOwner = p.owner; pending = null; save(); changed?.invoke()
        toast("Đã sắp xếp ${u.moved.size} tab · Có thể hoàn tác")
        redraw?.invoke()
    }

    fun show(onChanged: () -> Unit) {
        if (!allowed()) return
        load(); changed = onChanged
        val page = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; isFocusableInTouchMode = true }
        val scroll = ScrollView(activity).apply { isFillViewport = false; isVerticalScrollBarEnabled = false }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(8), dp(18), dp(24)) }
        scroll.addView(body); page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        fun text(s: String, size: Float = 15f, secondary: Boolean = false) = TextView(activity).apply {
            text = s; textSize = size; setTextColor(if (secondary) GlassSystem.pageSecondaryText() else GlassSystem.pagePrimaryText())
            setPadding(dp(4), dp(6), dp(4), dp(6))
        }
        fun action(parent: LinearLayout, label: String, primary: Boolean = false, run: () -> Unit) {
            parent.addView(text(label, 16f).apply {
                gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD; minimumHeight = dp(48)
                background = GradientDrawable().apply { cornerRadius = dp(24).toFloat(); setColor(if (primary) accent else SenseSheetStyle.cardColor()) }
                if (primary) setTextColor(Color.WHITE); setOnClickListener { run() }; isFocusable = true
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }
        fun render() {
            if (!allowed()) return
            body.removeAllViews()
            val icon = ImageView(activity).apply {
                setImageResource(if (busy) R.drawable.ic_visual_sense_nebula_active else R.drawable.ic_visual_sense_nebula_idle)
                imageTintList = ColorStateList.valueOf(if (GlassSystem.isDarkPage()) Color.rgb(190,166,250) else Color.rgb(130,96,197))
                addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) { (drawable as? Animatable)?.start() }
                    override fun onViewDetachedFromWindow(v: View) { (drawable as? Animatable)?.stop() }
                })
            }
            body.addView(icon, LinearLayout.LayoutParams(dp(70), dp(70)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            val p = pending
            if (busy) { body.addView(text("Nebula đang phân tích…", 18f).apply { gravity = Gravity.CENTER }); body.addView(text("Bạn có thể đóng cửa sổ. Kết quả sẽ được lưu nếu ứng dụng còn chạy.", secondary = true)); return }
            if (p == null) {
                body.addView(text(error ?: "Tìm những tab cùng chủ đề trong nhóm Chính và đề xuất cách sắp xếp.", secondary = true))
                action(body, "Phân tích bằng AI", true) { requestConsent() }
                if (hasUndo()) action(body, "Hoàn tác lần sắp xếp trước") { undoLast(onChanged); render() }
                return
            }
            body.addView(text("${p.groups.size} nhóm đề xuất · ${p.fingerprints.size} tab", 18f).apply { typeface = Typeface.DEFAULT_BOLD })
            body.addView(text("Chưa thay đổi nhóm nào. Chọn các tab, sửa tên hoặc chạm tab để chuyển sang nhóm đề xuất khác. Tên trùng nhóm hiện có sẽ đưa tab vào nhóm đó.", secondary = true))
            val current = tabs.getAll().filterNot { it.isPrivate }.associateBy { it.id }
            val count = text("", secondary = true).apply { gravity = Gravity.CENTER }
            fun updateCount() { count.text = "${p.groups.count { it.selected && it.ids.any { id -> id !in p.excluded } }} nhóm · ${p.groups.filter { it.selected }.sumOf { it.ids.count { id -> id !in p.excluded } }} tab được chọn" }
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
                val expand = text("▾", 20f).apply { contentDescription = "Mở hoặc thu gọn nhóm"; isFocusable = true }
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
                        setTextColor(accent)
                        setOnClickListener {
                            sheet.choose("Nhóm hiện có", existingGroups.map { it.name }, -1) { j ->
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
                        if (others.isNotEmpty()) sheet.choose("Chuyển tab sang nhóm", others.map { it.name.ifBlank { "Chưa đặt tên" } }, -1) { j ->
                            others.getOrNull(j)?.let { target -> g.ids.remove(id); target.ids.add(id); render() }
                        }
                    }
                    members.addView(row)
                }
                check.setOnCheckedChangeListener { _, checked -> g.selected = checked; updateCount() }
                card.addView(members); body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
            }
            body.addView(count); updateCount()
            action(body, "Áp dụng sắp xếp", true) { apply(p) }
            action(body, "Để sau") { save(); sheet.dismiss() }
            action(body, "Bỏ đề xuất / phân tích lại") {
                sheet.confirm("Bỏ đề xuất?", "Các tab hiện tại không bị thay đổi.", "Bỏ đề xuất") { pending = null; save(); error = null; render() }
            }
        }
        redraw = { render() }
        render()
        page.requestFocus()
        sheet.show("Sắp xếp thông minh", page, onDismiss = { if (pending != null) save(); redraw = null; changed = null })
    }
}
