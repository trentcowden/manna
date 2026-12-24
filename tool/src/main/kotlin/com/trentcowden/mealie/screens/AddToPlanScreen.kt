package com.trentcowden.mealie.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.viewModelScope
import com.thelightphone.sdk.LightViewModel
import com.thelightphone.sdk.SealedLightActivity
import com.thelightphone.sdk.ui.LightFullscreenModal
import com.thelightphone.sdk.ui.LightScrollView
import com.thelightphone.sdk.ui.LightText
import com.thelightphone.sdk.ui.LightTextVariant
import com.thelightphone.sdk.ui.gridUnitsAsDp
import com.thelightphone.sdk.ui.lightClickable
import com.trentcowden.mealie.AppInit
import com.trentcowden.mealie.PlanDay
import com.trentcowden.mealie.data.toPlanEntry
import com.trentcowden.mealie.dayLabel
import com.trentcowden.mealie.entryLabel
import com.trentcowden.mealie.groupByDay
import com.trentcowden.mealie.plannableDays
import com.trentcowden.mealie.sync.Sync
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate

/** Where adding stands. Nothing here means the user is still choosing a day. */
sealed interface AddState {
    data object Choosing : AddState
    data object Adding : AddState
    data class Added(val date: LocalDate) : AddState
    data class Failed(val message: String) : AddState
}

class AddToPlanViewModel(private val recipeId: String) : LightViewModel<Unit>() {
    private val dates = plannableDays(LocalDate.now())

    /** Each day with what's already planned on it, from the saved plan. */
    val days: StateFlow<List<PlanDay>> =
        Sync.db.plan().observeRange(dates.first().toString(), dates.last().toString())
            .map { rows -> groupByDay(dates.first(), dates.size, rows.map { it.toPlanEntry() }) }
            .stateIn(viewModelScope, SharingStarted.Eagerly, dates.map { PlanDay(it, emptyList()) })

    private val _state = MutableStateFlow<AddState>(AddState.Choosing)
    val state = _state.asStateFlow()

    init {
        viewModelScope.launch { Sync.refreshPlanAround(dates.first()) }
    }

    fun add(date: LocalDate) {
        if (_state.value != AddState.Choosing) return
        _state.value = AddState.Adding
        viewModelScope.launch {
            val error = Sync.addToPlan(date, recipeId)
            _state.value = if (error == null) AddState.Added(date) else AddState.Failed(error)
        }
    }

    fun chooseAgain() {
        _state.value = AddState.Choosing
    }
}

/** Picks a day, today to the end of next week, and puts the recipe on the server's plan as dinner. */
class AddToPlanScreen(
    sealedActivity: SealedLightActivity,
    private val recipeId: String,
) : MealieScreen<Unit, AddToPlanViewModel>(sealedActivity) {

    override val viewModelClass = AddToPlanViewModel::class.java

    override fun createViewModel(): AddToPlanViewModel {
        AppInit.init(lightContext)
        return AddToPlanViewModel(recipeId)
    }

    @Composable
    override fun ScreenContent() {
        val state by viewModel.state.collectAsState()
        val days by viewModel.days.collectAsState()
        MealieScreenScaffold {
            when (val now = state) {
                is AddState.Added -> LightFullscreenModal(message = "Added to ${dayLabel(now.date)}.", onClose = { goBack() })
                is AddState.Failed -> LightFullscreenModal(message = now.message, onClose = viewModel::chooseAgain)
                AddState.Adding -> {
                    BackTopBar(title = "Add to meal plan", onBack = { goBack() })
                    CenteredMessage("Adding…")
                }
                AddState.Choosing -> {
                    BackTopBar(title = "Add to meal plan", onBack = { goBack() })
                    LightScrollView(modifier = Modifier.weight(1f).fillMaxWidth().padding(start = 1f.gridUnitsAsDp())) {
                        days.forEach { day -> DayRow(day) }
                    }
                }
            }
        }
    }

    @Composable
    private fun DayRow(day: PlanDay) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .lightClickable { viewModel.add(day.date) }
                .padding(vertical = 0.75f.gridUnitsAsDp()),
        ) {
            LightText(text = dayLabel(day.date), variant = LightTextVariant.Copy)
            day.entries.forEach { entry ->
                LightText(
                    text = entryLabel(entry),
                    variant = LightTextVariant.Detail,
                    lighten = true,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
