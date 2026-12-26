package com.trentcowden.manna.screens

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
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
 *
 * The SDK also narrows the rows when it shows the scroll bar. In a list about
 * one screen long that can wrap a row, which changes whether the bar is needed,
 * so the layout jumps. The bar's space is kept free here either way.
 */
@Composable
fun LongList(
    modifier: Modifier = Modifier,
    listState: LazyListState = rememberLazyListState(),
    content: LazyListScope.() -> Unit,
) {
    val unitPx = with(LocalDensity.current) { 1f.gridUnitsAsDp().toPx() }
    var averageHeight by remember {
        // A list you come back to starts from the rows it last showed, so the
        // scroll bar doesn't flicker.
        val seen = Snapshot.withoutReadObservation { listState.layoutInfo.visibleItemsInfo.map { it.size } }
        mutableFloatStateOf(if (seen.isEmpty()) INITIAL_ROW_HEIGHT else seen.average().toFloat() / unitPx)
    }
    LaunchedEffect(listState, unitPx) {
        val heights = mutableMapOf<Any, Int>()
        var count = 0
        snapshotFlow {
            listState.layoutInfo.run { totalItemsCount to visibleItemsInfo.map { it.key to it.size } }
        }.collect { (total, visible) ->
            // Different rows (a search was narrowed): the old ones say nothing about these.
            if (total != count) heights.clear()
            count = total
            visible.forEach { (key, size) -> heights[key] = size }
            if (heights.isNotEmpty()) {
                val average = heights.values.average().toFloat() / unitPx
                // Ignore tiny changes so the scroll bar doesn't twitch.
                if (kotlin.math.abs(average - averageHeight) > averageHeight * 0.02f) averageHeight = average
            }
        }
    }
    // The same sum the SDK does to decide whether to show its scroll bar.
    val scrollBarHidden by remember(listState, unitPx) {
        derivedStateOf {
            listState.layoutInfo.run { totalItemsCount * averageHeight * unitPx <= viewportSize.height }
        }
    }
    LightLazyScrollView(
        modifier = if (scrollBarHidden) modifier.padding(end = SCROLL_BAR_SPACE.gridUnitsAsDp()) else modifier,
        listState = listState,
        uniformItemHeightGridUnits = averageHeight,
        content = content,
    )
}

/** What the SDK takes from the rows' width when it shows the scroll bar: the bar and a gap (grid units). */
private const val SCROLL_BAR_SPACE = 4f

/** Starting guess for a row's height (grid units) until real rows are measured. */
private const val INITIAL_ROW_HEIGHT = 3f
