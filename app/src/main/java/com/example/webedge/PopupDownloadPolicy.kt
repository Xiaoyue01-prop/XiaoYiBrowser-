package com.example.webedge

/** A download-only window has not committed a real page or received user input.
 *  A timer may show a slow window, but must not classify it as a real document.
 */
internal class PopupDownloadPolicy {
    var hasCommittedPage = false
        private set
    private var interacted = false
    var handedOff = false
        private set

    fun onCommit(url: String) {
        val page = url.trim().substringBefore('#')
        if (page.isNotEmpty() && !page.equals("about:blank", ignoreCase = true)) {
            hasCommittedPage = true
        }
    }

    fun onInteraction() { interacted = true }

    fun shouldUseOpener(openerAvailable: Boolean, localPromptPending: Boolean): Boolean =
        openerAvailable && !localPromptPending && (handedOff || !hasCommittedPage && !interacted)

    fun onHandoff() { handedOff = true }

    companion object {
        const val PRESENTATION_GRACE_MS = 650L
    }
}
