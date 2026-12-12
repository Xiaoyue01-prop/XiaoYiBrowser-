package com.example.webedge

import java.io.File
import java.io.RandomAccessFile

/** Streams compatible PCM WAVE chunks into a single seekable file without loading audio into RAM. */
internal class ReaderSpeechWave(private val output: File) {
    private var format: ByteArray? = null
    private var bytes = 0L
    private var frameBytes = 0
    private var rate = 0L
    private val maxBytes = 256L * 1024 * 1024
    private fun RandomAccessFile.u16(): Int = readUnsignedByte() or (readUnsignedByte() shl 8)
    private fun RandomAccessFile.u32(): Long = u16().toLong() or (u16().toLong() shl 16)
    private fun RandomAccessFile.put32(value: Long) { repeat(4) { write((value shr (it * 8)).toInt() and 255) } }
    private fun RandomAccessFile.tag(): String = ByteArray(4).also { readFully(it) }.toString(Charsets.US_ASCII)
    private fun ByteArray.u16(at: Int): Int = (this[at].toInt() and 255) or ((this[at+1].toInt() and 255) shl 8)
    private fun ByteArray.u32(at: Int): Long = u16(at).toLong() or (u16(at+2).toLong() shl 16)

    fun append(chunk: File) {
        RandomAccessFile(chunk, "r").use { src ->
            require(src.tag() == "RIFF") { "Not RIFF" }
            val end = src.u32() + 8
            require(end in 12..src.length() && src.tag() == "WAVE") { "Invalid WAVE" }
            var fmt: ByteArray? = null
            var dataAt = -1L
            var dataSize = 0L
            while (src.filePointer + 8 <= end) {
                val tag = src.tag(); val size = src.u32(); val pos = src.filePointer
                require(size <= end - pos) { "Truncated WAVE chunk" }
                when (tag) {
                    "fmt " -> { require(size in 16..256); fmt = ByteArray(size.toInt()).also { src.readFully(it) } }
                    "data" -> { require(dataAt < 0); dataAt = pos; dataSize = size }
                }
                src.seek(pos + size + (size and 1L))
            }
            val f = requireNotNull(fmt).copyOf(16)
            val channels = f.u16(2); val sampleRate = f.u32(4); val align = f.u16(12); val bits = f.u16(14)
            require(f.u16(0) == 1 && channels in 1..2 && sampleRate in 8000..192000 && bits in listOf(8, 16, 24, 32)) { "Unsupported TTS PCM" }
            require(align == channels * bits / 8 && f.u32(8) == sampleRate * align && dataAt >= 0 && dataSize > 0 && dataSize % align == 0L)
            require(bytes + dataSize <= maxBytes) { "Audio cache limit" }
            if (format == null) {
                format = f; frameBytes = align; rate = sampleRate
                RandomAccessFile(output, "rw").use { dst ->
                    dst.setLength(0); dst.writeBytes("RIFF"); dst.put32(0); dst.writeBytes("WAVEfmt "); dst.put32(16)
                    dst.write(f); dst.writeBytes("data"); dst.put32(0)
                }
            } else require(format!!.contentEquals(f)) { "TTS format changed" }
            RandomAccessFile(output, "rw").use { dst ->
                dst.seek(44 + bytes); src.seek(dataAt)
                val buffer = ByteArray(65536); var left = dataSize
                while (left > 0) {
                    val n = minOf(left, buffer.size.toLong()).toInt(); src.readFully(buffer, 0, n); dst.write(buffer, 0, n); left -= n
                }
            }
            bytes += dataSize
        }
    }

    fun durationMs(): Long = if (frameBytes > 0 && rate > 0) bytes / frameBytes * 1000 / rate else 0L

    fun finish(): Long {
        require(bytes > 0 && frameBytes > 0 && rate > 0)
        RandomAccessFile(output, "rw").use { dst ->
            if (bytes % 2 != 0L) { dst.seek(44 + bytes); dst.write(0) }
            dst.seek(4); dst.put32(36 + bytes + (bytes and 1L)); dst.seek(40); dst.put32(bytes)
        }
        return bytes / frameBytes * 1000 / rate
    }
}
