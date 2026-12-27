package com.example.webedge

import java.io.File
import java.lang.reflect.Modifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MenuTabsNoWarpTest {
    private val milestones = listOf(0f, 0.22f, 0.50f, 0.72f, 0.88f, 0.98f, 1f)
    private val interiorMilestones = listOf(0.22f, 0.50f, 0.72f, 0.88f, 0.98f)
    private val sequences = listOf(
        milestones,
        milestones.reversed(),
        listOf(0f, 0.22f, 0.50f, 0.72f, 0.50f, 0.22f, 0f),
        listOf(0f, 0.50f, 0.22f, 0.72f, 0.98f, 1f),
    )

    private fun evalFrame(
        width: Float,
        height: Float,
        offset: LiquidGeometry.Offset,
        progress: Float,
        allowSoftDeformation: Boolean,
        globalSoftMorph: Boolean = OpticalRenderConfig.SOFT_MORPH,
    ): LiquidGeometry.Frame =
        LiquidMotionEngine.frameFor(
            width = width,
            height = height,
            sourceWidth = 102f,
            sourceHeight = 102f,
            sourceX = width * 0.25f,
            sourceY = height * 0.42f,
            offset = offset,
            pop = 0.85f,
            progress = progress,
            growth = Constants.MENU_POP_SCALE,
            radius = 0f,
            capsule = false,
            originRadius = 51f,
            allowSoftDeformation = allowSoftDeformation,
            globalSoftMorph = globalSoftMorph,
        )

    @Test
    fun menuTabsNoWarpMatchesGeometryExactlyAcrossForwardReverseAndReversal() {
        assertTrue(OpticalRenderConfig.SOFT_MORPH)
        val viewports = listOf(1080f to 2400f, 2400f to 1080f)
        val offsets = listOf(
            LiquidGeometry.Offset(40f, -30f),
            LiquidGeometry.Offset(-32f, -48f),
            LiquidGeometry.Offset(0f, -64f),
        )
        for ((w, h) in viewports) {
            for (offset in offsets) {
                for (seq in sequences) {
                    for (p in seq) {
                        val a = evalFrame(w, h, offset, p, allowSoftDeformation = true)
                        val b = evalFrame(w, h, offset, p, allowSoftDeformation = false)

                        assertEquals("x mismatch at w=$w h=$h off=$offset p=$p", a.x, b.x, 0f)
                        assertEquals("y mismatch at w=$w h=$h off=$offset p=$p", a.y, b.y, 0f)
                        assertEquals("left mismatch at p=$p", a.contour.left, b.contour.left, 0f)
                        assertEquals("top mismatch at p=$p", a.contour.top, b.contour.top, 0f)
                        assertEquals("right mismatch at p=$p", a.contour.right, b.contour.right, 0f)
                        assertEquals("bottom mismatch at p=$p", a.contour.bottom, b.contour.bottom, 0f)
                        assertEquals("radius mismatch at p=$p", a.contour.radius, b.contour.radius, 0f)

                        assertEquals("B warpX must be 0 at p=$p", 0f, b.contour.warpX, 0f)
                        assertEquals("B warpY must be 0 at p=$p", 0f, b.contour.warpY, 0f)
                        assertFalse("B must not be warped at p=$p", b.contour.isWarped)

                        if (p in interiorMilestones) {
                            assertTrue(
                                "A must remain warped for valid offset=$offset at p=$p",
                                a.contour.isWarped,
                            )
                        } else {
                            assertFalse("A must not be warped at endpoint p=$p", a.contour.isWarped)
                            assertEquals(0f, a.contour.warpX, 0f)
                            assertEquals(0f, a.contour.warpY, 0f)
                        }
                    }
                }
                val midB = evalFrame(w, h, offset, 0.50f, allowSoftDeformation = false).contour
                val minSide = minOf(midB.right - midB.left, midB.bottom - midB.top)
                assertTrue(
                    "Symmetric large pill radius must remain at p=0.50",
                    midB.radius >= minSide * 0.48f,
                )
            }
        }
    }

    @Test
    fun zeroOffsetProducesNoWarpForBothAAndB() {
        val zero = LiquidGeometry.Offset(0f, 0f)
        for (seq in listOf(milestones, milestones.reversed())) {
            for (p in seq) {
                val a = evalFrame(1080f, 2400f, zero, p, allowSoftDeformation = true)
                val b = evalFrame(1080f, 2400f, zero, p, allowSoftDeformation = false)
                assertEquals(a, b)
                assertEquals(0f, a.contour.warpX, 0f)
                assertEquals(0f, a.contour.warpY, 0f)
                assertFalse(a.contour.isWarped)
            }
        }
    }

    @Test
    fun resolveSoftDeformationRequiresBothGlobalAndSessionFlags() {
        assertTrue(OpticalRenderConfig.SOFT_MORPH)
        assertTrue(LiquidMotionEngine.resolveSoftDeformation(true, true))
        assertFalse(LiquidMotionEngine.resolveSoftDeformation(false, true))
        assertFalse(LiquidMotionEngine.resolveSoftDeformation(true, false))
        assertFalse(LiquidMotionEngine.resolveSoftDeformation(false, false))

        val offset = LiquidGeometry.Offset(40f, -30f)
        val disabledGlobally = evalFrame(
            1080f,
            2400f,
            offset,
            0.50f,
            allowSoftDeformation = true,
            globalSoftMorph = false,
        )
        assertFalse(disabledGlobally.contour.isWarped)
        assertEquals(0f, disabledGlobally.contour.warpX, 0f)
        assertEquals(0f, disabledGlobally.contour.warpY, 0f)
    }

    @Test
    fun compiledEngineSignatureAndSessionImmutabilityPreserveDefaultsAndIsolation() {
        val engineClass = LiquidMotionEngine::class.java
        val openMethod = engineClass.declaredMethods.firstOrNull { it.name == "open" }
        assertNotNull("LiquidMotionEngine.open must exist", openMethod)
        assertEquals(
            "allowSoftDeformation must be the trailing boolean parameter",
            Boolean::class.javaPrimitiveType,
            openMethod!!.parameterTypes.last(),
        )
        val openDefault = engineClass.declaredMethods.firstOrNull { it.name == "open\$default" }
        assertNotNull("open\$default must exist for Kotlin caller compatibility", openDefault)

        val engineGlobalField = engineClass.declaredFields.firstOrNull { it.name == "allowSoftDeformation" }
        assertNull("LiquidMotionEngine must not store allowSoftDeformation globally", engineGlobalField)

        val sessionClass = Class.forName("com.example.webedge.LiquidMotionEngine\$Session")
        val sessionField = sessionClass.getDeclaredField("allowSoftDeformation")
        assertEquals(Boolean::class.javaPrimitiveType, sessionField.type)
        assertTrue("Session.allowSoftDeformation must be final", Modifier.isFinal(sessionField.modifiers))
        assertTrue("Session.allowSoftDeformation must be private", Modifier.isPrivate(sessionField.modifiers))
        assertNull(
            "Session must not expose a mutator for allowSoftDeformation",
            sessionClass.declaredMethods.firstOrNull { it.name == "setAllowSoftDeformation" },
        )
    }

    private fun sourceDir(): File =
        sequenceOf(
            File("src/main/java/com/example/webedge"),
            File("app/src/main/java/com/example/webedge"),
        ).first(File::isDirectory)

    private fun extractCallArgs(source: String, needle: String): List<String> {
        val calls = mutableListOf<String>()
        var idx = 0
        while (true) {
            val found = source.indexOf(needle, idx)
            if (found < 0) break
            val openParen = found + needle.length - 1
            var depth = 0
            var end = openParen
            while (end < source.length) {
                when (source[end]) {
                    '(' -> depth++
                    ')' -> {
                        depth--
                        if (depth == 0) break
                    }
                }
                end++
            }
            assertTrue("Unbalanced parentheses after $needle at $found", depth == 0)
            calls.add(source.substring(openParen + 1, end))
            idx = end + 1
        }
        return calls
    }

    @Test
    fun onlyMenuTabsMainSheetDisablesSoftDeformationAcrossAllCallSites() {
        val dir = sourceDir()
        val expectedCounts = mapOf(
            "AnchoredChoiceMenu.kt" to 1,
            "ContextMenuController.kt" to 1,
            "EntryListSheet.kt" to 1,
            "FindBarController.kt" to 1,
            "MenuController.kt" to 2,
            "OrbMenuController.kt" to 1,
            "OverlayBrowserActivity.kt" to 1,
            "ReaderModeController.kt" to 2,
            "TabSwitcherController.kt" to 3,
            "ToolbarController.kt" to 2,
        )

        val actualCounts = linkedMapOf<String, Int>()
        val disabledCalls = mutableListOf<String>()
        val files = dir.listFiles { f -> f.isFile && f.extension == "kt" }!!.sortedBy { it.name }
        for (file in files) {
            val text = file.readText()
            val calls = extractCallArgs(text, "LiquidMotionEngine.open(")
            if (calls.isNotEmpty()) {
                actualCounts[file.name] = calls.size
                for ((i, args) in calls.withIndex()) {
                    if (args.contains("allowSoftDeformation")) {
                        disabledCalls.add("${file.name}#$i:$args")
                    }
                }
            }
        }
        assertEquals("Unexpected set/count of LiquidMotionEngine.open call sites", expectedCounts, actualCounts)
        assertEquals("Exactly one caller may pass allowSoftDeformation", 1, disabledCalls.size)

        val onlyCall = disabledCalls.single()
        assertTrue(onlyCall.startsWith("TabSwitcherController.kt#2:"))
        assertTrue(onlyCall.contains("proportionalContentViews = { listOf(cardsTarget, root) }"))
        assertTrue(Regex("""allowSoftDeformation\s*=\s*false\b""").containsMatchIn(onlyCall))
        assertFalse(Regex("""allowSoftDeformation\s*=[^,\n)]*isPrivateMode""").containsMatchIn(onlyCall))
        assertFalse(Regex("""allowSoftDeformation\s*=[^,\n)]*canPop""").containsMatchIn(onlyCall))

        val tscCalls = extractCallArgs(File(dir, "TabSwitcherController.kt").readText(), "LiquidMotionEngine.open(")
        assertEquals(3, tscCalls.size)
        // Group menu (index 0) and selection popup (index 1) must keep default true.
        assertTrue(tscCalls[0].contains("groupPill"))
        assertFalse(tscCalls[0].contains("allowSoftDeformation"))
        assertTrue(tscCalls[1].contains("anchor"))
        assertFalse(tscCalls[1].contains("allowSoftDeformation"))

        // Internal LiquidMotionEngine.enter call must also omit allowSoftDeformation (keep default true).
        val lmeText = File(dir, "LiquidMotionEngine.kt").readText()
        val internalOpenCalls = extractCallArgs(lmeText, "!open(")
        assertEquals(1, internalOpenCalls.size)
        assertFalse(internalOpenCalls.single().contains("allowSoftDeformation"))

        // Verify draw(s) wires s.allowSoftDeformation through frameFor and never infers from heuristics.
        assertTrue(lmeText.contains("s.allowSoftDeformation,"))
        assertFalse(Regex("""resolveSoftDeformation\([^)]*fillContent""").containsMatchIn(lmeText))
        assertFalse(Regex("""allowSoftDeformation\s*=\s*[^)]*Preset\.MENU""").containsMatchIn(lmeText))
        assertFalse(Regex("""allowSoftDeformation\s*=\s*[^)]*fillContent""").containsMatchIn(lmeText))
        assertTrue(lmeText.contains("sessions[view]?.let {\r\n            return expandFromSource") ||
            lmeText.contains("sessions[view]?.let {\n            return expandFromSource"))
    }
}
