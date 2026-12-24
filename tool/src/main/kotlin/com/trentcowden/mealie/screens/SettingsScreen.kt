package com.trentcowden.mealie.screens

import androidx.compose.foundation.layout.Box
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
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextField
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.trentcowden.mealie.AppInit
import com.trentcowden.mealie.api.MealieApi
import com.trentcowden.mealie.api.MealieClient
import com.trentcowden.mealie.api.MealieException
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.sync.Sync
import com.trentcowden.mealie.updatedLabel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SettingsUiState(
    val server: String = "",
    val username: String = "",
    val password: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

class SettingsViewModel : LightViewModel<Unit>() {
    private val _ui = MutableStateFlow(
        MealieStore.signIn.value.let { saved ->
            SettingsUiState(server = saved?.serverUrl.orEmpty(), username = saved?.username.orEmpty())
        },
    )
    val ui = _ui.asStateFlow()

    /** The current time, ticking each minute, so "Updated 3 min ago" stays true while open. */
    val clock = flow {
        while (true) {
            emit(System.currentTimeMillis())
            delay(60_000)
        }
    }

    fun setServer(value: String) = _ui.update { it.copy(server = value.trim(), error = null) }
    fun setUsername(value: String) = _ui.update { it.copy(username = value.trim(), error = null) }
    fun setPassword(value: String) = _ui.update { it.copy(password = value, error = null) }

    /** Trades the username and password for a token, keeps only the token, and starts a full download. */
    fun signIn() {
        val state = _ui.value
        if (state.busy) return
        val missing = when {
            state.server.isBlank() -> "Enter your server address."
            state.username.isBlank() -> "Enter your username."
            state.password.isEmpty() -> "Enter your password."
            else -> null
        }
        if (missing != null) {
            _ui.update { it.copy(error = missing) }
            return
        }
        _ui.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val base = MealieClient.normalizeServerUrl(state.server)
                    val token = MealieApi.login(base, state.username, state.password)
                    MealieStore.save(base, state.username, token)
                    base
                }
            }
            result.fold(
                onSuccess = { base ->
                    // Don't keep the password once it has done its job.
                    _ui.update { it.copy(busy = false, password = "", server = base) }
                    Sync.startOver()
                },
                onFailure = { e ->
                    _ui.update {
                        it.copy(busy = false, error = (e as? MealieException)?.message ?: "Couldn't save your sign-in on this phone. Try again.")
                    }
                },
            )
        }
    }

    fun signOut() {
        viewModelScope.launch {
            Sync.signOut()
            _ui.update { it.copy(password = "", error = null) }
        }
    }
}

/**
 * Signed out: the server address and sign-in form. Signed in: who and where, and when the
 * saved copy last updated. Nothing here changes data on the server.
 */
class SettingsScreen(sealedActivity: SealedLightActivity) :
    MealieScreen<Unit, SettingsViewModel>(sealedActivity) {

    override val viewModelClass = SettingsViewModel::class.java

    override fun createViewModel(): SettingsViewModel {
        AppInit.init(lightContext)
        return SettingsViewModel()
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        val saved by MealieStore.signIn.collectAsState()
        MealieScreenScaffold {
            BackTopBar(title = "Settings", onBack = { goBack(null) })
            LightScrollView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = 1f.gridUnitsAsDp()),
                scrollState = rememberScrollState(),
            ) {
                val signedIn = saved
                if (signedIn != null && !ui.busy) {
                    Info("Server", signedIn.serverUrl)
                    Info("Account", signedIn.username)
                    SyncStatusLine()
                } else {
                    SignInForm(ui)
                }
            }
            LightBottomBar(
                items = if (saved != null && !ui.busy) {
                    listOf(null, LightBarButton.Text(text = "SIGN OUT", onClick = ::confirmSignOut), null)
                } else {
                    listOf(null, LightBarButton.Text(text = "SIGN IN", onClick = { viewModel.signIn() }), null)
                },
            )
        }
    }

    @Composable
    private fun SignInForm(ui: SettingsUiState) {
        // Fields are locked while connecting, so a sign-in that finishes never
        // lands while an editor is on top.
        Field("Server:", ui.server, "https://mealie.example.com") {
            if (!ui.busy) edit("Server", ui.server, viewModel::setServer)
        }
        Field("Username:", ui.username, "your Mealie username") {
            if (!ui.busy) edit("Username", ui.username, viewModel::setUsername)
        }
        Field("Password:", "•".repeat(ui.password.length), "your Mealie password") {
            // The Light keyboard can't mask input, so start empty rather than
            // show a previously typed password.
            if (!ui.busy) edit("Password", "", viewModel::setPassword)
        }
        val status = when {
            ui.busy -> "Signing in…"
            ui.error != null -> ui.error
            else -> "Only your recipes and meal plan are read. Nothing on the server is changed."
        }
        LightText(
            text = status,
            variant = LightTextVariant.Detail,
            lighten = ui.error == null,
            modifier = Modifier.padding(top = 1f.gridUnitsAsDp()),
        )
    }

    /** Light's settings pattern (as in Weather): a small label over the value. */
    @Composable
    private fun Info(label: String, value: String) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 1.5f.gridUnitsAsDp())) {
            LightText(text = label, variant = LightTextVariant.Detail, lighten = true)
            LightText(text = value, variant = LightTextVariant.Copy, lineHeight = WRAPPED_LINE_HEIGHT)
        }
    }

    @Composable
    private fun SyncStatusLine() {
        val status by Sync.status.collectAsState()
        val now by viewModel.clock.collectAsState(initial = System.currentTimeMillis())
        val text = when {
            status.signedOut -> "Your sign-in no longer works. Sign out, then sign in again."
            status.recipesSyncing -> "Updating…"
            status.error != null -> status.error
            else -> updatedLabel(status.lastRecipeSync, now)
        }
        if (text != null) {
            LightText(text = text, variant = LightTextVariant.Detail, lighten = status.error == null && !status.signedOut)
        }
    }

    @Composable
    private fun Field(label: String, value: String, placeholder: String, onClick: () -> Unit) {
        Box(modifier = Modifier.padding(bottom = 1.5f.gridUnitsAsDp())) {
            LightTextField(
                label = label,
                value = value,
                placeholder = placeholder,
                onClick = onClick,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }

    private fun confirmSignOut() {
        navigateTo(screenFactory = { ConfirmSignOutScreen(it) }) { confirmed -> if (confirmed) viewModel.signOut() }
    }

    private fun edit(title: String, initial: String, onResult: (String) -> Unit) {
        navigateTo(
            screenFactory = { TextEditorScreen(it, EditorRequest(title = title, initialValue = initial)) },
            resultCallback = onResult,
        )
    }
}

/** The stock Light confirmation: a question, and the action in the bottom bar. Back cancels. */
class ConfirmSignOutScreen(sealedActivity: SealedLightActivity) : SimpleLightScreen<Boolean>(sealedActivity) {
    @Composable
    override fun Content() {
        MealieScreenScaffold {
            BackTopBar(title = "Sign out", onBack = { goBack(false) })
            CenteredMessage("Sign out? Your saved recipes and meal plan will be removed from this phone.")
            LightBottomBar(items = listOf(null, LightBarButton.Text(text = "SIGN OUT", onClick = { goBack(true) }), null))
        }
    }
}
