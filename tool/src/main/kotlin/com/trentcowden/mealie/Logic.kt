package com.trentcowden.mealie

import com.trentcowden.mealie.api.PlanEntry
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** One day of the plan view. [entries] is empty on a day with nothing planned. */
data class PlanDay(val date: LocalDate, val entries: List<PlanEntry>)

/**
 * Lays [entries] out as [days] consecutive days from [start]. Entries outside that window,
 * or with a date that doesn't parse, are dropped. Days keep their order and entries keep
 * the server's order within a day.
 */
fun groupByDay(start: LocalDate, days: Int, entries: List<PlanEntry>): List<PlanDay> {
    val byDate = entries.groupBy { entry -> entry.date.toLocalDateOrNull() }
    return (0 until days).map { offset ->
        val date = start.plusDays(offset.toLong())
        PlanDay(date, byDate[date].orEmpty())
    }
}

/**
 * The line shown for a plan entry: the recipe name, or the free text ("Leftovers") when it
 * isn't a recipe. Anything but a dinner gets its meal type in front: "Lunch: Tacos".
 */
fun entryLabel(entry: PlanEntry): String {
    val name = entry.recipe?.name?.takeIf { it.isNotBlank() }
        ?: entry.title.takeIf { it.isNotBlank() }
        ?: entry.text.takeIf { it.isNotBlank() }
        ?: "(untitled)"
    val type = entry.entryType.trim()
    return if (type.isEmpty() || type.equals("dinner", ignoreCase = true)) {
        name
    } else {
        "${type.replaceFirstChar { it.uppercaseChar() }}: $name"
    }
}

/** The Sunday on or before [date]: weeks run Sunday to Saturday. */
fun startOfWeek(date: LocalDate): LocalDate =
    date.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))

/** Days a recipe can be planned for: [today] to the Saturday of next week. */
fun plannableDays(today: LocalDate): List<LocalDate> {
    val last = startOfWeek(today).plusDays(13)
    return generateSequence(today) { it.plusDays(1) }.takeWhile { !it.isAfter(last) }.toList()
}

/** "Wed Dec 9" */
fun dayLabel(date: LocalDate): String = date.format(DAY_FORMAT)

/** "Dec 9 – 15" within a month, "Dec 28 – Jan 3" across one. */
fun weekRangeLabel(start: LocalDate, end: LocalDate): String {
    val startText = start.format(MONTH_DAY)
    val endText = if (start.month == end.month && start.year == end.year) {
        end.dayOfMonth.toString()
    } else {
        end.format(MONTH_DAY)
    }
    return "$startText – $endText"
}

/** Null for anything that isn't a yyyy-MM-dd date. */
fun String.toLocalDateOrNull(): LocalDate? = runCatching { LocalDate.parse(this) }.getOrNull()

private val DAY_FORMAT = DateTimeFormatter.ofPattern("EEE MMM d", Locale.US)
private val MONTH_DAY = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/**
 * Items whose [name] contains every word of [query] (ignoring case, in any order), in the order
 * given. A blank query keeps them all.
 */
fun <T> filterByName(items: List<T>, query: String, name: (T) -> String): List<T> {
    val words = query.split(' ').filter { it.isNotEmpty() }
    if (words.isEmpty()) return items
    return items.filter { item -> words.all { name(item).contains(it, ignoreCase = true) } }
}

/** "Updated just now" / "Updated 5 min ago" / "Updated 2 h ago", or null if it hasn't updated yet. */
fun updatedLabel(lastMillis: Long?, nowMillis: Long): String? {
    if (lastMillis == null) return null
    val minutes = (nowMillis - lastMillis).coerceAtLeast(0) / 60_000
    return when {
        minutes < 1 -> "Updated just now"
        minutes < 60 -> "Updated $minutes min ago"
        else -> "Updated ${minutes / 60} h ago"
    }
}
