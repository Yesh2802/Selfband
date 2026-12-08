package com.noop.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.noop.ui.AccentPrefs
import com.noop.ui.AppUpdatesScreen
import com.noop.ui.NoopTheme
import com.noop.ui.PulseUi
import com.noop.ui.StrapCheckContent
import com.noop.ui.StrapCheckLogic
import com.noop.ui.StrapCheckUi
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.math.sin

/** Renders Strap Check with fake strap data (the demo app has no strap). See [ScreenshotTour]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h1600dp-night-xxhdpi")
class StrapCheckShots {

    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun render(name: String, ui: StrapCheckUi) = renderAny(name) { StrapCheckContent(ui) }

    private fun renderAny(name: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        AccentPrefs.load(rule.activity)
        rule.setContent { NoopTheme { content() } }
        rule.mainClock.autoAdvance = false
        rule.mainClock.advanceTimeBy(1_500)
        var bmp: Bitmap? = null
        rule.activityRule.scenario.onActivity { act ->
            val v = act.window.decorView
            bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private val now = 1_000_000_000L

    private fun results(connected: Boolean, worn: Boolean = true) = StrapCheckLogic.evaluate(
        StrapCheckLogic.Input(
            connected = connected, bonded = true, worn = worn, heartRate = 64, lastHrAtMs = now - 500,
            rrRecent = listOf(930, 950, 925, 960), batteryPct = 72.0, charging = false,
            lastSyncAtMs = now - 4 * 60_000, lastSyncError = null, nowMs = now,
        ),
    )

    @Test
    fun connected() {
        assumeTrue(System.getenv("SELFBAND_SCREENSHOTS") == "1")
        render(
            "10_strap_check_ok",
            StrapCheckUi(
                bpm = 64,
                history = List(60) { i -> if (i in 18..20) null else (64 + 4 * sin(i / 6.0)).toInt() },
                results = results(connected = true),
                batteryPct = 72.0, charging = false, hrvMs = 24.0, syncAgoMin = 4,
                pulse = PulseUi.Done(StrapCheckLogic.comparePulse(16, listOf(63, 64, 65))),
            ),
        )
    }

    @Test
    fun disconnected() {
        assumeTrue(System.getenv("SELFBAND_SCREENSHOTS") == "1")
        render(
            "11_strap_check_disconnected",
            StrapCheckUi(
                bpm = null, history = List(60) { null }, results = results(connected = false),
                batteryPct = null, charging = null, hrvMs = null, syncAgoMin = 40, pulse = PulseUi.Idle,
            ),
        )
    }

    @Test
    fun appUpdates() {
        assumeTrue(System.getenv("SELFBAND_SCREENSHOTS") == "1")
        renderAny("12_app_updates") { AppUpdatesScreen() }
    }
}
