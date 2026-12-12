package com.example.webedge

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode

/** Explicit, single-quantity conversions. No network, state, or device dependencies. */
internal object SmartUnits {
    enum class Family { LENGTH, MASS, TEMPERATURE, VOLUME, AREA, DATA }
    enum class Unit(val symbol: String, val family: Family, val factor: String, vararg val aliases: String) {
        MM("mm", Family.LENGTH, "0.001"), CM("cm", Family.LENGTH, "0.01"),
        M("m", Family.LENGTH, "1"), KM("km", Family.LENGTH, "1000"),
        IN("in", Family.LENGTH, "0.0254", "inch", "inches"), FT("ft", Family.LENGTH, "0.3048", "foot", "feet"),
        YD("yd", Family.LENGTH, "0.9144", "yard", "yards"), MI("mi", Family.LENGTH, "1609.344", "mile", "miles"),
        MG("mg", Family.MASS, "0.000001"), G("g", Family.MASS, "0.001"), KG("kg", Family.MASS, "1"),
        LB("lb", Family.MASS, "0.45359237", "lbs", "pound", "pounds"), OZ("oz", Family.MASS, "0.028349523125"),
        C("°C", Family.TEMPERATURE, "1", "℃"), F("°F", Family.TEMPERATURE, "1", "℉"), K("K", Family.TEMPERATURE, "1"),
        ML("mL", Family.VOLUME, "0.001", "ml"), L("L", Family.VOLUME, "1", "l", "liter", "liters", "litre", "litres"),
        CM2("cm²", Family.AREA, "0.0001", "cm2", "cm^2"), M2("m²", Family.AREA, "1", "m2", "m^2"),
        KM2("km²", Family.AREA, "1000000", "km2", "km^2"), HA("ha", Family.AREA, "10000"),
        FT2("ft²", Family.AREA, "0.09290304", "ft2", "ft^2"),
        B("B", Family.DATA, "1"), KB("KB", Family.DATA, "1000", "kB"), MB("MB", Family.DATA, "1000000"),
        GB("GB", Family.DATA, "1000000000"), TB("TB", Family.DATA, "1000000000000"),
        KIB("KiB", Family.DATA, "1024"), MIB("MiB", Family.DATA, "1048576"),
        GIB("GiB", Family.DATA, "1073741824"), TIB("TiB", Family.DATA, "1099511627776");
        val multiplier = BigDecimal(factor)
    }
    data class Quantity(val amount: BigDecimal, val unit: Unit)
    private val mc = MathContext(32, RoundingMode.HALF_UP)
    private val units = Unit.entries.flatMap { unit -> (listOf(unit.symbol) + unit.aliases).map { it to unit } }.toMap()
    private val pattern = Regex("([+\\-−]?[0-9]{1,12}(?:[.,][0-9]{1,8})?)[ \\u00a0\\u202f]*(${units.keys.sortedByDescending { it.length }.joinToString("|") { Regex.escape(it) }})")

    fun parse(raw: String): Quantity? {
        if (raw.length > 500) return null
        val match = pattern.matchEntire(raw.trim()) ?: return null
        val number = match.groupValues[1].replace('−', '-')
        // Do not silently interpret an ambiguous thousands/decimal separator.
        val parts = number.removePrefix("+").removePrefix("-").split('.', ',')
        if (parts.size == 2 && parts[0].length <= 3 && parts[0].toIntOrNull() != 0 && parts[1].length == 3) return null
        val amount = number.replace(',', '.').toBigDecimalOrNull() ?: return null
        val unit = units[match.groupValues[2]] ?: return null
        if (unit.family == Family.TEMPERATURE) {
            if (amount < when (unit) { Unit.C -> BigDecimal("-273.15"); Unit.F -> BigDecimal("-459.67"); else -> BigDecimal.ZERO }) return null
        } else if (amount.signum() < 0) return null
        return Quantity(amount, unit)
    }
    fun targets(unit: Unit): List<Unit> = Unit.entries.filter { it.family == unit.family && it != unit }
    fun defaultTarget(unit: Unit): Unit = when (unit) {
        Unit.MM, Unit.CM -> Unit.IN; Unit.M -> Unit.FT; Unit.KM -> Unit.MI
        Unit.IN -> Unit.CM; Unit.FT, Unit.YD -> Unit.M; Unit.MI -> Unit.KM
        Unit.MG -> Unit.G; Unit.G -> Unit.KG; Unit.KG -> Unit.LB; Unit.LB -> Unit.KG; Unit.OZ -> Unit.G
        Unit.C -> Unit.F; Unit.F, Unit.K -> Unit.C; Unit.ML -> Unit.L; Unit.L -> Unit.ML
        Unit.CM2, Unit.KM2, Unit.FT2, Unit.HA -> Unit.M2; Unit.M2 -> Unit.FT2
        Unit.B -> Unit.KB; Unit.KB -> Unit.MB; Unit.MB -> Unit.GB; Unit.GB -> Unit.MB; Unit.TB -> Unit.GB
        Unit.KIB -> Unit.MIB; Unit.MIB -> Unit.GIB; Unit.GIB -> Unit.MIB; Unit.TIB -> Unit.GIB
    }
    fun convert(q: Quantity, target: Unit): BigDecimal? {
        if (q.unit.family != target.family) return null
        if (q.unit == target) return q.amount
        if (q.unit.family != Family.TEMPERATURE) return q.amount.multiply(q.unit.multiplier).divide(target.multiplier, mc)
        val c = when (q.unit) {
            Unit.C -> q.amount; Unit.F -> q.amount.subtract(BigDecimal("32")).multiply(BigDecimal("5")).divide(BigDecimal("9"), mc)
            else -> q.amount.subtract(BigDecimal("273.15"))
        }
        return when (target) {
            Unit.C -> c; Unit.F -> c.multiply(BigDecimal("9")).divide(BigDecimal("5"), mc).add(BigDecimal("32"))
            else -> c.add(BigDecimal("273.15"))
        }
    }
    fun rounded(value: BigDecimal): BigDecimal = value.round(MathContext(12, RoundingMode.HALF_UP)).stripTrailingZeros()
}
