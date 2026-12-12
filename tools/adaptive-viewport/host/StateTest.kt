package com.example.webedge
import android.content.Context
import android.os.Handler
import android.webkit.WebView

fun main() {
    var changes = 0
    var reveals = 0
    val c = AdaptiveViewportController(Context()) { changes++ }
    val w = WebView()
    fun start(url: String) { w.url = url; c.start(w, url) }
    fun ready() { c.ready(w, w.url!!) { reveals++ }; Handler.drain() }
    fun history(url: String) { w.url = url; c.history(w, url); Handler.drain() }
    start("https://m.youtube.com/"); check(c.isAdaptive(w)); ready(); check(w.scans == 0)
    history("https://m.youtube.com/shorts/abc"); check(c.isAdaptive(w)); check(w.scans == 0)
    history("https://m.youtube.com/"); check(c.isAdaptive(w)); check(w.scans == 0)
    start("https://www.youtube.com/watch?v=abc"); ready(); check(c.isAdaptive(w)); check(w.scans == 0)
    start("https://www.instagram.com/reels/abc/"); ready(); check(c.isAdaptive(w)); check(w.scans == 0)
    start("https://example.org/"); check(!c.isAdaptive(w)); w.answer = "true"; ready(); check(c.isAdaptive(w)); check(w.scans == 1)
    w.answer = "false"; history("https://example.org/video"); check(c.isAdaptive(w)); check(w.scans == 1)
    start("https://example.org/other"); ready(); check(c.isAdaptive(w)); check(w.scans == 1)
    val other = WebView(); c.start(other, "https://example.org/"); check(!c.isAdaptive(other))
    start("https://other.example/"); check(!c.isAdaptive(w)); ready(); check(w.scans == 3)
    start("https://appassets.androidplatform.net/assets/home/index.html"); ready(); check(!c.isAdaptive(w)); check(w.scans == 3)
    check(!AdaptiveViewportPolicy.forced("https://youtube.com.evil.example/"))
    check(!AdaptiveViewportPolicy.forced("https://evilinstagram.com/"))
    check(!AdaptiveViewportPolicy.forced("https://youtube.com@evil.example/"))
    check(!AdaptiveViewportPolicy.forced("file:///youtube.com"))
    start("https://slow.example/"); w.hold = true; c.ready(w,w.url!!) { reveals++ }; val stale = w.callback!!
    start("https://instagram.com/"); stale("false"); Handler.drain(); check(c.isAdaptive(w))
    c.forget(w); check(!c.isAdaptive(w))
    println("PASS controller: forced sites, SPA/Back, same-site positive lock, cross-site reset, tab isolation, local home, host boundary, stale callback")
}
