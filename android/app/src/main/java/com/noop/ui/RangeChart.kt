package com.noop.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.noop.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Selfband: the date windows the range chart offers. */
enum class ChartRange(val days: Int, val labelRes: Int) {
    WEEK(7, R.string.range_7d),
    MONTH(30, R.string.range_30d),
    QUARTER(90, R.string.range_90d),
}

/** Pure helpers behind [RangeChart], kept apart so they are unit-tested without Compose. */
object RangeChartLogic {
    /** One value per calendar day for the [days] days ending on [today], oldest first; missing days are null. */
    fun window(values: Map<LocalDate, Double>, days: Int, today: LocalDate): List<Pair<LocalDate, Double?>> =
        (days - 1 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            d to values[d]
        }

    /** Mean of the days that have a value, or null when none do. */
    fun average(points: List<Pair<LocalDate, Double?>>): Double? =
        points.mapNotNull { it.second }.takeIf { it.isNotEmpty() }?.average()

    /** The bar under a finger at [x] on a chart [width] wide holding [count] bars. */
    fun indexAt(x: Float, width: Float, count: Int): Int {
        if (count <= 0 || width <= 0f) return 0
        return ((x / width) * count).toInt().coerceIn(0, count - 1)
    }
}

/**
 * Selfband: a bar chart over one daily metric with 7 / 30 / 90-day chips and press-and-hold read-out.
 * Holding a finger on the chart shows that day's value in the header; letting go returns to the average.
 */
@Composable
fun RangeChart(
    title: String,
    values: Map<LocalDate, Double>,
    color: Color,
    format: (Double) -> String,
    modifier: Modifier = Modifier,
    today: LocalDate = LocalDate.now(),
    initial: ChartRange = ChartRange.WEEK,
) {
    var range by rememberSaveable { mutableStateOf(initial) }
    var held by remember { mutableStateOf<Int?>(null) }
    val points = remember(values, range, today) { RangeChartLogic.window(values, range.days, today) }
    val avg = remember(points) { RangeChartLogic.average(points) }
    val max = points.mapNotNull { it.second }.maxOrNull()?.takeIf { it > 0 } ?: 1.0
    val heldPoint = held?.let { points.getOrNull(it) }
    val dayFormat = remember { DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()) }

    NoopCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(title.uppercase(), style = NoopType.overline, color = Palette.textSecondary)
                    val shown = if (heldPoint != null) heldPoint.second else avg
                    Text(
                        shown?.let(format) ?: "–",
                        style = NoopType.title2, color = Palette.textPrimary,
                    )
                    Text(
                        if (heldPoint != null) heldPoint.first.format(dayFormat)
                        else stringResource(R.string.range_average, range.days),
                        style = NoopType.footnote, color = Palette.textTertiary,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space4)) {
                    ChartRange.entries.forEach { r ->
                        val on = r == range
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (on) Palette.accentMuted else Color.Transparent)
                                .clickable { range = r; held = null }
                                .padding(horizontal = Metrics.space10, vertical = Metrics.space4),
                        ) {
                            Text(
                                stringResource(r.labelRes),
                                style = NoopType.caption.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
                                color = if (on) Palette.accent else Palette.textSecondary,
                            )
                        }
                    }
                }
            }
            val avgLine = Palette.textTertiary
            val track = Palette.textTertiary.copy(alpha = 0.12f)
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .pointerInput(points.size) {
                        awaitEachGesture {
                            val down = awaitFirstDown()
                            held = RangeChartLogic.indexAt(down.position.x, size.width.toFloat(), points.size)
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: break
                                if (!change.pressed) break
                                held = RangeChartLogic.indexAt(change.position.x, size.width.toFloat(), points.size)
                                change.consume()
                            }
                            held = null
                        }
                    },
            ) {
                val n = points.size
                val slot = size.width / n
                val barW = (slot * 0.62f).coerceAtLeast(1.5f)
                val radius = CornerRadius(barW / 2f, barW / 2f)
                points.forEachIndexed { i, (_, v) ->
                    val x = i * slot + (slot - barW) / 2f
                    drawRoundRect(track, Offset(x, 0f), Size(barW, size.height), radius)
                    if (v != null && v > 0) {
                        val h = (v / max).toFloat().coerceIn(0.02f, 1f) * size.height
                        val c = if (held == null || held == i) color else color.copy(alpha = 0.35f)
                        drawRoundRect(c, Offset(x, size.height - h), Size(barW, h), radius)
                    }
                }
                avg?.let {
                    val y = size.height - (it / max).toFloat().coerceIn(0f, 1f) * size.height
                    drawLine(
                        avgLine, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
                    )
                }
            }
            Text(
                stringResource(R.string.range_hold_hint),
                style = NoopType.caption, color = Palette.textTertiary,
            )
        }
    }
}
