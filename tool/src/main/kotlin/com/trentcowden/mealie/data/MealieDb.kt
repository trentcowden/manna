package com.trentcowden.mealie.data

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.withTransaction
import com.thelightphone.sdk.SealedLightContext
import com.thelightphone.sdk.buildDatabase
import com.trentcowden.mealie.api.PlanEntry
import com.trentcowden.mealie.api.PlanRecipe
import com.trentcowden.mealie.api.Recipe
import com.trentcowden.mealie.api.RecipeSummary
import com.trentcowden.mealie.sync.LocalStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.time.LocalDate

/**
 * One recipe. The list fields are always present; [detailJson] (the full [Recipe], as JSON)
 * arrives once sync has downloaded it. Ingredients and steps are only ever shown whole, so
 * they're stored as one blob rather than as tables.
 */
@Entity(tableName = "recipes", indices = [Index("slug")])
data class RecipeEntity(
    @PrimaryKey val id: String,
    val slug: String,
    val name: String,
    val description: String,
    val updatedAt: String?,
    val detailJson: String?,
    /** The `updatedAt` the stored details were downloaded at. */
    val detailUpdatedAt: String?,
)

/** The columns the recipe list needs. */
data class RecipeListItem(val id: String, val slug: String, val name: String, val description: String)

data class DetailVersion(val id: String, val detailUpdatedAt: String?)

/** A meal plan entry. [position] keeps the server's order within a day. */
@Entity(tableName = "plan_entries", indices = [Index("date")])
data class PlanEntryEntity(
    @PrimaryKey(autoGenerate = true) val rowId: Long = 0,
    /** yyyy-MM-dd, so string order is date order. */
    val date: String,
    val position: Int,
    val entryType: String,
    val title: String,
    val text: String,
    val recipeName: String?,
    val recipeSlug: String?,
)

/** A day whose plan has been downloaded, so "nothing planned" can be told apart from "not downloaded yet". */
@Entity(tableName = "synced_days")
data class SyncedDayEntity(@PrimaryKey val date: String)

@Dao
interface RecipeDao {
    @Query("SELECT id, slug, name, description FROM recipes ORDER BY name COLLATE NOCASE")
    fun observeList(): Flow<List<RecipeListItem>>

    @Query("SELECT * FROM recipes WHERE slug = :slug LIMIT 1")
    fun observeBySlug(slug: String): Flow<RecipeEntity?>

    @Query("SELECT id, detailUpdatedAt FROM recipes WHERE detailJson IS NOT NULL")
    suspend fun detailVersions(): List<DetailVersion>

    @Query("SELECT id FROM recipes")
    suspend fun allIds(): List<String>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(rows: List<RecipeEntity>)

    @Query("UPDATE recipes SET slug = :slug, name = :name, description = :description, updatedAt = :updatedAt WHERE id = :id")
    suspend fun updateListFields(id: String, slug: String, name: String, description: String, updatedAt: String?)

    @Query("UPDATE recipes SET detailJson = :json, detailUpdatedAt = :version WHERE id = :id")
    suspend fun setDetail(id: String, json: String, version: String?)

    @Query("DELETE FROM recipes WHERE id IN (:ids)")
    suspend fun deleteIds(ids: List<String>)
}

@Dao
interface PlanDao {
    @Query("SELECT * FROM plan_entries WHERE date BETWEEN :start AND :end ORDER BY date, position")
    fun observeRange(start: String, end: String): Flow<List<PlanEntryEntity>>

    @Query("SELECT COUNT(*) FROM synced_days WHERE date BETWEEN :start AND :end")
    fun observeSyncedDayCount(start: String, end: String): Flow<Int>

    @Query("DELETE FROM plan_entries WHERE date BETWEEN :start AND :end")
    suspend fun deleteRange(start: String, end: String)

    @Insert
    suspend fun insert(rows: List<PlanEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun markSynced(days: List<SyncedDayEntity>)
}

/**
 * Everything here is a copy of what's on the server, so a schema change just bumps
 * [VERSION]: the old tables are dropped and the next sync refills them. No migrations.
 */
@Database(
    entities = [RecipeEntity::class, PlanEntryEntity::class, SyncedDayEntity::class],
    version = MealieDb.VERSION,
    exportSchema = false,
)
abstract class MealieDb : RoomDatabase() {
    abstract fun recipes(): RecipeDao
    abstract fun plan(): PlanDao

    companion object {
        const val VERSION = 1
        private const val NAME = "mealie.db"

        @Volatile
        private var instance: MealieDb? = null

        /** The one shared database (Room instances are meant to be singletons). */
        fun get(context: SealedLightContext): MealieDb =
            instance ?: synchronized(this) {
                instance ?: context
                    .buildDatabase(MealieDb::class.java, NAME) { fallbackToDestructiveMigration(dropAllTables = true) }
                    .also { instance = it }
            }
    }
}

/** [LocalStore] on Room. */
class RoomStore(private val db: MealieDb) : LocalStore {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    override suspend fun detailVersions(): Map<String, String?> =
        db.recipes().detailVersions().associate { it.id to it.detailUpdatedAt }

    override suspend fun replaceRecipeList(recipes: List<RecipeSummary>) = db.withTransaction {
        val dao = db.recipes()
        val keep = recipes.mapTo(HashSet()) { it.id }
        dao.allIds().filterNot { it in keep }.chunked(MAX_SQL_ARGS).forEach { dao.deleteIds(it) }
        dao.insertIgnore(recipes.map { it.toEntity() })
        recipes.forEach { dao.updateListFields(it.id, it.slug, it.name, it.description, it.updatedAt) }
    }

    override suspend fun saveRecipe(recipe: Recipe) = db.withTransaction {
        val dao = db.recipes()
        val summary = RecipeSummary(recipe.id, recipe.name, recipe.slug, recipe.description, recipe.updatedAt)
        dao.insertIgnore(listOf(summary.toEntity()))
        dao.updateListFields(recipe.id, recipe.slug, recipe.name, recipe.description, recipe.updatedAt)
        dao.setDetail(recipe.id, json.encodeToString(Recipe.serializer(), recipe), recipe.updatedAt)
    }

    override suspend fun replacePlan(start: LocalDate, end: LocalDate, entries: List<PlanEntry>) = db.withTransaction {
        val dao = db.plan()
        dao.deleteRange(start.toString(), end.toString())
        val rows = entries
            .filter { it.date >= start.toString() && it.date <= end.toString() }
            .mapIndexed { index, entry -> entry.toEntity(position = index) }
        dao.insert(rows)
        dao.markSynced(generateSequence(start) { it.plusDays(1) }.takeWhile { !it.isAfter(end) }.map { SyncedDayEntity(it.toString()) }.toList())
    }

    // clearAllTables runs its own transaction and must not be nested in one.
    override suspend fun clear() = withContext(Dispatchers.IO) { db.clearAllTables() }

    /** The stored details, or null when they're missing or no longer parse (sync will fetch them again). */
    fun decodeDetail(entity: RecipeEntity): Recipe? =
        entity.detailJson?.let { runCatching { json.decodeFromString(Recipe.serializer(), it) }.getOrNull() }

    private fun RecipeSummary.toEntity() =
        RecipeEntity(id = id, slug = slug, name = name, description = description, updatedAt = updatedAt, detailJson = null, detailUpdatedAt = null)

    private fun PlanEntry.toEntity(position: Int) = PlanEntryEntity(
        date = date,
        position = position,
        entryType = entryType,
        title = title,
        text = text,
        recipeName = recipe?.name,
        recipeSlug = recipe?.slug?.takeIf { it.isNotBlank() },
    )

    private companion object {
        /** SQLite's default limit on bound arguments is 999. */
        const val MAX_SQL_ARGS = 500
    }
}

/** Back to the API shape, so the plan view's tested logic works on stored rows. */
fun PlanEntryEntity.toPlanEntry() = PlanEntry(
    date = date,
    entryType = entryType,
    title = title,
    text = text,
    recipe = recipeName?.let { PlanRecipe(name = it, slug = recipeSlug.orEmpty()) },
)
