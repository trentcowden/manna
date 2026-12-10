package com.trentcowden.mealie.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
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
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.mealie.AppInit
import com.trentcowden.mealie.api.Recipe
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.sync.Sync
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class RecipeUiState(
    /** False until the database first answers. Nothing is drawn before then, so no state flashes by. */
    val loaded: Boolean = false,
    val recipe: Recipe? = null,
    /** The title from the list, so the top bar is right even before the details arrive. */
    val name: String? = null,
    val error: String? = null,
)

class RecipeViewModel(private val slug: String) : LightViewModel<Unit>() {
    private val fetchError = MutableStateFlow<String?>(null)

    val ui: StateFlow<RecipeUiState> =
        combine(Sync.db.recipes().observeBySlug(slug), fetchError) { entity, error ->
            val recipe = entity?.let(Sync::decodeDetail)
            RecipeUiState(loaded = true, recipe = recipe, name = entity?.name, error = error.takeIf { recipe == null })
        }.stateIn(viewModelScope, SharingStarted.Eagerly, RecipeUiState())

    init {
        viewModelScope.launch {
            val stored = Sync.db.recipes().observeBySlug(slug).first()
            // Normally sync has already saved the details. If not (opened from the plan
            // before the first sync got to it), fetch just this one now.
            if (stored == null || Sync.decodeDetail(stored) == null) {
                fetchError.value = if (MealieStore.signIn.value == null) "Sign in in Settings first." else Sync.ensureRecipe(slug)
            }
        }
    }
}

/**
 * One recipe: its description, ingredients, steps and notes. Read only. [title] is the name the
 * opening screen already knows, so the top bar is right from the first frame.
 */
class RecipeScreen(
    sealedActivity: SealedLightActivity,
    private val slug: String,
    private val title: String? = null,
) :MealieScreen<Unit, RecipeViewModel>(sealedActivity) {

    override val viewModelClass = RecipeViewModel::class.java

    override fun createViewModel(): RecipeViewModel {
        AppInit.init(lightContext)
        return RecipeViewModel(slug)
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        MealieScreenScaffold {
            BackTopBar(title = ui.recipe?.name ?: ui.name ?: title ?: "Recipe", onBack = { goBack(null) })
            LightScrollView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 1f.gridUnitsAsDp()),
                scrollState = rememberScrollState(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(end = 1f.gridUnitsAsDp())) {
                    val recipe = ui.recipe
                    val error = ui.error
                    when {
                        !ui.loaded -> Unit
                        recipe != null -> RecipeBody(recipe)
                        error != null -> LightText(text = error, variant = LightTextVariant.Detail)
                        else -> LightText(text = "Loading…", variant = LightTextVariant.Paragraph)
                    }
                }
            }
        }
    }

    /**
     * A numbered item with a hanging margin, as in the Obsidian tool: the number sits in a
     * fixed-width column on the left and every line of the text lines up to its right, so the
     * numbers scan down the page.
     */
    @Composable
    private fun NumberedRow(
        number: String,
        modifier: Modifier = Modifier,
        content: @Composable ColumnScope.() -> Unit,
    ) {
        Row(modifier = modifier.fillMaxWidth()) {
            LightText(
                text = number,
                variant = LightTextVariant.Paragraph,
                modifier = Modifier.width(1.6f.gridUnitsAsDp()),
            )
            Column(modifier = Modifier.weight(1f), content = content)
        }
    }

    /** A section heading with clear space above it, so the last item before it reads as separate. */
    @Composable
    private fun SectionLabel(text: String, topGap: Float = 2.5f) {
        LightText(
            text = text,
            variant = LightTextVariant.Detail,
            modifier = Modifier.padding(top = topGap.gridUnitsAsDp(), bottom = 1f.gridUnitsAsDp()),
        )
    }

    @Composable
    private fun RecipeBody(recipe: Recipe) {
        val gap = Modifier.padding(bottom = 1.25f.gridUnitsAsDp())
        if (recipe.description.isNotBlank()) {
            LightText(text = recipe.description, variant = LightTextVariant.Paragraph, lighten = true, modifier = gap)
        }

        if (recipe.recipeIngredient.isNotEmpty()) {
            // No gap when nothing sits above it (no description).
            SectionLabel("INGREDIENTS", topGap = if (recipe.description.isBlank()) 0f else 2.5f)
            var currentSection: String? = null
            recipe.recipeIngredient.forEach { ingredient ->
                val section = ingredient.title?.takeIf { it.isNotBlank() }
                if (section != null && section != currentSection) {
                    LightText(
                        text = section,
                        variant = LightTextVariant.Detail,
                        lighten = true,
                        modifier = Modifier.padding(top = 0.5f.gridUnitsAsDp()),
                    )
                }
                currentSection = section
                LightText(
                    text = ingredient.text,
                    variant = LightTextVariant.Paragraph,
                    modifier = Modifier.padding(vertical = 0.25f.gridUnitsAsDp()),
                )
            }
        }

        if (recipe.recipeInstructions.isNotEmpty()) {
            SectionLabel("STEPS")
            recipe.recipeInstructions.forEachIndexed { index, step ->
                NumberedRow(number = "${index + 1}.", modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp())) {
                    step.title?.takeIf { it.isNotBlank() }?.let { title ->
                        LightText(text = title, variant = LightTextVariant.Paragraph)
                    }
                    LightText(text = step.text, variant = LightTextVariant.Paragraph)
                }
            }
        }

        recipe.notes.filter { it.text.isNotBlank() || it.title.isNotBlank() }.takeIf { it.isNotEmpty() }?.let { notes ->
            SectionLabel("NOTES")
            notes.forEach { note ->
                Column(modifier = Modifier.fillMaxWidth().padding(bottom = 1f.gridUnitsAsDp())) {
                    if (note.title.isNotBlank()) {
                        LightText(text = note.title, variant = LightTextVariant.Paragraph)
                    }
                    if (note.text.isNotBlank()) {
                        LightText(text = note.text, variant = LightTextVariant.Paragraph, lighten = true)
                    }
                }
            }
        }
    }
}
