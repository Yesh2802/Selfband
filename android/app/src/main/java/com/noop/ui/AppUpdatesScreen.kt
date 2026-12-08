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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.ui.platform.LocalLifecycleOwner
import com.noop.BuildConfig
import com.noop.R
import com.noop.update.SelfUpdater
import kotlinx.coroutines.launch

/** Selfband: the installed version, the auto-update switch and a "Check now" button. */
@Composable
fun AppUpdatesScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by SelfUpdater.state.collectAsStateWithLifecycle()
    var auto by remember { mutableStateOf(SelfUpdater.autoUpdate(context)) }
    val lastCheck = SelfUpdater.lastCheckMs(context)
    // Set when the person taps the button, so the install prompt opens straight away once the download
    // is handed to Android (a background check only posts the notification).
    var userAsked by remember { mutableStateOf(false) }
    LaunchedEffect(state) {
        val waiting = state as? SelfUpdater.State.WaitingForYou
        if (userAsked && waiting?.confirm != null) {
            userAsked = false
            runCatching { context.startActivity(waiting.confirm) }
        }
    }
    // Coming back from Android's "Install unknown apps" page with the permission granted: carry on.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME &&
                SelfUpdater.state.value is SelfUpdater.State.NeedsPermission &&
                SelfUpdater.canInstall(context)
            ) {
                userAsked = true
                scope.launch { SelfUpdater.checkAndInstall(context) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val busy = state is SelfUpdater.State.Checking ||
        state is SelfUpdater.State.Downloading ||
        state is SelfUpdater.State.Installing

    ScreenScaffold(
        title = stringResource(R.string.update_title),
        subtitle = stringResource(R.string.update_subtitle),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Metrics.sectionGap)) {
            NoopCard {
                Column(verticalArrangement = Arrangement.spacedBy(Metrics.space12)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.SystemUpdate, null, tint = Palette.accent, modifier = Modifier.size(32.dp))
                        Spacer(Modifier.width(Metrics.space12))
                        Column(Modifier.weight(1f)) {
                            Text(
                                stringResource(R.string.update_installed).uppercase(),
                                style = NoopType.overline, color = Palette.textSecondary,
                            )
                            Text(
                                "Selfband ${BuildConfig.VERSION_NAME}",
                                style = NoopType.headline, color = Palette.textPrimary,
                            )
                        }
                    }
                    Text(statusText(state), style = NoopType.body, color = Palette.textPrimary)
                    if (lastCheck != null) {
                        Text(
                            stringResource(
                                R.string.update_last_check,
                                DateUtils.getRelativeTimeSpanString(lastCheck).toString(),
                            ),
                            style = NoopType.footnote, color = Palette.textTertiary,
                        )
                    }
                    // One main button that does the next step: install a ready update, let Android allow
                    // installs, or check. Each opens from this screen, which Android always permits.
                    val action = primaryAction(state)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (busy) Palette.accentMuted else Palette.accent)
                            .clickable(enabled = !busy) {
                                when (action) {
                                    UpdateAction.INSTALL -> {
                                        val confirm = (state as? SelfUpdater.State.WaitingForYou)?.confirm
                                        val opened = confirm != null && runCatching { context.startActivity(confirm) }.isSuccess
                                        if (!opened) { userAsked = true; scope.launch { SelfUpdater.checkAndInstall(context) } }
                                    }
                                    UpdateAction.ALLOW -> openInstallPermission(context)
                                    UpdateAction.CHECK -> { userAsked = true; scope.launch { SelfUpdater.checkAndInstall(context) } }
                                }
                            }
                            .padding(horizontal = Metrics.space18, vertical = Metrics.space10),
                    ) {
                        Text(
                            stringResource(action.label),
                            style = NoopType.subhead.copy(fontWeight = FontWeight.SemiBold),
                            color = if (busy) Palette.accent else Palette.surfaceBase,
                        )
                    }
                }
            }
            NoopCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.update_auto), style = NoopType.body, color = Palette.textPrimary)
                        Text(
                            stringResource(R.string.update_auto_body, SelfUpdater.INTERVAL_HOURS.toInt()),
                            style = NoopType.footnote, color = Palette.textSecondary,
                        )
                    }
                    Spacer(Modifier.width(Metrics.space12))
                    Switch(
                        checked = auto,
                        onCheckedChange = { on ->
                            auto = on
                            SelfUpdater.setAutoUpdate(context, on)
                        },
                        colors = SwitchDefaults.colors(checkedTrackColor = Palette.accent),
                    )
                }
            }
            Text(
                stringResource(R.string.update_how_it_works),
                style = NoopType.footnote, color = Palette.textTertiary,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Metrics.space4),
            )
        }
    }
}

@Composable
private fun statusText(state: SelfUpdater.State): String = when (state) {
    SelfUpdater.State.Idle -> stringResource(R.string.update_status_idle)
    SelfUpdater.State.Checking -> stringResource(R.string.update_status_checking)
    is SelfUpdater.State.UpToDate -> stringResource(R.string.update_status_uptodate)
    is SelfUpdater.State.Downloading -> stringResource(R.string.update_status_downloading, state.versionName)
    is SelfUpdater.State.Installing -> stringResource(R.string.update_status_installing, state.versionName)
    is SelfUpdater.State.WaitingForYou -> stringResource(R.string.update_status_waiting, state.versionName)
    is SelfUpdater.State.NeedsPermission -> stringResource(R.string.update_status_permission, state.versionName)
    is SelfUpdater.State.Failed -> stringResource(
        when (state.reason) {
            SelfUpdater.Reason.OFFLINE_OR_PRIVATE -> R.string.update_fail_offline
            SelfUpdater.Reason.BAD_MANIFEST -> R.string.update_fail_offline
            SelfUpdater.Reason.DOWNLOAD -> R.string.update_fail_download
            SelfUpdater.Reason.CHECKSUM -> R.string.update_fail_checksum
            SelfUpdater.Reason.INSTALL -> R.string.update_fail_install
        },
    )
}

internal enum class UpdateAction(val label: Int) {
    CHECK(R.string.update_check_now),
    ALLOW(R.string.update_allow_installs),
    INSTALL(R.string.update_install_now),
}

internal fun primaryAction(state: SelfUpdater.State): UpdateAction = when (state) {
    is SelfUpdater.State.WaitingForYou -> UpdateAction.INSTALL
    is SelfUpdater.State.NeedsPermission -> UpdateAction.ALLOW
    else -> UpdateAction.CHECK
}

/** Android's per-app "Install unknown apps" switch for Selfband. */
private fun openInstallPermission(context: android.content.Context) {
    val intent = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
        android.content.Intent(
            android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            android.net.Uri.parse("package:" + context.packageName),
        )
    } else {
        android.content.Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS)
    }
    runCatching { context.startActivity(intent) }
}
