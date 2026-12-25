package com.example.webedge

import android.os.Trace

/** Measurement boundary injected into models so JVM calls never touch android.os.Trace. */
interface BrowserStartupTracer {
    fun isEnabled(): Boolean
    fun beginSection(operation: String)
    fun endSection()
}

object NoOpBrowserStartupTracer : BrowserStartupTracer {
    override fun isEnabled(): Boolean = false
    override fun beginSection(operation: String) = Unit
    override fun endSection() = Unit
}

object AndroidBrowserStartupTracer : BrowserStartupTracer {
    override fun isEnabled(): Boolean = Trace.isEnabled()
    override fun beginSection(operation: String) = Trace.beginSection(operation)
    override fun endSection() = Trace.endSection()
}

internal inline fun <T> browserStartupTrace(
    tracer: BrowserStartupTracer,
    operation: String,
    block: () -> T
): T {
    if (!tracer.isEnabled()) return block()
    tracer.beginSection(operation)
    return try {
        block()
    } finally {
        tracer.endSection()
    }
}

internal inline fun <T> browserStartupTrace(operation: String, block: () -> T): T {
    if (!Trace.isEnabled()) return block()
    Trace.beginSection(operation)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}

/** Measures only monitor acquisition wait time before [block] runs; zero overhead when trace is off. */
internal inline fun <T> browserStartupLockTrace(
    waitOperation: String,
    lock: Any,
    block: () -> T
): T {
    if (!Trace.isEnabled()) return synchronized(lock, block)
    var entered = false
    Trace.beginSection(waitOperation)
    return try {
        synchronized(lock) {
            Trace.endSection()
            entered = true
            block()
        }
    } finally {
        if (!entered) Trace.endSection()
    }
}
