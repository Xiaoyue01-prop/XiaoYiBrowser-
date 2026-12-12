package com.example.webedge

import java.io.File
import java.io.ByteArrayOutputStream
import java.nio.file.Files

private fun wav(file: File, rate: Int, frames: Int, value: Int, bits: Int = 16, junk: Boolean = false) {
    val body = ByteArrayOutputStream()
    fun le(v: Int, n: Int) { repeat(n) { body.write(v ushr (8 * it) and 255) } }
    fun tag(v: String) { body.write(v.toByteArray(Charsets.US_ASCII)) }
    tag("WAVE")
    if (junk) { tag("JUNK"); le(3,4); body.write(byteArrayOf(1,2,3,0)) }
    tag("fmt "); le(16,4); le(1,2); le(1,2); le(rate,4); le(rate * bits / 8,4); le(bits/8,2); le(bits,2)
    val size = frames * bits / 8
    tag("data"); le(size,4); repeat(size) { body.write(value) }; if (size % 2 != 0) body.write(0)
    file.outputStream().use { out -> out.write("RIFF".toByteArray()); repeat(4) { out.write(body.size() ushr (8*it) and 255) }; body.writeTo(out) }
}
fun main() {
    val dir = Files.createTempDirectory("summit-wave-test").toFile()
    try {
        val a = File(dir,"a.wav"); val b = File(dir,"b.wav"); val out = File(dir,"out.wav")
        wav(a, 16000, 8000, 1, junk = true); wav(b,16000,16000,2)
        val merge = ReaderSpeechWave(out); check(merge.durationMs() == 0L); merge.append(a); check(merge.durationMs() == 500L); merge.append(b); check(merge.durationMs() == 1500L)
        check(merge.finish() == 1500L)
        val data = out.readBytes()
        check(data.size == 48044)
        check(data.copyOfRange(44,16044).all { it == 1.toByte() })
        check(data.copyOfRange(16044,data.size).all { it == 2.toByte() })
        check(java.nio.ByteBuffer.wrap(data,4,4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int == data.size-8)
        check(java.nio.ByteBuffer.wrap(data,40,4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int == 48000)
        wav(b, 22050, 100, 0); check(runCatching { merge.append(b) }.isFailure)
        b.writeBytes(byteArrayOf(1,2,3)); check(runCatching { ReaderSpeechWave(out).append(b) }.isFailure)
        wav(b,16000,100,0); b.writeBytes(b.readBytes().dropLast(20).toByteArray()); check(runCatching { ReaderSpeechWave(out).append(b) }.isFailure)
        wav(a, 8000, 3, 7, bits=8); val odd = ReaderSpeechWave(out); odd.append(a); odd.finish(); check(out.length() == 48L)
        check(out.readBytes()[47] == 0.toByte())
        check(runCatching { ReaderSpeechWave(out).finish() }.isFailure)
        println("15 WAV assertions passed")
    } finally { dir.deleteRecursively() }
}
