package com.trentcowden.mealie

import com.trentcowden.mealie.api.MealieException
import com.trentcowden.mealie.api.PlanEntry
import com.trentcowden.mealie.api.Recipe
import com.trentcowden.mealie.api.RecipeSummary
import com.trentcowden.mealie.api.SignedOutException
import com.trentcowden.mealie.sync.LocalStore
import com.trentcowden.mealie.sync.MealieSource
import com.trentcowden.mealie.sync.SyncEngine
import com.trentcowden.mealie.sync.SyncStatus
import com.trentcowden.mealie.sync.recipesNeedingDetail
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A pretend Mealie server. Recipes are keyed by slug, like the API. */
private class FakeServer : MealieSource {
    val recipes = linkedMapOf<String, Recipe>()
    val fetched = mutableListOf<String>()
    val failing = mutableSetOf<String>()
    var signedOut = false
    var listFails = false

    /** When set, recipe downloads wait for it. */
    var gate: CompletableDeferred<Unit>? = null
    var plan = listOf<PlanEntry>()
    val planRequests = mutableListOf<Pair<LocalDate, LocalDate>>()

    fun put(slug: String, version: String) {
        recipes[slug] = Recipe(id = "id-$slug", name = slug.replaceFirstChar { it.uppercase() }, slug = slug, updatedAt = version)
    }

    override suspend fun recipes(): List<RecipeSummary> {
        if (signedOut) throw SignedOutException()
        if (listFails) throw MealieException("Couldn't reach your Mealie server.")
        return recipes.values.map { RecipeSummary(it.id, it.name, it.slug, it.description, it.updatedAt) }
    }

    override suspend fun recipe(slug: String): Recipe {
        if (signedOut) throw SignedOutException()
        fetched += slug
        gate?.await()
        if (slug in failing) throw MealieException("Mealie returned HTTP 500.")
        return recipes.getValue(slug)
    }

    var addFails = false
    val added = mutableListOf<Pair<LocalDate, String>>()

    override suspend fun addToPlan(date: LocalDate, recipeId: String) {
        if (signedOut) throw SignedOutException()
        if (addFails) throw MealieException("Couldn't reach your Mealie server.")
        added += date to recipeId
    }

    override suspend fun mealPlan(start: LocalDate, end: LocalDate): List<PlanEntry> {
        planRequests += start to end
        return plan
    }
}

/** In-memory [LocalStore] with the same rules as the Room one. */
private class MemoryStore : LocalStore {
    val list = linkedMapOf<String, RecipeSummary>()
    val details = mutableMapOf<String, Recipe>()
    val plans = mutableListOf<Triple<LocalDate, LocalDate, List<PlanEntry>>>()

    override suspend fun detailVersions() = details.mapValues { it.value.updatedAt }

    override suspend fun replaceRecipeList(recipes: List<RecipeSummary>) {
        val keep = recipes.map { it.id }.toSet()
        list.keys.retainAll(keep)
        details.keys.retainAll(keep)
        recipes.forEach { list[it.id] = it }
    }

    override suspend fun saveRecipe(recipe: Recipe) {
        list[recipe.id] = RecipeSummary(recipe.id, recipe.name, recipe.slug, recipe.description, recipe.updatedAt)
        details[recipe.id] = recipe
    }

    override suspend fun replacePlan(start: LocalDate, end: LocalDate, entries: List<PlanEntry>) {
        plans += Triple(start, end, entries)
    }

    override suspend fun clear() {
        list.clear()
        details.clear()
        plans.clear()
    }
}

class SyncEngineTest {
    private val server = FakeServer()
    private val store = MemoryStore()
    private var clock = 1_000_000L
    private var signedIn = true
    private var current = server
    private val engine = SyncEngine(
        source = { current.takeIf { signedIn } },
        store = store,
        now = { clock },
        minRecipeInterval = 60_000L,
    )

    @Test
    fun firstSyncDownloadsEveryRecipe() = runBlocking {
        server.put("chili", "v1")
        server.put("soup", "v1")

        assertNull(engine.syncRecipes())

        assertEquals(setOf("chili", "soup"), server.fetched.toSet())
        assertEquals(2, store.details.size)
        assertEquals(clock, engine.status.value.lastRecipeSync)
    }

    @Test
    fun laterSyncsOnlyDownloadChangedAndNewRecipes() = runBlocking {
        server.put("chili", "v1")
        server.put("soup", "v1")
        engine.syncRecipes()
        server.fetched.clear()

        server.put("chili", "v2") // edited
        server.put("salad", "v1") // added
        engine.syncRecipes(force = true)

        assertEquals(setOf("chili", "salad"), server.fetched.toSet())
        assertEquals("v2", store.details["id-chili"]?.updatedAt)
    }

    @Test
    fun recipesDeletedOnTheServerAreDropped() = runBlocking {
        server.put("chili", "v1")
        server.put("soup", "v1")
        engine.syncRecipes()

        server.recipes.remove("soup")
        engine.syncRecipes(force = true)

        assertEquals(setOf("id-chili"), store.list.keys)
        assertEquals(setOf("id-chili"), store.details.keys)
    }

    @Test
    fun aFailedRecipeDoesNotStopTheOthersAndIsRetriedNextTime() = runBlocking {
        server.put("chili", "v1")
        server.put("soup", "v1")
        server.failing += "soup"

        val error = engine.syncRecipes()

        assertEquals("Couldn't download 1 recipe. Will try again later.", error)
        assertEquals(setOf("id-chili"), store.details.keys)
        assertEquals(setOf("id-chili", "id-soup"), store.list.keys) // still listed

        server.failing.clear()
        server.fetched.clear()
        assertNull(engine.syncRecipes(force = true))
        assertEquals(listOf("soup"), server.fetched)
        assertNull(engine.status.value.error)
    }

    @Test
    fun aRejectedSignInIsReported() = runBlocking {
        server.put("chili", "v1")
        server.signedOut = true

        val error = engine.syncRecipes()

        assertNotNull(error)
        assertTrue(engine.status.value.signedOut)
        assertFalse(engine.status.value.recipesSyncing)
    }

    @Test
    fun recipeSyncsCloseTogetherAreSkippedUnlessForced() = runBlocking {
        server.put("chili", "v1")
        engine.syncRecipes()
        server.put("chili", "v2")
        server.fetched.clear()

        clock += 30_000L
        engine.syncRecipes()
        assertEquals(emptyList(), server.fetched)

        engine.syncRecipes(force = true)
        assertEquals(listOf("chili"), server.fetched)
    }

    @Test
    fun nothingHappensWhenSignedOut() = runBlocking {
        server.put("chili", "v1")
        signedIn = false

        assertNull(engine.syncRecipes())
        assertNull(engine.syncPlan(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 12)))
        assertEquals(emptyList(), server.fetched)
        assertEquals(emptyList(), server.planRequests)
    }

    @Test
    fun planSyncReplacesTheRequestedRange() = runBlocking {
        val start = LocalDate.of(2026, 11, 29)
        val end = LocalDate.of(2026, 12, 19)
        server.plan = listOf(PlanEntry(date = "2026-12-09", title = "Leftovers"))

        assertNull(engine.syncPlan(start, end))

        assertEquals(listOf(start to end), server.planRequests)
        assertEquals(Triple(start, end, server.plan), store.plans.single())
    }

    @Test
    fun ensureRecipeStoresOneRecipe() = runBlocking {
        server.put("chili", "v1")

        assertNull(engine.ensureRecipe("chili"))

        assertEquals(listOf("chili"), server.fetched)
        assertEquals(setOf("id-chili"), store.details.keys)
    }

    @Test
    fun resetForgetsEverything() = runBlocking {
        server.put("chili", "v1")
        engine.syncRecipes()

        engine.reset()

        assertTrue(store.list.isEmpty())
        assertNull(engine.status.value.lastRecipeSync)
    }

    @Test
    fun aSyncStillRunningAtSignOutLeavesNothingBehind() = runBlocking {
        server.put("chili", "v1")
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        val running = launch(start = CoroutineStart.UNDISPATCHED) { engine.syncRecipes() }
        while (server.fetched.isEmpty()) yield()

        signedIn = false
        engine.reset()
        gate.complete(Unit)
        running.join()

        assertTrue(store.list.isEmpty())
        assertTrue(store.details.isEmpty())
        assertEquals(SyncStatus(), engine.status.value)
    }

    @Test
    fun aNewSignInDownloadsEvenWhileTheOldSyncIsRunning() = runBlocking {
        server.put("chili", "v1")
        val gate = CompletableDeferred<Unit>().also { server.gate = it }
        val running = launch(start = CoroutineStart.UNDISPATCHED) { engine.syncRecipes() }
        while (server.fetched.isEmpty()) yield()

        current = FakeServer().apply { put("salad", "v1") }
        engine.reset()
        assertNull(engine.syncRecipes(force = true))
        gate.complete(Unit)
        running.join()

        assertEquals(setOf("id-salad"), store.list.keys)
        assertEquals(setOf("id-salad"), store.details.keys)
        assertFalse(engine.status.value.recipesSyncing)
    }

    @Test
    fun aPlanSyncThatWorksDoesNotHideARecipeFailure() = runBlocking {
        server.listFails = true
        engine.syncRecipes()

        assertNull(engine.syncPlan(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 12)))

        assertNotNull(engine.status.value.recipeError)
        assertNull(engine.status.value.planError)

        server.listFails = false
        engine.syncRecipes()
        assertNull(engine.status.value.error)
    }

    @Test
    fun aSignInThatCannotBeUsedIsReported() = runBlocking {
        val broken = SyncEngine(source = { throw SignedOutException() }, store = store)

        assertNotNull(broken.syncPlan(LocalDate.of(2026, 12, 6), LocalDate.of(2026, 12, 12)))
        assertTrue(broken.status.value.signedOut)
    }

    @Test
    fun addingToThePlanSendsItOnceAndDownloadsThatDay() = runBlocking {
        val day = LocalDate.of(2026, 12, 25)
        server.plan = listOf(PlanEntry(date = "2026-12-25", title = "Soup"))

        assertNull(engine.addToPlan(day, "id-soup"))

        assertEquals(listOf(day to "id-soup"), server.added)
        assertEquals(listOf(Triple(day, day, server.plan)), store.plans)
    }

    @Test
    fun aFailedAddIsReportedAndLeavesThePlanAlone() = runBlocking {
        server.addFails = true
        assertEquals("Couldn't reach your Mealie server.", engine.addToPlan(LocalDate.of(2026, 12, 25), "id-soup"))
        assertEquals(emptyList(), store.plans)
        assertNull(engine.status.value.error)
    }

    @Test
    fun addingWhileSignedOutIsNotSilent() = runBlocking {
        signedIn = false
        assertNotNull(engine.addToPlan(LocalDate.of(2026, 12, 25), "id-soup"))
        assertEquals(emptyList(), server.added)
    }

    @Test
    fun needsDetailWhenMissingOrOutOfDate() {
        val remote = listOf(
            RecipeSummary(id = "a", updatedAt = "v1"),
            RecipeSummary(id = "b", updatedAt = "v2"),
            RecipeSummary(id = "c", updatedAt = "v1"),
        )
        val stored = mapOf("a" to "v1", "b" to "v1") // c has no details yet

        assertEquals(listOf("b", "c"), recipesNeedingDetail(remote, stored).map { it.id })
    }
}
