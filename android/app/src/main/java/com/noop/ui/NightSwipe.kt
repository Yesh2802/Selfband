package com.noop.ui

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable

/**
 * Selfband: swipe between days or nights. Swiping right goes back in time (offset + 1, older), swiping
 * left comes forward (offset - 1, newer), bounded to [0, lastIndex]. A drag shorter than the threshold
 * leaves the offset alone. Children that consume horizontal drags (charts, carousels) keep them.
 */
object NightSwipe {
    val THRESHOLD: Dp = 72.dp

    fun target(offset: Int, dragPx: Float, thresholdPx: Float, lastIndex: Int): Int {
        if (lastIndex <= 0) return offset.coerceAtLeast(0)
        val next = when {
            dragPx >= thresholdPx -> offset + 1
            dragPx <= -thresholdPx -> offset - 1
            else -> offset
        }
        return next.coerceIn(0, lastIndex)
    }
}

@Composable
fun Modifier.swipeBetweenNights(offset: Int, lastIndex: Int, onNavigate: (Int) -> Unit): Modifier {
    val thresholdPx = with(LocalDensity.current) { NightSwipe.THRESHOLD.toPx() }
    val currentOffset = rememberUpdatedState(offset)
    val currentLast = rememberUpdatedState(lastIndex)
    val currentNavigate = rememberUpdatedState(onNavigate)
    return this.pointerInput(thresholdPx) {
        var total = 0f
        detectHorizontalDragGestures(
            onDragStart = { total = 0f },
            onDragCancel = { total = 0f },
            onDragEnd = {
                val next = NightSwipe.target(currentOffset.value, total, thresholdPx, currentLast.value)
                if (next != currentOffset.value) currentNavigate.value(next)
                total = 0f
            },
            onHorizontalDrag = { change, dx ->
                total += dx
                change.consume()
            },
        )
    }
}
