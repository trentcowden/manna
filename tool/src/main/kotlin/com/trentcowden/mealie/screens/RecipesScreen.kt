package com.trentcowden.mealie.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightIcon
import com.thelightphone.sdk.ui.LightIconConfiguration
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightThemeTokens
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
    /** What the keyboard types into. Kept here so the search is still there after looking at a recipe. */
    val text = TextFieldState()

    private val _typing = MutableStateFlow(true)

    /** Whether the keyboard is up. */
    val typing: StateFlow<Boolean> = _typing

    /** The query the list was last scrolled to the top for. */
    var scrolledFor = ""

    val ui: StateFlow<RecipesUiState> =
        combine(
            snapshotFlow { text.text.toString().trim() },
            Sync.db.recipes().observeList(),
            MealieStore.signIn,
            Sync.status,
        ) { q, all, signIn, status ->
            RecipesUiState(
                loaded = true,
                query = q,
                shown = filterByName(all, q) { it.name },
                hasAny = all.isNotEmpty(),
                signedIn = signIn != null,
                syncing = status.recipesSyncing,
                error = status.recipeError,
            )
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecipesUiState())

    init {
        // Shows what's saved immediately; this only fetches what changed.
        Sync.refreshRecipesInBackground()
    }

    fun setTyping(value: Boolean) {
        _typing.value = value
    }

    fun clear() {
        text.clearText()
        _typing.value = true
    }
}

/**
 * All recipes, narrowed as you type. The keyboard is up from the start; scrolling the list or
 * pressing return puts it away, and tapping the search line brings it back.
 */
class RecipesScreen(private val sealedActivity: SealedLightActivity) :
    MealieScreen<Unit, RecipesViewModel>(sealedActivity) {

    override val viewModelClass = RecipesViewModel::class.java

    override fun createViewModel(): RecipesViewModel {
        AppInit.init(lightContext)
        return RecipesViewModel()
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        val typing by viewModel.typing.collectAsState()
        val listState = rememberLazyListState()
        LaunchedEffect(ui.query) {
            if (ui.loaded && ui.query != viewModel.scrolledFor) {
                viewModel.scrolledFor = ui.query
                listState.scrollToItem(0)
            }
        }
        LaunchedEffect(listState) {
            listState.interactionSource.interactions.collect {
                if (it is DragInteraction.Start) viewModel.setTyping(false)
            }
        }
        MealieScreenScaffold {
            SearchBar(typing)
            val error = ui.error
            val message = when {
                !ui.loaded -> ""
                !ui.signedIn -> "Sign in in Settings first."
                // Nothing saved yet: first sync is running, or it failed.
                !ui.hasAny && ui.syncing -> "Loading…"
                !ui.hasAny && error != null -> error
                !ui.hasAny -> "No recipes yet."
                ui.shown.isEmpty() -> "No recipes match."
                else -> null
            }
            if (message != null) {
                CenteredMessage(message)
            } else {
                LongList(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp()),
                    listState = listState,
                ) {
                    items(ui.shown, key = { it.id }) { recipe -> RecipeRow(recipe) }
                }
            }
            if (typing) {
                SearchKeyboard(viewModel.text, sealedActivity.vibrator, onReturn = { viewModel.setTyping(false) })
            }
        }
    }

    /** Back, the search text with its cursor, and a button to clear it. As tall as Light's top bar. */
    @Composable
    private fun SearchBar(typing: Boolean) {
        val text = viewModel.text.text.toString()
        Row(
            modifier = Modifier.fillMaxWidth().height(3f.gridUnitsAsDp()),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BarIcon(LightIcons.BACK, "Back") { goBack() }
            Row(
                modifier = Modifier.weight(1f).fillMaxHeight().lightClickable { viewModel.setTyping(true) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (text.isNotEmpty()) {
                    LightText(
                        text = text,
                        variant = LightTextVariant.Copy,
                        maxLines = 1,
                        // Cut at the front, so the end being typed stays in view.
                        overflow = TextOverflow.StartEllipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                }
                if (typing) {
                    Box(
                        Modifier
                            .padding(horizontal = 0.1f.gridUnitsAsDp())
                            .size(width = 0.08f.gridUnitsAsDp(), height = 1.6f.gridUnitsAsDp())
                            .background(LightThemeTokens.colors.content),
                    )
                }
                if (text.isEmpty()) LightText(text = "Search recipes", variant = LightTextVariant.Copy, lighten = true, maxLines = 1)
            }
            when {
                text.isNotEmpty() -> BarIcon(LightIcons.CLOSE, "Clear search") { viewModel.clear() }
                !typing -> BarIcon(LightIcons.SEARCH, "Search") { viewModel.setTyping(true) }
                else -> Box(Modifier.width(1f.gridUnitsAsDp()))
            }
        }
    }

    @Composable
    private fun BarIcon(icon: LightIconConfiguration, description: String, onClick: () -> Unit) {
        Box(
            modifier = Modifier.fillMaxHeight().width(4f.gridUnitsAsDp()).lightClickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            LightIcon(icon = icon, size = 2f, contentDescription = description)
        }
    }

    @Composable
    private fun RecipeRow(recipe: RecipeListItem) {
        LightText(
            text = recipe.name,
            variant = LightTextVariant.Copy,
            lineHeight = WRAPPED_LINE_HEIGHT,
            modifier = Modifier
                .fillMaxWidth()
                .lightClickable { navigateTo(screenFactory = { RecipeScreen(it, recipe.slug, recipe.name) }) }
                .padding(vertical = 0.75f.gridUnitsAsDp()),
        )
    }
}
