package com.trentcowden.mealie.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import com.thelightphone.sdk.LightScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.textentry.LightTextEditResult
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTheme
import com.thelightphone.sdk.ui.LightThemeController
import com.thelightphone.sdk.ui.LightThemeTokens
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarButton
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.mealie.AppInit

/** Base for this tool's screens: wires up the stores and sync before the view model needs them. */
abstract class MealieScreen<R, VM : LightViewModel<R>>(
    sealedActivity: SealedLightActivity,
) : LightScreen<R, VM>(sealedActivity) {

    override fun willShow() {
        super.willShow()
        AppInit.init(lightContext)
    }

    @Composable
    final override fun Content() {
        ScreenContent()
    }

    @Composable
    abstract fun ScreenContent()
}

/**
 * Theme and background every screen shares (LightActivity doesn't theme screens itself).
 */
@Composable
fun MealieScreenScaffold(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val themeColors by LightThemeController.colors.collectAsState()
    LightTheme(colors = themeColors) {
        Column(
            modifier = modifier
                .fillMaxSize()
                .background(LightThemeTokens.colors.background),
            content = content,
        )
    }
}

/** Top bar with a back arrow and a title: the stock Light sub-screen header. */
@Composable
fun BackTopBar(title: String, onBack: () -> Unit, rightButton: LightTopBarButton? = null) {
    LightTopBar(
        leftButton = LightBarButton.LightIcon(
            icon = LightIcons.BACK,
            onClick = onBack,
            contentDescription = "Back",
        ),
        center = LightTopBarCenter.Text(title),
        rightButton = rightButton,
        modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
    )
}

/** Centered message filling the remaining space: loading, empty, or error states. */
@Composable
fun ColumnScope.CenteredMessage(text: String) {
    Box(
        modifier = Modifier
            .weight(1f)
            .fillMaxWidth()
            .padding(horizontal = 2f.gridUnitsAsDp()),
        contentAlignment = Alignment.Center,
    ) {
        LightText(text = text, variant = LightTextVariant.Copy, align = TextAlign.Center)
    }
}

/**
 * Line height for text that wraps: Light's styles use 1.5× (made for single lines), which
 * splits a two-line title into two far-apart lines.
 */
val WRAPPED_LINE_HEIGHT = 1.15.em

/** One line of text in Light's editor, typed exactly as is. [onResult] doesn't run when the user goes back. */
fun SimpleLightScreen<*>.editLine(title: String, initial: String, password: Boolean = false, onResult: (String) -> Unit) {
    editText(
        title = title,
        text = initial,
        singleLine = true,
        autoCapitalize = false,
        password = password,
        submitLabel = "DONE",
    ) { result -> if (result is LightTextEditResult.Submitted) onResult(result.text) }
}
