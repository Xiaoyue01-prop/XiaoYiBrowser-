package com.example.webedge

import android.net.Uri
import java.util.Locale

/** Native adapter. Grants, confirmation and time limits belong to ActionDispatcher. */
internal class BrowserActionExecutor(
    private val tabs: () -> BrowserTabSession?,
    private val operations: () -> TabOperationsController,
    private val isAvailable: () -> Boolean,
    private val readPage: () -> Page?,
    private val searchEngine: () -> Int,
    private val ensureBookmark: (title: String, url: String) -> Boolean,
    private val navigate: (String) -> Unit,
    private val openReader: () -> Unit,
    private val followContent: () -> Boolean
) : ActionExecutor {
    data class Page(val url: String, val title: String?)

    override fun session(): ActionSession? {
        val owner = tabs() ?: return null
        if (!isAvailable()) return null
        return ActionSession(owner.revision, owner.tabs.isPrivateMode)
    }

    override suspend fun execute(action: SummitAction): ActionResult {
        val session = tabs() ?: return ActionResult.Rejected(ActionFailure.UNAVAILABLE)
        val manager = session.tabs
        if (manager.isPrivateMode) return ActionResult.Rejected(ActionFailure.PRIVATE_SESSION)
        when (action) {
            is SummitAction.OpenTab -> {
                val url = action.url
                if (url == null) operations().createNewTab() else operations().openInForeground(normalizeScheme(url))
            }
            is SummitAction.SwitchTab -> {
                val target = manager.getAll().firstOrNull { it.id == action.id && !it.isPrivate }
                    ?: return ActionResult.Rejected(ActionFailure.TAB_NOT_FOUND)
                if (manager.getActive() !== target && !operations().activateExistingTab(target)) {
                    return ActionResult.Rejected(ActionFailure.TAB_NOT_FOUND)
                }
            }
            is SummitAction.Navigate -> navigate(normalizeScheme(action.url))
            is SummitAction.Search -> navigate(UrlUtils.searchBase(searchEngine()) + Uri.encode(action.query.trim()))
            SummitAction.AddBookmark -> {
                val page = eligiblePage() ?: return ActionResult.Rejected(ActionFailure.UNAVAILABLE)
                if (!ensureBookmark(page.title.orEmpty().ifBlank { page.url }, page.url)) {
                    return ActionResult.Rejected(ActionFailure.EXECUTION_FAILED)
                }
            }
            SummitAction.OpenReader -> {
                if (eligiblePage() == null) return ActionResult.Rejected(ActionFailure.UNAVAILABLE)
                openReader()
            }
            SummitAction.FollowContent -> {
                if (eligiblePage() == null || !followContent()) return ActionResult.Rejected(ActionFailure.UNAVAILABLE)
            }
            SummitAction.QueryTabState -> {
                val regular = manager.getAll().filterNot { it.isPrivate }
                return ActionResult.TabState(regular.size, manager.getActive()?.id, regular.takeLast(100).map { it.id })
            }
        }
        return ActionResult.Accepted
    }

    // The existing address-bar parser recognizes lowercase network schemes.
    private fun normalizeScheme(url: String): String =
        url.substringBefore(':').lowercase(Locale.ROOT) + ":" + url.substringAfter(':')

    private fun eligiblePage(): Page? = readPage()?.takeIf {
        !HomePage.isHome(it.url) && UrlIdentity.parse(it.url) != null
    }
}
