package com.villamediana.novelo.ui.home

import com.villamediana.novelo.R
import com.villamediana.novelo.settings.t
import android.os.Build
import android.view.HapticFeedbackConstants
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.runtime.Stable
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import android.provider.Settings
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import com.villamediana.novelo.ui.components.NoveloIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.villamediana.novelo.ui.theme.NoveloColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

enum class OrbMode { IDLE, HOLDING, LOCKED, WORKING }

/**
 * The one button, a ball of yarn (the novelo) with its loose end. Hold to talk (letting go keeps
 * it), tap to leave it listening (tap again keeps it), drag up while holding to throw it away.
 * While listening the ball breathes and wobbles with the voice; while it works, a thread runs
 * around it. At rest it is barely alive: the stitch drifts round, the outer thread breathes and the
 * yarn sways — slow and faint, never pulling the eye (and still with the system's animations off).
 */
@Composable
fun Orb(
    mode: OrbMode,
    level: State<Float>,
    onStart: () -> Boolean,
    onLock: () -> Unit,
    onStop: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 280.dp,
    onCancelZone: (Boolean) -> Unit = {},
    /** Something to hear or think with is missing: a lock instead of the mic (and a tap records nothing). */
    locked: Boolean = false,
) {
    val view = LocalView.current
    val current by rememberUpdatedState(mode)
    val start by rememberUpdatedState(onStart)
    val lock by rememberUpdatedState(onLock)
    val stop by rememberUpdatedState(onStop)
    val cancel by rememberUpdatedState(onCancel)
    val zone by rememberUpdatedState(onCancelZone)
    val cancelDistance = with(LocalDensity.current) { 120.dp.toPx() }

    var pressed by remember { mutableStateOf(false) }
    var dragging by remember { mutableFloatStateOf(0f) } // 0..1 toward "descartar"
    val listening = mode == OrbMode.HOLDING || mode == OrbMode.LOCKED
    val working = mode == OrbMode.WORKING

    val press by animateFloatAsState(if (pressed) 0.93f else 1f, spring(0.55f, Spring.StiffnessMedium), label = "press")
    val listen by animateFloatAsState(if (listening) 1f else 0f, spring(0.62f, 220f), label = "listen")
    val work by animateFloatAsState(if (working) 1f else 0f, tween(420), label = "work")
    // The drop is the thread's own color; it only goes gray when it is about to be thrown away.
    val discarding = listening && dragging > 0.99f
    val fill by animateColorAsState(if (discarding) NoveloColors.TextMuted else NoveloColors.Accent, tween(260), label = "fill")
    val ring = NoveloColors.Accent
    val iconTint = NoveloColors.OnAccent

    // The clock only runs while something moves (listening, working, or settling back).
    var time by remember { mutableFloatStateOf(0f) }
    var smooth by remember { mutableFloatStateOf(0f) }
    val animating = listening || working || listen > 0.001f || work > 0.001f
    val listeningNow by rememberUpdatedState(listening)
    LaunchedEffect(animating) {
        if (!animating) return@LaunchedEffect
        var last = 0L
        while (true) {
            withFrameNanos { now ->
                val dt = if (last == 0L) 0.016f else ((now - last) / 1e9f).coerceIn(0f, 0.05f)
                last = now
                time += dt
                val target = if (listeningNow) level.value else 0f
                smooth += (target - smooth) * (1f - kotlin.math.exp(-dt * 14f))
            }
        }
    }

    // At rest, alive: read only while drawing, so it redraws the button and nothing else.
    val idle = rememberIdleMotion(still = mode == OrbMode.IDLE && !animating && !pressed && Opening.run == null)

    Box(modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val c = center
            val r = this.size.minDimension * BALL * press * (1f - 0.06f * work)
            val lvl = smooth
            val t = time

            val swell = 1f + listen * (0.04f + 0.12f * lvl)

            // At rest: a stitch around it and a fine thread further out. They give way to the
            // ripples and to the running thread.
            val rest = (1f - listen).coerceIn(0f, 1f) * (1f - work)
            if (rest > 0.01f) drawStitchRing(c, r, ring, rest, drift = idle.drift, breath = idle.breath)

            // The yarn's loose end stays, still (a moving tail only pulls the eye): it follows the
            // ball as it grows and goes gray with it when it is being thrown away.
            drawLooseEnd(c, r, fill, swell = swell)

            // Ripples going out with the voice.
            if (listen > 0.01f) {
                for (i in 0 until 3) {
                    val phase = ((t * 0.42f + i / 3f) % 1f)
                    val rr = r * (1.10f + 0.55f * phase) * (1f + 0.08f * lvl)
                    val a = (1f - phase) * (0.12f + 0.26f * lvl) * listen
                    drawCircle(ring.copy(alpha = a), radius = rr, center = c, style = Stroke(width = (1.0f + 1.2f * lvl).dp.toPx()))
                }
            }

            // The drop: a circle that breathes and wobbles with the voice while listening.
            val amp = listen * r * (0.008f + 0.030f * lvl)
            val path = Path()
            val n = 120
            for (k in 0..n) {
                val th = (k.toFloat() / n) * 2f * PI.toFloat()
                val wob = amp * (
                    0.50f * sin(3f * th + t * 2.3f) +
                        0.32f * sin(5f * th - t * 1.9f + 1.3f) +
                        0.26f * sin(2f * th + t * 1.1f + 2.2f)
                    )
                val rad = r * swell + wob
                val x = c.x + rad * cos(th)
                val y = c.y + rad * sin(th)
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            drawPath(path, fill)
            // The yarn wound inside, and a clean middle for the mic.
            clipPath(path) { rotate(idle.sway, c) { drawYarn(c, r * swell, iconTint.copy(alpha = 0.24f)) } }
            drawCircle(fill, radius = r * swell * 0.36f, center = c)

            // Working: a thread running around.
            if (work > 0.01f) {
                val rr = r * 1.18f
                val sweep = 64f + 46f * sin(t * 2.1f)
                drawArc(
                    color = ring.copy(alpha = work),
                    startAngle = (t * 250f) % 360f,
                    sweepAngle = sweep,
                    useCenter = false,
                    topLeft = Offset(c.x - rr, c.y - rr),
                    size = Size(rr * 2, rr * 2),
                    style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                )
            }

        }

        // The touch area is the drop itself.
        Box(
            Modifier
                .size(size * 0.62f)
                .semantics {
                    role = Role.Button
                    contentDescription = if (listening) t(R.string.orb_stop_keep) else t(R.string.orb_talk)
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val at = current
                        if (at == OrbMode.LOCKED) {
                            pressed = true
                            do {
                                val ev = awaitPointerEvent()
                                ev.changes.forEach { it.consume() }
                            } while (ev.changes.any { it.pressed })
                            pressed = false
                            haptic(view, HapticFeedbackConstants.CONTEXT_CLICK)
                            stop()
                            return@awaitEachGesture
                        }
                        if (!start()) return@awaitEachGesture
                        haptic(view, HapticFeedbackConstants.KEYBOARD_TAP)
                        pressed = true
                        val t0 = down.uptimeMillis
                        var dy = 0f
                        var upAt = t0
                        while (true) {
                            val ev = awaitPointerEvent()
                            val change = ev.changes.firstOrNull { it.id == down.id } ?: ev.changes.first()
                            dy += change.positionChange().y
                            // The finger on the button is the button's: no swipe of the screen under it.
                            change.consume()
                            val toward = (-dy / cancelDistance).coerceIn(0f, 1f)
                            if ((toward > 0.99f) != (dragging > 0.99f)) zone(toward > 0.99f)
                            dragging = toward
                            if (!change.pressed) { upAt = change.uptimeMillis; break }
                        }
                        pressed = false
                        val cancelled = dragging > 0.99f
                        dragging = 0f
                        zone(false)
                        when {
                            cancelled -> { haptic(view, HapticFeedbackConstants.LONG_PRESS); cancel() }
                            upAt - t0 < TAP_MS -> lock()
                            else -> { haptic(view, HapticFeedbackConstants.CONTEXT_CLICK); stop() }
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            // Listening by itself: the stop, drawn like the mic (a thin line), says "toque pra parar".
            run {
                Icon(
                    when {
                        mode == OrbMode.LOCKED -> NoveloIcons.Stop
                        locked && mode == OrbMode.IDLE -> NoveloIcons.Lock
                        else -> NoveloIcons.Mic
                    },
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(MIC).onGloballyPositioned { OrbSpot.mic = it.boundsInWindow().center }.graphicsLayer {
                        alpha = 1f - 0.45f * work
                        val s = 1f + 0.08f * listen
                        scaleX = s; scaleY = s
                    },
                )
            }
        }
    }
}

private const val TAP_MS = 320L

/** The ball's radius, in parts of the button's size. */
internal const val BALL = 0.30f

/** The mic (or the stop) in the middle of the ball. */
internal val MIC = 38.dp

/** Where the button's center and ball are on the window right now (null: not on screen), for the opening to land on it. */
object OrbSpot {
    var center by mutableStateOf<Offset?>(null)
    var radius by mutableFloatStateOf(0f)
    /** The mic's own center: the layout puts it where whole pixels fall, a hair off the ball's. */
    var mic by mutableStateOf<Offset?>(null)
    /** The button shows the lock (something is missing): the opening lands on a lock. */
    var locked by mutableStateOf(false)
}

/** On the button: tells where it is, and stays hidden while the opening's ball stands in for it (see [Opening]). */
fun Modifier.orbSpot(): Modifier = onGloballyPositioned {
    OrbSpot.center = it.boundsInWindow().center
    OrbSpot.radius = it.size.width * BALL
}.graphicsLayer { alpha = if (Opening.run != null) 0f else 1f }

/** The yarn's lines across the ball (center [c], radius [r]), as they cross it. */
fun DrawScope.drawYarn(c: Offset, r: Float, color: Color) {
    val stroke = Stroke(width = r * 0.022f + 0.6.dp.toPx(), cap = StrokeCap.Round)
    YARN.forEach { a ->
        val p = Path().apply {
            moveTo(c.x + a[0] * r, c.y + a[1] * r)
            cubicTo(c.x + a[2] * r, c.y + a[3] * r, c.x + a[4] * r, c.y + a[5] * r, c.x + a[6] * r, c.y + a[7] * r)
        }
        drawPath(p, color, style = stroke)
    }
}

/**
 * The stitch around the ball and the fine thread further out, at [strength]. At rest the stitch
 * [drift]s round (dp along it) and the thread [breath]es (-1..1); both 0 = the still drawing.
 */
fun DrawScope.drawStitchRing(c: Offset, r: Float, color: Color, strength: Float, drift: Float = 0f, breath: Float = 0f) {
    val on = 4.dp.toPx()
    val off = 3.5.dp.toPx()
    val dash = PathEffect.dashPathEffect(floatArrayOf(on, off), phase = -(drift.dp.toPx() % (on + off)))
    drawCircle(color.copy(alpha = 0.42f * strength), radius = r * 1.16f, center = c, style = Stroke(width = 1.4.dp.toPx(), pathEffect = dash))
    drawCircle(
        color.copy(alpha = (0.18f + 0.05f * breath) * strength),
        radius = r * (1.40f + 0.016f * breath),
        center = c,
        style = Stroke(width = 1.dp.toPx()),
    )
}

/** The button at rest, barely moving: how far the stitch has gone round, the thread's breath, the yarn's sway. */
@Stable
class IdleMotion {
    /** dp along the stitch. */
    var drift by mutableFloatStateOf(0f)
        internal set

    /** -1..1. */
    var breath by mutableFloatStateOf(0f)
        internal set

    /** Degrees. */
    var sway by mutableFloatStateOf(0f)
        internal set

    // How far in it is (0 = the still drawing … 1 = fully moving), and its own clock — kept across touches.
    internal var ease = 0f
    internal var clock = 0f
    internal var along = 0f
}

/**
 * While [still] (and the phone's animations aren't off), the rest motion runs: the stitch goes round
 * once every [STITCH_LAP_S] s, the outer thread breathes every [BREATH_S] s and the yarn sways ±[SWAY_DEG]°
 * every [SWAY_S] s. It eases in from the still drawing (no jump after the opening) and eases back out
 * when the button is touched; it steps ~30 times a second, plenty for something this slow.
 */
@Composable
fun rememberIdleMotion(still: Boolean): IdleMotion {
    val motion = remember { IdleMotion() }
    val context = LocalContext.current
    val allowed = remember(context) {
        runCatching { Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) }.getOrDefault(1f) > 0f
    }
    LaunchedEffect(still, allowed) {
        if (!allowed || (!still && motion.ease == 0f)) return@LaunchedEffect
        val two = 2f * PI.toFloat()
        val lap = two * 280f * BALL * 1.16f // the stitch's length (dp) at the usual size
        var last = 0L
        var stepped = 0L
        // Infinite on purpose: the tests (which wait for the screen to settle) never run it.
        while (still || motion.ease > 0f) {
            withInfiniteAnimationFrameNanos { now ->
                val dt = if (last == 0L) 0f else ((now - last) / 1e9f).coerceIn(0f, 0.1f)
                last = now
                motion.ease = if (still) (motion.ease + dt / EASE_IN_S).coerceAtMost(1f) else (motion.ease - dt / EASE_OUT_S).coerceAtLeast(0f)
                val e = motion.ease * motion.ease * (3f - 2f * motion.ease)
                motion.clock += dt * e
                motion.along = (motion.along + dt * e * lap / STITCH_LAP_S) % lap
                if (now - stepped >= STEP_NS || motion.ease == 0f) {
                    stepped = now
                    motion.drift = motion.along
                    motion.breath = e * sin(motion.clock * two / BREATH_S)
                    motion.sway = e * SWAY_DEG * sin(motion.clock * two / SWAY_S)
                }
            }
        }
    }
    return motion
}

private const val STITCH_LAP_S = 48f
private const val BREATH_S = 7f
private const val SWAY_S = 11f
private const val SWAY_DEG = 3.5f
private const val EASE_IN_S = 1.6f
private const val EASE_OUT_S = 0.35f
private const val STEP_NS = 33_000_000L

/** The yarn's loose end: out of the ball at the bottom right, a little curl; [swell] keeps it on the ball as it grows. */
fun DrawScope.drawLooseEnd(c: Offset, r: Float, color: Color, swell: Float = 1f) {
    drawPath(looseEndPath(c, r, swell), color, style = Stroke(width = LOOSE_END.toPx(), cap = StrokeCap.Round))
}

/** The loose end's line, from the ball out to the curl. */
internal fun looseEndPath(c: Offset, r: Float, swell: Float = 1f): Path {
    val o = Offset(c.x + (swell - 1f) * r * 0.66f, c.y + (swell - 1f) * r * 0.66f)
    return Path().apply {
        moveTo(o.x + r * 0.62f, o.y + r * 0.66f)
        cubicTo(o.x + r * 0.92f, o.y + r * 0.96f, o.x + r * 1.20f, o.y + r * 0.94f, o.x + r * 1.24f, o.y + r * 1.20f)
        cubicTo(o.x + r * 1.28f, o.y + r * 1.44f, o.x + r * 1.02f, o.y + r * 1.50f, o.x + r * 0.98f, o.y + r * 1.34f)
    }
}

internal val LOOSE_END = 2.4.dp

/** From the center, in radii: start, two handles, end. */
private val YARN = listOf(
    floatArrayOf(-0.82f, -0.28f, -0.36f, -0.62f, 0.40f, -0.64f, 0.86f, -0.16f),
    floatArrayOf(-0.90f, 0.02f, -0.36f, -0.34f, 0.42f, -0.32f, 0.94f, 0.16f),
    floatArrayOf(-0.80f, 0.38f, -0.30f, 0.04f, 0.40f, 0.06f, 0.84f, 0.50f),
    floatArrayOf(-0.56f, 0.78f, -0.18f, 0.50f, 0.28f, 0.52f, 0.60f, 0.80f),
    floatArrayOf(-0.38f, -0.82f, -0.64f, -0.28f, -0.58f, 0.44f, -0.10f, 0.94f),
    floatArrayOf(0.04f, -0.92f, -0.22f, -0.32f, -0.16f, 0.42f, 0.32f, 0.96f),
    floatArrayOf(0.48f, -0.80f, 0.24f, -0.30f, 0.30f, 0.40f, 0.72f, 0.68f),
)

private fun haptic(view: android.view.View, kind: Int) {
    val k = if (kind == HapticFeedbackConstants.CONTEXT_CLICK && Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else kind
    view.performHapticFeedback(k)
}
