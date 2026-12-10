package com.trentcowden.mealie.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.mealie.AppInit
import com.trentcowden.mealie.data.RecipeListItem
import com.trentcowden.mealie.filterByName
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.sync.Sync
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class RecipesUiState(
    /** False until the database first answers. Nothing is drawn before then, so no state flashes by. */
    val loaded: Boolean = false,
    val query: String = "",
    /** Recipes whose title matches [query], from the database. */
    val shown: List<RecipeListItem> = emptyList(),
    /** False until the database has any recipes at all. */
    val hasAny: Boolean = false,
    val signedIn: Boolean = false,
    val syncing: Boolean = false,
    val error: String? = null,
)

class RecipesViewModel : LightViewModel<Unit>() {
    private val query = MutableStateFlow("")

    val ui: StateFlow<RecipesUiState> =
        combine(query, Sync.db.recipes().observeList(), MealieStore.signIn, Sync.status) { q, all, signIn, status ->
            RecipesUiState(
                loaded = true,
                query = q,
                shown = filterByName(all, q) { it.name },
                hasAny = all.isNotEmpty(),
                signedIn = signIn != null,
                syncing = status.recipesSyncing,
                error = status.error,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecipesUiState())

    init {
        // Shows what's saved immediately; this only fetches what changed.
        Sync.refreshRecipesInBackground()
    }

    fun setQuery(value: String) {
        query.value = value.trim()
    }
}

/** Recipe search: a search field that filters the saved recipes by title. No waiting on the network. */
class RecipesScreen(sealedActivity: SealedLightActivity) :
    MealieScreen<Unit, RecipesViewModel>(sealedActivity) {

    override val viewModelClass = RecipesViewModel::class.java

    override fun createViewModel(): RecipesViewModel {
        AppInit.init(lightContext)
        return RecipesViewModel()
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        MealieScreenScaffold {
            BackTopBar(title = "Recipes", onBack = { goBack(null) })
            LightTextField(
                label = "Search:",
                value = ui.query,
                placeholder = "all recipes",
                onClick = {
                    navigateTo(
                        screenFactory = { TextEditorScreen(it, EditorRequest(title = "Search", initialValue = ui.query)) },
                        resultCallback = viewModel::setQuery,
                    )
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 1f.gridUnitsAsDp(), vertical = 0.5f.gridUnitsAsDp()),
            )
            LightScrollView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 1f.gridUnitsAsDp()),
                scrollState = rememberScrollState(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(end = 1f.gridUnitsAsDp())) {
                    val error = ui.error
                    when {
                        !ui.loaded -> Unit
                        !ui.signedIn -> LightText(text = "Sign in in Settings first.", variant = LightTextVariant.Copy)
                        // Nothing saved yet: first sync is running, or it failed.
                        !ui.hasAny && ui.syncing -> LightText(text = "Loading…", variant = LightTextVariant.Copy)
                        !ui.hasAny && error != null -> LightText(text = error, variant = LightTextVariant.Copy)
                        !ui.hasAny -> LightText(text = "No recipes yet.", variant = LightTextVariant.Copy)
                        ui.shown.isEmpty() -> LightText(text = "No recipes match \"${ui.query}\".", variant = LightTextVariant.Copy)
                        else -> ui.shown.forEach { recipe -> RecipeRow(recipe) }
                    }
                }
            }
        }
    }

    @Composable
    private fun RecipeRow(recipe: RecipeListItem) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .lightClickable { navigateTo(screenFactory = { RecipeScreen(it, recipe.slug, recipe.name) }) }
                .padding(vertical = 0.75f.gridUnitsAsDp()),
        ) {
            LightText(text = recipe.name, variant = LightTextVariant.Copy, lineHeight = WRAPPED_LINE_HEIGHT)
            if (recipe.description.isNotBlank()) {
                LightText(text = recipe.description, variant = LightTextVariant.Detail, lighten = true, maxLines = 1)
            }
        }
    }
}
