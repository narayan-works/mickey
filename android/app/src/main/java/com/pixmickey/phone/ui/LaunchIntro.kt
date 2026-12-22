package com.pixmickey.phone.ui

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.withFrameNanos
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * Start-up intro: listening (dots become pills that wave) -> finishing (dots backspace into the bar,
 * which bends into a spinning donut) -> the loader runs on into a tick -> fades out.
 * Same motion as the Motion tab in tools/ui-preview.
 */
private val Slate = Color(0xFF5A6270)
private val Gray = Color(0xFFBFBFBF)
private val Green = Color(0xFF42BD49)

private const val RF = 5.7
private const val BAR_W = 2.5
private const val BAR_X = 32.75
private val TICK_A = Pair(RF * cos(PI - 0.1), RF * sin(PI - 0.1))
private val TICK_B = Pair(TICK_A.first + 3.4, TICK_A.second + 3.4)
private val TICK_C = Pair(TICK_B.first + 6.8, TICK_B.second - 6.8)
private val L1 = hypot(TICK_B.first - TICK_A.first, TICK_B.second - TICK_A.second)
private val L2 = hypot(TICK_C.first - TICK_B.first, TICK_C.second - TICK_B.second)
private val SF = L1 + L2
private const val A0 = 3 * PI - 0.1
private const val RING_LEN = 2 * PI * RF

private fun ease(z: Double): Double {
    val c = z.coerceIn(0.0, 1.0)
    return if (c < 0.5) 4 * c * c * c else 1 - (-2 * c + 2).pow(3) / 2
}

private fun blink(t: Double): Double {
    val ph = (t % 1.06) / 1.06
    val e = 0.06
    return when {
        ph < e -> ph / e
        ph < 0.5 -> 1.0
        ph < 0.5 + e -> 1 - (ph - 0.5) / e
        else -> 0.0
    }
}

private fun pathPoint(sp: Double): Pair<Double, Double> {
    if (sp <= RING_LEN) {
        val a = A0 - sp / RF
        return Pair(RF * cos(a), RF * sin(a))
    }
    val m = min(SF, sp - RING_LEN)
    return if (m <= L1) {
        Pair(TICK_A.first + (TICK_B.first - TICK_A.first) * m / L1, TICK_A.second + (TICK_B.second - TICK_A.second) * m / L1)
    } else {
        Pair(TICK_B.first + (TICK_C.first - TICK_B.first) * (m - L1) / L2, TICK_B.second + (TICK_C.second - TICK_B.second) * (m - L1) / L2)
    }
}

// timeline (seconds)
private const val LISTEN_END = 1.5     // pills wave
private const val T_BEND = 0.7         // backspace + bend
private const val LOAD = 0.9           // donut spins before the tick
private const val HOLD = 0.5           // tick holds
private const val TOTAL_FADE = 0.35

@Composable
fun LaunchIntro(onFinished: () -> Unit) {
    var t by remember { mutableStateOf(0.0) }
    var done by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        val start = withFrameNanos { it }
        while (!done) {
            val now = withFrameNanos { it }
            t = (now - start) / 1e9
        }
    }

    val finishAt = LISTEN_END + T_BEND + LOAD + 1.2 + HOLD   // 1.2 ~ time the snake needs to reach the tip
    val fade by animateFloatAsState(
        targetValue = if (t > finishAt) 0f else 1f,
        animationSpec = tween((TOTAL_FADE * 1000).toInt(), easing = LinearEasing),
        label = "introFade",
        finishedListener = { if (it == 0f) { done = true; onFinished() } }
    )

    Box(
        modifier = Modifier.fillMaxSize().background(Color(0xFF141414)).alpha(fade),
        contentAlignment = Alignment.Center
    ) {
        Canvas(modifier = Modifier.size(width = 252.dp, height = 140.dp)) {
            val u = (size.height / 20f).toDouble()
            fun px(x: Double, y: Double) = Offset((x * u).toFloat(), (y * u).toFloat())

            val listening = t < LISTEN_END
            val ft = max(0.0, t - LISTEN_END)       // time inside "finishing"

            // pills wave while listening, then everything backspaces
            val lvl = 0.55 + 0.45 * sin(t * 2.4)
            val dotX = doubleArrayOf(4.0, 14.5, 25.0)
            val dotCol = arrayOf(Slate, Gray, Color.White)
            val bendP = ease(ft / T_BEND)
            for (i in 0..2) {
                val d = ease((ft - (2 - i) * 0.1) / 0.35)
                val r = 4.0 * (1 - d * d)
                if (r < 0.05) continue
                val cx = dotX[i] + (BAR_X - dotX[i]) * d
                val wave = 0.5 + 0.5 * sin(t * 8 - i * 1.2)
                val stretch = if (listening) 1 + lvl * (4 + 10 * wave) else 0.0
                // pills settle back to circles as finishing begins
                val st = if (listening) stretch else stretch * (1 - bendP)
                drawRoundRect(
                    color = dotCol[i],
                    topLeft = px(cx - r, 10 - r - st / 2),
                    size = Size((2 * r * u).toFloat(), ((2 * r + st) * u).toFloat()),
                    cornerRadius = CornerRadius((r * u).toFloat())
                )
            }

            // the bar
            val w = BAR_W + (2.6 - BAR_W) * bendP
            // the donut (and the tick) slide to the middle of the logo as the line bends into it
            val cxC = (BAR_X - RF) + (17.0 - (BAR_X - RF)) * bendP
            val S0 = 20.0 - w
            val spinU = { z: Double -> (if (z < T_BEND) 420 * z * z / (2 * T_BEND) else 420 * (z - T_BEND / 2)) * PI / 180 }
            val psi = -spinU(ft) * bendP
            val pastedAt = T_BEND + LOAD
            val sD = RF * (A0 + (SF / RF) / 2) + RF * spinU(pastedAt)
            val n = floor(sD / RING_LEN)
            val sEnd = (n + 1) * RING_LEN + SF
            var snake: Double? = null
            var doneP = 0.0
            if (ft > pastedAt) {
                val head = min(sEnd, sD + RF * (420 * PI / 180) * (ft - pastedAt))
                snake = head - n * RING_LEN
                doneP = ((head - sD) / (sEnd - sD)).coerceIn(0.0, 1.0)
            }
            // ring track
            val trackA = (0.22 * bendP * (1 - doneP)).toFloat()
            if (trackA > 0.005f) {
                drawCircle(Green.copy(alpha = trackA), radius = (RF * u).toFloat(), center = px(cxC, 10.0), style = Stroke((2.6 * u).toFloat()))
            }
            val alpha = if (listening || ft < T_BEND + LOAD) blink(t).toFloat() else 1f
            val path = Path()
            val N = 32
            for (k in 0..N) {
                val uu = k.toDouble() / N - 0.5
                val pt: Pair<Double, Double> = if (snake != null) {
                    val q = pathPoint(snake - k.toDouble() / N * SF)
                    Pair(cxC + q.first, 10 + q.second)
                } else {
                    val sL = uu * S0
                    val sR = uu * SF
                    val aL = atan2(sL, RF)
                    val rL = hypot(RF, sL)
                    val aR = sR / RF
                    val ang = aL + (aR - aL) * bendP + psi
                    val rad = rL + (RF - rL) * bendP
                    Pair(cxC + rad * cos(ang), 10 + rad * sin(ang))
                }
                val o = px(pt.first, pt.second)
                if (k == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
            }
            // while listening the bar blinks like a cursor; during loader/tick it stays solid
            val barAlpha = if (listening) blink(t).toFloat() else 1f
            drawPath(
                path,
                color = Green.copy(alpha = barAlpha),
                style = Stroke((w * u).toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }
        // "Mickey" starts the moment the loader starts turning into the tick
        val wordP = ((t - (LISTEN_END + T_BEND + LOAD)) / 0.6).coerceIn(0.0, 1.0)
        val wordE = (1 - (1 - wordP) * (1 - wordP)).toFloat()
        Text(
            text = "Mickey",
            color = Color.White,
            fontFamily = PixMickeyFontFamily,
            fontSize = 52.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = (-1.5).sp,
            modifier = Modifier
                .offset(y = (118 - 10 * wordE).dp)
                .alpha(wordE)
        )
        Text(
            text = "Start free dictation",
            color = Color(0xFF68707B),
            fontFamily = PixMickeyFontFamily,
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 56.dp)
        )
    }
}
