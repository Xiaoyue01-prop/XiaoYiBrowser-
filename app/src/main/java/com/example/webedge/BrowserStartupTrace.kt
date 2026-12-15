package com.example.webedge

import android.os.Trace

internal inline fun <T> browserStartupTrace(operation: String, block: () -> T): T {
    if (!Trace.isEnabled()) return block()
    Trace.beginSection(operation)
    return try {
        block()
    } finally {
        Trace.endSection()
    }
}
