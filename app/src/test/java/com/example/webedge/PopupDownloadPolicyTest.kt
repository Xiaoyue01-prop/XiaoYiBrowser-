package com.example.webedge

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PopupDownloadPolicyTest {
    @Test fun downloadBeforeContentGoesToOpener() {
        val policy = PopupDownloadPolicy()
        policy.onCommit("about:blank#start")
        assertTrue(policy.shouldUseOpener(openerAvailable = true, localPromptPending = false))
        policy.onHandoff()
        assertTrue(policy.handedOff)
        assertTrue(policy.shouldUseOpener(openerAvailable = true, localPromptPending = false))
    }

    @Test fun committedLoginOrDocumentKeepsItsOwnPrompt() {
        val policy = PopupDownloadPolicy()
        policy.onCommit("https://example.test/login")
        policy.onCommit("about:blank")
        assertTrue(policy.hasCommittedPage)
        assertFalse(policy.shouldUseOpener(true, false))
    }

    @Test fun interactedScriptWindowIsNotDiscarded() {
        val policy = PopupDownloadPolicy()
        policy.onInteraction()
        assertFalse(policy.shouldUseOpener(true, false))
    }

    @Test fun missingOpenerOrActiveLocalQueueNeverRedirects() {
        val policy = PopupDownloadPolicy()
        assertFalse(policy.shouldUseOpener(false, false))
        assertFalse(policy.shouldUseOpener(true, true))
    }
}
