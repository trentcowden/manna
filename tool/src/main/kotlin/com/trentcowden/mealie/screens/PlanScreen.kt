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
import com.thelightphone.sdk.InitialScreen
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.SimpleLightScreen
import com.thelightphone.sdk.ui.LightBarButton
import com.thelightphone.sdk.ui.LightBottomBar
import com.thelightphone.sdk.ui.LightIcons
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.LightTopBar
import com.thelightphone.sdk.ui.LightTopBarCenter
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.mealie.AppInit
import com.trentcowden.mealie.PlanDay
import com.trentcowden.mealie.data.toPlanEntry
import com.trentcowden.mealie.dayLabel
import com.trentcowden.mealie.entryLabel
import com.trentcowden.mealie.groupByDay
import com.trentcowden.mealie.startOfWeek
import com.trentcowden.mealie.storage.MealieStore
import com.trentcowden.mealie.sync.Sync
import com.trentcowden.mealie.weekRangeLabel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate

/** The latest refresh of one week: whether it's still running and what went wrong, if anything. */
private data class Fetch(val week: LocalDate? = null, val running: Boolean = false, val error: String? = null)

data class PlanUiState(
    val start: LocalDate,
    /** The database has answered for this week. Nothing is drawn before then, so no state flashes by. */
    val ready: Boolean = false,
    /** The week's days, or null when this week has never been downloaded. */
    val days: List<PlanDay>? = null,
    val signedIn: Boolean = false,
    /** The saved sign-in no longer works. Shown on top of whatever is saved. */
    val signedOut: Boolean = false,
    val loading: Boolean = false,
    val error: String? = null,
) {
    val end: LocalDate get() = start.plusDays(DAYS_SHOWN - 1L)

    companion object {
        const val DAYS_SHOWN = 7
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class PlanViewModel : LightViewModel<Unit>() {
    private val start = MutableStateFlow(startOfWeek(LocalDate.now()))
    private val fetch = MutableStateFlow(Fetch())

    /** The visible week from the database, and whether all of its days have been downloaded. */
    private val stored = start.flatMapLatest { weekStart ->
        val first = weekStart.toString()
        val last = weekStart.plusDays(PlanUiState.DAYS_SHOWN - 1L).toString()
        val plan = Sync.db.plan()
        combine(plan.observeRange(first, last), plan.observeSyncedDayCount(first, last)) { rows, syncedDays ->
            val days = groupByDay(weekStart, PlanUiState.DAYS_SHOWN, rows.map { it.toPlanEntry() })
            weekStart to days.takeIf { syncedDays >= PlanUiState.DAYS_SHOWN }
        }
    }

    val ui: StateFlow<PlanUiState> =
        combine(start, stored, fetch, MealieStore.signIn, Sync.status) { weekStart, (storedWeek, days), latest, signIn, status ->
            val current = latest.week == weekStart
            PlanUiState(
                start = weekStart,
                // Until the database catches up with a week change, show nothing rather than the old week.
                ready = storedWeek == weekStart,
                days = days.takeIf { storedWeek == weekStart },
                signedIn = signIn != null,
                signedOut = status.signedOut,
                loading = current && latest.running,
                error = latest.error.takeIf { current },
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.Eagerly,
            PlanUiState(start = start.value, signedIn = MealieStore.signIn.value != null),
        )

    /** On open and on every return to the tool. */
    override fun onScreenShow(screen: SimpleLightScreen<Unit>) {
        super.onScreenShow(screen)
        refresh()
        Sync.refreshRecipesInBackground()
    }

    /** Moves the visible week by [weeks] (negative goes back). Weeks run Sunday to Saturday. */
    fun moveWeeks(weeks: Long) {
        start.update { it.plusDays(weeks * PlanUiState.DAYS_SHOWN) }
        refresh()
    }

    fun refresh() {
        if (MealieStore.signIn.value == null) return
        val week = start.value
        fetch.value = Fetch(week = week, running = true)
        viewModelScope.launch {
            val error = Sync.refreshPlanAround(week)
            // Only record the outcome if the user is still on that week.
            fetch.update { if (it.week == week) Fetch(week = week, running = false, error = error) else it }
        }
    }
}

/** The home screen: a week of the meal plan, laid out like Light's calendar. */
@InitialScreen
class PlanScreen(sealedActivity: SealedLightActivity) :
    MealieScreen<Unit, PlanViewModel>(sealedActivity) {

    override val viewModelClass = PlanViewModel::class.java

    override fun createViewModel(): PlanViewModel {
        AppInit.init(lightContext)
        return PlanViewModel()
    }

    @Composable
    override fun ScreenContent() {
        val ui by viewModel.ui.collectAsState()
        MealieScreenScaffold {
            LightTopBar(
                leftButton = LightBarButton.LightIcon(
                    icon = LightIcons.BACK,
                    onClick = { viewModel.moveWeeks(-1) },
                    contentDescription = "Previous week",
                ),
                center = LightTopBarCenter.Text(weekRangeLabel(ui.start, ui.end)),
                rightButton = LightBarButton.LightIcon(
                    icon = LightIcons.ARROW_RIGHT,
                    onClick = { viewModel.moveWeeks(1) },
                    contentDescription = "Next week",
                ),
                modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
            )
            LightScrollView(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(start = 1f.gridUnitsAsDp()),
                scrollState = rememberScrollState(),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(end = 1f.gridUnitsAsDp())) {
                    PlanBody(ui)
                }
            }
            LightBottomBar(
                items = listOf(
                    LightBarButton.LightIcon(
                        icon = LightIcons.SETTINGS,
                        onClick = { navigateTo(screenFactory = { SettingsScreen(it) }) },
                        contentDescription = "Settings",
                    ),
                    null,
                    LightBarButton.LightIcon(
                        icon = LightIcons.SEARCH,
                        onClick = { navigateTo(screenFactory = { RecipesScreen(it) }) },
                        contentDescription = "Recipes",
                    ),
                ),
            )
        }
    }

    @Composable
    private fun PlanBody(ui: PlanUiState) {
        if (!ui.signedIn) {
            LightText(text = "Sign in to see your meal plan. Tap the gear icon.", variant = LightTextVariant.Copy)
            return
        }
        if (!ui.ready) return
        if (ui.signedOut) {
            LightText(
                text = "Signed out. Sign in again in Settings.",
                variant = LightTextVariant.Detail,
                modifier = Modifier.padding(bottom = 1f.gridUnitsAsDp()),
            )
        }
        val days = ui.days
        when {
            days != null -> days.forEach { day -> DayBlock(day) }
            ui.signedOut -> Unit // said above
            ui.error != null -> LightText(text = ui.error, variant = LightTextVariant.Copy)
            else -> LightText(text = "Loading…", variant = LightTextVariant.Copy)
        }
    }

    @Composable
    private fun DayBlock(day: PlanDay) {
        Column(modifier = Modifier.fillMaxWidth().padding(bottom = 1.25f.gridUnitsAsDp())) {
            LightText(text = dayLabel(day.date), variant = LightTextVariant.Detail, lighten = true)
            if (day.entries.isEmpty()) {
                LightText(text = "nothing planned", variant = LightTextVariant.Copy, lighten = true)
            }
            day.entries.forEach { entry ->
                val slug = entry.recipe?.slug?.takeIf { it.isNotBlank() }
                val rowModifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 0.25f.gridUnitsAsDp())
                    .let { if (slug != null) it.lightClickable { navigateTo(screenFactory = { RecipeScreen(it, slug, entry.recipe?.name) }) } else it }
                LightText(
                    text = entryLabel(entry),
                    variant = LightTextVariant.Copy,
                    lineHeight = WRAPPED_LINE_HEIGHT,
                    modifier = rowModifier,
                )
            }
        }
    }
}
