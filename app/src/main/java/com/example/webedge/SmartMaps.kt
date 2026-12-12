package com.example.webedge

/** Conservative address recognition; no geocoding, network or device location access. */
internal object SmartMaps {
    private const val LIMIT = 180
    private val spaces = Regex("[ \\u00A0\\u202F]+")
    private val safe = Regex("[\\p{L}\\p{M}0-9 ,.'’/\\-]+")
    private const val NUMBER = "[0-9]{1,6}[A-Za-z]?(?:/[0-9]{1,5}[A-Za-z]?)?"
    private const val WORD = "[\\p{L}\\p{M}][\\p{L}\\p{M}.'’\\-]{0,24}"
    private const val STREET_WORD = "(?:$WORD|[0-9]{1,3}(?:/[0-9]{1,2})?)"
    private val vietnamese = Regex("(?iu)(?:số )?$NUMBER (?:đường|phố) $STREET_WORD(?: $STREET_WORD){0,5}")
    private val vietnameseWithLocality = Regex("(?iu)(?:số )?$NUMBER $WORD(?: $STREET_WORD){0,4}")
    private val english = Regex("(?iu)$NUMBER (?:$STREET_WORD ){1,5}(?:street|st\\.?|road|rd\\.?|avenue|ave\\.?|boulevard|blvd\\.?|lane|ln\\.?|drive|dr\\.?|way|parkway|court|ct\\.?)")
    private val locality = Regex("(?iu)(?:phường|quận|huyện|xã|thị trấn|thành phố|tỉnh|tp\\.?) [\\p{L}\\p{M}0-9][\\p{L}\\p{M}0-9 .\\-]{0,45}")
    private val city = Regex("(?iu)$WORD(?: $WORD){0,4}(?: [0-9]{3,6})?")
    private val taiwan = Regex("(?:[0-9]{3,6} ?)?[\\p{IsHan}]{1,6}[市縣县](?:[\\p{IsHan}]{1,6}[區区鄉乡鎮镇市])?[\\p{IsHan}]{1,12}(?:大道|路|街)(?:[一二三四五六七八九十0-9]{1,3}段)?(?:[0-9]{1,5}巷)?(?:[0-9]{1,5}弄)?[0-9]{1,6}(?:之[0-9]{1,4})?[號号](?:[0-9]{1,3}[樓楼])?")
    private val sentenceMarkers = Regex("(?iu)(?:^| )(?:and|or|with|from|to|please|near|và|hoặc|đến|tới|gần|nằm|ở)(?: |$)")

    fun parse(raw: String): String? {
        if (raw.length !in 1..LIMIT || raw.any { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }) return null
        val text = raw.trim().replace(spaces, " ")
        if (taiwan.matches(text)) return text
        if (!safe.matches(text) || sentenceMarkers.containsMatchIn(text)) return null
        val parts = text.split(',').map { it.trim() }
        if (parts.size > 5 || parts.any { it.isEmpty() }) return null
        val street = parts.first()
        val rest = parts.drop(1)
        // All remaining components must be locality names, not a second street address.
        if (rest.any { !locality.matches(it) && !city.matches(it) }) return null
        if (vietnamese.matches(street) || english.matches(street)) return text
        // Vietnamese addresses often omit “đường”; require an explicit administrative locality.
        if (vietnameseWithLocality.matches(street) && rest.any { locality.matches(it) }) return text
        return null
    }
}
