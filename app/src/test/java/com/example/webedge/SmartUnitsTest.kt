package com.example.webedge

import java.math.BigDecimal
import org.junit.Assert.*
import org.junit.Test

class SmartUnitsTest {
    @Test fun exactConversions() {
        val cases = listOf(
            Triple("1 mi", SmartUnits.Unit.KM, "1.609344"),
            Triple("12 in", SmartUnits.Unit.FT, "1"),
            Triple("1 lb", SmartUnits.Unit.KG, "0.45359237"),
            Triple("30°C", SmartUnits.Unit.F, "86"),
            Triple("-40°F", SmartUnits.Unit.C, "-40"),
            Triple("0 K", SmartUnits.Unit.C, "-273.15"),
            Triple("1,5 L", SmartUnits.Unit.ML, "1500"),
            Triple("1 ha", SmartUnits.Unit.M2, "10000"),
            Triple("1 ft²", SmartUnits.Unit.M2, "0.09290304"),
            Triple("1 GB", SmartUnits.Unit.MB, "1000"),
            Triple("1 GiB", SmartUnits.Unit.MIB, "1024")
        )
        for ((text, target, expected) in cases) {
            val quantity = SmartUnits.parse(text)!!
            assertEquals(text, 0, SmartUnits.convert(quantity, target)!!.compareTo(BigDecimal(expected)))
            assertFalse(text, SmartActionDetector.canIdentify(text))
        }
    }
    @Test fun boundedAndUnambiguous() {
        for (text in listOf("100 TWD", "10 m 20 cm", "1,000 m", "1.000 m", "10 Mb", "2 m/s", "-1 kg", "-274°C", "-460°F", "-1 K", "12", "1e5 m", "1 gallon", "a".repeat(501))) {
            assertNull(text, SmartUnits.parse(text))
        }
        assertTrue(SmartActionDetector.isCurrency("100 TWD"))
        assertTrue(SmartActionDetector.canIdentify("Good morning"))
        assertNull(SmartUnits.convert(SmartUnits.parse("1 m")!!, SmartUnits.Unit.KG))
        for (unit in SmartUnits.Unit.entries) {
            assertTrue(SmartUnits.defaultTarget(unit) in SmartUnits.targets(unit))
            assertTrue(SmartUnits.targets(unit).all { it.family == unit.family && it != unit })
        }
    }
}
