package com.example.webedge

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UrlIdentityTest {
    private val suffixes = sequenceOf(File("src/main/assets"), File("app/src/main/assets"))
        .map { it.resolve("public_suffix_list.dat") }
        .first { it.isFile }
        .bufferedReader().useLines(PublicSuffixRules::read)

    @Test
    fun privateSuffixesKeepTenantsApart() {
        for (suffix in listOf("github.io", "blogspot.com", "vercel.app", "pages.dev")) {
            assertEquals("foo.$suffix", suffixes.registrableDomain("www.foo.$suffix"))
            assertEquals("bar.$suffix", suffixes.registrableDomain("bar.$suffix"))
            assertNull(suffixes.registrableDomain(suffix))
        }
    }

    @Test
    fun multiLevelWildcardAndExceptionRules() {
        assertEquals("shop.co.uk", suffixes.registrableDomain("www.shop.co.uk"))
        assertEquals("www.ck", suffixes.registrableDomain("www.ck"))
        assertNull(suffixes.registrableDomain("example.ck"))
        assertEquals("a.example.ck", suffixes.registrableDomain("a.example.ck"))
    }

    @Test
    fun hostsOriginsAndSitesHaveDifferentEqualityRules() {
        val first = requireNotNull(UrlIdentity.parse("https://A.example.co.uk:443/a?b=c"))
        val second = requireNotNull(UrlIdentity.parse("https://a.example.co.uk:8443/b"))
        assertEquals(first.host, second.host)
        assertEquals("https://a.example.co.uk", first.origin)
        assertNotEquals(first.origin, second.origin)
        assertEquals("https://example.co.uk", second.schemefulSite(suffixes))
        assertNotEquals(second.schemefulSite(suffixes),
            UrlIdentity.parse("http://a.example.co.uk")?.schemefulSite(suffixes))
    }

    @Test
    fun supportsLocalAddressesAndInternationalHosts() {
        for (address in listOf("localhost", "127.0.0.1", "[2001:db8::1]", "[::ffff:192.0.2.1]")) {
            val identity = requireNotNull(UrlIdentity.parse("http://$address:8000"))
            assertNull(suffixes.registrableDomain(identity.host))
            assertEquals("http://${identity.host}:8000", identity.origin)
        }
        assertEquals(UrlIdentity.parse("https://[2001:db8::1]"), UrlIdentity.parse("https://[2001:db8:0:0:0:0:0:1]"))
        assertEquals(UrlIdentity.parse("https://xn--bcher-kva.example"), UrlIdentity.parse("https://Bücher.example."))
    }

    @Test
    fun rejectsMalformedOrAmbiguousNetworkAddresses() {
        listOf("https://", "https://example.org:", "https://example.org:65536", "https://example.org:0",
            "https://user@example.org", "https://foo..example", "https://exa mple.org", "https://127.00.0.1",
            "file:///tmp/a", "javascript:alert(1)", "https://[fe80::1%25eth0]").forEach {
            assertNull(it, UrlIdentity.parse(it))
        }
    }
}
