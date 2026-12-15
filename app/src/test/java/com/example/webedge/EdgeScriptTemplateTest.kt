package com.example.webedge

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class EdgeScriptTemplateTest {
    @Test
    fun productionAssetMatchesTheLegacyReplacementSequence() {
        val source = sequenceOf(File("src/main/assets"), File("app/src/main/assets"))
            .map { it.resolve("edge_script.js") }.first(File::isFile).readText()
        val metrics = "window.__edgePillX=27.5;window.__summitHomeSide=[2.0,4.0,8.0];"
        val original = source.replace("%INSET%", "25").replace("%MODE%", "1")
            .replace("%BOTTOM%", "88").replace("%SCROLL_BOTTOM%", "110")
            .replace("%COMPACT%", "true").replace("%PILL_METRICS%", metrics)
        assertEquals(original, EdgeScriptTemplate(source).render(25, "1", 88, 110, true, metrics))
    }
}
