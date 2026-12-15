package com.example.webedge

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IndexedPublicSuffixRulesTest {
    private val assets = File(checkNotNull(System.getProperty("summit.publicSuffixAssets")))
    private val original = sequenceOf(File("src/main/assets"), File("app/src/main/assets"))
        .map { it.resolve("public_suffix_list.dat") }.first(File::isFile)

    @Test
    fun indexMatchesTextResolverForEveryRuleAndItsNeighbours() {
        val reference = original.bufferedReader().useLines(PublicSuffixRules::read)
        val platformRules = assets.resolve("public_suffix_platform.dat").bufferedReader().useLines(PublicSuffixRules::read)
        val index = assets.resolve("public_suffix_index.bin").inputStream().use {
            IndexedPublicSuffixRules.read(it, platformRules)
        }
        val domains = original.readLines().map(String::trim).filter { it.isNotEmpty() && !it.startsWith("//") }
        assertTrue(domains.size > 10_000)
        for (rule in domains) {
            val raw = rule.removePrefix("!").removePrefix("*.")
            val canonical = UrlIdentity.canonicalHost(raw) ?: java.net.IDN.toASCII(raw, java.net.IDN.ALLOW_UNASSIGNED)
            for (host in listOf(canonical, "first.$canonical", "www.second.$canonical", "third.fourth.fifth.$canonical")) {
                assertEquals("$rule mapped to $host", reference.registrableDomain(host), index.registrableDomain(host))
            }
        }
        for (host in listOf("localhost", "127.0.0.1", "[2001:db8:0:0:0:0:0:1]", "left.example",
            "one.github.io", "two.blogspot.com", "three.pages.dev", "four.vercel.app")) {
            assertEquals(host, reference.registrableDomain(host), index.registrableDomain(host))
        }
    }

    @Test
    fun rejectsDamagedOrTruncatedIndexBeforePublication() {
        val bytes = assets.resolve("public_suffix_index.bin").readBytes()
        assertThrows(Exception::class.java) { IndexedPublicSuffixRules.read(bytes.copyOf(20).inputStream()) }
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertThrows(IllegalArgumentException::class.java) { IndexedPublicSuffixRules.read(bytes.inputStream()) }
    }
}
