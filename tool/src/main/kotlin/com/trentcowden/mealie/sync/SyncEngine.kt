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
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.time.LocalDate
import kotlin.coroutines.cancellation.CancellationException

/** What sync reads from the server. Read only. */
interface MealieSource {
    suspend fun recipes(): List<RecipeSummary>
    suspend fun recipe(slug: String): Recipe
    suspend fun mealPlan(start: LocalDate, end: LocalDate): List<PlanEntry>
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
    /** The last failure, phrased for the user. Cleared by the next success. */
    val error: String? = null,
    /** The server rejected the token: the user has to sign in again. */
    val signedOut: Boolean = false,
)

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
 * Every public call returns the failure to show (or null), and also records it in [status].
 */
class SyncEngine(
    /** The server for the current sign-in, or null when signed out. Read on every call. */
    private val source: () -> MealieSource?,
    private val store: LocalStore,
    private val now: () -> Long = System::currentTimeMillis,
    /** Recipe list syncs closer together than this are skipped unless forced. */
    private val minRecipeInterval: Long = 5 * 60_000L,
    private val detailConcurrency: Int = 4,
) {
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    /** One recipe sync at a time; a second request while one runs is dropped, not queued. */
    private val recipeLock = Mutex()

    suspend fun syncRecipes(force: Boolean = false): String? {
        val last = _status.value.lastRecipeSync
        if (!force && last != null && now() - last < minRecipeInterval) return null
        if (!recipeLock.tryLock()) return null
        try {
            _status.update { it.copy(recipesSyncing = true) }
            return attempt { server ->
                val remote = server.recipes()
                store.replaceRecipeList(remote)
                val stale = recipesNeedingDetail(remote, store.detailVersions())
                val failed = downloadDetails(server, stale)
                _status.update { it.copy(lastRecipeSync = now()) }
                if (failed > 0) {
                    throw MealieException("Couldn't download $failed recipe${if (failed == 1) "" else "s"}. Will try again later.")
                }
            }
        } finally {
            _status.update { it.copy(recipesSyncing = false) }
            recipeLock.unlock()
        }
    }

    suspend fun syncPlan(start: LocalDate, end: LocalDate): String? = attempt { server ->
        store.replacePlan(start, end, server.mealPlan(start, end))
    }

    /** Downloads one recipe now: used when a recipe is opened before sync has reached it. */
    suspend fun ensureRecipe(slug: String): String? = attempt { server ->
        store.saveRecipe(server.recipe(slug))
    }

    /** Forgets everything downloaded and any status (sign out, or a different server). */
    suspend fun reset() {
        store.clear()
        _status.value = SyncStatus()
    }

    /** Downloads details for [recipes], a few at a time. Returns how many failed. */
    private suspend fun downloadDetails(server: MealieSource, recipes: List<RecipeSummary>): Int {
        val permits = Semaphore(detailConcurrency)
        val results = coroutineScope {
            recipes.map { summary ->
                async {
                    permits.withPermit {
                        try {
                            store.saveRecipe(server.recipe(summary.slug))
                            true
                        } catch (e: SignedOutException) {
                            throw e // no point trying the rest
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

    /** Runs [block] against the current server and turns failures into a message for the user. */
    private suspend fun attempt(block: suspend (MealieSource) -> Unit): String? {
        val server = source() ?: return null
        val message = try {
            block(server)
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: SignedOutException) {
            _status.update { it.copy(signedOut = true) }
            e.message
        } catch (e: MealieException) {
            e.message
        } catch (e: Exception) {
            "Something went wrong while updating."
        }
        _status.update { it.copy(error = message, signedOut = it.signedOut && message != null) }
        return message
    }
}
