package com.example.webedge

internal enum class ActionKind {
    OPEN_TAB, SWITCH_TAB, NAVIGATE, SEARCH, ADD_BOOKMARK, OPEN_READER, FOLLOW_CONTENT, QUERY_TAB_STATE
}

internal sealed class SummitAction(val kind: ActionKind) {
    data class OpenTab(val url: String? = null) : SummitAction(ActionKind.OPEN_TAB)
    data class SwitchTab(val id: Long) : SummitAction(ActionKind.SWITCH_TAB)
    data class Navigate(val url: String) : SummitAction(ActionKind.NAVIGATE)
    data class Search(val query: String) : SummitAction(ActionKind.SEARCH)
    data object AddBookmark : SummitAction(ActionKind.ADD_BOOKMARK)
    data object OpenReader : SummitAction(ActionKind.OPEN_READER)
    data object FollowContent : SummitAction(ActionKind.FOLLOW_CONTENT)
    data object QueryTabState : SummitAction(ActionKind.QUERY_TAB_STATE)
}

internal data class ActionRequest(val action: SummitAction)

internal enum class ActionSource { NATIVE, ASSISTANT, WEB_CONTENT }

/** Constructed by trusted native code. The confirmation callback must come from trusted UI. */
internal class ActionContext(
    val source: ActionSource,
    granted: Set<ActionKind>,
    val confirm: suspend (SummitAction) -> Boolean = { false }
) {
    val granted = granted.toSet()
}

internal enum class ActionFailure {
    INVALID_ARGUMENT, PERMISSION_DENIED, PRIVATE_SESSION, CONFIRMATION_REQUIRED, STALE_SESSION,
    UNAVAILABLE, TAB_NOT_FOUND, BUSY, TIMEOUT, CANCELLED, EXECUTION_FAILED
}

internal sealed interface ActionResult {
    /** Browser accepted an operation; asynchronous page loading or UI processing may continue. */
    data object Accepted : ActionResult
    data class TabState(val count: Int, val activeId: Long?, val visibleIds: List<Long>) : ActionResult
    data class Rejected(val reason: ActionFailure) : ActionResult
}
