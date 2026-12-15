package com.example.webedge

fun main() {
    val window = BlurRefreshVotes()
    val separateWindow = BlurRefreshVotes()
    val menu = Any()
    val toolbar = Any()
    check(window.acquire(menu, 120f) == 120f)
    check(window.acquire(toolbar, 120f) == 120f)
    check(separateWindow.acquire(menu, 90f) == 90f)
    check(window.release(menu) == 120f)
    check(window.release(menu) == null)
    check(separateWindow.release(menu) == 0f)
    check(window.acquire(menu, 90f) == 120f)
    check(window.release(toolbar) == 90f)
    check(window.release(menu) == 0f)
    check(window.isEmpty && separateWindow.isEmpty)
    println("PASS window refresh votes: overlap, duplicate release, independent windows and final release")
}
