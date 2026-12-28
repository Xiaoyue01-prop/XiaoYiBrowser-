package android.os

/** The host has no Android tracing service. Keep the production lock path. */
object Trace {
    fun isEnabled() = false
    fun beginSection(name: String): Unit = error("Unexpected trace: $name")
    fun endSection(): Unit = error("Unexpected trace end")
}
