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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import com.noop.analytics.StrainScorer
import java.time.ZoneId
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
    val activeDayCycle by vm.activeDayCycle.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.loadWorkouts() }
    val scale = remember { UnitPrefs.effortScale(context) }
    val todayRow = today ?: days.lastOrNull()?.takeIf { it.day == LocalDate.now().toString() }
    // The same live Effort Today's ring shows (same start, same samples, same scorer), so the two tabs
    // cannot show different numbers for today.
    var live by remember { mutableStateOf<EffortExplain.Live?>(null) }
    LaunchedEffect(days, activeDayCycle) {
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis() / 1000
        val start = activeDayCycleStart(
            mode = NoopPrefs.dayCycleMode(context),
            confirmedOrSyntheticOnset = activeDayCycle?.onsetTs,
            calendarStart = LocalDate.now().atStartOfDay(zone).toEpochSecond(),
        )
        val hr = runCatching { vm.repo.hrSamplesUnion(vm.activeStrapId, start, now) }.getOrDefault(emptyList())
        val profile = ProfileStore.from(context)
        live = EffortExplain.live(
            hr = hr,
            maxHr = EffortExplain.maxHr(profile),
            restingHr = todayRow?.restingHr?.toDouble() ?: StrainScorer.defaultRestingHR,
            method = NoopPrefs.effortMethod(context),
            sex = profile.sex,
        )
    }
    // Steps by the Today tile's rule: the strap's own count, else imported steps, else the on-phone
    // estimate (marked "est."), so both tabs show the same figure.
    var importedSteps by remember { mutableStateOf<Int?>(null) }
    var estimatedSteps by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(days) {
        val key = LocalDate.now().toString()
        importedSteps = runCatching {
            stepsForDay(
                vm.repo.appleDaily("apple-health", "0000-01-01", "9999-12-31"),
                vm.repo.appleDaily("health-connect", "0000-01-01", "9999-12-31"),
                key,
            )
        }.getOrNull()
        estimatedSteps = runCatching {
            vm.repo.resolvedSeries("steps_est", "my-whoop", "0000-00-00", "9999-99-99", strapDeviceId = vm.activeStrapId)
                .values.firstOrNull { it.first == key }?.second?.let { Math.round(it).toInt() }
        }.getOrNull()
    }
    val stepsMeasured = todayRow?.steps ?: importedSteps
    ActivityHubContent(
        steps = stepsMeasured ?: estimatedSteps,
        stepsEstimated = stepsMeasured == null && estimatedSteps != null,
        today = todayRow,
        days = days,
        workouts = workouts,
        scale = scale,
        onOpenWorkouts = onOpenWorkouts,
        liveEffort = live,
    )
}

@Composable
internal fun ActivityHubContent(
    today: DailyMetric?,
    steps: Int?,
    stepsEstimated: Boolean,
    days: List<DailyMetric>,
    workouts: List<WorkoutRow>,
    scale: EffortScale,
    onOpenWorkouts: () -> Unit,
    todayDate: LocalDate = LocalDate.now(),
    liveEffort: EffortExplain.Live? = null,
) {
    val todayEffort = StrainScorer.effectiveEffort(live = liveEffort?.effort, stored = today?.strain)
    val effortByDay = remember(days, todayEffort, todayDate) {
        ActivityHub.series(days) { it.strain }.let { m ->
            if (todayEffort != null) m + (todayDate to todayEffort) else m
        }
    }
    val stepsByDay = remember(days) { ActivityHub.series(days) { it.steps?.toDouble() } }
    ScreenScaffold(
        title = stringResource(R.string.nav_activity),
        subtitle = stringResource(R.string.activity_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.sectionGap)) {
            TodayActivityCard(today, todayEffort, liveEffort?.raisedMinutes, steps, stepsEstimated, scale)
            EffortExplainerCard()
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
private fun TodayActivityCard(
    today: DailyMetric?,
    effort: Double?,
    raisedMinutes: Int?,
    steps: Int?,
    stepsEstimated: Boolean,
    scale: EffortScale,
) {
    NoopCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            GlowRing(
                fraction = ((effort ?: 0.0) / 100.0).toFloat(),
                value = UnitFormatter.effortValue(effort ?: 0.0, scale),
                color = Palette.effortColor,
                diameter = 112.dp,
                lineWidth = 11.dp,
                format = {
                    when {
                        effort == null -> "–"
                        scale == EffortScale.WHOOP -> String.format(java.util.Locale.getDefault(), "%.1f", it)
                        else -> it.toInt().toString()
                    }
                },
            )
            Spacer(Modifier.width(Metrics.space18))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Metrics.space10)) {
                Text(
                    stringResource(R.string.activity_today_effort).uppercase(),
                    style = NoopType.overline, color = Palette.textSecondary,
                )
                if (effort != null) {
                    Column {
                        Text(
                            stringResource(EffortExplain.band(effort).label),
                            style = NoopType.headline, color = Palette.effortColor,
                        )
                        if (raisedMinutes != null) {
                            Text(
                                stringResource(R.string.activity_raised_minutes, raisedMinutes),
                                style = NoopType.footnote, color = Palette.textTertiary,
                            )
                        }
                    }
                }
                Figure(
                    stringResource(if (stepsEstimated) R.string.activity_steps_estimated else R.string.activity_steps),
                    steps?.let { "%,d".format(it) } ?: "–",
                )
                Figure(
                    stringResource(R.string.activity_calories),
                    today?.activeKcalEst?.let { "${it.roundToInt()} kcal" } ?: "–",
                )
            }
        }
    }
}

/** What the Effort number means, in plain words, with the band edges spelled out. */
@Composable
private fun EffortExplainerCard() {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space8)) {
            Text(
                stringResource(R.string.activity_effort_what_title),
                style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold), color = Palette.textPrimary,
            )
            Text(stringResource(R.string.activity_effort_what_body), style = NoopType.footnote, color = Palette.textSecondary)
            Text(stringResource(R.string.activity_effort_bands), style = NoopType.footnote, color = Palette.textTertiary)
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
