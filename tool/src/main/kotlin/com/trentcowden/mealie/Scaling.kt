package com.trentcowden.mealie

import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.floor

/** The amounts a recipe can be scaled to, as shown in the menu. */
val RECIPE_SCALES: List<Double> = listOf(0.5, 1.0, 1.5, 2.0, 3.0, 4.0)

/** "½×", "2×" */
fun scaleLabel(scale: Double): String = when (scale) {
    0.5 -> "½×"
    1.5 -> "1½×"
    else -> "${BigDecimal(scale.toString()).stripTrailingZeros().toPlainString()}×"
}

/**
 * An ingredient line with its amount multiplied by [scale]: "1 ¹/₂ cups flour" at 2 becomes
 * "3 cups flour". Works on the text, because many recipes only have text.
 *
 * - A line that doesn't start with an amount ("Salt to taste") is returned as is, and so is one
 *   that starts with a size ("2-inch piece of ginger").
 * - After a measure such as cups, the same amount repeated in brackets is scaled too:
 *   "2 cups (250 g)". After anything else it's left alone, because it's probably the size of
 *   each one: "2 cans (14 oz)".
 */
fun scaleIngredient(text: String, scale: Double): String {
    if (scale == 1.0) return text
    val start = LEADING_AMOUNT.find(text) ?: return text
    val (about, amount) = start.destructured
    val rest = text.substring(start.range.last + 1)
    if (NOT_AN_AMOUNT.containsMatchIn(rest)) return text

    val unit = FIRST_WORD.find(rest)
    val word = unit?.groupValues?.get(2).orEmpty()
    val metric = word.lowercase() in METRIC
    val scaled = scaleAmount(amount, scale, metric) ?: return text
    if (unit == null) return about + scaled.text + rest

    var tail = rest.substring(unit.range.last + 1)
    if (word.lowercase() in MEASURES) {
        // "4 cups plus 3 tablespoons", "2 kilograms / 4 lb"
        val more = MORE.find(tail)?.value.orEmpty()
        tail = scaleMeasures(more, scale) + BRACKETS.replace(tail.substring(more.length)) { bracket ->
            if (EACH.containsMatchIn(bracket.value)) bracket.value else scaleMeasures(bracket.value, scale)
        }
    }
    return about + scaled.text + unit.groupValues[1] + pluralize(word, scaled.value) + tail
}

/** Scales every amount in [text] that has a measure after it: "(1 stick; 115g)". */
private fun scaleMeasures(text: String, scale: Double): String = MEASURED.replace(text) { match ->
    val (number, gap, measure) = match.destructured
    val scaled = scaleAmount(number, scale, measure.lowercase() in METRIC)
    if (scaled == null) match.value else scaled.text + gap + pluralize(measure, scaled.value)
}

/** [value] is the larger end when [text] is a range. */
private class ScaledAmount(val text: String, val value: Double)

private fun scaleAmount(raw: String, scale: Double, metric: Boolean): ScaledAmount? {
    val range = RANGE.matchEntire(raw)
    if (range != null) {
        val (from, separator, to) = range.destructured
        val low = scaleAmount(from, scale, metric) ?: return null
        val high = scaleAmount(to, scale, metric) ?: return null
        return ScaledAmount(low.text + separator + high.text, high.value)
    }
    val value = (parseAmount(raw) ?: return null) * scale
    return ScaledAmount(formatAmount(value, decimal = metric || DECIMAL.containsMatchIn(raw)), value)
}

/** "1 ¹/₂", "1 1/2", "1½", "1 /2", "0.5" and "1,000". */
private fun parseAmount(raw: String): Double? {
    val plain = buildString {
        raw.forEach { char ->
            val fraction = VULGAR[char]
            if (fraction != null) append(' ').append(fraction) else append(SMALL_DIGITS[char] ?: char)
        }
    }.replace('⁄', '/').replace(Regex("""\s*/\s*"""), "/").trim()
    var total = 0.0
    plain.split(Regex("""\s+""")).forEach { part ->
        val pieces = part.split("/")
        total += if (pieces.size == 2) {
            val bottom = pieces[1].toDoubleOrNull()?.takeIf { it > 0 } ?: return null
            (pieces[0].toDoubleOrNull() ?: return null) / bottom
        } else {
            val number = if (THOUSANDS.matches(part)) part.replace(",", "") else part.replace(',', '.')
            number.toDoubleOrNull() ?: return null
        }
    }
    return total.takeIf { it > 0 }
}

/** Kitchen fractions the way Mealie writes them ("1 ¹/₂"), or a decimal where nobody uses fractions. */
private fun formatAmount(value: Double, decimal: Boolean): String {
    val whole = floor(value + 0.01)
    if (abs(value - whole) < 0.01) return BigDecimal(whole).toPlainString()
    if (!decimal) {
        val part = value - floor(value)
        for (bottom in FRACTION_BOTTOMS) {
            val top = Math.round(part * bottom).toInt()
            if (top in 1 until bottom && abs(part - top.toDouble() / bottom) < 0.01) {
                val fraction = "${small(top, SUPERSCRIPT)}/${small(bottom, SUBSCRIPT)}"
                return if (value < 1) fraction else "${floor(value).toLong()} $fraction"
            }
        }
    }
    val places = if (value >= 20) 0 else if (value >= 1) 1 else 2
    return BigDecimal(value).setScale(places, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

private fun small(number: Int, digits: String): String = number.toString().map { digits[it - '0'] }.joinToString("")

/** "cup" or "cups" to suit [amount]. Words that aren't known units are left alone. */
private fun pluralize(word: String, amount: Double): String {
    val one = if (amount <= 1.001) PLURALS[word.lowercase()] else null
    val many = if (amount > 1.001) SINGULARS[word.lowercase()] else null
    val changed = one ?: many ?: return word
    return if (word.first().isUpperCase()) changed.replaceFirstChar { it.uppercaseChar() } else changed
}

private const val SUPERSCRIPT = "⁰¹²³⁴⁵⁶⁷⁸⁹"
private const val SUBSCRIPT = "₀₁₂₃₄₅₆₇₈₉"
private val SMALL_DIGITS: Map<Char, Char> =
    (SUPERSCRIPT.mapIndexed { i, c -> c to '0' + i } + SUBSCRIPT.mapIndexed { i, c -> c to '0' + i }).toMap()
private val VULGAR = mapOf(
    '½' to "1/2", '⅓' to "1/3", '⅔' to "2/3", '¼' to "1/4", '¾' to "3/4", '⅙' to "1/6", '⅚' to "5/6",
    '⅛' to "1/8", '⅜' to "3/8", '⅝' to "5/8", '⅞' to "7/8",
)
private val FRACTION_BOTTOMS = listOf(2, 3, 4, 6, 8, 16)

private const val D = "[0-9⁰¹²³⁴⁵⁶⁷⁸⁹₀-₉]"
private const val V = "[½⅓⅔¼¾⅙⅚⅛⅜⅝⅞]"

/** A mixed number, a fraction, or a plain number, tried in that order. */
private const val NUMBER = """(?:[0-9]+\s+$D+\s*[/⁄]\s*$D+|$D+\s*[/⁄]\s*$D+|[0-9]+\s?$V|$V|[0-9]+(?:[.,][0-9]+)?)"""
private const val AMOUNT = """$NUMBER(?:\s*(?:-|–|to(?=\s))\s*$NUMBER)?"""

private val LEADING_AMOUNT = Regex("""^(\s*(?:(?i:about|approx\.?|approximately|around)\s+)?)($AMOUNT)""")
private val RANGE = Regex("""(\s*$NUMBER)(\s*(?:-|–|to(?=\s))\s*)($NUMBER)""")
private val DECIMAL = Regex("""[0-9][.,][0-9]""")
private val THOUSANDS = Regex("""[0-9]{1,3},[0-9]{3}""")

/** What follows a number that's a size or a percentage: 2-inch, 1", 2%. */
private val NOT_AN_AMOUNT = Regex("""^(?:\s*[-–]\s*\p{L}|\s*["”″%])""")
private val FIRST_WORD = Regex("""^(\s*(?:(?i:scant|heaping|heaped|packed|level|rounded|generous)\s+)?)(\p{L}+)""")
private val BRACKETS = Regex("""\([^()]*\)""")
private val EACH = Regex("""(?i)\b(?:each|per)\b""")

private val UNITS = mapOf(
    "cup" to "cups", "tablespoon" to "tablespoons", "teaspoon" to "teaspoons", "pint" to "pints", "quart" to "quarts",
    "gallon" to "gallons", "ounce" to "ounces", "pound" to "pounds", "gram" to "grams", "kilogram" to "kilograms",
    "milliliter" to "milliliters", "millilitre" to "millilitres", "liter" to "liters", "litre" to "litres",
    "stick" to "sticks", "lb" to "lbs",
)
private val COUNTED = mapOf(
    "clove" to "cloves", "egg" to "eggs", "can" to "cans", "slice" to "slices", "piece" to "pieces", "sprig" to "sprigs",
    "stalk" to "stalks", "rib" to "ribs", "package" to "packages", "bag" to "bags", "jar" to "jars", "bulb" to "bulbs",
    "onion" to "onions", "carrot" to "carrots", "lemon" to "lemons", "lime" to "limes", "shallot" to "shallots",
    "avocado" to "avocados", "apple" to "apples", "bunch" to "bunches", "pinch" to "pinches", "leaf" to "leaves",
)
private val SINGULARS = UNITS + COUNTED
private val PLURALS = SINGULARS.entries.associate { (one, many) -> many to one }
private val METRIC = setOf(
    "g", "kg", "ml", "l", "gram", "grams", "kilogram", "kilograms", "milliliter", "milliliters", "millilitre",
    "millilitres", "liter", "liters", "litre", "litres",
)
private val MEASURES = UNITS.keys + UNITS.values + METRIC + setOf("tbsp", "tbsps", "tsp", "tsps", "oz")
private val MEASURE = MEASURES.sortedByDescending { it.length }.joinToString("|", "(?i:", ")\\b")
private val MEASURED = Regex("""(?<![\p{L}0-9.,])($AMOUNT)(\s*)($MEASURE)""")
private val MORE = Regex("""^(?:\s*(?:plus|and|or|\+|/)\s*$AMOUNT\s*$MEASURE)+""")
