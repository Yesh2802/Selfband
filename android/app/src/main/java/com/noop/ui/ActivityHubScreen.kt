package com.noop.ui

import android.text.format.DateUtils
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.data.DailyMetric
import com.noop.data.WorkoutRow
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * Selfband: the Activity tab. Today's Effort, steps and active calories at a glance, Effort and steps over
 * 7 / 30 / 90 days, and the latest workouts, with the full Workouts screen one tap away.
 */
@Composable
fun ActivityHubScreen(vm: AppViewModel, onOpenWorkouts: () -> Unit) {
    val context = LocalContext.current
    val today by vm.today.collectAsStateWithLifecycle()
    val days by vm.recentDays.collectAsStateWithLifecycle()
    val workouts by vm.workouts.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadWorkouts() }
    val scale = remember { UnitPrefs.effortScale(context) }
    ActivityHubContent(
        today = today ?: days.lastOrNull()?.takeIf { it.day == LocalDate.now().toString() },
        days = days,
        workouts = workouts,
        scale = scale,
        onOpenWorkouts = onOpenWorkouts,
    )
}

@Composable
internal fun ActivityHubContent(
    today: DailyMetric?,
    days: List<DailyMetric>,
    workouts: List<WorkoutRow>,
    scale: EffortScale,
    onOpenWorkouts: () -> Unit,
    todayDate: LocalDate = LocalDate.now(),
) {
    val effortByDay = remember(days) { ActivityHub.series(days) { it.strain } }
    val stepsByDay = remember(days) { ActivityHub.series(days) { it.steps?.toDouble() } }
    ScreenScaffold(
        title = stringResource(R.string.nav_activity),
        subtitle = stringResource(R.string.activity_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.sectionGap)) {
            TodayActivityCard(today, scale)
            RangeChart(
                title = stringResource(R.string.activity_effort),
                values = effortByDay,
                color = Palette.effortColor,
                format = { UnitFormatter.effortDisplay(it, scale) },
                today = todayDate,
            )
            if (stepsByDay.isNotEmpty()) {
                RangeChart(
                    title = stringResource(R.string.activity_steps),
                    values = stepsByDay,
                    color = Palette.accent,
                    format = { "%,d".format(it.roundToInt()) },
                    today = todayDate,
                )
            }
            SectionHeader(stringResource(R.string.activity_recent))
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                    val recent = workouts.take(ActivityHub.RECENT_COUNT)
                    if (recent.isEmpty()) {
                        Text(
                            stringResource(R.string.activity_no_workouts),
                            style = NoopType.body, color = Palette.textSecondary,
                        )
                    }
                    recent.forEach { WorkoutLine(it, scale) }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(Metrics.cornerSm))
                            .clickable(onClick = onOpenWorkouts)
                            .padding(vertical = Metrics.space8),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            stringResource(R.string.activity_all_workouts),
                            style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                            color = Palette.accent,
                            modifier = Modifier.weight(1f),
                        )
                        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = Palette.accent)
                    }
                }
            }
        }
    }
}

@Composable
private fun TodayActivityCard(today: DailyMetric?, scale: EffortScale) {
    NoopCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val effort = today?.strain
            GlowRing(
                fraction = ((effort ?: 0.0) / 100.0).toFloat(),
                value = effort ?: 0.0,
                color = Palette.effortColor,
                diameter = 112.dp,
                lineWidth = 11.dp,
                format = { if (effort == null) "–" else UnitFormatter.effortDisplay(it, scale) },
            )
            Spacer(Modifier.width(Metrics.space18))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space10)) {
                Text(
                    stringResource(R.string.activity_today_effort).uppercase(),
                    style = NoopType.overline, color = Palette.textSecondary,
                )
                Figure(
                    stringResource(R.string.activity_steps),
                    today?.steps?.let { "%,d".format(it) } ?: "–",
                )
                Figure(
                    stringResource(R.string.activity_calories),
                    today?.activeKcalEst?.let { "${it.roundToInt()} kcal" } ?: "–",
                )
            }
        }
    }
}

@Composable
private fun Figure(label: String, value: String) {
    Column {
        Text(value, style = NoopType.headline, color = Palette.textPrimary)
        Text(label, style = NoopType.footnote, color = Palette.textTertiary)
    }
}

@Composable
private fun WorkoutLine(w: WorkoutRow, scale: EffortScale) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(36.dp).clip(CircleShape).background(Palette.accentMuted),
            contentAlignment = Alignment.Center,
        ) {
            Icon(sportIcon(w.sport), null, tint = Palette.accent, modifier = Modifier.size(20.dp))
        }
        Spacer(Modifier.width(Metrics.space12))
        Column(Modifier.weight(1f)) {
            Text(
                WorkoutEditing.displaySport(w.sport),
                style = NoopType.body, color = Palette.textPrimary,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                listOfNotNull(
                    DateUtils.getRelativeTimeSpanString(w.startTs * 1000L).toString(),
                    ActivityHub.minutes(w)?.let { "$it min" },
                ).joinToString(" · "),
                style = NoopType.footnote, color = Palette.textTertiary,
            )
        }
        w.strain?.let {
            Text(
                UnitFormatter.effortDisplay(it, scale),
                style = NoopType.headline, color = Palette.effortColor,
            )
        }
    }
}

/** Pure helpers for the Activity tab. */
object ActivityHub {
    const val RECENT_COUNT = 5

    /** Daily values keyed by date; days that fail to parse or have no value are left out. */
    fun series(days: List<DailyMetric>, pick: (DailyMetric) -> Double?): Map<LocalDate, Double> =
        days.mapNotNull { d ->
            val v = pick(d) ?: return@mapNotNull null
            val date = runCatching { LocalDate.parse(d.day) }.getOrNull() ?: return@mapNotNull null
            date to v
        }.toMap()

    /** Whole minutes of a workout, from its stored duration or its start and end. */
    fun minutes(w: WorkoutRow): Int? {
        val s = w.durationS ?: (w.endTs - w.startTs).toDouble().takeIf { it > 0 }
        return s?.let { (it / 60.0).roundToInt() }?.takeIf { it > 0 }
    }
}
