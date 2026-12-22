package com.pixmickey.phone.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixmickey.phone.speech.SpeechSettings
import kotlin.math.roundToInt

private val CardBg = Color(0xFF141414)
private val TrackBg = Color(0xFF232325)
private val StopColor = Color(0xFF5F6772)
private val Dim = Color(0xFF8A919B)
private val LabelIdle = Color(0xFF747C87)

private class NoiseStop(val label: String, val emoji: String)
private val NoiseStops = listOf(
    NoiseStop("Quiet", "👂🤫"),
    NoiseStop("Normal", "👂👍"),
    NoiseStop("Loud", "👂📢"),
    NoiseStop("Very loud", "👂📢📢")
)

private class PaceStop(val label: String, val sample: String)
private val PaceStops = listOf(
    PaceStop("0.25x", "I    talk    like    this."),
    PaceStop("0.5x", "I  talk  like  this."),
    PaceStop("1x", "I talk like this."),
    PaceStop("1.5x", "I\u2009talk\u2009like\u2009this."),
    PaceStop("2x", "Italklikethis.")
)

/** The small button beside the mic that opens the settings card (a "sliders" icon). */
@Composable
fun SettingsButton(active: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val tint = if (active) PixMickeyColors.GreenBright else StopColor
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(44.dp)
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)
    ) {
        Canvas(modifier = Modifier.size(25.dp)) {
            val w = size.width
            val stroke = Stroke(width = w * 0.073f * 1.2f, cap = StrokeCap.Round)
            // two lines with a short handle each (Lucide "sliders-horizontal")
            drawLine(tint, Offset(w * 0.17f, w * 0.33f), Offset(w * 0.83f, w * 0.33f), stroke.width, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.17f, w * 0.67f), Offset(w * 0.83f, w * 0.67f), stroke.width, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.375f, w * 0.21f), Offset(w * 0.375f, w * 0.45f), stroke.width * 1.5f, StrokeCap.Round)
            drawLine(tint, Offset(w * 0.625f, w * 0.55f), Offset(w * 0.625f, w * 0.79f), stroke.width * 1.5f, StrokeCap.Round)
        }
    }
}

/** Dimmed screen + a card with the two voice settings. Saved immediately; used the next time you dictate. */
@Composable
fun SettingsCard(onClose: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var noise by remember { mutableIntStateOf(SpeechSettings.noiseStep(context)) }
    var pace by remember { mutableIntStateOf(SpeechSettings.paceStep(context)) }

    // The gap above the mic matches the mic's gap to the bottom screen edge.
    val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(modifier = modifier.fillMaxSize()) {
        // everything underneath goes dark; tapping it closes the card
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose)
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 30.dp, end = 30.dp, bottom = navBar + 192.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(28.dp))
                .background(CardBg)
                .border(1.dp, Color.White.copy(alpha = 0.10f), RoundedCornerShape(28.dp))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = {})
                .padding(start = 24.dp, end = 24.dp, top = 20.dp, bottom = 16.dp)
        ) {
            StepSlider(
                head = {
                    Text(NoiseStops[noise].emoji, fontSize = 26.sp, color = Color.White)
                },
                labels = NoiseStops.map { it.label },
                value = noise,
                barAt = 1,
                onChange = { noise = it; SpeechSettings.setNoiseStep(context, it) }
            )
            Spacer(Modifier.height(16.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.07f)))
            Spacer(Modifier.height(16.dp))
            StepSlider(
                head = {
                    Text(
                        PaceStops[pace].sample,
                        fontFamily = PixMickeyFontFamily,
                        fontSize = 15.sp,
                        color = Dim
                    )
                },
                labels = PaceStops.map { it.label },
                value = pace,
                barAt = 2,
                onChange = { pace = it; SpeechSettings.setPaceStep(context, it) }
            )
        }
    }
}

@Composable
private fun StepSlider(
    head: @Composable () -> Unit,
    labels: List<String>,
    value: Int,
    barAt: Int,
    onChange: (Int) -> Unit
) {
    val n = labels.size
    val density = LocalDensity.current
    var widthPx by remember { mutableIntStateOf(0) }
    val inset = 20.dp
    val insetPx = with(density) { inset.toPx() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.height(32.dp), contentAlignment = Alignment.CenterStart) { head() }

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(40.dp)
                .background(TrackBg, RoundedCornerShape(20.dp))
                .onSizeChanged { widthPx = it.width }
                .pointerInput(n, widthPx) {
                    fun pick(x: Float) {
                        val usable = (widthPx - 2 * insetPx).coerceAtLeast(1f)
                        val t = ((x - insetPx) / usable).coerceIn(0f, 1f)
                        onChange((t * (n - 1)).roundToInt())
                    }
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        pick(down.position.x)
                        drag(down.id) { change -> pick(change.position.x); change.consume() }
                    }
                }
        ) {
            val usableDp = with(density) { ((widthPx - 2 * insetPx).coerceAtLeast(0f)).toDp() }
            for (i in 0 until n) {
                val x = inset + usableDp * (i.toFloat() / (n - 1))
                if (i == barAt) {
                    Box(
                        Modifier
                            .offset(x = x - 1.dp, y = 14.dp)
                            .size(width = 2.dp, height = 12.dp)
                            .background(LabelIdle, RoundedCornerShape(1.dp))
                    )
                } else {
                    Box(
                        Modifier
                            .offset(x = x - 2.5.dp, y = 17.5.dp)
                            .size(5.dp)
                            .background(StopColor, CircleShape)
                    )
                }
            }
            val thumbX by animateDpAsState(
                targetValue = inset + usableDp * (value.toFloat() / (n - 1)),
                animationSpec = tween(180),
                label = "thumbX"
            )
            Box(
                Modifier
                    .offset(x = thumbX - 14.dp, y = 6.dp)
                    .size(28.dp)
                    .shadow(3.dp, CircleShape)
                    .background(Color.White, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Box(Modifier.size(6.dp).background(PixMickeyColors.GreenBright, CircleShape))
            }
        }

        // each label is centred on its stop, not spread edge to edge
        Layout(modifier = Modifier.fillMaxWidth(), content = {
            labels.forEachIndexed { i, l ->
                Text(
                    l,
                    fontFamily = PixMickeyFontFamily,
                    fontSize = 14.sp,
                    fontWeight = if (i == value) FontWeight.Medium else FontWeight.Normal,
                    color = if (i == value) Color.White else LabelIdle,
                    modifier = Modifier.clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { onChange(i) }
                )
            }
        }) { measurables, constraints ->
            val texts = measurables.map { it.measure(Constraints()) }
            val usable = constraints.maxWidth - 2 * insetPx
            layout(constraints.maxWidth, texts.maxOf { it.height }) {
                texts.forEachIndexed { i, text ->
                    val x = insetPx + usable * i / (n - 1)
                    text.place((x - text.width / 2f).roundToInt(), 0)
                }
            }
        }
    }
}
