package com.trentcowden.mealie.sync

import com.trentcowden.mealie.api.MealieException
import com.trentcowden.mealie.api.PlanEntry
import com.trentcowden.mealie.api.Recipe
import com.trentcowden.mealie.api.RecipeSummary
import com.trentcowden.mealie.api.SignedOutException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** What the tool asks of the server. Only [addToPlan] changes anything there. */
interface MealieSource {
    suspend fun recipes(): List<RecipeSummary>
    suspend fun recipe(slug: String): Recipe
    suspend fun mealPlan(start: LocalDate, end: LocalDate): List<PlanEntry>
    suspend fun addToPlan(date: LocalDate, recipeId: String)
}

/** Where sync keeps what it downloaded. Everything in it can be rebuilt from the server. */
interface LocalStore {
    /** Recipe id → the `updatedAt` of its stored details, for recipes whose details are stored. */
    suspend fun detailVersions(): Map<String, String?>

    /** Makes the stored list match [recipes]: adds new ones, updates titles, drops deleted ones. Keeps details. */
    suspend fun replaceRecipeList(recipes: List<RecipeSummary>)

    /** Stores one recipe's details (and its list fields). */
    suspend fun saveRecipe(recipe: Recipe)

    /** Makes the stored plan for [start]..[end] (inclusive) exactly [entries], and marks those days downloaded. */
    suspend fun replacePlan(start: LocalDate, end: LocalDate, entries: List<PlanEntry>)

    suspend fun clear()
}

/** Passive sync state, shown in Settings. Main screens only use [signedOut]. */
data class SyncStatus(
    val recipesSyncing: Boolean = false,
    /** When the recipe list last downloaded, in epoch millis. Null until the first one this session. */
    val lastRecipeSync: Long? = null,
    /** The last recipe sync's failure, phrased for the user. Cleared by the next one that works. */
    val recipeError: String? = null,
    /** The same for the meal plan. Separate, so one succeeding can't hide the other failing. */
    val planError: String? = null,
    /** The server rejected the token, or it can no longer be read: the user has to sign in again. */
    val signedOut: Boolean = false,
) {
    val error: String? get() = recipeError ?: planError
}

/**
 * Recipes whose stored details are missing or older than the server's copy. Mealie bumps
 * `updatedAt` on every edit, so equal values mean the stored copy is current.
 */
fun recipesNeedingDetail(remote: List<RecipeSummary>, storedVersions: Map<String, String?>): List<RecipeSummary> =
    remote.filter { recipe -> !storedVersions.containsKey(recipe.id) || storedVersions[recipe.id] != recipe.updatedAt }

/**
 * Downloads Mealie data into a [LocalStore]. Screens read the store; they never wait on this.
 *
 * - Recipes: the full list every time (one small request), then details only for recipes
 *   that are new or changed. A recipe that fails is retried on the next sync.
 * - Meal plan: whole date ranges, replaced in one go so deletions on the server show up.
 *
 * Every sync returns the failure to show (or null). Recipe and plan failures are also kept in [status].
 */
class SyncEngine(
    /**
     * The server for the current sign-in, or null when signed out. Read on every call. Throws
     * [SignedOutException] when there is a sign-in but it can't be used.
     */
    private val source: () -> MealieSource?,
    private val store: LocalStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** Recipe list syncs closer together than this are skipped unless forced. */
    private val minRecipeInterval: Long = 5 * 60_000L,
    private val detailConcurrency: Int = 4,
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /**
     * One sign-in's worth of syncing. [reset] swaps in a new one, which cuts off anything still
     * running for the old sign-in: it can no longer write to the store or change [status].
     */
    private class Era {
        /** One recipe sync at a time; a second request while one runs is dropped, not queued. */
        val recipeLock = Mutex()
    }

    /** Guarded by [statusLock], together with writes to [_status]. */
    private var era = Era()
    private val statusLock = Any()

    /** Held for each store write, so [reset] can't clear the store in the middle of one. */
    private val storeLock = Mutex()

    /** Thrown inside a sync whose [Era] has ended. Never leaves this class. */
    private class EraEndedException : Exception()

    suspend fun syncRecipes(force: Boolean = false): String? {
        val era = currentEra()
        val last = _status.value.lastRecipeSync
        if (!force && last != null && now() - last < minRecipeInterval) return null
        if (!era.recipeLock.tryLock()) return null
        try {
            updateStatus(era) { it.copy(recipesSyncing = true) }
            return attempt(era, { status, error -> status.copy(recipeError = error) }) { server ->
                val remote = server.recipes()
                write(era) { store.replaceRecipeList(remote) }
                val stale = recipesNeedingDetail(remote, store.detailVersions())
                val failed = downloadDetails(era, server, stale)
                updateStatus(era) { it.copy(lastRecipeSync = now()) }
                if (failed > 0) {
                    throw MealieException("Couldn't download $failed recipe${if (failed == 1) "" else "s"}. Will try again later.")
                }
            }
        } finally {
            updateStatus(era) { it.copy(recipesSyncing = false) }
            era.recipeLock.unlock()
        }
    }

    suspend fun syncPlan(start: LocalDate, end: LocalDate): String? {
        val era = currentEra()
        return attempt(era, { status, error -> status.copy(planError = error) }) { server ->
            val entries = server.mealPlan(start, end)
            write(era) { store.replacePlan(start, end, entries) }
        }
    }

    /**
     * Downloads one recipe now: used when a recipe is opened before sync has reached it. The
     * screen that asked shows the failure, so it isn't kept in [status].
     */
    suspend fun ensureRecipe(slug: String): String? {
        val era = currentEra()
        return attempt(era, { status, _ -> status }) { server ->
            val recipe = server.recipe(slug)
            write(era) { store.saveRecipe(recipe) }
        }
    }

    /**
     * Puts a recipe on the server's meal plan, then downloads that day again. Returns the failure
     * to show, or null once the server has it. A failed download afterwards isn't a failure to
     * add: the plan screen fetches the week again anyway.
     */
    suspend fun addToPlan(date: LocalDate, recipeId: String): String? {
        val era = currentEra()
        var added = false
        val error = attempt(era, { status, _ -> status }) { server ->
            server.addToPlan(date, recipeId)
            added = true
        }
        if (!added) return error ?: "Sign in in Settings first."
        syncPlan(date, date)
        return null
    }

    /** Forgets everything downloaded and any status (sign out, or a different server). */
    suspend fun reset() = storeLock.withLock {
        synchronized(statusLock) {
            era = Era()
            _status.value = SyncStatus()
        }
        store.clear()
    }

    private fun currentEra(): Era = synchronized(statusLock) { era }

    private fun updateStatus(era: Era, change: (SyncStatus) -> SyncStatus) = synchronized(statusLock) {
        if (era === this.era) _status.value = change(_status.value)
    }

    private suspend fun write(era: Era, block: suspend () -> Unit) = storeLock.withLock {
        if (era !== currentEra()) throw EraEndedException()
        block()
    }

    /** Downloads details for [recipes], a few at a time. Returns how many failed. */
    private suspend fun downloadDetails(era: Era, server: MealieSource, recipes: List<RecipeSummary>): Int {
        val permits = Semaphore(detailConcurrency)
        val results = coroutineScope {
            recipes.map { summary ->
                async {
                    permits.withPermit {
                        try {
                            val recipe = server.recipe(summary.slug)
                            write(era) { store.saveRecipe(recipe) }
                            true
                        } catch (e: SignedOutException) {
                            throw e // no point trying the rest
                        } catch (e: EraEndedException) {
                            throw e
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            false
                        }
                    }
                }
            }.awaitAll()
        }
        return results.count { !it }
    }

    /**
     * Runs [block] against the current server and turns failures into a message for the user.
     * [record] stores the outcome (null on success) in the right field of [status].
     */
    private suspend fun attempt(
        era: Era,
        record: (SyncStatus, String?) -> SyncStatus,
        block: suspend (MealieSource) -> Unit,
    ): String? {
        var signedOut = false
        val message = try {
            val server = source() ?: return null
            block(server)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: EraEndedException) {
            return null
        } catch (e: SignedOutException) {
            signedOut = true
            e.message
        } catch (e: MealieException) {
            e.message
        } catch (e: Exception) {
            "Something went wrong while updating."
        }
        updateStatus(era) { status ->
            // Only a success proves the sign-in works again.
            record(status, message).copy(signedOut = signedOut || (status.signedOut && message != null))
        }
        return message
    }
}
