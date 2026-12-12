package com.example.webedge

fun main() {
    var passed = 0
    fun checkCase(name: String, run: () -> Unit) {
        run(); passed++; println("PASS $name")
    }
    checkCase("address opening holds viewport and frame starts at zero") {
        val s = AddressImeMotion(); s.focusChanged(true); s.prepare(); s.dispatch(340)
        check(s.currentBottom == 0 && s.targetBottom == 340 && s.pageBottom == 0)
        for (frame in listOf(12, 100, 210, 340)) { s.progress(frame); check(s.currentBottom == frame && s.pageBottom == 0) }
        s.end(); check(s.currentBottom == 340 && s.addressSession && s.pageBottom == 0)
    }
    checkCase("focus lost before hide keeps viewport through close") {
        val s = AddressImeMotion(); s.focusChanged(true); s.dispatch(340); s.focusChanged(false)
        check(s.addressSession && s.pageBottom == 0)
        s.prepare(); s.dispatch(0); check(s.currentBottom == 340 && s.addressSession)
        s.progress(180); check(s.pageBottom == 0); s.progress(0); s.end()
        check(!s.addressSession && s.currentBottom == 0 && s.pageBottom == 0)
    }
    checkCase("system hides keyboard while address retains focus") {
        val s = AddressImeMotion(); s.focusChanged(true); s.dispatch(340); s.prepare(); s.dispatch(0); s.progress(0); s.end()
        check(s.addressSession && s.currentBottom == 0); s.focusChanged(false); check(!s.addressSession)
    }
    checkCase("website typing keeps final viewport resize") {
        val s = AddressImeMotion(); s.prepare(); s.dispatch(320)
        check(!s.addressSession && s.pageBottom == 320 && s.currentBottom == 0)
        s.progress(160); check(s.pageBottom == 320); s.end(); check(s.currentBottom == 320)
        s.prepare(); s.dispatch(0); check(s.currentBottom == 320 && s.pageBottom == 0); s.end(); check(s.currentBottom == 0)
    }
    checkCase("non-animated inset dispatch") {
        val s = AddressImeMotion(); s.focusChanged(true); s.dispatch(300); check(s.pageBottom == 0 && s.currentBottom == 300)
        s.focusChanged(false); s.dispatch(0); check(!s.addressSession && s.currentBottom == 0)
        s.dispatch(310); check(s.pageBottom == 310 && s.currentBottom == 310)
    }
    checkCase("transfer to web or find editor with keyboard still open") {
        val s = AddressImeMotion(); s.focusChanged(true); s.dispatch(320); s.focusChanged(false); s.transferToOtherEditor()
        check(!s.addressSession && s.pageBottom == 320 && s.currentBottom == 320)
    }
    checkCase("reverse opening animation without snapping to target") {
        val s = AddressImeMotion(); s.focusChanged(true); s.prepare(); s.dispatch(340); s.progress(140)
        s.focusChanged(false); s.prepare(); s.dispatch(0); check(s.currentBottom == 140 && s.addressSession)
        s.progress(55); s.end(); check(s.currentBottom == 0 && !s.addressSession)
    }
    checkCase("keyboard height change mid-session") {
        val s = AddressImeMotion(); s.focusChanged(true); s.dispatch(320); s.prepare(); s.dispatch(410)
        check(s.currentBottom == 320 && s.pageBottom == 0); s.progress(365); s.end(410); check(s.currentBottom == 410)
    }
    checkCase("cancel focus before keyboard starts") {
        val s = AddressImeMotion(); s.focusChanged(true); s.focusChanged(false); check(!s.addressSession)
    }
    checkCase("end synchronizes when final frame missing") {
        val s = AddressImeMotion(); s.focusChanged(true); s.prepare(); s.dispatch(350); s.progress(280); s.end(345)
        check(s.currentBottom == 345 && s.targetBottom == 345 && s.pageBottom == 0)
    }
    println("$passed/10 PASS (host JVM, not Android rendering)")
}
