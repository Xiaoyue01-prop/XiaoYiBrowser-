package com.example.webedge

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class PrivacyTrialTest {
    private val rules by lazy {
        val file = sequenceOf(File("src"), File("app/src"))
            .map { it.resolve("privacyTrial/assets/easyprivacy.txt") }.first { it.isFile }
        PrivacyEngine(file.inputStream())
    }

    @Test fun defaultOff() {
        assertTrue(PrivacyTrial.AVAILABLE)
        assertEquals(0, PrivacyTrial.mode)
    }

    @Test fun scopedDecisions() {
        val blocked = "https://www.facebook.com/tr/?id=lab"
        val block = PrivacyEngine.Verdict.BLOCK
        assertEquals(block, rules.evaluate("news.example.org","example.org",blocked,null))
        assertEquals(PrivacyEngine.Verdict.SAME_SITE, rules.evaluate("m.facebook.com","facebook.com",blocked,null))
        assertEquals(PrivacyEngine.Verdict.NO_CONTEXT, rules.evaluate(null,"example.org",blocked,null))
        assertEquals(PrivacyEngine.Verdict.NO_CONTEXT, rules.evaluate("example.net","example.org",blocked,null))
        assertNotEquals(block, rules.evaluate("example.org","example.org","https://www.facebook.com/travel",null))
        assertNotEquals(block, rules.evaluate("example.org","example.org","http://www.facebook.com/tr/",null))
    }
}
