package com.example.webedge

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlin.coroutines.EmptyCoroutineContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActionDispatcherTest {
    private class Fake : ActionExecutor {
        var state: ActionSession? = ActionSession(0, false)
        val calls = mutableListOf<SummitAction>()
        var run: suspend () -> ActionResult = { ActionResult.Accepted }

        override fun session(): ActionSession? = state
        override suspend fun execute(action: SummitAction): ActionResult {
            calls += action
            return run()
        }
    }

    private fun assistant(vararg kinds: ActionKind, confirm: suspend (SummitAction) -> Boolean = { true }) =
        ActionContext(ActionSource.ASSISTANT, kinds.toSet(), confirm)

    @Test
    fun blocksWebContentAndRequestsWithoutTheSpecificGrant() = runBlocking {
        val fake = Fake()
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext)
        val action = ActionRequest(SummitAction.Navigate("https://example.org/"))
        val browserContent = ActionContext(ActionSource.WEB_CONTENT, ActionKind.entries.toSet()) {
            error("website content must never reach native confirmation")
        }
        assertEquals(ActionResult.Rejected(ActionFailure.PERMISSION_DENIED), dispatcher.dispatch(action, browserContent))
        assertEquals(ActionResult.Rejected(ActionFailure.PERMISSION_DENIED),
            dispatcher.dispatch(action, assistant(ActionKind.OPEN_TAB)))
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun deniesPrivateSessionAndChangesDuringConfirmation() = runBlocking {
        val fake = Fake()
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext)
        fake.state = ActionSession(1, true)
        assertEquals(ActionResult.Rejected(ActionFailure.PRIVATE_SESSION), dispatcher.dispatch(
            ActionRequest(SummitAction.QueryTabState), assistant(ActionKind.QUERY_TAB_STATE)))
        fake.state = ActionSession(2, false)
        assertEquals(ActionResult.Rejected(ActionFailure.STALE_SESSION), dispatcher.dispatch(
            ActionRequest(SummitAction.FollowContent), assistant(ActionKind.FOLLOW_CONTENT) {
                fake.state = ActionSession(3, false)
                true
            }))
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun validatesParametersBeforeConfirmationAndRequiresConsentForWrites() = runBlocking {
        val fake = Fake()
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext)
        for (action in listOf(SummitAction.Navigate("file:///x"), SummitAction.OpenTab("https://name@example.org"),
            SummitAction.SwitchTab(0), SummitAction.Search("hi\nthere"), SummitAction.Search("x".repeat(513)))) {
            val result = dispatcher.dispatch(ActionRequest(action), assistant(action.kind) {
                error("invalid input reached confirmation")
            })
            assertEquals(ActionResult.Rejected(ActionFailure.INVALID_ARGUMENT), result)
        }
        assertEquals(ActionResult.Rejected(ActionFailure.CONFIRMATION_REQUIRED), dispatcher.dispatch(
            ActionRequest(SummitAction.AddBookmark), ActionContext(ActionSource.NATIVE, setOf(ActionKind.ADD_BOOKMARK))))
        assertTrue(fake.calls.isEmpty())
    }

    @Test
    fun returnsStructuredDataAndAuditsOnlyKindSourceAndResult() = runBlocking {
        val fake = Fake()
        val events = mutableListOf<ActionAuditEvent>()
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext, audit = events::add)
        val expected = ActionResult.TabState(2, 9, listOf(8, 9))
        fake.run = { expected }
        assertEquals(expected, dispatcher.dispatch(ActionRequest(SummitAction.QueryTabState),
            assistant(ActionKind.QUERY_TAB_STATE) { error("query requires only an explicit grant") }))
        fake.run = { throw IllegalStateException("sensitive fixture") }
        assertEquals(ActionResult.Rejected(ActionFailure.EXECUTION_FAILED), dispatcher.dispatch(
            ActionRequest(SummitAction.Search("sensitive fixture")), assistant(ActionKind.SEARCH)))
        assertEquals(listOf(ActionAuditEvent(ActionKind.QUERY_TAB_STATE, ActionSource.ASSISTANT, null),
            ActionAuditEvent(ActionKind.SEARCH, ActionSource.ASSISTANT, ActionFailure.EXECUTION_FAILED)), events)
        assertEquals(2, fake.calls.size)
    }

    @Test
    fun timesOutAndMakesNoAutomaticRetry() = runBlocking {
        val fake = Fake().apply { run = { awaitCancellation() } }
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext, timeoutMs = 100)
        assertEquals(ActionResult.Rejected(ActionFailure.TIMEOUT), dispatcher.dispatch(
            ActionRequest(SummitAction.Navigate("https://example.org")), assistant(ActionKind.NAVIGATE)))
        assertEquals(1, fake.calls.size)
    }

    @Test
    fun rejectsOverlapAndHonorsCancellationAndClose() = runBlocking {
        val fake = Fake()
        val events = mutableListOf<ActionAuditEvent>()
        val started = CompletableDeferred<Unit>()
        val dispatcher = ActionDispatcher(fake, EmptyCoroutineContext, audit = events::add)
        val request = ActionRequest(SummitAction.OpenTab())
        val job = launch {
            dispatcher.dispatch(request, assistant(ActionKind.OPEN_TAB) {
                started.complete(Unit)
                awaitCancellation()
            })
        }
        started.await()
        assertEquals(ActionResult.Rejected(ActionFailure.BUSY), dispatcher.dispatch(request, assistant(ActionKind.OPEN_TAB)))
        job.cancelAndJoin()
        dispatcher.close()
        assertEquals(ActionResult.Rejected(ActionFailure.UNAVAILABLE), dispatcher.dispatch(request, assistant(ActionKind.OPEN_TAB)))
        assertTrue(fake.calls.isEmpty())
        assertTrue(events.any { it.failure == ActionFailure.CANCELLED })
    }
}
