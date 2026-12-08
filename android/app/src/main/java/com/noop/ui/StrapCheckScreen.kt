package com.noop.ui

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material.icons.filled.Vibration
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.noop.R
import com.noop.ui.StrapCheckLogic.Check
import com.noop.ui.StrapCheckLogic.Match
import com.noop.ui.StrapCheckLogic.Status
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/** Everything the Strap Check display needs, so the display can be rendered with fake data in tests. */
internal data class StrapCheckUi(
    val bpm: Int?,
    /** The last 60 one-second heart-rate samples (oldest first); null where no reading arrived. */
    val history: List<Int?>,
    val results: List<StrapCheckLogic.Result>,
    val batteryPct: Double?,
    val charging: Boolean?,
    val hrvMs: Double?,
    val syncAgoMin: Long?,
    val pulse: PulseUi,
)

internal sealed interface PulseUi {
    data object Idle : PulseUi
    data class Counting(val secondsLeft: Int) : PulseUi
    data class Entering(val beats: Int) : PulseUi
    data class Done(val result: StrapCheckLogic.PulseComparison?) : PulseUi
}

/** The live screen: wires the strap's state into [StrapCheckContent] and keeps the HR stream armed. */
@Composable
fun StrapCheckScreen(viewModel: AppViewModel) {
    val live by viewModel.live.collectAsStateWithLifecycle()
    val bpm by viewModel.bpm.collectAsStateWithLifecycle()

    // Keep the live heart-rate stream on while this screen is visible (shared with Live / Health).
    DisposableEffect(Unit) {
        viewModel.requestRealtimeHr()
        viewModel.getBattery()
        onDispose { viewModel.releaseRealtimeHr() }
    }

    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var lastHrAt by remember { mutableStateOf<Long?>(null) }
    val history = remember { mutableStateListOf<Int?>().apply { repeat(60) { add(null) } } }

    // A new heart-rate frame (value or beat counter moved) stamps the freshness clock.
    LaunchedEffect(live.heartRate, live.rrSeq) {
        if (live.heartRate != null) lastHrAt = System.currentTimeMillis()
    }

    // Pulse-count state machine: Idle -> Counting (15 s) -> Entering -> Done.
    var pulse by remember { mutableStateOf<PulseUi>(PulseUi.Idle) }
    val pulseSamples = remember { mutableStateListOf<Int>() }

    // One-second tick: advances the clock, the 60 s history and the pulse countdown.
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
            val fresh = lastHrAt?.let { now - it <= StrapCheckLogic.HR_STALE_MS } == true
            val sample = if (fresh) viewModel.bpm.value else null
            history.removeAt(0)
            history.add(sample)
            val p = pulse
            if (p is PulseUi.Counting) {
                sample?.let { pulseSamples.add(it) }
                pulse = if (p.secondsLeft <= 1) PulseUi.Entering(0) else PulseUi.Counting(p.secondsLeft - 1)
            }
        }
    }

    val results = StrapCheckLogic.evaluate(
        StrapCheckLogic.Input(
            connected = live.connected,
            bonded = live.bonded,
            worn = live.worn,
            heartRate = live.heartRate,
            lastHrAtMs = lastHrAt,
            rrRecent = live.rrRecent,
            batteryPct = live.batteryPct,
            charging = live.charging,
            lastSyncAtMs = live.lastSyncAt?.let { it * 1000 },
            lastSyncError = live.lastSyncError,
            nowMs = now,
        ),
    )

    StrapCheckContent(
        ui = StrapCheckUi(
            bpm = if (lastHrAt?.let { now - it <= StrapCheckLogic.HR_STALE_MS } == true) bpm else null,
            history = history.toList(),
            results = results,
            batteryPct = live.batteryPct,
            charging = live.charging,
            hrvMs = StrapCheckLogic.rmssd(live.rrRecent),
            syncAgoMin = live.lastSyncAt?.let { ((now / 1000 - it) / 60).coerceAtLeast(0) },
            pulse = pulse,
        ),
        onStartPulse = {
            pulseSamples.clear()
            pulse = PulseUi.Counting(StrapCheckLogic.PULSE_WINDOW_S)
        },
        onBeatsChange = { beats -> pulse = PulseUi.Entering(beats.coerceIn(0, 60)) },
        onSubmitPulse = { beats ->
            pulse = PulseUi.Done(StrapCheckLogic.comparePulse(beats, pulseSamples.toList()))
        },
        onResetPulse = { pulse = PulseUi.Idle },
        onBuzz = { viewModel.buzzStrapOnce() },
        onSync = { viewModel.syncNow() },
        onReconnect = { viewModel.connect() },
    )
}

@Composable
internal fun StrapCheckContent(
    ui: StrapCheckUi,
    onStartPulse: () -> Unit = {},
    onBeatsChange: (Int) -> Unit = {},
    onSubmitPulse: (Int) -> Unit = {},
    onResetPulse: () -> Unit = {},
    onBuzz: () -> Unit = {},
    onSync: () -> Unit = {},
    onReconnect: () -> Unit = {},
) {
    val connected = ui.results.firstOrNull { it.check == Check.CONNECTED }?.status == Status.PASS
    ScreenScaffold(
        title = stringResource(R.string.strap_check_title),
        subtitle = stringResource(R.string.strap_check_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.sectionGap)) {
            OverallBanner(StrapCheckLogic.overall(ui.results), connected, onReconnect)
            LiveHeartCard(ui)
            ChecklistCard(ui)
            PulseCard(ui.pulse, ui.bpm != null, onStartPulse, onBeatsChange, onSubmitPulse, onResetPulse)
            ActionsRow(connected, onBuzz, onSync)
            Spacer(Modifier.height(Metrics.space24))
        }
    }
}

private fun statusColor(s: Status): Color = when (s) {
    Status.PASS -> Palette.statusPositive
    Status.WARN -> Palette.statusWarning
    Status.FAIL -> Palette.statusCritical
    Status.WAITING -> Palette.textTertiary
}

private fun statusIcon(s: Status): ImageVector = when (s) {
    Status.PASS -> Icons.Filled.CheckCircle
    Status.WARN -> Icons.Filled.Warning
    Status.FAIL -> Icons.Filled.Error
    Status.WAITING -> Icons.Filled.HourglassTop
}

@Composable
private fun OverallBanner(overall: Status, connected: Boolean, onReconnect: () -> Unit) {
    val (title, body) = when (overall) {
        Status.PASS -> R.string.strap_check_all_good to R.string.strap_check_all_good_body
        Status.WARN -> R.string.strap_check_warn to R.string.strap_check_warn_body
        Status.FAIL -> R.string.strap_check_fail to R.string.strap_check_fail_body
        Status.WAITING -> R.string.strap_check_waiting to R.string.strap_check_waiting_body
    }
    NoopCard(tint = statusColor(overall)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(statusIcon(overall), null, tint = statusColor(overall), modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(Metrics.space12))
            Column(Modifier.weight(1f)) {
                Text(stringResource(title), style = NoopType.headline, color = Palette.textPrimary)
                Text(stringResource(body), style = NoopType.footnote, color = Palette.textSecondary)
            }
            if (!connected) {
                Spacer(Modifier.width(Metrics.space8))
                PillButton(stringResource(R.string.strap_check_reconnect), onReconnect)
            }
        }
    }
}

@Composable
private fun LiveHeartCard(ui: StrapCheckUi) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val beating = ui.bpm != null
                // Battery saver / reduce motion pose the heart still (the #909 frame-loop rule).
                val poseStill = rememberPoseStill()
                val pulseScale = if (beating && !poseStill) {
                    val period = (60_000 / (ui.bpm ?: 60).coerceIn(30, 220))
                    val t = rememberInfiniteTransition(label = "heart")
                    t.animateFloat(
                        initialValue = 1f,
                        targetValue = 1.18f,
                        animationSpec = infiniteRepeatable(
                            tween(durationMillis = (period / 2).coerceAtLeast(120), easing = FastOutSlowInEasing),
                            RepeatMode.Reverse,
                        ),
                        label = "heartScale",
                    ).value
                } else {
                    1f
                }
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .clip(CircleShape)
                        .background(Palette.zone5.copy(alpha = 0.14f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        Icons.Filled.Favorite, null,
                        tint = if (beating) Palette.zone5 else Palette.textTertiary,
                        modifier = Modifier.size(34.dp).scale(pulseScale),
                    )
                }
                Spacer(Modifier.width(Metrics.space16))
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.strap_check_live_hr).uppercase(),
                        style = NoopType.overline, color = Palette.textSecondary,
                    )
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            ui.bpm?.toString() ?: "--",
                            style = NoopType.title1.copy(fontSize = 44.sp, fontWeight = FontWeight.Bold),
                            color = Palette.textPrimary,
                        )
                        Spacer(Modifier.width(Metrics.space6))
                        Text(
                            stringResource(R.string.strap_check_bpm),
                            style = NoopType.subhead, color = Palette.textSecondary,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        stringResource(R.string.strap_check_hrv).uppercase(),
                        style = NoopType.overline, color = Palette.textSecondary,
                    )
                    Text(
                        ui.hrvMs?.let { "${it.roundToInt()} ms" } ?: "--",
                        style = NoopType.headline, color = Palette.textPrimary,
                    )
                }
            }
            HrSparkline(ui.history, Modifier.fillMaxWidth().height(72.dp))
            Text(
                stringResource(R.string.strap_check_graph_caption),
                style = NoopType.footnote, color = Palette.textTertiary,
            )
        }
    }
}

/** The last minute of heart rate as one line; gaps (no reading) break the line. */
@Composable
private fun HrSparkline(samples: List<Int?>, modifier: Modifier) {
    val line = Palette.zone5
    val grid = Palette.hairline
    Canvas(modifier) {
        val values = samples.filterNotNull()
        drawLine(grid, Offset(0f, size.height), Offset(size.width, size.height), strokeWidth = 1f)
        if (values.isEmpty()) return@Canvas
        val lo = (values.min() - 5).toFloat()
        val hi = (values.max() + 5).toFloat()
        val span = (hi - lo).coerceAtLeast(10f)
        val step = size.width / (samples.size - 1).coerceAtLeast(1)
        val path = Path()
        var penDown = false
        samples.forEachIndexed { i, v ->
            if (v == null) {
                penDown = false
            } else {
                val x = i * step
                val y = size.height - (v - lo) / span * size.height
                if (penDown) path.lineTo(x, y) else path.moveTo(x, y)
                penDown = true
            }
        }
        drawPath(path, line, style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

@Composable
private fun ChecklistCard(ui: StrapCheckUi) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space14)) {
            Text(
                stringResource(R.string.strap_check_checklist).uppercase(),
                style = NoopType.overline, color = Palette.textSecondary,
            )
            ui.results.forEach { r ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(statusIcon(r.status), null, tint = statusColor(r.status), modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(Metrics.space12))
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(checkTitle(r.check)), style = NoopType.body, color = Palette.textPrimary)
                        Text(
                            checkDetail(r, ui),
                            style = NoopType.footnote, color = Palette.textSecondary,
                        )
                    }
                }
            }
        }
    }
}

private fun checkTitle(c: Check): Int = when (c) {
    Check.CONNECTED -> R.string.strap_check_connected
    Check.PAIRED -> R.string.strap_check_paired
    Check.ON_WRIST -> R.string.strap_check_on_wrist
    Check.HEART_RATE -> R.string.strap_check_hr_arriving
    Check.BEATS -> R.string.strap_check_beats
    Check.BATTERY -> R.string.strap_check_battery
    Check.SYNC -> R.string.strap_check_sync
}

@Composable
private fun checkDetail(r: StrapCheckLogic.Result, ui: StrapCheckUi): String {
    val linked = ui.results.firstOrNull { it.check == Check.CONNECTED }?.status == Status.PASS
    if (!linked && r.check != Check.CONNECTED && r.check != Check.SYNC) {
        return stringResource(R.string.strap_check_needs_connection)
    }
    return checkDetailLinked(r, ui)
}

@Composable
private fun checkDetailLinked(r: StrapCheckLogic.Result, ui: StrapCheckUi): String = when (r.check) {
    Check.CONNECTED -> stringResource(
        if (r.status == Status.PASS) R.string.strap_check_connected_ok else R.string.strap_check_connected_no,
    )
    Check.PAIRED -> stringResource(
        when (r.status) {
            Status.PASS -> R.string.strap_check_paired_ok
            Status.FAIL -> R.string.strap_check_needs_connection
            else -> R.string.strap_check_paired_no
        },
    )
    Check.ON_WRIST -> stringResource(
        when (r.status) {
            Status.PASS -> R.string.strap_check_on_wrist_ok
            Status.FAIL -> R.string.strap_check_needs_connection
            else -> R.string.strap_check_on_wrist_no
        },
    )
    Check.HEART_RATE -> when (r.status) {
        Status.PASS -> stringResource(R.string.strap_check_hr_ok, ui.bpm ?: 0)
        Status.WAITING -> stringResource(R.string.strap_check_hr_waiting)
        Status.FAIL -> stringResource(
            if (ui.results.first().status == Status.PASS) R.string.strap_check_hr_stalled
            else R.string.strap_check_needs_connection,
        )
        Status.WARN -> ""
    }
    Check.BEATS -> stringResource(
        when (r.status) {
            Status.PASS -> R.string.strap_check_beats_ok
            Status.FAIL -> R.string.strap_check_needs_connection
            else -> R.string.strap_check_beats_waiting
        },
    )
    Check.BATTERY -> when {
        r.status == Status.FAIL -> stringResource(R.string.strap_check_needs_connection)
        ui.batteryPct == null -> stringResource(R.string.strap_check_battery_waiting)
        ui.charging == true -> stringResource(R.string.strap_check_battery_charging, ui.batteryPct.roundToInt())
        else -> stringResource(R.string.strap_check_battery_pct, ui.batteryPct.roundToInt())
    }
    Check.SYNC -> when {
        r.status == Status.WARN && ui.syncAgoMin == null -> stringResource(R.string.strap_check_sync_error)
        ui.syncAgoMin == null -> stringResource(R.string.strap_check_sync_never)
        ui.syncAgoMin < 1 -> stringResource(R.string.strap_check_sync_just_now)
        ui.syncAgoMin < 120 -> stringResource(R.string.strap_check_sync_min, ui.syncAgoMin.toInt())
        else -> stringResource(R.string.strap_check_sync_hours, (ui.syncAgoMin / 60).toInt())
    }
}

@Composable
private fun PulseCard(
    pulse: PulseUi,
    hrLive: Boolean,
    onStart: () -> Unit,
    onBeatsChange: (Int) -> Unit,
    onSubmit: (Int) -> Unit,
    onReset: () -> Unit,
) {
    NoopCard {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
            Text(
                stringResource(R.string.strap_check_pulse_title).uppercase(),
                style = NoopType.overline, color = Palette.textSecondary,
            )
            when (pulse) {
                PulseUi.Idle -> {
                    Text(stringResource(R.string.strap_check_pulse_intro), style = NoopType.body, color = Palette.textPrimary)
                    if (hrLive) {
                        PillButton(stringResource(R.string.strap_check_pulse_start), onStart, filled = true)
                    } else {
                        Text(stringResource(R.string.strap_check_pulse_needs_hr), style = NoopType.footnote, color = Palette.textTertiary)
                    }
                }
                is PulseUi.Counting -> {
                    Text(stringResource(R.string.strap_check_pulse_counting), style = NoopType.body, color = Palette.textPrimary)
                    Text(
                        pulse.secondsLeft.toString(),
                        style = NoopType.title1.copy(fontSize = 56.sp, fontWeight = FontWeight.Bold),
                        color = Palette.accent,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                is PulseUi.Entering -> {
                    Text(stringResource(R.string.strap_check_pulse_enter), style = NoopType.body, color = Palette.textPrimary)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StepButton("−") { onBeatsChange(pulse.beats - 1) }
                        Text(
                            pulse.beats.toString(),
                            style = NoopType.title1.copy(fontSize = 44.sp, fontWeight = FontWeight.Bold),
                            color = Palette.textPrimary,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.width(110.dp),
                        )
                        StepButton("+") { onBeatsChange(pulse.beats + 1) }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space8)) {
                        listOf(-5, +5).forEach { d ->
                            PillButton(if (d > 0) "+5" else "−5", { onBeatsChange(pulse.beats + d) })
                        }
                        Spacer(Modifier.weight(1f))
                        PillButton(stringResource(R.string.strap_check_pulse_compare), { onSubmit(pulse.beats) }, filled = true)
                    }
                }
                is PulseUi.Done -> {
                    val r = pulse.result
                    if (r == null) {
                        Text(stringResource(R.string.strap_check_pulse_invalid), style = NoopType.body, color = Palette.textPrimary)
                    } else {
                        val (color, verdict) = when (r.match) {
                            Match.GOOD -> Palette.statusPositive to R.string.strap_check_pulse_good
                            Match.CLOSE -> Palette.statusWarning to R.string.strap_check_pulse_close
                            Match.OFF -> Palette.statusCritical to R.string.strap_check_pulse_off
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                            ResultFigure(stringResource(R.string.strap_check_pulse_you), r.manualBpm, Modifier.weight(1f))
                            ResultFigure(stringResource(R.string.strap_check_pulse_strap), r.strapBpm, Modifier.weight(1f))
                        }
                        Text(stringResource(verdict, r.difference), style = NoopType.body, color = color)
                    }
                    PillButton(stringResource(R.string.strap_check_pulse_again), onReset)
                }
            }
        }
    }
}

@Composable
private fun ResultFigure(label: String, bpm: Int, modifier: Modifier) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(Metrics.cornerSm))
            .background(Palette.surfaceInset)
            .padding(Metrics.space12),
    ) {
        Text(label.uppercase(), style = NoopType.overline, color = Palette.textSecondary)
        Text("$bpm bpm", style = NoopType.headline, color = Palette.textPrimary)
    }
}

@Composable
private fun ActionsRow(connected: Boolean, onBuzz: () -> Unit, onSync: () -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(Metrics.space12)) {
        ActionTile(Icons.Filled.Vibration, stringResource(R.string.strap_check_buzz), connected, onBuzz, Modifier.weight(1f))
        ActionTile(Icons.Filled.Sync, stringResource(R.string.strap_check_sync_now), connected, onSync, Modifier.weight(1f))
    }
}

@Composable
private fun ActionTile(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit, modifier: Modifier) {
    NoopCard(modifier = modifier.clickable(enabled = enabled, onClick = onClick)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = if (enabled) Palette.accent else Palette.textTertiary, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Metrics.space10))
            Text(label, style = NoopType.body, color = if (enabled) Palette.textPrimary else Palette.textTertiary)
        }
    }
}

@Composable
private fun PillButton(label: String, onClick: () -> Unit, filled: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (filled) Palette.accent else Palette.accentMuted)
            .clickable(onClick = onClick)
            .padding(horizontal = Metrics.space16, vertical = Metrics.space10),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
            color = if (filled) Palette.surfaceBase else Palette.accent,
        )
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(CircleShape)
            .background(Palette.accentMuted)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = NoopType.title2, color = Palette.accent)
    }
}
