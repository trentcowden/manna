package com.trentcowden.mealie

import com.trentcowden.mealie.api.Page
import com.trentcowden.mealie.api.PlanEntry
import com.trentcowden.mealie.api.PlanRecipe
import com.trentcowden.mealie.api.Recipe
import kotlinx.serialization.json.Json
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class LogicTest {
    private fun dinner(date: String, name: String) =
        PlanEntry(date = date, entryType = "dinner", recipe = PlanRecipe(name = name, slug = name.lowercase()))

    @Test
    fun groupsEntriesIntoConsecutiveDaysAndDropsOutOfWindow() {
        val start = LocalDate.of(2026, 12, 8)
        val entries = listOf(
            dinner("2026-12-08", "Split Pea Soup"),
            dinner("2026-12-09", "Creamy White Chicken Chili"),
            dinner("2026-12-09", "Second Thing"),
            dinner("2026-12-20", "Out of window"),
            dinner("not a date", "Broken"),
        )

        val days = groupByDay(start, 3, entries)

        assertEquals(listOf(LocalDate.of(2026, 12, 8), LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 10)), days.map { it.date })
        assertEquals(listOf("Split Pea Soup"), days[0].entries.map { it.recipe?.name })
        assertEquals(listOf("Creamy White Chicken Chili", "Second Thing"), days[1].entries.map { it.recipe?.name })
        assertEquals(emptyList(), days[2].entries)
    }

    @Test
    fun dinnerIsPlainAndOtherMealsGetAPrefix() {
        assertEquals("Tacos", entryLabel(dinner("2026-12-09", "Tacos")))
        assertEquals("Lunch: Tacos", entryLabel(PlanEntry(date = "2026-12-09", entryType = "lunch", recipe = PlanRecipe(name = "Tacos"))))
        assertEquals("Leftovers", entryLabel(PlanEntry(date = "2026-12-09", entryType = "dinner", title = "Leftovers")))
        assertEquals("Side: Rice", entryLabel(PlanEntry(date = "2026-12-09", entryType = "side", text = "Rice")))
        assertEquals("(untitled)", entryLabel(PlanEntry(date = "2026-12-09")))
    }


    @Test
    fun weekRangeLabelHandlesMonthBoundaries() {
        assertEquals("Dec 9 – 15", weekRangeLabel(LocalDate.of(2026, 12, 9), LocalDate.of(2026, 12, 15)))
        assertEquals("Dec 28 – Jan 3", weekRangeLabel(LocalDate.of(2026, 12, 28), LocalDate.of(2027, 1, 3)))
    }

    @Test
    fun weeksStartOnSunday() {
        assertEquals(LocalDate.of(2026, 12, 6), startOfWeek(LocalDate.of(2026, 12, 9)))   // Wed
        assertEquals(LocalDate.of(2026, 12, 6), startOfWeek(LocalDate.of(2026, 12, 6)))   // Sun
        assertEquals(LocalDate.of(2026, 11, 29), startOfWeek(LocalDate.of(2026, 12, 5)))  // Sat
    }

    @Test
    fun dayLabelReadsLikeACalendar() {
        assertEquals("Wed Dec 9", dayLabel(LocalDate.of(2026, 12, 9)))
    }

    @Test
    fun normalizesServerAddresses() {
        assertEquals("http://192.168.1.5:9925", com.trentcowden.mealie.api.MealieClient.normalizeServerUrl(" 192.168.1.5:9925/ "))
        assertEquals("https://mealie.example.com", com.trentcowden.mealie.api.MealieClient.normalizeServerUrl("https://mealie.example.com/"))
    }

    @Test
    fun parsesMealPlanResponseFromTheServer() {
        // Trimmed from a real Mealie 3.x response: unknown fields must be ignored.
        val json = """
            {"page":1,"per_page":50,"total":1,"total_pages":1,"items":[
              {"date":"2026-12-01","endDate":null,"entryType":"dinner","title":"","text":"",
               "recipeId":"4f42","recipeScale":1.0,"id":19,"position":0,
               "recipe":{"id":"4f42","name":"Murgh Makhani (Indian Butter Chicken)",
                         "slug":"murgh-makhani-indian-butter-chicken","image":"O8uf","recipeServings":4.0}}]}
        """.trimIndent()

        val page = parser().decodeFromString<Page<PlanEntry>>(json)

        assertEquals(1, page.totalPages)
        val entry = page.items.single()
        assertEquals("2026-12-01", entry.date)
        assertEquals("Murgh Makhani (Indian Butter Chicken)", entryLabel(entry))
        assertEquals("murgh-makhani-indian-butter-chicken", entry.recipe?.slug)
    }

    @Test
    fun parsesRecipeIngredientsAndSteps() {
        val json = """
            {"id":"f25d","name":"Broccoli Salad","slug":"broccoli-salad","description":"",
             "recipeServings":0.0,"recipeYield":"","prepTime":null,"performTime":"10 Minutes",
             "totalTime":null,"rating":null,"nutrition":{"calories":null},
             "recipeIngredient":[
               {"quantity":0.0,"unit":null,"food":null,"note":"2 Tbsp mayo","display":"2 Tbsp mayo","title":"Dressing"},
               {"note":"1 head broccoli","display":"","title":null}],
             "recipeInstructions":[{"id":"x","title":"","text":"Whisk together the mayo.","durationSeconds":null}],
             "notes":[{"title":"Tip","text":"Make it the day before."}]}
        """.trimIndent()

        val recipe = parser().decodeFromString<Recipe>(json)

        assertEquals("2 Tbsp mayo", recipe.recipeIngredient[0].text)
        assertEquals("Dressing", recipe.recipeIngredient[0].title)
        assertEquals("1 head broccoli", recipe.recipeIngredient[1].text)
        assertNull(recipe.recipeIngredient[1].title)
        assertEquals("Whisk together the mayo.", recipe.recipeInstructions.single().text)
        assertEquals("Tip", recipe.notes.single().title)
    }

    @Test
    fun filtersByTitleIgnoringCase() {
        val names = listOf("Chicken Chili", "Lentil Soup", "chili crisp noodles")

        assertEquals(names, filterByName(names, "") { it })
        assertEquals(listOf("Chicken Chili", "chili crisp noodles"), filterByName(names, "CHILI") { it })
        assertEquals(emptyList(), filterByName(names, "tacos") { it })
        assertEquals(listOf("Chicken Chili"), filterByName(names, "chili chick ") { it })
    }

    @Test
    fun updatedLabels() {
        val now = 10_000_000L
        assertNull(updatedLabel(null, now))
        assertEquals("Updated just now", updatedLabel(now - 30_000, now))
        assertEquals("Updated 5 min ago", updatedLabel(now - 5 * 60_000, now))
        assertEquals("Updated 2 h ago", updatedLabel(now - 125 * 60_000, now))
        assertEquals("Updated just now", updatedLabel(now + 60_000, now)) // clock moved back
    }

    private fun parser() = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
        coerceInputValues = true
    }

    @Test
    fun recipesCanBePlannedFromTodayToTheEndOfNextWeek() {
        val thursday = plannableDays(LocalDate.of(2026, 12, 24))
        assertEquals(LocalDate.of(2026, 12, 24), thursday.first())
        assertEquals(LocalDate.of(2027, 1, 2), thursday.last())
        assertEquals(10, thursday.size)
        assertEquals(8, plannableDays(LocalDate.of(2026, 12, 26)).size) // Saturday
        assertEquals(14, plannableDays(LocalDate.of(2026, 12, 27)).size) // Sunday
    }
}
