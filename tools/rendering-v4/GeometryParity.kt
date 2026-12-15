package com.example.webedge

import java.lang.management.ManagementFactory
import com.sun.management.ThreadMXBean
import kotlin.system.measureNanoTime
import kotlin.random.Random

private fun old(p: Float, q: Float, w: Float, h: Float, sw: Float, sh: Float, dx: Float, dy: Float, capsule: Boolean, deform: Boolean, growth: Float, radius: Float, origin: Float) =
    V3LiquidGeometry.frame(w,h,sw,sh,200f,-260f,V3LiquidGeometry.Offset(dx,dy),q,p,growth,radius,capsule,origin,deform)
private fun new(p: Float, q: Float, w: Float, h: Float, sw: Float, sh: Float, dx: Float, dy: Float, capsule: Boolean, deform: Boolean, growth: Float, radius: Float, origin: Float) =
    LiquidGeometry.frame(w,h,sw,sh,200f,-260f,LiquidGeometry.Offset(dx,dy),q,p,growth,radius,capsule,origin,deform)
private fun bits(f: V3LiquidGeometry.Frame) = with(f.contour) { listOf(left,top,right,bottom,radius,warpX,warpY,f.x,f.y).map { it.toRawBits() } }
private fun bits(f: LiquidGeometry.Frame) = with(f.contour) { listOf(left,top,right,bottom,radius,warpX,warpY,f.x,f.y).map { it.toRawBits() } }
private var sink = 0f
private fun batch(candidate: Boolean, n: Int) {
    var total = 0f
    for (i in 0 until n) {
        val p = (i % 1000) / 1000f
        val q = (i % 113) / 100f
        total += if (candidate) new(p,q,300f,160f,42f,42f,-32f,36f,false,true,1.4f,22f,21f).x
            else old(p,q,300f,160f,42f,42f,-32f,36f,false,true,1.4f,22f,21f).x
    }
    sink = total
}
fun main() {
    var cases = 0
    fun verify(p: Float,q: Float,w: Float,h: Float,sw: Float,sh: Float,dx: Float,dy: Float,c: Boolean,d: Boolean,g: Float,r: Float,o: Float) {
        check(bits(old(p,q,w,h,sw,sh,dx,dy,c,d,g,r,o)) == bits(new(p,q,w,h,sw,sh,dx,dy,c,d,g,r,o))) { "Mismatch at p=$p q=$q geometry=$w,$h offset=$dx,$dy" }
        cases++
    }
    val stages = listOf(-.1f,0f,.16f,.32f,.52f,.72f,.88f,1f,1.1f).flatMap { listOf(Math.nextDown(it),it,Math.nextUp(it)) }
    for (p in stages + (0..1000).map { it/1000f }) for (q in listOf(-.1f,0f,.5f,1f,1.12f,1.3f)) for (i in 0..7) {
        val a = i*Math.PI/4
        for (c in listOf(false,true)) for (d in listOf(false,true))
            verify(p,q,if(i%2==0)300f else 160f,if(i%2==0)160f else 300f,42f,35f,(36*Math.cos(a)).toFloat(),(36*Math.sin(a)).toFloat(),c,d,1.4f,22f,17.5f)
    }
    val rng = Random(415)
    repeat(20000) {
        val w=1+rng.nextFloat()*1800; val h=1+rng.nextFloat()*1800
        val sw=1+rng.nextFloat()*200; val sh=1+rng.nextFloat()*200
        verify(rng.nextFloat()*1.2f-.1f,rng.nextFloat()*1.4f-.1f,w,h,sw,sh,rng.nextFloat()*100-50,rng.nextFloat()*100-50,rng.nextBoolean(),rng.nextBoolean(),rng.nextFloat()+.5f,rng.nextFloat()*100,rng.nextFloat()*100)
    }
    // NaN progress follows the existing branch; other unusual inputs still use the same operations.
    verify(Float.NaN,.5f,300f,160f,42f,35f,10f,20f,false,true,1.4f,22f,17.5f)
    println("PASS bit-identical contour/translation: $cases cases, 9 floats each")
    val bean = ManagementFactory.getThreadMXBean() as? ThreadMXBean
    if (bean?.isThreadAllocatedMemorySupported == true) bean.isThreadAllocatedMemoryEnabled = true
    val thread = Thread.currentThread().id
    repeat(8) { batch(false,100000); batch(true,100000) }
    println("variant,round,ns_per_call,allocated_bytes_per_call,checksum_bits")
    val n=200000
    repeat(8) { i ->
        for (candidate in if(i%2==0) listOf(false,true) else listOf(true,false)) {
            val before=bean?.getThreadAllocatedBytes(thread) ?: -1L
            val elapsed=measureNanoTime { batch(candidate,n) }
            val after=bean?.getThreadAllocatedBytes(thread) ?: -1L
            println("${if(candidate) "V4" else "V3"},$i,${elapsed.toDouble()/n},${if(before>=0 && after>=0) (after-before).toDouble()/n else "NA"},${sink.toRawBits()}")
        }
    }
}
