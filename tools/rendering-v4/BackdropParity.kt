package com.example.webedge

import kotlin.random.Random
import kotlin.system.measureNanoTime

// V3 pass with android.graphics.Color.red/green/blue/rgb expressed as the exact integer operations.
private fun old(input: IntArray, output: IntArray, width: Int, height: Int, radius: Int) {
    val count = radius * 2 + 1
    for (y in 0 until height) for (x in 0 until width) {
        var r = 0; var g = 0; var b = 0
        for (i in -radius..radius) {
            val c = input[y * width + (x+i).coerceIn(0,width-1)]
            r += (c ushr 16) and 255; g += (c ushr 8) and 255; b += c and 255
        }
        output[x*height+y] = (0xff shl 24) or ((r/count) shl 16) or ((g/count) shl 8) or (b/count)
    }
}
private fun run(candidate: Boolean, source: IntArray, scratch: IntArray, output: IntArray, w: Int, h: Int, r: Int) {
    if(candidate) {
        TabBackdropBoxBlur.pass(source,scratch,w,h,r)
        TabBackdropBoxBlur.pass(scratch,output,h,w,r)
    } else {
        old(source,scratch,w,h,r)
        old(scratch,output,h,w,r)
    }
}
fun main() {
    val rng=Random(423); var cases=0; var pixels=0L
    fun verify(w: Int,h: Int,r: Int,source: IntArray) {
        val saved = source.copyOf()
        val a=IntArray(source.size); val b=IntArray(source.size)
        val x=IntArray(source.size); val y=IntArray(source.size)
        run(false,source,a,x,w,h,r); run(true,source,b,y,w,h,r)
        check(a.contentEquals(b) && x.contentEquals(y) && source.contentEquals(saved)) { "Mismatch: ${w}x$h r=$r" }
        cases++; pixels += source.size.toLong()*2
    }
    for(w in 1..17) for(h in 1..17) for(r in 1..6) {
        verify(w,h,r,IntArray(w*h){rng.nextInt()})
        verify(w,h,r,IntArray(w*h){if(it%2==0) 0x00ffffff else 0x7f000000})
    }
    for((w,h) in listOf(256 to 256,256 to 144,144 to 256,1 to 256,256 to 1,256 to 7,7 to 256)) for(r in 1..6) {
        verify(w,h,r,IntArray(w*h){rng.nextInt()})
        verify(w,h,r,IntArray(w*h){-1})
        verify(w,h,r,IntArray(w*h){0})
    }
    println("PASS exact RGB/alpha, transpose and both passes: $cases cases, $pixels compared pixels")
    val w=256; val h=256; val source=IntArray(w*h){rng.nextInt()}; val scratch=IntArray(w*h); val out=IntArray(w*h)
    for(r in 1..6) { repeat(30) {run(false,source,scratch,out,w,h,r); run(true,source,scratch,out,w,h,r)} }
    println("variant,radius,round,ns_per_two_passes,checksum")
    for(r in 1..6) repeat(6) { i ->
        for(candidate in if(i%2==0) listOf(false,true) else listOf(true,false)) {
            val n=30; var sum=0
            val elapsed=measureNanoTime { repeat(n) { run(candidate,source,scratch,out,w,h,r); sum+=out[it*13] } }
            println("${if(candidate) "V4" else "V3"},$r,$i,${elapsed.toDouble()/n},$sum")
        }
    }
}
