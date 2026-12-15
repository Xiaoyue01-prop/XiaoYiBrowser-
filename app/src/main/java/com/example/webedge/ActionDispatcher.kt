package com.example.webedge

import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicReference

internal data class ActionSession(val revision: Long, val isPrivate: Boolean)

internal interface ActionExecutor {
    fun session(): ActionSession?
    suspend fun execute(action: SummitAction): ActionResult
}

internal object ActionPermissionPolicy {
    fun permits(action: SummitAction, context: ActionContext): Boolean =
        context.source != ActionSource.WEB_CONTENT && action.kind in context.granted

    fun needsConfirmation(action: SummitAction): Boolean = action != SummitAction.QueryTabState
}

internal data class ActionAuditEvent(val kind: ActionKind, val source: ActionSource, val failure: ActionFailure?)

/** Serializes trusted requests and audits only enums. Callers initiate any retry explicitly. */
internal class ActionDispatcher(
    executor: ActionExecutor,
    private val executionContext: CoroutineContext,
    private val timeoutMs: Long = 30_000,
    private val audit: (ActionAuditEvent) -> Unit = {}
) {
    private val target = AtomicReference<ActionExecutor?>(executor)
    private val running = Semaphore(1)

    fun close() { target.set(null) }

    suspend fun dispatch(request: ActionRequest, context: ActionContext): ActionResult {
        val action = request.action
        val result = try {
            when {
                !ActionPermissionPolicy.permits(action, context) -> reject(ActionFailure.PERMISSION_DENIED)
                !valid(action) -> reject(ActionFailure.INVALID_ARGUMENT)
                !running.tryAcquire() -> reject(ActionFailure.BUSY)
                else -> try {
                    withTimeoutOrNull(timeoutMs) {
                        withContext(executionContext) { executeConfirmed(action, context) }
                    } ?: reject(ActionFailure.TIMEOUT)
                } finally {
                    running.release()
                }
            }
        } catch (error: CancellationException) {
            record(action, context, ActionFailure.CANCELLED)
            throw error
        } catch (_: Exception) {
            reject(ActionFailure.EXECUTION_FAILED)
        }
        record(action, context, (result as? ActionResult.Rejected)?.reason)
        return result
    }

    private suspend fun executeConfirmed(action: SummitAction, context: ActionContext): ActionResult {
        val executor = target.get() ?: return reject(ActionFailure.UNAVAILABLE)
        val before = executor.session() ?: return reject(ActionFailure.UNAVAILABLE)
        if (before.isPrivate) return reject(ActionFailure.PRIVATE_SESSION)
        if (ActionPermissionPolicy.needsConfirmation(action) && !context.confirm(action)) {
            return reject(ActionFailure.CONFIRMATION_REQUIRED)
        }
        currentCoroutineContext().ensureActive()
        if (target.get() !== executor) return reject(ActionFailure.UNAVAILABLE)
        val after = executor.session() ?: return reject(ActionFailure.UNAVAILABLE)
        if (after.isPrivate) return reject(ActionFailure.PRIVATE_SESSION)
        if (after != before) return reject(ActionFailure.STALE_SESSION)
        return executor.execute(action)
    }

    private fun valid(action: SummitAction): Boolean = when (action) {
        is SummitAction.OpenTab -> action.url?.let(::validNetworkUrl) ?: true
        is SummitAction.SwitchTab -> action.id > 0L
        is SummitAction.Navigate -> validNetworkUrl(action.url)
        is SummitAction.Search -> action.query.isNotBlank() && action.query.length <= 512 &&
            action.query.none(Char::isISOControl)
        else -> true
    }

    private fun validNetworkUrl(url: String): Boolean =
        url.length in 1..4096 && UrlIdentity.parse(url) != null

    private fun reject(reason: ActionFailure) = ActionResult.Rejected(reason)

    private fun record(action: SummitAction, context: ActionContext, failure: ActionFailure?) {
        runCatching { audit(ActionAuditEvent(action.kind, context.source, failure)) }
    }
}
