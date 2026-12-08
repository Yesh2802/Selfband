package com.noop.screens

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ActivityScenario
import com.noop.ui.AppChangelog
import com.noop.ui.MainActivity
import com.noop.ui.NoopPrefs
import com.noop.ui.Terms
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Selfband design review: launches the demo app (120 days of synthetic data) under Robolectric's
 * native graphics and writes PNG screenshots to build/screenshots. Skipped unless the environment
 * variable SELFBAND_SCREENSHOTS=1 is set, so it never runs as part of the normal test suite.
 *
 *   SELFBAND_SCREENSHOTS=1 ./gradlew testDemoDebugUnitTest --tests com.noop.screens.ScreenshotTour
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-night-xxhdpi")
class ScreenshotTour {

    @get:Rule val rule = createEmptyComposeRule()

    private lateinit var scenario: ActivityScenario<MainActivity>

    private fun settle(ms: Long = 1_500) {
        // The app never reaches Compose idle (live animations), so drive the clocks by hand.
        rule.mainClock.advanceTimeBy(ms)
        ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
    }

    private fun shot(name: String) {
        settle()
        var bmp: Bitmap? = null
        scenario.onActivity { act ->
            val v = act.window.decorView
            bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
        }
        val dir = File("build/screenshots").apply { mkdirs() }
        File(dir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun tab(label: String) {
        rule.onNodeWithContentDescription(label, useUnmergedTree = true).performClick()
    }

    @Test
    fun tour() {
        assumeTrue(System.getenv("SELFBAND_SCREENSHOTS") == "1")
        NoopPrefs.of(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(NoopPrefs.KEY_ONBOARDED, true)
            .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, Terms.CURRENT_VERSION)
            .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, AppChangelog.CURRENT_VERSION)
            .commit()
        rule.mainClock.autoAdvance = false
        scenario = ActivityScenario.launch(MainActivity::class.java)
        settle(5_000)
        shot("01_today")
        for ((i, label) in listOf("Sleep", "Activity", "You").withIndex()) {
            runCatching { tab(label) }.onFailure { println("tab $label: $it") }
            settle(2_000)
            shot("0${i + 2}_${label.lowercase()}")
        }
    }
}

/** Same tour on a very tall virtual screen, so each tab is captured top to bottom in one image. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "w411dp-h2600dp-night-xxhdpi")
class TallScreenshotTour {
    @get:Rule val rule = createEmptyComposeRule()

    @Test
    fun tour() {
        assumeTrue(System.getenv("SELFBAND_SCREENSHOTS") == "1")
        NoopPrefs.of(RuntimeEnvironment.getApplication()).edit()
            .putBoolean(NoopPrefs.KEY_ONBOARDED, true)
            .putString(NoopPrefs.KEY_ACCEPTED_TERMS_VERSION, Terms.CURRENT_VERSION)
            .putString(NoopPrefs.KEY_LAST_SEEN_CHANGELOG, AppChangelog.CURRENT_VERSION)
            .commit()
        rule.mainClock.autoAdvance = false
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        fun settle(ms: Long) {
            rule.mainClock.advanceTimeBy(ms)
            ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS)
        }
        fun shot(name: String) {
            settle(1_500)
            var bmp: Bitmap? = null
            scenario.onActivity { act ->
                val v = act.window.decorView
                bmp = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888).also { v.draw(Canvas(it)) }
            }
            val dir = File("build/screenshots").apply { mkdirs() }
            File(dir, "$name.png").outputStream().use { bmp!!.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        settle(5_000)
        shot("tall_today")
        for (label in listOf("Sleep", "Activity")) {
            runCatching { rule.onNodeWithContentDescription(label, useUnmergedTree = true).performClick() }
            settle(2_000)
            // Room loads run on background threads: give them real time, then let Compose catch up.
            repeat(30) { Thread.sleep(300); settle(200) }
            shot("tall_${label.lowercase()}")
        }
    }
}
