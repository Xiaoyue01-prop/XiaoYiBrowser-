package com.example.webedge

/** One already-validated navigation queued behind this Activity's protected browser gate. */
internal class DeferredBrowserOpen {
    class Request(val url: String, private val account: String?) {
        fun urlForAccount(currentAccount: () -> String?): String? =
            url.takeIf { account == null || currentAccount() == account }
    }

    private var pending: Request? = null
    val hasPending: Boolean get() = pending != null

    fun replace(url: String, account: String? = null) {
        pending = Request(url, account)
    }

    fun take(): Request? = pending.also { pending = null }
}
