package com.trentcowden.manna.screens

import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.manna.AppInit
import com.trentcowden.manna.data.RecipeListItem
import com.trentcowden.manna.filterByName
import com.trentcowden.manna.storage.MannaStore
import com.trentcowden.manna.sync.Sync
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

    /** Kept here for the same reason: the screen's own state is discarded while a recipe is open. */
    val listState = LazyListState()

    /** The query the list was last scrolled to the top for. */
    var scrolledFor = ""

    val ui: StateFlow<RecipesUiState> =
        combine(
            snapshotFlow { text.text.toString().trim() },
            Sync.db.recipes().observeList(),
            MannaStore.signIn,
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
}

/**
 * All recipes, narrowed as you type. The keyboard is up from the start; scrolling the list or
 * pressing return puts it away, and tapping the search line brings it back.
 */
class RecipesScreen(private val sealedActivity: SealedLightActivity) :
    MannaScreen<Unit, RecipesViewModel>(sealedActivity) {

    override val viewModelClass = RecipesViewModel::class.java

    override fun createViewModel(): RecipesViewModel {
        AppInit.init(lightContext)
        return RecipesViewModel()
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        val typing by viewModel.typing.collectAsState()
        val listState = viewModel.listState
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
        MannaScreenScaffold {
            Box {
                LightTopBar(
                    leftButton = LightBarButton.LightIcon(icon = LightIcons.BACK, onClick = { goBack() }, contentDescription = "Back"),
                )
                SearchField(
                    state = viewModel.text,
                    showCursor = typing,
                    onTap = { viewModel.setTyping(true) },
                    modifier = Modifier
                        .matchParentSize()
                        .padding(start = FIELD_START_UNITS.gridUnitsAsDp(), end = 1f.gridUnitsAsDp()),
                )
            }
            val error = ui.error
            val message = when {
                !ui.loaded -> ""
                !ui.signedIn -> "Sign in in Settings first."
                // Nothing saved yet: first sync is running, or it failed.
                !ui.hasAny && ui.syncing -> "Loading…"
                !ui.hasAny && error != null -> error
                !ui.hasAny -> "No recipes yet."
                else -> null
            }
            if (message != null) {
                CenteredMessage(message)
            } else {
                LongList(
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp()),
                    listState = listState,
                ) {
                    if (ui.shown.isEmpty()) item { ListRow("No matches", lighten = true) }
                    items(ui.shown, key = { it.id }) { recipe ->
                        ListRow(
                            recipe.name,
                            Modifier.lightClickable { navigateTo(screenFactory = { RecipeScreen(it, recipe.slug, recipe.name) }) },
                        )
                    }
                }
            }
            if (typing) {
                SearchKeyboard(viewModel.text, sealedActivity.vibrator, onReturn = { viewModel.setTyping(false) })
            }
        }
    }

    /** Rows are Light's usual 3 units, or taller for a name that wraps. */
    @Composable
    private fun ListRow(text: String, modifier: Modifier = Modifier, lighten: Boolean = false) {
        Box(
            contentAlignment = Alignment.CenterStart,
            modifier = modifier
                .fillMaxWidth()
                .heightIn(min = ROW_HEIGHT_UNITS.gridUnitsAsDp())
                .padding(vertical = 0.5f.gridUnitsAsDp()),
        ) {
            LightText(text = text, variant = LightTextVariant.Fine, lighten = lighten, lineHeight = WRAPPED_LINE_HEIGHT)
        }
    }

    private companion object {
        const val ROW_HEIGHT_UNITS = 3f

        /** Clears the back arrow. */
        const val FIELD_START_UNITS = 4f
    }
}
