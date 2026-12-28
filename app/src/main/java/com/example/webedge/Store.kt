package com.example.webedge
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

enum class PermissionState { ASK, ALLOW, DENY }
class Store private constructor(context: Context) {
    private val appContext = context.applicationContext
    companion object {
        // All Activities in this process use the same caches and pending history writer.
        private var instance: Store? = null
        @Synchronized
        fun get(context: Context): Store = instance ?: Store(context.applicationContext).also { instance = it }

        @Synchronized
        internal fun unusedForRecovery(): Boolean = instance == null

        /** Keep Store construction and cache population out of the restore transaction. */
        @Synchronized
        internal fun restoreBeforeStore(context: Context, entries: Map<String, String>) {
            check(instance == null)
            // Android backup may have restored a Google profile. Do not auto-upload an old journal.
            check(!entries.containsKey("sync_account_v1") ||
                !context.getSharedPreferences("google_account", Context.MODE_PRIVATE).contains("name"))
            ProtectedRecords.restoreArchive(context, entries)
        }

        private const val TAG = "Store"
        private const val CLOSED_TABS_KEY = "closed_tabs"
        // Bấm × trên banner gợi ý Chế độ đọc đủ số lần này ở cùng một tên miền thì thôi gợi ý cho tên miền đó.
        private const val READER_HINT_MUTE_AFTER = 3
    }
    private val sp = context.getSharedPreferences("edge", Context.MODE_PRIVATE)
    internal val webRequestPreferences: WebRequestPreferences = object : WebRequestPreferences {
        override val adBlockEnabled: Boolean get() = this@Store.adBlockEnabled
        override val youtubeAdBlockEnabled: Boolean get() = this@Store.youtubeAdBlockEnabled
        override val linkProtectionEnabled: Boolean get() = this@Store.linkProtectionEnabled
        override fun isAdBlockDisabledFor(site: String): Boolean = this@Store.isAdBlockDisabledFor(site)
    }
    internal val browserVisitHistory: BrowserVisitHistory = object : BrowserVisitHistory {
        override val echoDeletionVersion: Long get() = this@Store.echoDeletionVersion
        override fun addHistory(title: String, url: String): Entry? = this@Store.addHistory(title, url)
        override fun hasEchoVisit(entry: Entry): Boolean = this@Store.hasEchoVisit(entry)
        override fun indexHistoryArticle(entry: Entry, text: String) = this@Store.indexHistoryArticle(entry, text)
    }
    private val thumbnails = ThumbnailRepository(File(context.filesDir, "tab_thumbnails"))
    private val tabIo = java.util.concurrent.Executors.newSingleThreadExecutor { work ->
        Thread(work, "tab-persist").apply { isDaemon = true }
    }
    private val tabWriter = TabSnapshotWriter<TabSnapshot>(tabIo, ::persistTabSnapshot) { error ->
        Log.w(TAG, "Tab persistence failed (${error.javaClass.simpleName})")
    }
    /** Main-thread queue only; decrypt/decode runs one-by-one on the existing tabIo executor. */
    private val restoredThumbnailLoader by lazy(LazyThreadSafetyMode.NONE) {
        val thumbs = thumbnails
        val main = handler
        RestoredThumbnailLoader<Bitmap>(
            executor = tabIo,
            dispatchMain = { work -> main.post(work) },
            load = { tabId, version ->
                browserStartupTrace("Summit load saved thumbnail") {
                    thumbs.load(tabId, version)
                }
            },
            discard = { bitmap -> if (!bitmap.isRecycled) bitmap.recycle() }
        )
    }
    private var tabPublisher = 0L // Main-thread ownership across Activity recreation.
    private var legacyMigrationRun = false // Writer only.

    @androidx.annotation.MainThread
    internal fun openTabPublisher(): Long = ++tabPublisher

    @androidx.annotation.MainThread
    internal fun enqueueTabSnapshot(owner: Long, snapshot: TabSnapshot) {
        if (owner == tabPublisher) tabWriter.submit(snapshot)
    }

    internal fun pendingTabSnapshot(): TabSnapshot? = tabWriter.latest

    /** Request one saved preview on tabIo; private tabs and mismatched metadata never reach it. */
    @androidx.annotation.MainThread
    internal fun requestThumbnailLoad(
        tabManager: TabManager,
        tab: TabManager.Tab,
        priority: Int,
        onShown: (Bitmap) -> Unit = {}
    ): ThumbnailLoadHandle<Bitmap>? {
        val request = tabManager.restoredThumbnailRequest(tab) ?: return null
        return restoredThumbnailLoader.request(request.id, request.version, priority) { bitmap ->
            val attached = tabManager.attachRestoredThumbnail(
                tab, request.id, request.url, request.version, bitmap
            )
            val displayable = attached || (tabManager.owns(tab) && !tab.isPrivate &&
                tab.previewForDisplay() === bitmap)
            if (displayable && !tab.isPrivate) {
                try {
                    onShown(bitmap)
                } catch (_: Exception) {
                    // A detached card must not stop the queue or reject an attached preview.
                }
                true
            } else {
                false
            }
        }
    }

    private fun persistTabSnapshot(snapshot: TabSnapshot, retry: () -> Boolean) {
        var result = browserStartupTrace("Summit tab writer persist") { saveTabs(snapshot) }
        if (result == TabSaveResult.RETRY && retry()) {
            result = browserStartupTrace("Summit tab writer persist") { saveTabs(snapshot) }
        }
        // Preserve pending state after a bounded retry; never retry unreadable protected data.
        check(result == TabSaveResult.COMMITTED) { "Tab snapshot not fully committed: $result" }
        if (!legacyMigrationRun && retry()) {
            legacyMigrationRun = true
            for (id in thumbnails.legacyCandidates()) thumbnails.migrateLegacy(id)
        }
    }

    // ✅ BƯỚC 2: cache trong RAM, không parse JSON lại mỗi lần đọc
    private val listCache = mutableMapOf<String, MutableList<Entry>>()
    private val echoHistoryIndex by lazy { EchoHistoryIndex(appContext) }
    private val echoHistory = MutableStateFlow<List<Entry>>(emptyList())
    internal var echoDeletionVersion = 0L
        private set

    internal fun echoHistoryEntries(): StateFlow<List<Entry>> {
        mutableEntries("history")
        return echoHistory.asStateFlow()
    }

    internal val echoHistoryBodies get() = echoHistoryIndex.bodies
    internal val echoHistoryPresentation get() = echoHistoryIndex.presentation

    internal fun isCurrentEchoHistory(snapshot: List<Entry>): Boolean =
        !ProtectedRecords.failed && echoHistory.value === snapshot

    internal fun hasEchoVisit(entry: Entry): Boolean =
        !ProtectedRecords.failed && echoHistory.value.any { it === entry }

    internal fun indexHistoryArticle(entry: Entry, text: String) {
        if (hasEchoVisit(entry)) echoHistoryIndex.add(entry, text)
    }

    private fun notifyEchoHistory(entries: List<Entry>, afterDelete: Boolean = false) {
        val snapshot = entries.toList()
        echoHistory.value = snapshot
        echoHistoryIndex.retain(snapshot, afterDelete)
    }

    // Sync state belongs to exactly one explicitly authorized Google account.
    internal val syncAccount: String? get() = sp.getString("sync_account_v1", null)
    internal val syncLastSuccess: Long get() = sp.getLong("sync_success_v1", 0L)
    // Upgrade an existing journal conservatively: one check may be due after migration.
    internal val syncDirty: Boolean get() = sp.getBoolean("sync_dirty_v2", true)
    internal val syncLastAttempt: Long get() = sp.getLong("sync_attempt_v2", 0L)
    internal fun noteSyncAttempt(now: Long) { sp.edit().putLong("sync_attempt_v2", now).apply() }
    internal var syncEpoch = 0L
        private set
    private var syncLoaded = false
    private var syncCache: SyncData? = null
    internal fun syncSnapshot(): SyncData? {
        if (syncAccount == null) return null
        if (!syncLoaded) {
            syncCache = SyncJson.decode(checkNotNull(ProtectedRecords.read(sp, "sync_state_v1")))
            syncLoaded = true
        }
        return syncCache
    }
    internal fun enableSync(account: String): SyncData {
        check(syncAccount == null || syncAccount == account)
        syncSnapshot()?.let { return it }
        val data = SyncData.seed(list("history"), list("bookmarks"))
        // Preserve the original local data until the first successful remote merge.
        check(ProtectedRecords.write(sp, mapOf("sync_state_v1" to SyncJson.encode(data))) {
            it.putString("sync_account_v1", account).putBoolean("sync_dirty_v2", true)
        })
        syncCache = data; syncLoaded = true
        return data
    }
    internal fun disableSync(): Boolean {
        // Preserve the journal and its account binding if protected storage cannot verify it.
        if (!ProtectedRecords.write(sp, emptyMap(), setOf("sync_state_v1")) {
            it.remove("sync_account_v1").remove("sync_success_v1").remove("sync_failed_v1")
            it.remove("sync_dirty_v2").remove("sync_attempt_v2")
        }) return false
        syncEpoch++
        DriveDeviceKey.clear(appContext)
        syncCache = null; syncLoaded = false
        return true
    }
    private fun mutateSync(change: (SyncData) -> SyncData) {
        if (syncAccount == null) return
        try {
            val old = syncSnapshot() ?: return
            val next = change(old)
            if (next != old) {
                check(ProtectedRecords.write(sp, mapOf("sync_state_v1" to SyncJson.encode(next))) {
                    it.putBoolean("sync_dirty_v2", true)
                })
                syncCache = next
            }
        } catch (e: Exception) {
            // Never silently upload an incomplete journal after a local mutation failed.
            sp.edit().putBoolean("sync_failed_v1", true).apply()
            Log.w(TAG, "Sync journal unavailable; local browsing remains available")
        }
    }
    internal fun syncHealthy(): Boolean = !ProtectedRecords.failed && !sp.getBoolean("sync_failed_v1", false)

    private class JournalCheck(
        val journal: SyncData, val history: List<Entry>, val bookmarks: List<Entry>,
        val next: SyncData, val updates: Map<String, String>
    )

    /** Only an explicit user sync may recover a stale failure marker. Never reset the journal. */
    @androidx.annotation.MainThread
    internal suspend fun recheckSync(subject: String, active: () -> Boolean): JournalIssue? {
        fun eligible() = !ProtectedRecords.failed && syncAccount == subject &&
            sp.getBoolean("sync_failed_v1", false) && active()
        if (!eligible()) return JournalIssue.SESSION
        flush()
        if (historyDirty || !eligible()) return JournalIssue.WRITE
        // Guard against edits by another window while decrypting and validating on IO.
        val names = listOf("sync_state_v1", "history", "bookmarks")
        val before = names.map { sp.getString(it, null) }
        // A completed sync always persists both lists, even when empty.
        if (syncLastSuccess > 0 && before.any { it == null }) return JournalIssue.MISSING
        var issue = JournalIssue.READ
        val checked = withContext(Dispatchers.IO) {
            val journal = SyncJson.decode(checkNotNull(ProtectedRecords.read(sp, "sync_state_v1")))
            val history = SyncJournalRepair.entries(ProtectedRecords.read(sp, "history"))
            val bookmarks = SyncJournalRepair.entries(ProtectedRecords.read(sp, "bookmarks"))
            val next = SyncJournalRepair.reconcile(journal, history, bookmarks) { issue = it }
                ?: return@withContext null
            val updates = if (next == journal) emptyMap() else mapOf("sync_state_v1" to SyncJson.encode(next))
            JournalCheck(journal, history, bookmarks, next, updates)
        } ?: return issue
        if (!eligible()) return JournalIssue.SESSION
        if (historyDirty || names.map { sp.getString(it, null) } != before ||
            (syncLoaded && syncCache != checked.journal) ||
            listCache["history"]?.let { it != checked.history } == true ||
            listCache["bookmarks"]?.let { it != checked.bookmarks } == true) return JournalIssue.CACHE
        if (!ProtectedRecords.write(sp, checked.updates) { it.remove("sync_failed_v1").putBoolean("sync_dirty_v2", true) }) return JournalIssue.WRITE
        syncCache = checked.next
        syncLoaded = true
        return if (syncHealthy()) null else JournalIssue.WRITE
    }

    internal fun applySync(account: String, received: SyncData) {
        check(syncAccount == account && syncHealthy())
        val previous = checkNotNull(syncSnapshot())
        val data = previous.merge(received)
        val localBookmarks = list("bookmarks").filterNot { SyncData.allowed(it.url) }
        val history = SyncJournalRepair.localHistory(previous, data, list("history"))
        val bookmarks = (data.bookmarkEntries() + localBookmarks).sortedByDescending { it.time }
        // Publish the merged view and sync state in the same SharedPreferences transaction.
        check(ProtectedRecords.write(sp, mapOf("history" to encodeList(history),
            "bookmarks" to encodeList(bookmarks), "sync_state_v1" to SyncJson.encode(data))) {
            // Preserve changes made while the network request was in flight.
            it.putBoolean("sync_dirty_v2", DriveAutoPolicy.pendingAfterMerge(data, received))
            it.putLong("sync_success_v1", System.currentTimeMillis())
        })
        historyDirty = false; handler.removeCallbacks(persistHistory)
        syncCache = data; syncLoaded = true
        listCache["history"] = history.toMutableList(); listCache["bookmarks"] = bookmarks.toMutableList()
        notifyEchoHistory(history)
    }

    // Lịch sử đổi liên tục khi duyệt web: gom lại, ghi xuống ổ cứng một lần sau vài giây thay vì mỗi trang.
    private val handler = Handler(Looper.getMainLooper())
    private var historyDirty = false
    private val persistHistory = Runnable { flush() }
    /** Ghi ngay mọi thay đổi còn chờ (gọi khi app rời màn hình để không mất lịch sử). */
    fun flush() {
        handler.removeCallbacks(persistHistory)
        if (!historyDirty) return
        historyDirty = !writeList("history")
    }
    var homeUrl: String
    get() = sp.getString("home", HomePage.URL) ?: HomePage.URL
    set(v) { sp.edit().putString("home", v).apply() }
    // 0 = Google, 1 = Bing, 2 = DuckDuckGo
    var searchEngine: Int
    get() = sp.getInt("engine", 0)
    set(v) { sp.edit().putInt("engine", v).apply() }
    var edgeMode: Boolean
    get() = sp.getBoolean("edge", true)
    set(v) { sp.edit().putBoolean("edge", v).apply() }
    @Volatile private var adBlockCache: Boolean = sp.getBoolean("adblock", true)
    var adBlockEnabled: Boolean
    get() = adBlockCache
    set(v) { adBlockCache = v; sp.edit().putBoolean("adblock", v).apply() }

    // YouTube-specific filtering is independent from the global ad-block switch.
    @Volatile private var youtubeAdBlockCache: Boolean = sp.getBoolean("youtube_adblock", true)
    var youtubeAdBlockEnabled: Boolean
        get() = youtubeAdBlockCache
        set(v) { youtubeAdBlockCache = v; sp.edit().putBoolean("youtube_adblock", v).apply() }

    // Gỡ tham số theo dõi click (fbclid, gclid...) khi bấm link sang site khác. Mặc định bật.
    @Volatile private var linkProtectionCache: Boolean = sp.getBoolean("link_tracking_protection", true)
    var linkProtectionEnabled: Boolean
        get() = linkProtectionCache
        set(v) { linkProtectionCache = v; sp.edit().putBoolean("link_tracking_protection", v).apply() }

    // Site (tên miền đăng ký) đã tắt chặn quảng cáo/tracker. Đọc từ luồng nền (shouldInterceptRequest) nên giữ tập bất biến.
    @Volatile private var adBlockOffCache: Set<String> =
        sp.getStringSet("adblock_off_sites", emptySet())?.toSet() ?: emptySet()

    fun isAdBlockDisabledFor(site: String): Boolean = site in adBlockOffCache

    fun setAdBlockDisabledFor(site: String, disabled: Boolean) {
        val next = if (disabled) adBlockOffCache + site else adBlockOffCache - site
        adBlockOffCache = next
        sp.edit().putStringSet("adblock_off_sites", next.toHashSet()).apply()
    }

    /** Cỡ chữ (%) theo tên miền cho tab thường; mặc định 100 và không lưu mục mặc định. */
    fun textZoomFor(host: String): Int = readTextZoom().optInt(host, 100)

    fun setTextZoom(host: String, percent: Int) {
        val map = readTextZoom()
        if (percent == 100) map.remove(host) else map.put(host, percent)
        // Giới hạn kích thước: quá nhiều website thì bỏ bớt mục cũ nhất.
        while (map.length() > 500) {
            val first = map.keys().next()
            map.remove(first)
        }
        sp.edit().putString("text_zoom", map.toString()).apply()
    }

    private fun readTextZoom(): JSONObject =
        runCatching { JSONObject(sp.getString("text_zoom", "{}") ?: "{}") }.getOrDefault(JSONObject())

    /** Báo cho web biết app đang ở chế độ tối (prefers-color-scheme: dark). Web không hỗ trợ thì giữ nguyên. */
    var webDarkMode: Boolean
        get() = sp.getBoolean("web_dark_mode", false)
        set(v) { sp.edit().putBoolean("web_dark_mode", v).apply() }

    /** Gợi ý mở Chế độ đọc bằng banner khi vào trang có vẻ là bài báo. */
    var readerHintEnabled: Boolean
        get() = sp.getBoolean("reader_hint", true)
        set(v) { sp.edit().putBoolean("reader_hint", v).apply() }

    fun isReaderHintMuted(host: String): Boolean = sp.getInt("reader_hint_x_$host", 0) >= READER_HINT_MUTE_AFTER

    fun noteReaderHintDismissed(host: String) {
        val key = "reader_hint_x_$host"
        sp.edit().putInt(key, sp.getInt(key, 0) + 1).apply()
    }

    /** Đã hỏi gộp các quyền runtime ở lần mở app đầu tiên chưa (xem FirstRunPermissions). */
    var firstRunPermissionsAsked: Boolean
        get() = sp.getBoolean("first_run_permissions_asked", false)
        set(v) { sp.edit().putBoolean("first_run_permissions_asked", v).apply() }

    var autoHideBar: Boolean
    get() = sp.getBoolean("autohide", true)
    set(v) { sp.edit().putBoolean("autohide", v).apply() }
    internal val effectiveLandscapeDock get() =
        SmartReach.resolve(landscapeDockPreference, sp.getString("smart_grip_last_side", null))

    internal fun rememberGripSide(side: GripSide) {
        require(side != GripSide.UNKNOWN)
        sp.edit().putString("smart_grip_last_side", side.name).apply()
    }

    internal var landscapeDockPreference: LandscapeDockPreference
        get() = LandscapeDockPreference.fromStored(sp.getString("landscape_dock_side", null))
        set(value) { sp.edit().putString("landscape_dock_side", value.name).apply() }

    private enum class TabSaveResult { COMMITTED, RETRY, BLOCKED }

    /** The writer owns thumbnail reads/writes and publishes tab and group metadata together. */
    private fun saveTabs(snapshot: TabSnapshot): TabSaveResult {
        if (ProtectedRecords.failed || !ProtectedRecords.readable(sp, "saved_tabs")) return TabSaveResult.BLOCKED
        val previous = runCatching {
            ProtectedRecords.read(sp, "tab_groups")
            SavedTabRecords.parsePreviews(ProtectedRecords.read(sp, "saved_tabs"))
        }.getOrElse { return TabSaveResult.BLOCKED }

        var thumbnailFailed = false
        val arr = JSONArray()
        val retainedPreviews = mutableMapOf<Long, Long>()
        for (tab in snapshot.tabs) {
            val old = previous[tab.id] ?: SavedTabRecords.SavedPreview(0L, "")
            val thumbnail = tab.thumbnail
            val plan = SavedTabRecords.planPreview(
                old = old,
                hasUsableThumbnail = thumbnail != null && !thumbnail.isRecycled,
                thumbnailVersion = tab.thumbnailVersion,
                thumbnailUrl = tab.thumbnailUrl,
                oldPreviewExists = { thumbnails.exists(tab.id, old.version) }
            )
            var preview = old
            if (plan.saveThumbnail) {
                if (tab.thumbnail?.isRecycled == false &&
                    thumbnails.save(tab.id, old.version, tab.thumbnailVersion, tab.thumbnail)) {
                    preview = plan.preview
                } else {
                    thumbnailFailed = true
                }
            }
            retainedPreviews[tab.id] = preview.version
            arr.put(SavedTabRecords.encodeTab(tab, preview))
        }
        val groups = SavedTabRecords.encodeGroups(snapshot.groups)
        if (!ProtectedRecords.write(sp, mapOf("saved_tabs" to arr.toString(), "tab_groups" to groups.toString()),
                durableTabs = true)) {
            return if (ProtectedRecords.failed) TabSaveResult.BLOCKED else TabSaveResult.RETRY
        }
        // Disk metadata is confirmed. Old versions and closed-tab images are now disposable.
        thumbnails.prune(retainedPreviews)
        return if (thumbnailFailed) TabSaveResult.RETRY else TabSaveResult.COMMITTED
    }

    @androidx.annotation.MainThread
    internal fun loadTabs(): List<PersistedTab> = browserStartupTrace("Summit load saved tabs") {
        val arr = browserStartupTrace("Summit read saved tabs metadata") {
            ProtectedRecords.readArray(sp, "saved_tabs", strictSchema = true)
        }
        SavedTabRecords.decodeTabs(arr)
    }

    @androidx.annotation.MainThread
    internal fun loadTabGroups(): List<TabManager.Group> = browserStartupTrace("Summit load tab groups") {
        val arr = ProtectedRecords.readArray(sp, "tab_groups", strictSchema = true)
        val out = mutableListOf<TabManager.Group>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optLong("id", 0L)
            val name = o.optString("name", "")
            if (id != 0L && name.isNotBlank()) out.add(TabManager.Group(id, name))
        }
        out
    }
    /** Return a snapshot to UI consumers. The entry cache and its mutators are main-thread confined. */
    @androidx.annotation.MainThread
    fun list(key: String): List<Entry> = mutableEntries(key).toList()

    private fun mutableEntries(key: String): MutableList<Entry> {
        // ✅ Có trong cache thì lấy luôn, khỏi đọc lại từ ổ cứng
        listCache[key]?.let { return it }
        val arr = ProtectedRecords.readArray(sp, key, strictSchema = true)
        val out = mutableListOf<Entry>()
        for (i in 0 until arr.length()) {
            // ✅ optJSONObject thay getJSONObject: gặp item lỗi thì bỏ qua, không crash
            val o = arr.optJSONObject(i) ?: continue
            out.add(Entry(o.optString("t"), o.optString("u"), o.optLong("d"), o.optBoolean("m", false)))
        }
        // Do not cache an empty view over unreadable encrypted data.
        if (!ProtectedRecords.failed) {
            listCache[key] = out
            if (key == "history") notifyEchoHistory(out)
        }
        return out
    }
    private fun save(key: String, items: List<Entry>) {
        if (ProtectedRecords.failed) return
        // Cache là nguồn dữ liệu chính; chỉ sao chép khi nhận một danh sách khác với danh sách đang cache.
        if (listCache[key] !== items) listCache[key] = items.toMutableList()
        writeList(key)
    }
    private fun writeList(key: String): Boolean {
        val items = listCache[key] ?: return !ProtectedRecords.failed
        return ProtectedRecords.write(sp, mapOf(key to encodeList(items)))
    }
    private fun encodeList(items: List<Entry>): String {
        val arr = JSONArray()
        for (e in items) {
            val item = JSONObject().put("t", e.title).put("u", e.url).put("d", e.time)
            if (e.desktop) item.put("m", true)
            arr.put(item)
        }
        return arr.toString()
    }
    fun addHistory(title: String, url: String): Entry? {
        if (url.isBlank() || url.startsWith("about:") || HomePage.isHome(url)) return null
        val l = mutableEntries("history")
        if (ProtectedRecords.failed) return null
        val entry = Entry(title.ifBlank { url }, url, System.currentTimeMillis())
        if (l.isNotEmpty() && l[0].url == url) {
            l[0] = entry
        } else {
            l.add(0, entry)
        }
        while (l.size > 300) l.removeAt(l.size - 1)
        mutateSync { it.visit(entry, System.currentTimeMillis()) }
        historyDirty = true
        handler.removeCallbacks(persistHistory)
        handler.postDelayed(persistHistory, Constants.HISTORY_PERSIST_DELAY_MS)
        notifyEchoHistory(l)
        return entry
    }
    fun remove(key: String, url: String) = removeEntries(key, setOf(url))

    @androidx.annotation.MainThread
    internal fun removeEntries(key: String, urls: Set<String>) {
        if (urls.isEmpty()) return
        val entries = mutableEntries(key)
        if (ProtectedRecords.failed) return
        entries.removeAll { it.url in urls }
        val now = System.currentTimeMillis()
        when (key) {
            "history" -> {
                ReaderSpeechResume.clearUrls(appContext, urls)
                mutateSync { it.removeHistoryBatch(urls, now) }
            }
            "bookmarks" -> mutateSync { it.removeBookmarkBatch(urls, now) }
        }
        if (key == "history") {
            // This write also covers any visits still waiting for the delayed flush.
            historyDirty = !writeList(key)
            if (!historyDirty) handler.removeCallbacks(persistHistory)
            echoDeletionVersion++
            notifyEchoHistory(entries, afterDelete = true)
        } else {
            save(key, entries)
        }
    }
    fun clearHistory() {
        echoDeletionVersion++
        notifyEchoHistory(emptyList(), afterDelete = true)
        ReaderSpeechResume.clear(appContext)
        historyDirty = false
        handler.removeCallbacks(persistHistory)
        mutateSync { it.clearHistory(System.currentTimeMillis()) }
        save("history", emptyList())
        // Tab đã đóng cũng là lịch sử duyệt web: xóa cùng lúc để không còn URL cũ nào sót lại.
        clearClosedTabs()
    }

    // =================== Tab đã đóng gần đây (chỉ tab thường) ===================
    /** Ghi một tab thường vừa đóng lên đầu danh sách; trùng URL thì đẩy lên đầu thay vì thêm mục mới. */
    fun addClosedTab(title: String, url: String, desktop: Boolean) {
        if (url.isBlank() || url.startsWith("about:") || HomePage.isHome(url)) return
        val l = mutableEntries(CLOSED_TABS_KEY)
        if (ProtectedRecords.failed) return
        l.removeAll { it.url == url }
        l.add(0, Entry(title.ifBlank { url }, url, System.currentTimeMillis(), desktop))
        while (l.size > Constants.CLOSED_TABS_MAX) l.removeAt(l.size - 1)
        save(CLOSED_TABS_KEY, l)
    }
    fun closedTabs(): List<Entry> = list(CLOSED_TABS_KEY)
    /** Bỏ một mục khỏi danh sách (sau khi đã mở lại, để không bị lặp). */
    fun removeClosedTab(url: String) = remove(CLOSED_TABS_KEY, url)
    fun clearClosedTabs() {
        if (list(CLOSED_TABS_KEY).isEmpty()) return
        save(CLOSED_TABS_KEY, emptyList())
    }
    fun isBookmarked(url: String): Boolean = mutableEntries("bookmarks").any { it.url == url }
    @androidx.annotation.MainThread
    internal fun ensureBookmark(title: String, url: String): Boolean =
        isBookmarked(url) || (toggleBookmark(title, url) && !ProtectedRecords.failed)

    // Trả về true nếu sau khi bấm thì trang đã được thêm vào dấu trang
    fun toggleBookmark(title: String, url: String): Boolean {
        val l = mutableEntries("bookmarks")
        if (ProtectedRecords.failed) return l.any { it.url == url }
        val idx = l.indexOfFirst { it.url == url }
        return if (idx >= 0) {
            l.removeAt(idx)
            mutateSync { it.bookmark(null, url, System.currentTimeMillis()) }
            save("bookmarks", l)
            false
        } else {
            val entry = Entry(title.ifBlank { url }, url, System.currentTimeMillis())
            l.add(0, entry)
            mutateSync { it.bookmark(entry, url, System.currentTimeMillis()) }
            save("bookmarks", l)
            true
        }
    }

    internal val sitePermissions = SitePermissionVault(sp) { create ->
        AdaptiveSecurity.siteWrappingKey(appContext, create)
    }
}
