package com.trentcowden.mealie

import kotlin.test.Test
import kotlin.test.assertEquals

class ScalingTest {
    private fun check(scale: Double, vararg cases: Pair<String, String>) =
        cases.forEach { (from, to) -> assertEquals(to, scaleIngredient(from, scale), "$from at $scale") }

    @Test
    fun originalSizeIsLeftExactlyAsMealieWroteIt() = check(1.0, "1 /2 cup wine" to "1 /2 cup wine", "0.50 l water" to "0.50 l water")

    @Test
    fun readsEveryWayAnAmountIsWritten() = check(
        2.0,
        "1 ³/₄ cups buttermilk" to "3 ¹/₂ cups buttermilk",
        "1 1/2 cups rice" to "3 cups rice",
        "1½ cups rice" to "3 cups rice",
        "½ cup rice" to "1 cup rice",
        "1 /2 cup dry white wine" to "1 cup dry white wine",
        "³/₄ teaspoon salt" to "1 ¹/₂ teaspoons salt",
        "5-6 oz almonds" to "10-12 oz almonds",
        "3 to 4 lbs chicken thighs" to "6 to 8 lbs chicken thighs",
        "1.5 kg beef" to "3 kg beef",
        "1,000 g flour" to "2000 g flour",
        "119 grams water cold" to "238 grams water cold",
        "3" to "6",
    )

    @Test
    fun usesKitchenFractionsAndDecimalsForMetric() = check(
        0.5,
        "1 cup sugar" to "¹/₂ cup sugar",
        "¹/₃ cup honey" to "¹/₆ cup honey",
        "¹/₈ teaspoon salt" to "¹/₁₆ teaspoon salt",
        "3 eggs large" to "1 ¹/₂ eggs large",
        "5 grams yeast" to "2.5 grams yeast",
        "125 g butter" to "63 g butter",
    )

    @Test
    fun unitsAgreeWithTheNewAmount() {
        check(2.0, "1 cup orzo" to "2 cups orzo", "1 clove garlic" to "2 cloves garlic", "1 zucchini small" to "2 zucchini small")
        check(0.5, "2 cups stock" to "1 cup stock", "2 eggs" to "1 egg", "2 bay leaves" to "1 bay leaves")
    }

    @Test
    fun linesWithoutAnAmountDontChange() = check(
        2.0,
        "Salt & pepper to taste" to "Salt & pepper to taste",
        "**Filling**" to "**Filling**",
        "2-inch piece ginger" to "2-inch piece ginger",
        "1\" piece ginger" to "1\" piece ginger",
        "2% milk" to "2% milk",
        "" to "",
    )

    @Test
    fun repeatedAmountsInBracketsFollowButSizesDont() = check(
        2.0,
        "2 cups (250 g) chopped chicken" to "4 cups (500 g) chopped chicken",
        "2 ³/₄ cups of flour (357 grams) measured" to "5 ¹/₂ cups of flour (714 grams) measured",
        "1 pound potato (1/2 kg) peeled" to "2 pounds potato (1 kg) peeled",
        "1 ¹/₂ cups (3 sticks) butter" to "3 cups (6 sticks) butter",
        "2 (6 oz) packages chocolate chips" to "4 (6 oz) packages chocolate chips",
        "1 can (14 oz) tomatoes" to "2 cans (14 oz) tomatoes",
        "1 package curry roux (7–8.4 oz, 200–240 g)" to "2 packages curry roux (7–8.4 oz, 200–240 g)",
        "2 pounds steaks (8 oz each)" to "4 pounds steaks (8 oz each)",
        "4 cups stock (Note 2)" to "8 cups stock (Note 2)",
    )

    @Test
    fun everyPartOfOneAmountIsScaled() = check(
        2.0,
        "4 cups plus 3 tablespoons (500g) flour" to "8 cups plus 6 tablespoons (1000g) flour",
        "2 kilograms / 4 lb beef cheeks" to "4 kilograms / 8 lbs beef cheeks",
        "400 grams /14oz coconut milk" to "800 grams /28oz coconut milk",
        "¹/₂ cup (114 g / 1 stick) butter" to "1 cup (228 g / 2 sticks) butter",
        "2 scant cups (450g) water" to "4 scant cups (900g) water",
        "About 1 cup (228 grams)" to "About 2 cups (456 grams)",
        "1 cup or more sugar" to "2 cups or more sugar",
    )

    @Test
    fun labels() = assertEquals(listOf("½×", "1×", "1½×", "2×", "3×", "4×"), RECIPE_SCALES.map(::scaleLabel))
}
