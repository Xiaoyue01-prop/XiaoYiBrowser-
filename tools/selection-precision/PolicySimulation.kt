package com.example.webedge

fun main() {
    var total = 0
    fun test(label: String, pass: Boolean) {
        check(pass) { "FAIL: $label" }; total++; println("PASS: $label")
    }
    val s = SelectionStability()
    s.changed(0)
    test("initial selection waits", !s.canShow(100, false))
    test("held touch never shows even after timeout", !s.canShow(400, true))
    s.changed(400)
    test("release starts settle window", !s.canShow(639, false))
    test("shows after 240 ms", s.canShow(640, false))
    for (t in 700L..1700L step 40L) {
        s.changed(t)
        check(!s.canShow(t+39, false))
    }
    test("repeated native handle movement never shows pill", !s.canShow(1939, false))
    test("popup movement settles without Activity touch events", s.canShow(1940, false))
    s.changed(2200)
    test("scroll resets settle window", !s.canShow(2439, false) && s.canShow(2440, false))
    fun top(a:Int,b:Int,v1:Int=0,v2:Int=800) = SelectionPlacement.top(a,b,v1,v2,46,8,12,20)
    test("normal selection places above", top(300,400)==242)
    test("near top places below", top(20,90)==110)
    test("full viewport selection uses pinned fallback", top(0,800)==8)
    test("selection longer than viewport uses pinned fallback", top(-400,1200)==8)
    test("clipped landscape viewport uses its own margin", top(100,370,100,370)==108)
    test("no room returns no surface, not a session command", top(0,40,0,40)==null)
    println("$total policy checks passed")
}
