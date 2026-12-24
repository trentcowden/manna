package com.trentcowden.manna.sync

import com.trentcowden.manna.api.MealieApi
import com.trentcowden.manna.api.PlanEntry
import com.trentcowden.manna.api.Recipe
import com.trentcowden.manna.api.RecipeSummary
import com.trentcowden.manna.api.Session
import com.trentcowden.manna.data.MannaDb
import com.trentcowden.manna.data.RoomStore
import com.trentcowden.manna.storage.MannaStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate

/** [MealieSource] for one signed-in session, over the real API. */
private class ApiSource(private val session: Session) : MealieSource {
    override suspend fun recipes(): List<RecipeSummary> = MealieApi.recipes(session)
    override suspend fun recipe(slug: String): Recipe = MealieApi.recipe(session, slug)
    override suspend fun mealPlan(start: LocalDate, end: LocalDate): List<PlanEntry> = MealieApi.mealPlan(session, start, end)
    override suspend fun addToPlan(date: LocalDate, recipeId: String) = MealieApi.addToPlan(session, date, recipeId)
}

/**
 * The app's sync: one [SyncEngine] over the Room database, run in a scope that outlives
 * screens, so leaving a screen doesn't cancel a download halfway. Call [init] first
 * ([com.trentcowden.manna.AppInit] does).
 *
 * When it runs: the plan screen refreshes the visible week (and the weeks either side) on
 * open, on return to the tool, and on each week change. The recipe list syncs alongside,
 * at most every few minutes. There's no background sync.
 */
object Sync {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var engine: SyncEngine? = null

    @Volatile
    private var store: RoomStore? = null

    lateinit var db: MannaDb
        private set

    fun init(database: MannaDb) {
        if (engine != null) return
        synchronized(this) {
            if (engine != null) return
            db = database
            val roomStore = RoomStore(database)
            store = roomStore
            engine = SyncEngine(source = { MannaStore.session()?.let(::ApiSource) }, store = roomStore)
        }
    }

    private val requireEngine: SyncEngine get() = checkNotNull(engine) { "Sync.init wasn't called" }

    val status: StateFlow<SyncStatus> get() = requireEngine.status

    /** The plan for the week starting [weekStart], plus the weeks before and after it, so paging is instant. */
    suspend fun refreshPlanAround(weekStart: LocalDate): String? =
        scope.async { requireEngine.syncPlan(weekStart.minusDays(7), weekStart.plusDays(13)) }.await()

    fun refreshRecipesInBackground(force: Boolean = false) {
        scope.launch { requireEngine.syncRecipes(force) }
    }

    /** Downloads one recipe now. Keeps going if the caller leaves; the result lands in the database. */
    suspend fun ensureRecipe(slug: String): String? = scope.async { requireEngine.ensureRecipe(slug) }.await()

    /** Plans a recipe for [date] on the server. Keeps going if the caller leaves. */
    suspend fun addToPlan(date: LocalDate, recipeId: String): String? =
        scope.async { requireEngine.addToPlan(date, recipeId) }.await()

    /** After a new sign-in: drop anything from before and download everything. */
    suspend fun startOver() {
        scope.async { requireEngine.reset() }.await()
        refreshRecipesInBackground(force = true)
    }

    /** Signs out and forgets everything downloaded. */
    suspend fun signOut() {
        MannaStore.signOut()
        scope.async { requireEngine.reset() }.await()
    }

    fun decodeDetail(entity: com.trentcowden.manna.data.RecipeEntity): Recipe? = store?.decodeDetail(entity)
}
