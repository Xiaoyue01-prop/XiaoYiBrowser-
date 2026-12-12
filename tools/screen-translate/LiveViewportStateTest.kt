package com.example.webedge

fun main() {
    val state = LiveViewportState<String>()
    check(!state.ready(1000)); println("PASS empty viewport")
    state.observe("a", 1000)
    check(!state.ready(1499) && state.ready(1500)); println("PASS 500 ms debounce")
    val a = state.attempt()
    check(state.valid(a) && !state.ready(2000)); println("PASS no repeat on stable viewport")
    state.touch(true, 2000)
    check(!state.valid(a) && !state.ready(3000)); println("PASS touch invalidates and blocks OCR")
    state.observe("b", 3000); state.touch(false, 3100)
    state.observe("c", 3400)
    check(!state.ready(3899) && state.ready(3900)); println("PASS fling restarts debounce")
    val c = state.attempt(); state.observe("a", 4000); state.observe("c", 4100)
    check(!state.valid(c)); println("PASS return to same frame does not revive old result")
    state.pause(true, 4200)
    check(!state.ready(5000)); state.pause(false, 5000)
    check(!state.ready(5499) && state.ready(5500)); println("PASS pause and resume")
    val d = state.attempt(); state.observe(null, 5600)
    check(!state.valid(d) && !state.ready(7000)); println("PASS disappearing viewport invalidates")
    state.observe("c", 7000); check(state.ready(7500)); println("PASS visible again")
}
