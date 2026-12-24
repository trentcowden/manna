package com.trentcowden.mealie.api

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** One page of a Mealie list endpoint. Only the fields the tool reads are declared. */
@Serializable
data class Page<T>(
    val items: List<T> = emptyList(),
    @SerialName("total_pages") val totalPages: Int = 1,
)

@Serializable
data class TokenResponse(
    @SerialName("access_token") val accessToken: String = "",
)

/** A meal plan entry for one day: a recipe, or free text ("Leftovers") when [recipe] is null. */
@Serializable
data class PlanEntry(
    val id: Long = 0,
    val date: String = "",
    val entryType: String = "dinner",
    val title: String = "",
    val text: String = "",
    val recipe: PlanRecipe? = null,
)

/** A recipe to put on the plan. No defaults, so every field is sent: Mealie's own default meal is breakfast. */
@Serializable
data class NewPlanEntry(
    val date: String,
    val entryType: String,
    val recipeId: String,
)

@Serializable
data class PlanRecipe(
    val id: String = "",
    val name: String = "",
    val slug: String = "",
)

@Serializable
data class RecipeSummary(
    val id: String = "",
    val name: String = "",
    val slug: String = "",
    val description: String = "",
    /** Changes whenever the recipe is edited; sync compares it to decide what to download. */
    val updatedAt: String? = null,
)

@Serializable
data class Recipe(
    val id: String = "",
    val name: String = "",
    val slug: String = "",
    val description: String = "",
    val updatedAt: String? = null,
    val recipeIngredient: List<Ingredient> = emptyList(),
    val recipeInstructions: List<Instruction> = emptyList(),
    val notes: List<RecipeNote> = emptyList(),
)

/** [title] is the section heading the ingredient sits under (e.g. "Dressing"), if any. */
@Serializable
data class Ingredient(
    val title: String? = null,
    val note: String? = null,
    val display: String? = null,
) {
    /** What to show for this line: Mealie's computed text, falling back to the raw note. */
    val text: String get() = display?.takeIf { it.isNotBlank() } ?: note.orEmpty()
}

@Serializable
data class Instruction(
    val title: String? = null,
    val text: String = "",
)

@Serializable
data class RecipeNote(
    val title: String = "",
    val text: String = "",
)
