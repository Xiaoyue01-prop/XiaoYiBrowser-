package com.example.webedge

import java.io.DataInputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

/** Read-only open-addressed lookup for the same ICANN and PRIVATE rules as the text list. */
internal class IndexedPublicSuffixRules private constructor(
    private val data: ByteBuffer,
    private val buckets: Int,
    private val platformRules: PublicSuffixRules?
) : DomainSuffixLookup {
    private val mask = buckets - 1
    private val payloadStart = buckets * Int.SIZE_BYTES

    override fun registrableDomain(host: String): String? {
        if (host.startsWith('[') || host.all { it in '0'..'9' || it == '.' }) return null
        var suffixStart = host.lastIndexOf('.') + 1
        if (suffixStart == 0) return null
        var previous = -1
        var start = 0
        while (start < host.length) {
            val flags = flagsAt(host, start) or (platformRules?.flags(host.substring(start)) ?: 0)
            if (flags and EXCEPTION != 0) return host.substring(start)
            if (flags and EXACT != 0) suffixStart = minOf(suffixStart, start)
            if (previous >= 0 && flags and WILDCARD != 0) {
                suffixStart = minOf(suffixStart, previous)
            }
            val dot = host.indexOf('.', start)
            if (dot < 0) break
            previous = start
            start = dot + 1
        }
        if (suffixStart == 0) return null
        return host.substring(host.lastIndexOf('.', suffixStart - 2) + 1)
    }

    private fun flagsAt(host: String, start: Int): Int {
        var hash = 0
        for (index in start until host.length) hash = hash * 31 + host[index].code
        var slot = (hash xor (hash ushr 16)) and mask
        repeat(buckets) {
            val entry = data.getInt(slot * Int.SIZE_BYTES)
            if (entry == 0) return 0
            val offset = payloadStart + entry - 1
            if ((data.get(offset + 1).toInt() and 0xff) == host.length - start) {
                var index = start
                while (index < host.length && data.get(offset + 2 + index - start).toInt() == host[index].code) {
                    index++
                }
                if (index == host.length) return data.get(offset).toInt()
            }
            slot = (slot + 1) and mask
        }
        return 0
    }

    companion object {
        private const val MAGIC = 0x53504c32
        private const val EXACT = 1
        private const val WILDCARD = 2
        private const val EXCEPTION = 4

        fun read(source: InputStream, platformRules: PublicSuffixRules? = null): IndexedPublicSuffixRules {
            val input = DataInputStream(source)
            require(input.readInt() == MAGIC)
            val buckets = input.readInt()
            val bytes = input.readInt()
            val expected = input.readInt()
            require(buckets in 2..(1 shl 18) && (buckets and (buckets - 1)) == 0)
            require(bytes in (buckets * Int.SIZE_BYTES + 3)..(2 shl 20))
            val contents = ByteArray(bytes)
            input.readFully(contents)
            require(input.read() == -1)
            require(CRC32().apply { update(contents) }.value.toInt() == expected)
            return IndexedPublicSuffixRules(ByteBuffer.wrap(contents).asReadOnlyBuffer(), buckets,
                platformRules?.takeUnless { it.isEmpty })
        }
    }
}
