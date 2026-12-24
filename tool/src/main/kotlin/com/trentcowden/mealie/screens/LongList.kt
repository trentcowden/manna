package com.trentcowden.mealie.screens

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import com.thelightphone.sdk.ui.LightLazyScrollView
import com.thelightphone.sdk.ui.gridUnitsAsDp

/**
 * A lazily composed list, so thousands of rows scroll as smoothly as ten.
 *
 * The SDK's lazy list sizes its scroll bar from one fixed item height. Real
 * rows vary (wrapped titles, optional lines), so this feeds it the average
 * height of the rows seen so far. Give every item a stable `key`.
 */
@Composable
fun LongList(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val unitPx = with(LocalDensity.current) { 1f.gridUnitsAsDp().toPx() }
    var averageHeight by remember { mutableFloatStateOf(INITIAL_ROW_HEIGHT) }
    LaunchedEffect(listState, unitPx) {
        val heights = mutableMapOf<Any, Int>()
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.map { it.key to it.size } }.collect { visible ->
            visible.forEach { (key, size) -> heights[key] = size }
            if (heights.isNotEmpty()) {
                val average = heights.values.average().toFloat() / unitPx
                // Ignore tiny changes so the scroll bar doesn't twitch.
                if (kotlin.math.abs(average - averageHeight) > averageHeight * 0.02f) averageHeight = average
            }
        }
    }
    LightLazyScrollView(
        modifier = modifier,
        listState = listState,
        uniformItemHeightGridUnits = averageHeight,
        content = content,
    )
}

/** Starting guess for a row's height (grid units) until real rows are measured. */
private const val INITIAL_ROW_HEIGHT = 3f
