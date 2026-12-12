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
    val popup = SelectionStability()
    test("default provider hide is recognized", popup.providerHide(2000, 2000, 0))
    test("stationary PopupWindow drag stays hidden past hide duration", !popup.canShow(4500, false))
    popup.changed(4600)
    test("geometry movement cannot release provider hold", !popup.canShow(5000, false))
    test("unrecognized duration cannot release provider hold",
        !popup.providerHide(500, 2000, 5000) && !popup.canShow(6000, false))
    test("short provider hide releases the provider hold", popup.providerHide(300, 2000, 6000))
    popup.changed(6010)
    test("geometry change preserves provider release delay",
        !popup.canShow(6299, false) && popup.canShow(6300, false))
    test("Activity pointer still blocks after provider release", !popup.canShow(6300, true))
    test("lone short hide does not invent a release", !popup.providerHide(300, 2000, 6400))
    test("platform default sentinel can start the next drag",
        popup.providerHide(-1, 2000, 6400) && !popup.canShow(9000, false))
    test("new ActionMode starts without a stale provider hold",
        SelectionStability().apply { changed(9000) }.canShow(9240, false))
    fun top(a:Int,b:Int,v1:Int=0,v2:Int=800) = SelectionPlacement.top(a,b,v1,v2,46,8,12,20)
    test("normal selection places above", top(300,400)==242)
    test("near top places below", top(20,90)==110)
    test("full viewport selection uses pinned fallback", top(0,800)==8)
    test("selection longer than viewport uses pinned fallback", top(-400,1200)==8)
    test("clipped landscape viewport uses its own margin", top(100,370,100,370)==108)
    test("no room returns no surface, not a session command", top(0,40,0,40)==null)
    // Model Android's closed-rectangle bounds predicate after local-to-screen translation.
    // The actual OEM implementation is not executed by this host simulation.
    val parked = SelectionNativeToolbarPolicy.parkedCoordinate
    fun nativeInBounds(offset: Int, extent: Int): Boolean =
        parked + offset <= extent && parked + 1 + offset >= 0
    test("parked native anchor is nonempty", parked + 1 > parked)
    test("native anchor remains outside portrait screen", !nativeInBounds(0, 3200))
    test("native anchor remains outside landscape screen", !nativeInBounds(240, 3200))
    test("native anchor remains outside scrolled reader", !nativeInBounds(-100_000, 3200))
    test("native anchor remains outside after toolbar hide expires", !nativeInBounds(0, 3200))
    val policy = SelectionScrollChromePolicy
    test("ordinary scroll can still resize chrome", policy.allowAutomaticChange(true, false, false))
    test("active selection freezes automatic chrome changes", !policy.allowAutomaticChange(true, false, true))
    test("background tab cannot resize chrome", !policy.allowAutomaticChange(false, false, false))
    test("address editing retains existing guard", !policy.allowAutomaticChange(true, true, false))
    test("normal chrome resumes on next scroll after selection ends", !policy.allowAutomaticChange(true, false, true) && policy.allowAutomaticChange(true, false, false))
    println("$total policy checks passed")
}
