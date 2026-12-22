package com.pixmickey.phone.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.keyframes
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.pixmickey.phone.protocol.PixelState
import com.pixmickey.phone.service.PixMickeyService
import com.pixmickey.phone.service.ServiceUiState
import com.pixmickey.phone.speech.ModelManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

class MainActivity : ComponentActivity() {
    private var hasMicPermission by mutableStateOf(false)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        hasMicPermission = results[Manifest.permission.RECORD_AUDIO] == true || checkMic()
        if (hasMicPermission) {
            startPixMickeyService()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        hasMicPermission = checkMic()
        val modelReady = ModelManager.isModelAvailable(this)
        PixMickeyService.updateModelStatus(modelReady, if (modelReady) "Parakeet TDT v2 Ready" else "Not downloaded")
        val zipReady = ModelManager.isZipformerAvailable(this)
        PixMickeyService.updateZipformerStatus(zipReady, if (zipReady) "Streaming Zipformer Ready" else "Not downloaded")

        if (hasMicPermission) {
            startPixMickeyService()
        }

        setContent {
            val state by PixMickeyService.uiState.collectAsState()
            var isDownloadingModel by remember { mutableStateOf(false) }
            var isDownloadingZipformer by remember { mutableStateOf(false) }

            var showIntro by remember { mutableStateOf(savedInstanceState == null) }
            Box(modifier = Modifier.fillMaxSize()) {
            PixMickeyScreen(
                state = state,
                hasMicPermission = hasMicPermission,
                isDownloadingModel = isDownloadingModel,
                isDownloadingZipformer = isDownloadingZipformer,
                onRequestPermissions = { ensurePermissionsAndStart() },
                onToggleDictation = {
                    val intent = Intent(this@MainActivity, PixMickeyService::class.java).apply {
                        action = PixMickeyService.ACTION_TOGGLE_DICTATION
                    }
                    ContextCompat.startForegroundService(this@MainActivity, intent)
                },
                onPairedSuccess = { code -> PixMickeyService.markPaired(this@MainActivity, code) },
                onUnpair = { PixMickeyService.unpair(this@MainActivity) },
                onDownloadModel = {
                    if (!isDownloadingModel) {
                        isDownloadingModel = true
                        lifecycleScope.launch {
                            val res = ModelManager.downloadModel(this@MainActivity) { msg ->
                                PixMickeyService.updateModelStatus(false, msg)
                            }
                            isDownloadingModel = false
                            res.onSuccess {
                                PixMickeyService.updateModelStatus(true, "Parakeet TDT v2 Ready")
                            }.onFailure { err ->
                                PixMickeyService.updateModelStatus(false, "Download failed: ${err.message}")
                            }
                        }
                    }
                },
                onDownloadZipformer = {
                    if (!isDownloadingZipformer) {
                        isDownloadingZipformer = true
                        lifecycleScope.launch {
                            val res = ModelManager.downloadZipformer(this@MainActivity) { msg ->
                                PixMickeyService.updateZipformerStatus(false, msg)
                            }
                            isDownloadingZipformer = false
                            res.onSuccess {
                                PixMickeyService.updateZipformerStatus(true, "Streaming Zipformer Ready")
                            }.onFailure { err ->
                                PixMickeyService.updateZipformerStatus(false, "Download failed: ${err.message}")
                            }
                        }
                    }
                }
            )
            if (showIntro) LaunchIntro { showIntro = false }
            }
        }
    }

    private fun checkMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun ensurePermissionsAndStart() {
        val needed = mutableListOf<String>()
        if (!checkMic()) needed += Manifest.permission.RECORD_AUDIO
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isEmpty()) {
            hasMicPermission = true
            startPixMickeyService()
        } else {
            permissionLauncher.launch(needed.toTypedArray())
        }
    }

    private fun startPixMickeyService() {
        val intent = Intent(this, PixMickeyService::class.java).apply {
            action = PixMickeyService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }
}

private data class TargetParts(val pre: String, val core: String, val post: String) {
    fun text() = pre + core + post
}

@Composable
private fun PixMickeyScreen(
    state: ServiceUiState,
    hasMicPermission: Boolean,
    isDownloadingModel: Boolean,
    isDownloadingZipformer: Boolean,
    onRequestPermissions: () -> Unit,
    onToggleDictation: () -> Unit,
    onPairedSuccess: (String) -> Unit = {},
    onUnpair: () -> Unit = {},
    onDownloadModel: () -> Unit,
    onDownloadZipformer: () -> Unit
) {
    val isConnected = state.clientStatus.startsWith("Connected") && state.isPaired
    val isListening = state.pixelState == PixelState.LISTENING
    val scrollState = rememberScrollState()

    var showSettings by remember { mutableStateOf(false) }
    var pinOpen by remember { mutableStateOf(false) }
    var pinConnecting by remember { mutableStateOf(false) }
    var pinTitle by remember { mutableStateOf("Connect to Mac") }
    val pinDigits = remember { mutableStateListOf("", "", "", "") }
    var pinShake by remember { mutableIntStateOf(0) }
    var showConnectedBanner by remember { mutableStateOf(false) }
    // Dot taps while connected: 1st tap -> "Connected" banner, 2nd tap -> Disconnect button.
    var dotArmed by remember { mutableStateOf(false) }
    var showDisconnect by remember { mutableStateOf(false) }

    LaunchedEffect(dotArmed) {
        if (dotArmed) {
            delay(4000L)
            dotArmed = false
        }
    }
    LaunchedEffect(showDisconnect) {
        if (showDisconnect) {
            delay(5000L)
            showDisconnect = false
        }
    }
    LaunchedEffect(isConnected) {
        if (!isConnected) {
            dotArmed = false
            showDisconnect = false
        }
    }

    LaunchedEffect(showConnectedBanner) {
        if (showConnectedBanner) {
            delay(1800L)
            showConnectedBanner = false
        }
    }

    // Typewriter transition for the target label. The label is [pre][app name][post], e.g.
    // "" + "antigravity" + ""  <->  "dictating in " + "antigravity" + "...".
    // When only the pre/post part changes, just those characters are typed or erased: the app name stays.
    val rawTarget: TargetParts = if (isConnected) {
        when {
            showConnectedBanner && state.targetFocused -> TargetParts("", "Connected to Mac", "")
            showConnectedBanner && !state.targetFocused -> TargetParts("", "Connected · no textbox", "")
            !isListening -> TargetParts("", state.targetApp.ifBlank { "ready" }, "")
            state.targetFocused && state.targetLabel.isNotBlank() -> {
                val app = state.targetApp
                val label = state.targetLabel
                if (app.isNotBlank() && label.contains(app)) {
                    TargetParts(label.substringBefore(app), app, label.substringAfter(app))
                } else TargetParts("", label, "")
            }
            else -> TargetParts("", "no textbox", "")
        }
    } else {
        TargetParts("", "Not connected", "")
    }
    var shownTarget by remember { mutableStateOf(rawTarget) }
    val displayTarget = shownTarget.text()

    LaunchedEffect(rawTarget, isConnected) {
        if (!isConnected) {
            shownTarget = TargetParts("", "Not connected", "")
            return@LaunchedEffect
        }
        val from = shownTarget
        val to = rawTarget
        if (from == to) return@LaunchedEffect

        fun lcp(a: String, b: String): Int {
            var i = 0
            while (i < a.length && i < b.length && a[i] == b[i]) i++
            return i
        }

        if (from.core == to.core) {
            // same app name: only the surrounding words change
            var cur = from
            while (cur.post.length > lcp(cur.post, to.post)) {
                cur = cur.copy(post = cur.post.dropLast(1)); shownTarget = cur
                delay(28L + Random.nextLong(20L))
            }
            while (cur.pre.length > lcp(cur.pre, to.pre)) {
                cur = cur.copy(pre = cur.pre.dropLast(1)); shownTarget = cur
                delay(28L + Random.nextLong(20L))
            }
            delay(60L)
            while (cur.pre.length < to.pre.length) {
                cur = cur.copy(pre = to.pre.take(cur.pre.length + 1)); shownTarget = cur
                delay(36L + Random.nextLong(26L))
            }
            while (cur.post.length < to.post.length) {
                cur = cur.copy(post = to.post.take(cur.post.length + 1)); shownTarget = cur
                delay(36L + Random.nextLong(26L))
            }
            return@LaunchedEffect
        }

        // different text entirely: erase back to what they share, then type the rest
        val fromText = from.text()
        val toText = to.text()
        val prefixLen = lcp(fromText, toText)
        var cur = fromText
        while (cur.length > prefixLen) {
            cur = cur.dropLast(1)
            shownTarget = TargetParts("", cur, "")
            delay(28L + Random.nextLong(20L))
        }
        delay(90L)
        while (cur.length < toText.length) {
            cur = toText.take(cur.length + 1)
            shownTarget = TargetParts("", cur, "")
            delay(36L + Random.nextLong(26L))
        }
        shownTarget = to
    }

    // Slow, smooth Connect to Mac -> Connecting... typewriter morph when 4 digits match Mac PIN
    LaunchedEffect(pinDigits.joinToString("")) {
        val entered = pinDigits.joinToString("")
        if (pinOpen && !pinConnecting && entered.length == 4) {
            delay(260L)
            val expected = state.macPin
            if (expected.isNullOrBlank()) {
                pinTitle = "Waiting for Mac..."
                delay(900L)
                pinTitle = "Connect to Mac"
                for (i in 0..3) pinDigits[i] = ""
                return@LaunchedEffect
            }
            if (entered != expected) {
                pinShake += 1
                delay(520L)
                for (i in 0..3) pinDigits[i] = ""
                return@LaunchedEffect
            }
            pinConnecting = true
            val base = "Connect"
            var cur = "Connect to Mac"
            while (cur.length > base.length) {
                cur = cur.dropLast(1)
                pinTitle = cur
                delay(45L + Random.nextLong(35L))
            }
            delay(180L)
            val suffix = "ing..."
            for (k in 1..suffix.length) {
                pinTitle = base + suffix.take(k)
                delay(55L + Random.nextLong(40L))
            }
            onPairedSuccess(entered)
            delay(900L)
            pinOpen = false
            delay(550L)
            pinConnecting = false
            pinTitle = "Connect to Mac"
            for (i in 0..3) pinDigits[i] = ""
        }
    }

    LaunchedEffect(state.liveText) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    val statusDotColor by animateColorAsState(
        targetValue = if (isConnected) PixMickeyColors.GreenBright else PixMickeyColors.MutedErrorDot,
        animationSpec = tween(250),
        label = "statusDotColor"
    )

    val auraAlpha by animateFloatAsState(
        targetValue = if (isListening) 1f else 0f,
        animationSpec = tween(250),
        label = "auraAlpha"
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(PixMickeyColors.BgCanvas)
            .systemBarsPadding()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 26.dp, vertical = 22.dp)
        ) {
            // Top-right 15dp status dot
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (showDisconnect && isConnected) {
                    Text(
                        text = "Disconnect",
                        color = PixMickeyColors.MutedErrorText,
                        fontFamily = PixMickeyFontFamily,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 0.2.sp,
                        modifier = Modifier
                            .clip(RoundedCornerShape(PixMickeyColors.RadiusMd))
                            .background(PixMickeyColors.BgSurface)
                            .border(1.dp, PixMickeyColors.BorderSubtle, RoundedCornerShape(PixMickeyColors.RadiusMd))
                            .clickable {
                                showDisconnect = false
                                dotArmed = false
                                onUnpair()
                            }
                            .padding(horizontal = 12.dp, vertical = 7.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                }
                Box(
                    modifier = Modifier
                        .size(15.dp)
                        .clip(CircleShape)
                        .background(statusDotColor)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) {
                            if (!isConnected) {
                                pinTitle = "Connect to Mac"
                                pinConnecting = false
                                for (i in 0..3) pinDigits[i] = ""
                                pinOpen = true
                            } else if (!dotArmed) {
                                showConnectedBanner = true
                                dotArmed = true
                            } else {
                                showDisconnect = true
                            }
                        }
                )
            }

            // Unobtrusive setup pills only when permissions or models are missing
            if (!hasMicPermission || !state.parakeetReady || !state.zipformerReady) {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp)
                ) {
                    if (!hasMicPermission) {
                        Button(
                            onClick = onRequestPermissions,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PixMickeyColors.GreenDark),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Grant Microphone Permission", fontSize = 12.sp, color = Color.White)
                        }
                    }
                    if (!state.parakeetReady) {
                        Button(
                            onClick = onDownloadModel,
                            enabled = !isDownloadingModel,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PixMickeyColors.BgSurface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (isDownloadingModel) state.modelStatus else "Download Parakeet (~480 MB)",
                                fontSize = 11.sp,
                                color = PixMickeyColors.WordPrev1
                            )
                        }
                    }
                    if (!state.zipformerReady) {
                        Button(
                            onClick = onDownloadZipformer,
                            enabled = !isDownloadingZipformer,
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PixMickeyColors.BgSurface),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = if (isDownloadingZipformer) state.zipformerStatus else "Download Live Zipformer (~60 MB)",
                                fontSize = 11.sp,
                                color = PixMickeyColors.WordPrev1
                            )
                        }
                    }
                }
            }

            // Upper ~55%: bottom-anchored scrollable transcript with top opacity fade + 3-step word trail
            Box(
                contentAlignment = Alignment.BottomStart,
                modifier = Modifier
                    .weight(0.55f)
                    .fillMaxWidth()
                    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                    .drawWithContent {
                        drawContent()
                        drawRect(
                            brush = Brush.verticalGradient(
                                0.0f to Color(0x0A000000),
                                0.16f to Color(0x47000000),
                                0.36f to Color.Black,
                                1.0f to Color.Black
                            ),
                            blendMode = BlendMode.DstIn
                        )
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(scrollState)
                        .padding(top = 36.dp, bottom = 14.dp, end = 4.dp)
                ) {
                    TranscriptWords(
                        text = state.liveText,
                        isRecording = isListening
                    )
                }
                if (!isListening && state.liveText.isNotBlank()) {
                    val ctx = androidx.compose.ui.platform.LocalContext.current
                    Text(
                        text = "Copy",
                        color = Color.White,
                        fontSize = 13.sp,
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .padding(bottom = 14.dp)
                            .clip(RoundedCornerShape(50))
                            .background(Color(0x33FFFFFF))
                            .clickable {
                                val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
                                cm.setPrimaryClip(android.content.ClipData.newPlainText("PixMickey transcript", state.liveText))
                                android.widget.Toast.makeText(ctx, "Copied", android.widget.Toast.LENGTH_SHORT).show()
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp)
                    )
                }
            }

            // Lower ~45%: stationary/voice divider, flowing aura, target label, and 3-ring mic button
            Box(
                modifier = Modifier
                    .weight(0.45f)
                    .fillMaxWidth()
            ) {
                // Flowing 9-band voice aura (clipped only at top divider line, soft unbounded edges)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                        .align(Alignment.TopCenter)
                        .clipToBounds()
                ) {
                    VoiceAuraCanvas(
                        bands = state.voiceBands,
                        alpha = auraAlpha,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp)
                    )
                }

                // Stationary muted-gray divider when idle/error, voice-reactive green when recording
                DividerLine(
                    isRecording = isListening,
                    voiceLevel = state.voiceLevel,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                        .align(Alignment.TopCenter)
                )

                // Target status label directly under the divider
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(top = 24.dp)
                ) {
                    if (!isConnected) {
                        Text(
                            text = "Not connected",
                            color = PixMickeyColors.MutedErrorText,
                            fontFamily = PixMickeyFontFamily,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.25.sp
                        )
                        Spacer(modifier = Modifier.height(3.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = "Tap on the ",
                                color = PixMickeyColors.MutedErrorText.copy(alpha = 0.85f),
                                fontFamily = PixMickeyFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.22.sp
                            )
                            Text(
                                text = "dot",
                                color = PixMickeyColors.MutedErrorText.copy(alpha = 0.85f),
                                fontFamily = PixMickeyFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.22.sp,
                                modifier = Modifier.clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    pinTitle = "Connect to Mac"
                                    pinConnecting = false
                                    for (i in 0..3) pinDigits[i] = ""
                                    pinOpen = true
                                }
                            )
                            Text(
                                text = " to pair",
                                color = PixMickeyColors.MutedErrorText.copy(alpha = 0.85f),
                                fontFamily = PixMickeyFontFamily,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.SemiBold,
                                letterSpacing = 0.22.sp
                            )
                        }
                    } else {
                        val targetIsGreen = (isListening && state.targetFocused) || showConnectedBanner
                        val targetColor by animateColorAsState(
                            targetValue = if (targetIsGreen) PixMickeyColors.GreenDark else PixMickeyColors.MutedErrorText,
                            animationSpec = tween(250),
                            label = "targetColor"
                        )
                        Text(
                            text = displayTarget.ifEmpty { "\u00A0" },
                            color = targetColor,
                            fontFamily = PixMickeyFontFamily,
                            fontSize = 16.sp,
                            fontWeight = if (targetIsGreen) FontWeight.Normal else FontWeight.SemiBold,
                            letterSpacing = 0.25.sp,
                            textAlign = TextAlign.Center
                        )
                    }
                }

                // Bottom-centered 3-ring record / stop button
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 8.dp)
                ) {
                    RecordToggleButton(
                        enabled = state.isRunning,
                        isListening = isListening,
                        voiceLevel = state.voiceLevel,
                        onClick = onToggleDictation
                    )
                }
            }
        }

        // Settings button: level with the mic's centre, and its icon is the same distance from the
        // right and bottom screen edges. The mic's centre is 96dp above the navigation bar.
        val navBar = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        SettingsButton(
            active = showSettings,
            onClick = { showSettings = !showSettings },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = navBar + 74.dp, bottom = 74.dp)
        )

        if (showSettings) {
            SettingsCard(onClose = { showSettings = false })
        }

        // Connect to Mac PIN Sheet Overlay
        PinPairingOverlay(
            open = pinOpen,
            connecting = pinConnecting,
            title = pinTitle,
            digits = pinDigits,
            shake = pinShake,
            onDigitChange = { idx, value -> pinDigits[idx] = value },
            onCancel = { pinOpen = false }
        )
    }
}

@Composable
private fun TranscriptWords(
    text: String,
    isRecording: Boolean
) {
    val infiniteTransition = rememberInfiniteTransition(label = "cursorBlink")
    val cursorAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(500, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursorAlpha"
    )

    val trimmed = text.trim()
    val parts = remember(trimmed) {
        if (trimmed.isEmpty()) emptyList() else trimmed.split(Regex("\\s+"))
    }
    val n = parts.size

    val annotated = buildAnnotatedString {
        parts.forEachIndexed { i, word ->
            val color = when {
                i == n - 1 -> PixMickeyColors.WordLatest
                i == n - 2 -> PixMickeyColors.WordPrev1
                i == n - 3 -> PixMickeyColors.WordPrev2
                else -> PixMickeyColors.WordOlder
            }
            withStyle(SpanStyle(color = color)) {
                append(word)
            }
            if (i < n - 1) append(" ")
        }
        if (isRecording) {
            append(" ")
            appendInlineContent("cursor", "|")
        }
    }

    val inlineContent = mapOf(
        "cursor" to InlineTextContent(
            Placeholder(
                width = 4.sp,
                height = 38.sp,
                placeholderVerticalAlign = PlaceholderVerticalAlign.TextCenter
            )
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(cursorAlpha)
                    .clip(RoundedCornerShape(2.dp))
                    .background(PixMickeyColors.GreenBright)
            )
        }
    )

    Text(
        text = annotated,
        inlineContent = inlineContent,
        fontFamily = PixMickeyFontFamily,
        fontSize = 44.sp,
        lineHeight = 54.sp,
        letterSpacing = (-0.9).sp,
        fontWeight = FontWeight.Normal,
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun DividerLine(
    isRecording: Boolean,
    voiceLevel: Float,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val centerAlpha = if (isRecording) {
            (0.20f + voiceLevel * 0.55f).coerceIn(0f, 0.75f)
        } else {
            0.40f
        }
        val baseColor = if (isRecording) PixMickeyColors.GreenBright else PixMickeyColors.DividerIdle
        drawLine(
            brush = Brush.horizontalGradient(
                0.0f to baseColor.copy(alpha = 0f),
                0.5f to baseColor.copy(alpha = centerAlpha),
                1.0f to baseColor.copy(alpha = 0f)
            ),
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 1.5.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

@Composable
private fun VoiceAuraCanvas(
    bands: List<Float>,
    alpha: Float,
    modifier: Modifier = Modifier
) {
    if (alpha <= 0.01f) return
    val infiniteTransition = rememberInfiniteTransition(label = "auraPhase")
    val phase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(1800, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "phase"
    )

    val blurModifier = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        modifier.blur(20.dp, edgeTreatment = BlurredEdgeTreatment.Unbounded)
    } else {
        modifier
    }

    Canvas(modifier = blurModifier.alpha(alpha)) {
        val w = size.width
        val h = size.height
        val padX = 18.dp.toPx()
        val step = (w - padX * 2f) / 8f

        val pts = ArrayList<Offset>(9)
        var maxDepth = 0f
        for (i in 0 until 9) {
            val norm = (i / 8f) * 2f - 1f
            val edgeTaper = 1f - norm.pow(4) * 0.75f
            val flow = 0.5f + 0.5f * sin(phase + i * 0.85f)
            val b = bands.getOrElse(i) { 0f }
            val depth = (12.dp.toPx() + b * 88.dp.toPx() * (0.65f + 0.35f * flow)) * edgeTaper
            val clampedY = minOf(h - 14.dp.toPx(), depth)
            if (clampedY > maxDepth) maxDepth = clampedY
            pts.add(Offset(padX + i * step, clampedY))
        }

        val path = Path().apply {
            moveTo(padX, 0f)
            lineTo(pts[0].x, pts[0].y)
            for (i in 0 until pts.size - 1) {
                val mx = (pts[i].x + pts[i + 1].x) / 2f
                val my = (pts[i].y + pts[i + 1].y) / 2f
                quadraticBezierTo(pts[i].x, pts[i].y, mx, my)
            }
            lineTo(pts.last().x, pts.last().y)
            lineTo(w - padX, 0f)
            close()
        }

        val avgBand = if (bands.isNotEmpty()) bands.average().toFloat() else 0f
        val topAlpha = (0.16f + avgBand * 0.14f).coerceIn(0.16f, 0.32f)
        val midAlpha = (0.07f + avgBand * 0.08f).coerceIn(0.07f, 0.16f)

        drawPath(
            path = path,
            brush = Brush.verticalGradient(
                0.0f to PixMickeyColors.GreenBright.copy(alpha = topAlpha),
                0.55f to PixMickeyColors.GreenBright.copy(alpha = midAlpha),
                1.0f to PixMickeyColors.GreenBright.copy(alpha = 0f),
                startY = 0f,
                endY = maxOf(65.dp.toPx(), maxDepth + 12.dp.toPx())
            )
        )
    }
}

@Composable
private fun RecordToggleButton(
    enabled: Boolean,
    isListening: Boolean,
    voiceLevel: Float,
    onClick: () -> Unit
) {
    val scale1 by animateFloatAsState(
        targetValue = if (isListening) 1f + voiceLevel * 0.08f else 1f,
        animationSpec = tween(50, easing = LinearEasing),
        label = "ring1Scale"
    )
    val scale2 by animateFloatAsState(
        targetValue = if (isListening) 1f + voiceLevel * 0.15f else 1f,
        animationSpec = tween(50, easing = LinearEasing),
        label = "ring2Scale"
    )
    val scale3 by animateFloatAsState(
        targetValue = if (isListening) 1f + voiceLevel * 0.22f else 1f,
        animationSpec = tween(50, easing = LinearEasing),
        label = "ring3Scale"
    )
    val coreScale by animateFloatAsState(
        targetValue = if (isListening) 1f + voiceLevel * 0.05f else 1f,
        animationSpec = tween(80, easing = FastOutSlowInEasing),
        label = "coreScale"
    )
    val micAlpha by animateFloatAsState(
        targetValue = if (isListening) 0f else 1f,
        animationSpec = tween(160),
        label = "micAlpha"
    )
    val stopAlpha by animateFloatAsState(
        targetValue = if (isListening) 1f else 0f,
        animationSpec = tween(180),
        label = "stopAlpha"
    )
    val stopScale by animateFloatAsState(
        targetValue = if (isListening) 1f else 0.6f,
        animationSpec = tween(180),
        label = "stopScale"
    )

    val ring1Color = if (isListening) {
        PixMickeyColors.GreenBright.copy(alpha = (0.30f + voiceLevel * 0.55f).coerceIn(0.30f, 0.85f))
    } else {
        Color.White.copy(alpha = 0.24f)
    }
    val ring2Color = if (isListening) {
        PixMickeyColors.GreenBright.copy(alpha = (0.18f + voiceLevel * 0.40f).coerceIn(0.18f, 0.58f))
    } else {
        Color.White.copy(alpha = 0.13f)
    }
    val ring3Color = if (isListening) {
        PixMickeyColors.GreenBright.copy(alpha = (0.09f + voiceLevel * 0.30f).coerceIn(0.09f, 0.39f))
    } else {
        Color.White.copy(alpha = 0.06f)
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(132.dp)
            .clickable(
                enabled = true,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onClick
            )
    ) {
        // 3 concentric solid rings (86dp, 98dp, 110dp)
        Canvas(modifier = Modifier.size(124.dp)) {
            val center = Offset(size.width / 2f, size.height / 2f)
            val strokePx = 1.3.dp.toPx()
            drawCircle(color = ring1Color, radius = 43.dp.toPx() * scale1, center = center, style = Stroke(width = strokePx))
            drawCircle(color = ring2Color, radius = 49.dp.toPx() * scale2, center = center, style = Stroke(width = strokePx))
            drawCircle(color = ring3Color, radius = 55.dp.toPx() * scale3, center = center, style = Stroke(width = strokePx))
        }

        // 74dp darker green core (#33993A)
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier
                .size(74.dp)
                .scale(coreScale)
                .shadow(
                    elevation = if (isListening) (12 + voiceLevel * 10).dp else 12.dp,
                    shape = CircleShape,
                    ambientColor = PixMickeyColors.GreenDark,
                    spotColor = PixMickeyColors.GreenDark
                )
                .clip(CircleShape)
                .background(if (enabled || !isListening) PixMickeyColors.GreenDark else PixMickeyColors.BgSurface)
        ) {
            // Outlined mic icon matching exact SVG path
            Canvas(
                modifier = Modifier
                    .size(28.dp)
                    .alpha(micAlpha)
            ) {
                val sx = size.width / 24f
                val sy = size.height / 24f
                val stroke = Stroke(width = 2.4f * sx, cap = StrokeCap.Round, join = StrokeJoin.Round)
                drawRoundRect(
                    color = Color.White,
                    topLeft = Offset(8.5f * sx, 2.5f * sy),
                    size = Size(7f * sx, 11f * sy),
                    cornerRadius = CornerRadius(3.5f * sx, 3.5f * sy),
                    style = stroke
                )
                val arcPath = Path().apply {
                    moveTo(5f * sx, 10.5f * sy)
                    cubicTo(5f * sx, 14.366f * sy, 8.134f * sx, 17.5f * sy, 12f * sx, 17.5f * sy)
                    cubicTo(15.866f * sx, 17.5f * sy, 19f * sx, 14.366f * sy, 19f * sx, 10.5f * sy)
                }
                drawPath(path = arcPath, color = Color.White, style = stroke)
                drawLine(
                    color = Color.White,
                    start = Offset(12f * sx, 17.5f * sy),
                    end = Offset(12f * sx, 21.5f * sy),
                    strokeWidth = 2.4f * sx,
                    cap = StrokeCap.Round
                )
            }

            // Rounded white stop square
            Box(
                modifier = Modifier
                    .size(22.dp)
                    .scale(stopScale)
                    .alpha(stopAlpha)
                    .clip(RoundedCornerShape(5.dp))
                    .background(Color.White)
            )
        }
    }
}

@Composable
private fun PinPairingOverlay(
    open: Boolean,
    connecting: Boolean,
    title: String,
    digits: List<String>,
    shake: Int,
    onDigitChange: (Int, String) -> Unit,
    onCancel: () -> Unit
) {
    val focusRequesters = remember { List(4) { FocusRequester() } }
    val shakeX = remember { Animatable(0f) }
    val shakeRot = remember { Animatable(0f) }
    LaunchedEffect(shake) {
        if (shake > 0) {
            // one aggressive jitter of all the cards, then back to rest
            launch { shakeRot.animateTo(0f, keyframes {
                durationMillis = 520
                0f at 0; -3f at 50; 3f at 100; -2.5f at 160; 2.5f at 210; -2f at 260; 2f at 310; -1.5f at 370; 1.5f at 420; 0f at 520
            }) }
            shakeX.animateTo(0f, keyframes {
                durationMillis = 520
                0f at 0; -8f at 50; 8f at 100; -7f at 160; 7f at 210; -6f at 260; 6f at 310; -4f at 370; 4f at 420; 0f at 520
            })
            runCatching { focusRequesters[0].requestFocus() }
        }
    }
    val sheetAlpha by animateFloatAsState(
        targetValue = if (open) 1f else 0f,
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "pinSheetAlpha"
    )
    if (sheetAlpha <= 0.01f && !open) return

    val bodyAlpha by animateFloatAsState(
        targetValue = if (connecting) 0f else 1f,
        animationSpec = tween(450, easing = FastOutSlowInEasing),
        label = "pinBodyAlpha"
    )
    LaunchedEffect(open) {
        if (open) {
            delay(80L)
            runCatching { focusRequesters[0].requestFocus() }
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .fillMaxSize()
            .alpha(sheetAlpha)
            .background(PixMickeyColors.PinBackdrop)
            .clickable(
                enabled = open,
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
            .padding(24.dp)
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = title,
                color = PixMickeyColors.GreenBright,
                fontFamily = PixMickeyFontFamily,
                fontSize = 26.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = (-0.65).sp
            )

            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier
                    .alpha(bodyAlpha)
                    .padding(top = 2.dp)
            ) {
                Text(
                    text = "Enter the 4-digit PIN on your Mac",
                    color = PixMickeyColors.PinSub,
                    fontFamily = PixMickeyFontFamily,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .padding(vertical = 6.dp)
                        .graphicsLayer { translationX = shakeX.value.dp.toPx(); rotationZ = shakeRot.value }
                ) {
                    for (idx in 0..3) {
                        var focused by remember { mutableStateOf(false) }
                        val cardColor by animateColorAsState(
                            targetValue = if (focused) Color(0xFF2D2D30) else Color(0xFF1F1F21),
                            animationSpec = tween(180),
                            label = "pinCard$idx"
                        )
                        BasicTextField(
                            value = digits[idx],
                            onValueChange = { raw ->
                                val clean = raw.filter { it.isDigit() }.take(1)
                                onDigitChange(idx, clean)
                                if (clean.isNotEmpty() && idx < 3) {
                                    runCatching { focusRequesters[idx + 1].requestFocus() }
                                }
                            },
                            singleLine = true,
                            enabled = !connecting,
                            cursorBrush = SolidColor(PixMickeyColors.GreenBright),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            textStyle = TextStyle(
                                color = Color.White,
                                fontSize = 22.sp,
                                fontFamily = PixMickeyFontFamily,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            ),
                            modifier = Modifier
                                .width(42.dp)
                                .height(50.dp)
                                .background(cardColor, RoundedCornerShape(8.dp))
                                .focusRequester(focusRequesters[idx])
                                .onFocusChanged { focused = it.isFocused }
                                .onKeyEvent { event ->
                                    if (event.key == Key.Backspace && digits[idx].isEmpty() && idx > 0) {
                                        runCatching { focusRequesters[idx - 1].requestFocus() }
                                        true
                                    } else {
                                        false
                                    }
                                },
                            decorationBox = { innerTextField ->
                                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                                    innerTextField()
                                }
                            }
                        )
                    }
                }

                Text(
                    text = "Cancel",
                    color = PixMickeyColors.PinCancel,
                    fontFamily = PixMickeyFontFamily,
                    fontSize = 12.sp,
                    modifier = Modifier
                        .padding(top = 6.dp)
                        .clickable(
                            enabled = !connecting,
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = onCancel
                        )
                )
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844, name = "Connected - Idle")
@Composable
private fun PreviewIdle() {
    PixMickeyScreen(
        state = ServiceUiState(
            isRunning = true,
            clientStatus = "Connected",
            isPaired = true,
            pixelState = PixelState.READY,
            parakeetReady = true,
            zipformerReady = true,
            targetFocused = true,
            targetLabel = "dictating in grokbot...",
            liveText = "Okay, this is me testing out the live transcription on my Pixel right now."
        ),
        hasMicPermission = true,
        isDownloadingModel = false,
        isDownloadingZipformer = false,
        onRequestPermissions = {},
        onToggleDictation = {},
        onDownloadModel = {},
        onDownloadZipformer = {}
    )
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844, name = "Not Connected")
@Composable
private fun PreviewNotConnected() {
    PixMickeyScreen(
        state = ServiceUiState(
            isRunning = true,
            clientStatus = "Waiting for Mac",
            pixelState = PixelState.IDLE,
            parakeetReady = true,
            zipformerReady = true,
            targetFocused = false,
            targetLabel = "",
            liveText = ""
        ),
        hasMicPermission = true,
        isDownloadingModel = false,
        isDownloadingZipformer = false,
        onRequestPermissions = {},
        onToggleDictation = {},
        onDownloadModel = {},
        onDownloadZipformer = {}
    )
}
