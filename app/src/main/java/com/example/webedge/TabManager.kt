package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.util.Log
import android.webkit.WebView
import com.example.webedge.ThumbnailReusePolicy.MissReason
import java.lang.ref.WeakReference
import java.util.UUID

/** Quản lý hai vùng tab độc lập: thông thường và riêng tư. */
class TabManager(
    private val onTabRemoved: (Long) -> Unit = {},
    private val tracer: BrowserStartupTracer = NoOpBrowserStartupTracer
) {
    constructor(onTabRemoved: (Long) -> Unit) : this(onTabRemoved, NoOpBrowserStartupTracer)

    companion object {
        private const val TAG = "TabManager"
        fun newId(): Long = UUID.randomUUID().mostSignificantBits and Long.MAX_VALUE
        /** Nhóm mặc định: luôn tồn tại, đổi tên được nhưng không xóa được. */
        const val MAIN_GROUP_ID = 1L
        const val MAIN_GROUP_NAME = "Chính"
        private var thumbnailPublishSequence = 0L

        private fun nextThumbnailPublishToken(): Long {
            thumbnailPublishSequence++
            if (thumbnailPublishSequence <= 0L) thumbnailPublishSequence = 1L
            return thumbnailPublishSequence
        }
    }

    /** Nhóm tab chỉ để sắp xếp: cookie, lịch sử, dấu trang vẫn dùng chung giữa các nhóm. */
    data class Group(val id: Long, var name: String)

    data class Tab(
        val id: Long = newId(),
        var url: String = "",
        var title: String = "",
        var isActive: Boolean = false,
        var webView: WebView? = null,
        var thumbnail: Bitmap? = null,
        var thumbnailUrl: String? = null,
        var thumbnailVersion: Long = 0L,
        /** Tab riêng tư không được đưa vào snapshot lưu trữ. */
        val isPrivate: Boolean = false,
        /** Lần cuối người dùng rời/dùng tab (nanoTime), để biết tab nền nào lâu không dùng nhất. */
        var lastActiveAt: Long = 0L,
        /** Trang web máy tính theo từng tab (không dùng cờ toàn cục): tab bị thu hồi rồi tạo lại vẫn giữ đúng UA. */
        var desktop: Boolean = false,
        /** Nhóm của tab thường. Tab riêng tư không thuộc nhóm nào (luôn là nhóm mặc định, không dùng tới). */
        var groupId: Long = MAIN_GROUP_ID
    ) {
        internal var readingPosition: TabReadingPosition? = null
        // Local, memory-only site icon for Organizer. Never stored for private
        // tabs or sent to the worker, and never reused for another URL/tab.
        private var organizerIcon: Bitmap? = null
        private var organizerIconUrl: String? = null
        internal val thumbnailReuseSlot = ThumbnailReuseSlot()
        internal var thumbnailPublishToken: Long = 0L
        private var publishedThumbnail: WeakReference<Bitmap>? = null

        internal fun markThumbnailPublished(bitmap: Bitmap, token: Long) {
            thumbnailPublishToken = token
            publishedThumbnail = WeakReference(bitmap)
        }

        internal fun isPublishedThumbnail(bitmap: Bitmap?): Boolean =
            bitmap != null && thumbnail === bitmap && publishedThumbnail?.get() === bitmap &&
                thumbnailPublishToken > 0L

        internal fun invalidateThumbnailReuseKey(reason: MissReason) {
            thumbnailReuseSlot.invalidate(reason)
        }

        internal fun clearThumbnailReuseKey(reason: MissReason? = null) {
            thumbnailReuseSlot.clear(reason)
        }

        internal fun captureOrganizerFavicon(view: WebView) {
            if (isPrivate || webView !== view || view.progress < 100) return
            val sourceUrl = view.url?.takeIf { it.isNotBlank() && it == url } ?: return
            val icon = view.favicon?.takeUnless { it.isRecycled } ?: return
            runCatching {
                val ratio = minOf(1f, 48f / maxOf(icon.width, icon.height).coerceAtLeast(1))
                val w = (icon.width * ratio).toInt().coerceAtLeast(1)
                val h = (icon.height * ratio).toInt().coerceAtLeast(1)
                // Own a bounded copy; the WebView is about to be destroyed.
                val small = Bitmap.createScaledBitmap(icon, w, h, true)
                val owned = if (small === icon) icon.copy(Bitmap.Config.ARGB_8888, false) else small
                if (owned != null) {
                    organizerIcon = owned
                    organizerIconUrl = sourceUrl
                }
            }
        }

        internal fun organizerFavicon(): Bitmap? {
            if (isPrivate) return null
            val view = webView
            if (view != null && view.progress >= 100 && view.url == url) {
                view.favicon?.takeUnless { it.isRecycled }?.let { return it }
            }
            val currentUrl = view?.url ?: url
            return organizerIcon?.takeIf { !it.isRecycled && organizerIconUrl == currentUrl }
        }

        private var publishedPreview: WeakReference<Bitmap>? = null

        internal fun updatePageMetadata(nextUrl: String, nextTitle: String): Boolean {
            val resolvedUrl = nextUrl.ifBlank { url }
            val resolvedTitle = nextTitle.ifBlank { title }
            if (resolvedUrl == url && resolvedTitle == title) return false
            url = resolvedUrl
            title = resolvedTitle
            return true
        }

        /** Finished preview pixels can be read by the writer or another restored Activity. */
        internal fun sharePreview(): Bitmap? {
            val preview = thumbnail?.takeUnless { it.isRecycled } ?: return null
            if (publishedPreview?.get() !== preview) publishedPreview = WeakReference(preview)
            return preview
        }

        internal fun releasePreview() {
            if (ThumbnailReuseTrial.ENABLED) invalidateThumbnailReuseKey(MissReason.THUMBNAIL_MISSING)
            val preview = thumbnail
            // Published pixels live until the last consumer drops its reference.
            if (preview != null && publishedPreview?.get() !== preview && !preview.isRecycled) preview.recycle()
            publishedPreview = null
            publishedThumbnail = null
            thumbnailPublishToken = 0L
            thumbnail = null
            thumbnailUrl = null
        }
    }

    private val normalTabs = mutableListOf<Tab>()
    private val privateTabs = mutableListOf<Tab>()
    private var privateMode = false
    private var thumbnailReuseForeground = true
    private var listener: (() -> Unit)? = null
    internal var onManualGroupMove: ((List<Tab>, Long) -> Unit)? = null
    private val groups = mutableListOf(Group(MAIN_GROUP_ID, MAIN_GROUP_NAME))

    /** Nhóm đang xem: lưới tab, vuốt giữa các tab, số tab và tab mới đều theo nhóm này (chế độ thường). */
    var currentGroupId: Long = MAIN_GROUP_ID
        private set

    init {
        normalTabs.add(Tab(isActive = true))
    }

    val isPrivateMode: Boolean get() = privateMode

    private fun currentList(): MutableList<Tab> = if (privateMode) privateTabs else normalTabs
    private fun listFor(tab: Tab): MutableList<Tab> = if (tab.isPrivate) privateTabs else normalTabs

    fun setOnChangeListener(l: () -> Unit) { listener = l }

    internal fun clearOnChangeListener() { listener = null }

    /** Toàn bộ tab ở cả hai chế độ; chỉ dùng cho cleanup/quản lý tài nguyên toàn cục. */
    fun getAll(): List<Tab> = normalTabs + privateTabs

    /** Danh sách tab mà MenuTabs và thao tác vuốt được phép hiển thị ở chế độ hiện tại. */
    fun getCurrentTabs(): List<Tab> =
        if (privateMode) privateTabs.toList() else normalTabs.filter { it.groupId == currentGroupId }

    fun getActive(): Tab? = currentList().find { it.isActive }
    fun getForWebView(view: WebView): Tab? =
        normalTabs.firstOrNull { it.webView === view } ?: privateTabs.firstOrNull { it.webView === view }

    private fun findTab(id: Long): Tab? =
        normalTabs.firstOrNull { it.id == id } ?: privateTabs.firstOrNull { it.id == id }
    internal fun owns(tab: Tab): Boolean = listFor(tab).any { it === tab }
    fun count(): Int = if (privateMode) privateTabs.size else normalTabs.count { it.groupId == currentGroupId }
    fun privateCount(): Int = privateTabs.size

    /** Chuyển danh sách đang xem; nếu vùng riêng tư chưa có tab thì mở một tab trống đầu tiên. */
    fun switchMode(usePrivate: Boolean): Tab? {
        if (privateMode == usePrivate) return getActive()
        privateMode = usePrivate
        val targetList = currentList()
        var target = targetList.firstOrNull { it.isActive }
        if (target == null) {
            target = targetList.firstOrNull()
            if (target == null && usePrivate) {
                target = Tab(title = "Tab mới", isActive = true, isPrivate = true, lastActiveAt = System.nanoTime())
                targetList.add(target)
            } else {
                target?.isActive = true
            }
        }
        target?.lastActiveAt = System.nanoTime()
        if (!usePrivate) target?.let { currentGroupId = it.groupId }
        listener?.invoke()
        return target
    }

    // ---------------- Nhóm tab ----------------

    fun getGroups(): List<Group> = groups.toList()
    fun currentGroup(): Group = groups.firstOrNull { it.id == currentGroupId } ?: groups.first()

    private fun cleanGroupName(name: String): String = name.trim().replace(Regex("\\s+"), " ").take(24)

    /** Tên rỗng hoặc trùng nhóm khác (không phân biệt hoa thường) thì không tạo; trả null. */
    fun addGroup(name: String): Group? {
        val clean = cleanGroupName(name)
        if (clean.isEmpty() || groups.any { it.name.equals(clean, ignoreCase = true) }) return null
        val group = Group(newId(), clean)
        groups.add(group)
        listener?.invoke()
        return group
    }

    fun renameGroup(id: Long, name: String): Boolean {
        val clean = cleanGroupName(name)
        val group = groups.firstOrNull { it.id == id } ?: return false
        if (clean.isEmpty() || groups.any { it.id != id && it.name.equals(clean, ignoreCase = true) }) return false
        group.name = clean
        listener?.invoke()
        return true
    }

    /** Xóa nhóm (trừ nhóm mặc định); tab của nó chuyển về nhóm mặc định, không bị đóng. */
    fun deleteGroup(id: Long): Boolean {
        if (id == MAIN_GROUP_ID) return false
        if (!groups.removeAll { it.id == id }) return false
        normalTabs.forEach { if (it.groupId == id) it.groupId = MAIN_GROUP_ID }
        if (currentGroupId == id) currentGroupId = MAIN_GROUP_ID
        listener?.invoke()
        return true
    }

    /** Chỉ đổi nhóm đang XEM (bộ lọc của bảng tab); tab đang hiển thị trên màn hình không đổi. */
    fun setCurrentGroup(id: Long) {
        if (privateMode || groups.none { it.id == id } || currentGroupId == id) return
        currentGroupId = id
        listener?.invoke()
    }

    /** Đưa nhóm đang xem về nhóm của tab đang hiển thị (đóng bảng tab mà không chọn thẻ nào). */
    fun syncGroupToActive() {
        if (privateMode) return
        val active = normalTabs.firstOrNull { it.isActive } ?: return
        if (currentGroupId != active.groupId) {
            currentGroupId = active.groupId
            listener?.invoke()
        }
    }

    fun moveTabsToGroup(ids: Set<Long>, groupId: Long) {
        if (groups.none { it.id == groupId }) return
        val moved = normalTabs.filter { it.id in ids && it.groupId != groupId }
        moved.forEach { it.groupId = groupId }
        if (moved.isNotEmpty()) {
            listener?.invoke()
            if (!privateMode) onManualGroupMove?.invoke(moved, groupId)
        }
    }

    internal data class OrganizerMove(val name: String, val ids: Set<Long>)
    internal data class OrganizerUndo(val moved: Map<Long, Long>, val created: Map<Long, String>)

    /** Validate entire plan before changing metadata; keep WebViews, active tab and order intact. */
    internal fun applyOrganizer(plan: List<OrganizerMove>): OrganizerUndo? {
        if (privateMode || plan.isEmpty()) return null
        val names = plan.map { cleanGroupName(it.name) }
        val ids = plan.flatMap { it.ids }
        if (names.any { it.isBlank() || it.any { c -> c.isISOControl() || Character.getType(c) == Character.FORMAT.toInt() } } || names.map { it.lowercase(java.util.Locale.ROOT) }.distinct().size != names.size ||
            ids.isEmpty() || ids.distinct().size != ids.size || plan.any { it.ids.isEmpty() } ||
            ids.any { id -> normalTabs.none { it.id == id && it.groupId == MAIN_GROUP_ID } } ||
            names.any { it.equals(groups.first().name, true) }) return null
        val created = linkedMapOf<Long, String>()
        val moved = linkedMapOf<Long, Long>()
        plan.forEachIndexed { index, move ->
            val name = names[index]
            val group = groups.firstOrNull { it.name.equals(name, true) } ?: Group(newId(), name).also {
                groups.add(it); created[it.id] = it.name
            }
            normalTabs.filter { it.id in move.ids }.forEach { it.groupId = group.id; moved[it.id] = group.id }
        }
        listener?.invoke()
        return OrganizerUndo(moved, created)
    }

    /** All-or-nothing undo if the affected tabs/groups were manually changed in the meantime. */
    internal fun undoOrganizer(undo: OrganizerUndo): Boolean {
        if (privateMode || undo.moved.any { (id, gid) -> normalTabs.none { it.id == id && it.groupId == gid } } ||
            undo.created.any { (id, name) -> groups.none { it.id == id && it.name == name } ||
                normalTabs.any { it.groupId == id && undo.moved[it.id] != id } }) return false
        normalTabs.filter { it.id in undo.moved }.forEach { it.groupId = MAIN_GROUP_ID }
        groups.removeAll { it.id in undo.created }
        if (currentGroupId in undo.created) currentGroupId = MAIN_GROUP_ID
        listener?.invoke()
        return true
    }

    /** Bản sao nhóm để ghi xuống đĩa (gọi trên luồng chính cùng lúc với [exportTabs]). */
    fun exportGroups(): List<Group> = groups.map { it.copy() }

    /** Tab nền còn WebView sống nhưng lâu không dùng nhất. Chỉ tab đang thực sự hiển thị được giữ. */
    fun staleLiveTabs(max: Int): List<Tab> {
        val live = normalTabs.filterTo(ArrayList()) { it.webView != null }
        privateTabs.filterTo(live) { it.webView != null }
        if (live.size <= max) return emptyList()
        val active = getActive()
        return live.filter { it !== active }.sortedBy { it.lastActiveAt }.take(live.size - max)
    }

    /** Chỉ xuất metadata tab thường. Không URL/thumbnail/tab riêng tư nào được ghi xuống Store. */
    fun exportTabs(): List<PersistedTab> = normalTabs.map { exportTab(it, it.thumbnail?.takeUnless { b -> b.isRecycled }) }

    internal fun snapshotForPersistence(): TabSnapshot {
        val first = (normalTabs.size - TabSnapshot.LIMIT).coerceAtLeast(0)
        val entries = normalTabs.subList(first, normalTabs.size).map { exportTab(it, it.sharePreview()) }
        return TabSnapshot(entries, exportGroups())
    }

    private fun exportTab(it: Tab, thumbnail: Bitmap?): PersistedTab =
        PersistedTab(
            id = it.id,
            url = it.webView?.url ?: it.url,
            title = it.webView?.title ?: it.title,
            isActive = it.isActive,
            thumbnail = thumbnail,
            thumbnailUrl = it.thumbnailUrl.orEmpty(),
            thumbnailVersion = it.thumbnailVersion,
            desktop = it.desktop,
            groupId = it.groupId,
            readingPosition = it.readingPosition?.takeIf { position -> position.url == (it.webView?.url ?: it.url) }
        )

    /** Khôi phục duy nhất vùng tab thường; phiên riêng tư luôn bắt đầu rỗng sau khi Activity khởi động lại. */
    fun restoreTabs(saved: List<PersistedTab>, savedGroups: List<Group> = emptyList(), sharedPreviews: Boolean = false) {
        browserStartupTrace(tracer, "Summit attach restored tabs") {
            if (ThumbnailReuseTrial.ENABLED) {
                normalTabs.forEach { old ->
                    old.invalidateThumbnailReuseKey(MissReason.NO_KEY)
                    old.webView?.let { view -> ThumbnailReuseSignals.forget(view) }
                }
                privateTabs.forEach { old ->
                    old.invalidateThumbnailReuseKey(MissReason.NO_KEY)
                    old.webView?.let { view -> ThumbnailReuseSignals.forget(view) }
                }
            }
            normalTabs.clear()
            privateTabs.clear()
            // Nhóm mặc định luôn có (giữ tên người dùng đã đổi); nhóm trùng id bị bỏ.
            groups.clear()
            groups.add(Group(MAIN_GROUP_ID, savedGroups.firstOrNull { it.id == MAIN_GROUP_ID }?.name?.ifBlank { null } ?: MAIN_GROUP_NAME))
            val groupIds = hashSetOf(MAIN_GROUP_ID)
            for (group in savedGroups) {
                if (group.name.isNotBlank() && groupIds.add(group.id)) groups.add(group.copy())
            }
            currentGroupId = MAIN_GROUP_ID
            if (saved.isEmpty()) {
                normalTabs.add(Tab(isActive = true))
                return@browserStartupTrace
            }

            val restored = saved.takeLast(TabSnapshot.LIMIT)
            val ids = mutableSetOf<Long>()
            restored.forEach { item ->
                var id = item.id
                if (id == 0L || id in ids) {
                    do { id = newId() } while (id in ids)
                }
                ids.add(id)
                normalTabs.add(
                    Tab(
                        id = id,
                        url = item.url,
                        title = item.title.ifBlank { item.url.ifBlank { "Tab mới" } },
                        isActive = item.isActive,
                        thumbnail = item.thumbnail,
                        thumbnailUrl = item.thumbnailUrl.takeIf { it.isNotBlank() },
                        thumbnailVersion = item.thumbnailVersion,
                        desktop = item.desktop,
                        // Tab cũ chưa có nhóm, hoặc nhóm đã mất, rơi về nhóm mặc định.
                        groupId = item.groupId.takeIf { it in groupIds } ?: MAIN_GROUP_ID
                    ).also { tab ->
                        tab.readingPosition = item.readingPosition?.takeIf { it.url == tab.url }
                        if (sharedPreviews) tab.sharePreview()
                    }
                )
            }
            if (normalTabs.none { it.isActive }) {
                normalTabs.first().isActive = true
            } else {
                var foundActive = false
                normalTabs.forEach {
                    if (it.isActive && !foundActive) foundActive = true
                    else if (it.isActive) it.isActive = false
                }
            }
            privateMode = false
            normalTabs.firstOrNull { it.isActive }?.let { currentGroupId = it.groupId }
        }
        listener?.invoke()
    }

    fun addNew(url: String = "", title: String = "Tab mới"): Tab {
        val tabs = currentList()
        val now = System.nanoTime()
        tabs.forEach {
            if (it.isActive) it.lastActiveAt = now
            it.isActive = false
        }
        val tab = Tab(
            url = url, title = title, isActive = true, isPrivate = privateMode, lastActiveAt = now,
            groupId = if (privateMode) MAIN_GROUP_ID else currentGroupId
        )
        tabs.add(tab)
        listener?.invoke()
        return tab
    }

    fun switchTo(id: Long): Tab? {
        val target = findTab(id) ?: return null
        browserStartupTrace(tracer, "Summit switch active tab") {
            privateMode = target.isPrivate
            val tabs = listFor(target)
            val now = System.nanoTime()
            tabs.forEach { if (it.isActive) it.lastActiveAt = now }
            tabs.forEach { it.isActive = (it.id == id) }
            target.lastActiveAt = now
            if (!target.isPrivate) currentGroupId = target.groupId
        }
        listener?.invoke()
        return target
    }

    /** Trả tab đã đóng để Activity hủy WebView đúng vòng đời. Tab thường cuối cùng được giữ lại. */
    fun close(id: Long): Tab? {
        val owner = findTab(id) ?: return null
        val tabs = listFor(owner)
        if (!owner.isPrivate && tabs.size <= 1) return null
        val idx = tabs.indexOf(owner)
        if (idx < 0) return null
        val removed = tabs.removeAt(idx)
        if (ThumbnailReuseTrial.ENABLED) removed.invalidateThumbnailReuseKey(MissReason.VIEW_CHANGED)
        onTabRemoved(removed.id)

        if (removed.isActive && tabs.isNotEmpty()) {
            // Ưu tiên tab liền kề CÙNG NHÓM (sau, rồi trước); hết thì lấy tab bất kỳ gần nhất.
            val next = if (removed.isPrivate) {
                if (idx < tabs.size) tabs[idx] else tabs.last()
            } else {
                tabs.subList(idx, tabs.size).firstOrNull { it.groupId == removed.groupId }
                    ?: tabs.subList(0, idx).lastOrNull { it.groupId == removed.groupId }
                    ?: (if (idx < tabs.size) tabs[idx] else tabs.last())
            }
            tabs.forEach { it.isActive = (it === next) }
            if (!next.isPrivate) currentGroupId = next.groupId
        }

        // Đóng private tab cuối cùng kết thúc phiên và tự quay về vùng tab thường.
        if (removed.isPrivate && tabs.isEmpty()) {
            privateMode = false
            if (normalTabs.none { it.isActive }) normalTabs.firstOrNull()?.isActive = true
        }
        listener?.invoke()
        return removed
    }

    /** Lưu metadata và thumbnail của WebView trước khi rời tab. */
    fun saveState(web: WebView, withThumbnail: Boolean = true, captureContent: Boolean = true) {
        saveStateInternal(web, withThumbnail, captureContent, gridCapture = false, darkTheme = false)
    }

    /**
     * Separate path used only when opening the tab grid. Other callers keep [saveState]
     * and never participate in the R3.2 reuse trial.
     */
    fun saveStateForGrid(web: WebView, captureContent: Boolean = true, darkTheme: Boolean = false) {
        saveStateInternal(web, withThumbnail = true, captureContent, gridCapture = true, darkTheme = darkTheme)
    }

    private fun saveStateInternal(
        web: WebView,
        withThumbnail: Boolean,
        captureContent: Boolean,
        gridCapture: Boolean,
        darkTheme: Boolean
    ) {
        val tab = getForWebView(web) ?: return
        browserStartupTrace(tracer, "Summit capture active tab") {
            tab.url = web.url ?: tab.url
            tab.title = web.title ?: tab.title
            if (captureContent) {
                if (tab.url.isNotBlank() && !tab.isPrivate) {
                    tab.readingPosition = TabReadingPosition(tab.url, web.scrollX.coerceAtLeast(0), web.scrollY.coerceAtLeast(0))
                }
                if (withThumbnail) {
                    if (gridCapture) captureGridThumbnail(tab, web, captureContent = true, darkTheme = darkTheme)
                    else captureThumbnail(tab, web)
                }
            } else if (withThumbnail && gridCapture) {
                // Keep the old path (no capture when captureContent is false) while
                // reporting the grid reuse miss reason in the debug trial.
                captureGridThumbnail(tab, web, captureContent = false, darkTheme = darkTheme)
            }
        }
        listener?.invoke()
    }

    /** Chụp lại thumbnail ngay lúc trang đang nằm yên trên màn hình. */
    fun refreshThumbnail(web: WebView) {
        val tab = getForWebView(web) ?: getActive() ?: return
        captureThumbnail(tab, web)
    }

    private fun captureGridThumbnail(tab: Tab, web: WebView, captureContent: Boolean, darkTheme: Boolean) {
        if (!ThumbnailReuseTrial.ENABLED) {
            if (captureContent) captureThumbnail(tab, web)
            return
        }
        if (!captureContent) {
            // Only the withThumbnail && captureContent grid branch evaluates reuse.
            // The legacy path does not capture here; report the blocked grid attempt
            // truthfully without creating a thumbnail or a key.
            ThumbnailReuseMarkers.miss(tracer, MissReason.PAGE_NOT_READY) {
                tab.thumbnailReuseSlot.invalidate(MissReason.PAGE_NOT_READY)
            }
            return
        }
        val evidence = thumbnailReuseEvidence(tab, web, darkTheme)
        val decision = ThumbnailReusePolicy.decide(tab.thumbnailReuseSlot.key, evidence)
        if (decision is ThumbnailReusePolicy.Decision.Hit) {
            var confirmed = false
            ThumbnailReuseMarkers.hit(tracer) {
                confirmed = ThumbnailReusePolicy.decide(tab.thumbnailReuseSlot.key, evidence) is
                    ThumbnailReusePolicy.Decision.Hit
            }
            if (confirmed) return
        }
        val missReason = (decision as? ThumbnailReusePolicy.Decision.Miss)?.reason ?: MissReason.STATE_CHANGED
        ThumbnailReuseMarkers.miss(tracer, missReason) {
            val slot = tab.thumbnailReuseSlot
            slot.clear(missReason)
            val captureRevision = slot.revision
            val published = captureThumbnail(tab, web, gridCapture = true)
            // Any clear/invalidate during web.draw is a pending invalidation:
            // keep its reason and never overwrite it with a fresh key.
            if (slot.revision == captureRevision) {
                if (!published) {
                    slot.clear(MissReason.CAPTURE_FAILED)
                    ThumbnailReuseMarkers.recordFailed(tracer, MissReason.CAPTURE_FAILED) { }
                } else {
                    val after = thumbnailReuseEvidence(tab, web, darkTheme)
                    val stable = sameCaptureState(evidence, after)
                    val key = if (stable) ThumbnailReusePolicy.keyFor(after) else null
                    if (key != null) {
                        slot.record(key)
                    } else {
                        val blockReason = ThumbnailReusePolicy.recordBlockReason(after)
                        val reason = when {
                            !stable -> blockReason ?: MissReason.STATE_CHANGED
                            else -> blockReason ?: MissReason.NO_KEY
                        }
                        slot.clear(reason)
                        ThumbnailReuseMarkers.recordFailed(tracer, reason) { }
                    }
                }
            } else {
                ThumbnailReuseMarkers.invalidated(
                    tracer,
                    tab.thumbnailReuseSlot.invalidatedReason
                        ?: tab.thumbnailReuseSlot.clearedReason
                        ?: MissReason.STATE_CHANGED
                ) { }
            }
        }
    }

    private fun thumbnailReuseEvidence(
        tab: Tab,
        web: WebView,
        darkTheme: Boolean
    ): ThumbnailReusePolicy.Evidence {
        val signals = ThumbnailReuseSignals.snapshot(web)
        val currentUrl = web.url
        val metrics = web.resources.displayMetrics
        val width = web.width
        val height = web.height
        val expected = ThumbnailReusePolicy.targetSize(width, height, metrics.density)
        val thumbnail = tab.thumbnail
        val recycled = thumbnail?.isRecycled == true
        val usable = thumbnail?.takeUnless { it.isRecycled }
        val liveScale = runCatching { web.scale }.getOrNull()
        val scaleBits = if (liveScale != null && liveScale.isFinite() && liveScale > 0f) {
            liveScale.toRawBits()
        } else signals?.scaleBits ?: 0
        val textZoom = runCatching { web.settings.textZoom }.getOrDefault(TextZoomController.DEFAULT)
        val pageReady = runCatching { web.progress >= 100 }.getOrDefault(false)
        return ThumbnailReusePolicy.Evidence(
            enabled = ThumbnailReuseTrial.ENABLED,
            isPrivate = tab.isPrivate,
            tabId = tab.id,
            currentUrl = currentUrl,
            tabUrl = tab.url,
            viewToken = signals?.viewToken,
            documentGeneration = signals?.documentGeneration ?: 0L,
            displayRevision = signals?.displayRevision ?: 0L,
            publishToken = tab.thumbnailPublishToken,
            thumbnailPresent = thumbnail != null,
            thumbnailRecycled = recycled,
            thumbnailSamePublish = usable != null && tab.isPublishedThumbnail(usable),
            thumbnailWidth = usable?.width ?: 0,
            thumbnailHeight = usable?.height ?: 0,
            thumbnailVersion = tab.thumbnailVersion,
            thumbnailUrl = tab.thumbnailUrl,
            scrollX = web.scrollX,
            scrollY = web.scrollY,
            viewportWidth = width,
            viewportHeight = height,
            expectedWidth = expected?.width ?: 0,
            expectedHeight = expected?.height ?: 0,
            scaleBits = scaleBits,
            textZoom = textZoom,
            densityDpi = metrics.densityDpi,
            desktop = tab.desktop,
            darkTheme = darkTheme,
            foreground = thumbnailReuseForeground,
            pageReady = pageReady,
            viewAttached = web.isAttachedToWindow,
            viewShown = web.isShown,
            realWebTrialEnabled = RealWebThumbnailReuseTrial.ENABLED,
            realWebState = signals?.realWebState
                ?: ThumbnailReusePolicy.RealWebStability.UNKNOWN,
            clearedReason = tab.thumbnailReuseSlot.clearedReason
        )
    }

    private fun sameCaptureState(
        before: ThumbnailReusePolicy.Evidence,
        after: ThumbnailReusePolicy.Evidence
    ): Boolean =
        before.enabled == after.enabled && before.isPrivate == after.isPrivate &&
            before.tabId == after.tabId && before.currentUrl == after.currentUrl &&
            before.tabUrl == after.tabUrl && before.viewToken == after.viewToken &&
            before.documentGeneration == after.documentGeneration &&
            before.displayRevision == after.displayRevision &&
            before.scrollX == after.scrollX && before.scrollY == after.scrollY &&
            before.viewportWidth == after.viewportWidth && before.viewportHeight == after.viewportHeight &&
            before.expectedWidth == after.expectedWidth && before.expectedHeight == after.expectedHeight &&
            before.scaleBits == after.scaleBits && before.textZoom == after.textZoom &&
            before.densityDpi == after.densityDpi && before.desktop == after.desktop &&
            before.darkTheme == after.darkTheme && before.foreground == after.foreground &&
            before.pageReady == after.pageReady && before.viewAttached == after.viewAttached &&
            before.viewShown == after.viewShown &&
            before.realWebTrialEnabled == after.realWebTrialEnabled &&
            before.realWebState == after.realWebState

    private fun captureThumbnail(tab: Tab, web: WebView, gridCapture: Boolean = false): Boolean =
        browserStartupTrace(tracer, "Summit capture thumbnail") {
            try {
                val w = web.width
                val h = web.height
                if (w <= 0 || h <= 0) {
                    if (ThumbnailReuseTrial.ENABLED && !gridCapture) {
                        tab.clearThumbnailReuseKey(MissReason.CAPTURE_FAILED)
                    }
                    return@browserStartupTrace false
                }
                val targetWidth = (180f * web.resources.displayMetrics.density).toInt().coerceAtLeast(1)
                val targetHeight = (targetWidth.toFloat() * h / w).toInt().coerceAtLeast(1)
                val scaled = browserStartupTrace(tracer, "Summit allocate thumbnail bitmap") {
                    Bitmap.createBitmap(targetWidth, targetHeight, Bitmap.Config.RGB_565)
                }
                val canvas = Canvas(scaled)
                canvas.drawColor(Color.WHITE)
                canvas.scale(targetWidth.toFloat() / w, targetHeight.toFloat() / h)
                canvas.translate(-web.scrollX.toFloat(), -web.scrollY.toFloat())
                browserStartupTrace(tracer, "Summit thumbnail web.draw") {
                    web.draw(canvas)
                }
                // A visible tab card may still own the preceding bitmap until the next layout.
                browserStartupTrace(tracer, "Summit publish thumbnail") {
                    tab.thumbnail = scaled
                    tab.thumbnailUrl = tab.url
                    tab.thumbnailVersion = maxOf(System.currentTimeMillis(), tab.thumbnailVersion + 1L)
                    if (ThumbnailReuseTrial.ENABLED) {
                        tab.markThumbnailPublished(scaled, nextThumbnailPublishToken())
                    }
                }
                if (ThumbnailReuseTrial.ENABLED && !gridCapture) {
                    tab.clearThumbnailReuseKey(MissReason.THUMBNAIL_CHANGED)
                }
                true
            } catch (e: Exception) {
                Log.w(TAG, "Không chụp được thumbnail", e)
                if (ThumbnailReuseTrial.ENABLED && !gridCapture) {
                    tab.clearThumbnailReuseKey(MissReason.CAPTURE_FAILED)
                }
                false
            }
        }

    /** Authenticated real-web observer transition. Invalidates any stored key and never trusts unknown callbacks. */
    fun onRealWebSignal(
        view: WebView,
        token: String,
        code: Int,
        nonce: String? = null
    ): String? {
        if (!ThumbnailReuseTrial.ENABLED || !RealWebThumbnailReuseTrial.ENABLED) return null
        val tab = getForWebView(view) ?: return null
        if (tab.isPrivate) return null
        val transition = ThumbnailReuseSignals.onRealWebMessage(view, token, code, nonce)
        if (transition.changed) {
            val reason = transition.reason
            if (reason != null) {
                if (tab.thumbnailReuseSlot.invalidate(reason)) {
                    ThumbnailReuseMarkers.invalidated(tracer, reason) { }
                }
            }
        }
        return transition.challengeNonce
    }

    /** Foreground loss invalidates every in-RAM reuse key. */
    internal fun setForeground(foreground: Boolean) {
        if (!ThumbnailReuseTrial.ENABLED) return
        if (thumbnailReuseForeground == foreground) return
        thumbnailReuseForeground = foreground
        if (!foreground) {
            var invalidated = false
            getAll().forEach { tab ->
                if (tab.thumbnailReuseSlot.invalidate(MissReason.FOREGROUND_LOST)) invalidated = true
                tab.webView?.let { view -> ThumbnailReuseSignals.invalidateDisplay(view) }
            }
            if (invalidated) ThumbnailReuseMarkers.invalidated(tracer, MissReason.FOREGROUND_LOST) { }
        }
    }

    internal fun invalidateAllThumbnailReuseDisplay() {
        if (!ThumbnailReuseTrial.ENABLED) return
        var invalidated = false
        getAll().forEach { tab ->
            if (tab.thumbnailReuseSlot.invalidate(MissReason.DISPLAY_CHANGED)) invalidated = true
            tab.webView?.let { view -> ThumbnailReuseSignals.invalidateDisplay(view) }
        }
        if (invalidated) ThumbnailReuseMarkers.invalidated(tracer, MissReason.DISPLAY_CHANGED) { }
    }

    fun updateForWebView(
        web: WebView,
        url: String,
        title: String,
        documentBoundary: Boolean = true,
        resetRealWeb: Boolean = documentBoundary
    ) {
        val tab = getForWebView(web) ?: return
        if (ThumbnailReuseTrial.ENABLED && documentBoundary) {
            ThumbnailReuseSignals.invalidateDocument(web, resetRealWeb)
            if (tab.thumbnailReuseSlot.invalidate(MissReason.DOCUMENT_CHANGED)) {
                ThumbnailReuseMarkers.invalidated(tracer, MissReason.DOCUMENT_CHANGED) { }
            }
        }
        val metadataChanged = tab.updatePageMetadata(url, title)
        // A reload can replace a document under the same URL and title.
        if (metadataChanged || documentBoundary) listener?.invoke()
    }

    fun updateActive(url: String, title: String) {
        getActive()?.let {
            if (url.isNotBlank()) it.url = url
            if (title.isNotBlank()) it.title = title
        }
        listener?.invoke()
    }
}
