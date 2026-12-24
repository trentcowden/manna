package com.trentcowden.mealie.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable

data class Choice<T : Any>(val label: String, val value: T)

/**
 * A list of options in the stock Light style, with the current one underlined. Used for the
 * recipe's ☰ menu and for picking a scale. Returns the chosen value, or nothing on back.
 */
class ChoiceScreen<T : Any>(
    sealedActivity: SealedLightActivity,
    private val title: String,
    private val choices: List<Choice<T>>,
    private val selected: T? = null,
) : SimpleLightScreen<T>(sealedActivity) {
    @Composable
    override fun Content() {
        MealieScreenScaffold {
            BackTopBar(title = title, onBack = { goBack() })
            LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp())) {
                choices.forEach { choice ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .lightClickable { goBack(choice.value) }
                            .padding(vertical = 0.75f.gridUnitsAsDp()),
                    ) {
                        LightText(
                            text = choice.label,
                            variant = LightTextVariant.Heading,
                            underline = choice.value == selected,
                        )
                    }
                }
            }
        }
    }
}
