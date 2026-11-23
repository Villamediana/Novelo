package com.villamediana.novelo.ui.home

import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

/**
 * The button at rest is barely alive (Miguel: "que idle tenha uma animação leve, os aros girando, bem
 * sutil"): it starts from the still drawing, moves slowly and faintly, goes back to still when touched,
 * and stays still with the phone's animations off.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class IdleMotionTest {
    @get:Rule val compose = createComposeRule()

    private fun run(still: androidx.compose.runtime.MutableState<Boolean>): IdleMotion {
        lateinit var motion: IdleMotion
        compose.mainClock.autoAdvance = false
        compose.setContent { motion = rememberIdleMotion(still.value) }
        compose.mainClock.advanceTimeByFrame()
        return motion
    }

    /** A change from outside the screen (the clock stopped, nothing else moving): told to Compose as the app's looper would. */
    private fun set(state: androidx.compose.runtime.MutableState<Boolean>, value: Boolean) {
        state.value = value
        androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
    }

    @Test fun atRestItDriftsSlowlyFromTheStillDrawing() {
        val still = mutableStateOf(true)
        val motion = run(still)
        // The first frame is the still drawing (the opening lands on it).
        assertEquals(0f, motion.drift, 0.01f)
        assertEquals(0f, motion.sway, 0.01f)

        compose.mainClock.advanceTimeBy(6_000)
        // ~12.7 dp a second once eased in (a lap of ~612 dp in 48 s).
        assertTrue("the stitch went round a little (${motion.drift})", motion.drift in 40f..90f)
        assertTrue("the yarn barely sways (${motion.sway})", abs(motion.sway) <= 3.5f)
        assertTrue("the thread breathes within its bounds (${motion.breath})", abs(motion.breath) <= 1f)

        // About a lap in 48 s: slow.
        val before = motion.drift
        compose.mainClock.advanceTimeBy(10_000)
        val lap = 2f * Math.PI.toFloat() * 280f * BALL * 1.16f
        val went = (motion.drift - before + lap) % lap
        assertEquals(lap * 10f / 48f, went, lap * 0.02f)
    }

    @Test fun touchedItSettlesBackToStill() {
        val still = mutableStateOf(true)
        val motion = run(still)
        compose.mainClock.advanceTimeBy(5_000)
        val drift = motion.drift
        set(still, false)
        compose.mainClock.advanceTimeBy(1_000)
        assertEquals(0f, motion.sway, 0.0001f)
        assertEquals(0f, motion.breath, 0.0001f)
        // The stitch stays where it got to (it fades with the voice anyway) and stops.
        val stopped = motion.drift
        assertTrue(stopped >= drift)
        compose.mainClock.advanceTimeBy(3_000)
        assertEquals(stopped, motion.drift, 0.0001f)

        // At rest again: moving again, from where it stood.
        set(still, true)
        compose.mainClock.advanceTimeBy(4_000)
        assertTrue(motion.drift > stopped)
    }

    @Test fun withTheAnimationsOffNothingMoves() {
        val resolver = ApplicationProvider.getApplicationContext<android.content.Context>().contentResolver
        Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        try {
            val motion = run(mutableStateOf(true))
            compose.mainClock.advanceTimeBy(8_000)
            assertEquals(0f, motion.drift, 0f)
            assertEquals(0f, motion.sway, 0f)
            assertEquals(0f, motion.breath, 0f)
        } finally {
            Settings.Global.putFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
        }
    }
}
