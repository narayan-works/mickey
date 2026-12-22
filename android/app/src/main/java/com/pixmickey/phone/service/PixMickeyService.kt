package com.pixmickey.phone.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.pixmickey.phone.network.NsdAdvertiser
import com.pixmickey.phone.network.PhoneHandshake
import com.pixmickey.phone.network.PixMickeyWebSocketServer
import com.pixmickey.phone.network.PrefsPairingStore
import com.pixmickey.phone.protocol.DictationMode
import com.pixmickey.phone.protocol.MacCommand
import com.pixmickey.phone.protocol.PixelMessages
import com.pixmickey.phone.protocol.PixelState
import com.pixmickey.phone.speech.AudioTeeRecorder
import com.pixmickey.phone.speech.ModelManager
import com.pixmickey.phone.speech.OnDeviceLiveRecognizer
import com.pixmickey.phone.speech.ParakeetEngine
import com.pixmickey.phone.speech.StreamingZipformerEngine
import com.pixmickey.phone.speech.VadChunker
import com.pixmickey.phone.ui.MainActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

data class DebugLogEntry(
    val time: String,
    val tag: String,
    val message: String
)

data class ServiceUiState(
    val isRunning: Boolean = false,
    val localIp: String = "Unavailable",
    val nsdStatus: String = "Stopped",
    val clientStatus: String = "Waiting for Mac",
    val pixelState: PixelState = PixelState.IDLE,
    val mode: DictationMode = DictationMode.HYBRID,
    val parakeetReady: Boolean = false,
    val modelStatus: String = "Checking...",
    val zipformerReady: Boolean = false,
    val zipformerStatus: String = "Checking...",
    val targetFocused: Boolean = false,
    val targetLabel: String = "",
    val targetApp: String = "",
    val macPin: String? = null,
    val isPaired: Boolean = false,
    val liveText: String = "",
    val voiceLevel: Float = 0f,
    val voiceBands: List<Float> = List(9) { 0f },
    val logs: List<DebugLogEntry> = emptyList()
)

class PixMickeyService : Service() {
    companion object {
        private const val CHANNEL_ID = "pixmickey_service"
        private const val NOTIF_ID = 1001
        const val ACTION_START = "com.pixmickey.phone.START"
        const val ACTION_STOP = "com.pixmickey.phone.STOP"
        const val ACTION_TOGGLE_DICTATION = "com.pixmickey.phone.TOGGLE_DICTATION"
        private const val ACTION_APPROVE = "com.pixmickey.phone.APPROVE"
        private const val ACTION_UNPAIR = "com.pixmickey.phone.UNPAIR"
        private const val EXTRA_CODE = "code"

        private val _uiState = MutableStateFlow(ServiceUiState())
        val uiState: StateFlow<ServiceUiState> = _uiState.asStateFlow()

        fun updateModelStatus(ready: Boolean, status: String) {
            _uiState.update { it.copy(parakeetReady = ready, modelStatus = status) }
        }

        fun updateZipformerStatus(ready: Boolean, status: String) {
            _uiState.update { it.copy(zipformerReady = ready, zipformerStatus = status) }
        }

        /** The user typed `code` and it matched: trust the Mac that is showing it. */
        fun markPaired(context: Context, code: String) {
            context.startService(
                Intent(context, PixMickeyService::class.java).setAction(ACTION_APPROVE).putExtra(EXTRA_CODE, code)
            )
        }

        /** Forgets every paired Mac and drops the connection. */
        fun unpair(context: Context) {
            context.startService(Intent(context, PixMickeyService::class.java).setAction(ACTION_UNPAIR))
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var wsServer: PixMickeyWebSocketServer? = null
    private val pairingStore by lazy { PrefsPairingStore(this) }
    private var nsdAdvertiser: NsdAdvertiser? = null
    private var recognizer: OnDeviceLiveRecognizer? = null
    private var audioTee: AudioTeeRecorder? = null
    private var vadChunker: VadChunker? = null
    private lateinit var parakeetEngine: ParakeetEngine
    private lateinit var zipformerEngine: StreamingZipformerEngine
    private var wakeLock: PowerManager.WakeLock? = null

    private var activeSessionId: String? = null
    private var latestPartialText: String = ""
    private var committedSessionText: String = ""
    private var sessionUsesParakeet: Boolean = false
    private val seqCounter = AtomicInteger(0)
    private var currentMode = DictationMode.HYBRID
    private val timeFormat = SimpleDateFormat("HH:mm:ss.SS", Locale.US)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        parakeetEngine = ParakeetEngine(this)
        zipformerEngine = StreamingZipformerEngine(this)
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PixMickey:DictationLock").apply {
            setReferenceCounted(false)
        }
        refreshParakeetAsync()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }

        val notif = buildNotification("Waiting for Mac on :8765")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notif)
        }

        startNetworking()
        refreshParakeetAsync()

        when (intent?.action) {
            ACTION_APPROVE -> wsServer?.approve(intent.getStringExtra(EXTRA_CODE).orEmpty())
            ACTION_UNPAIR -> {
                pairingStore.clear()
                wsServer?.disconnectAll()
            }
        }

        if (intent?.action == ACTION_TOGGLE_DICTATION) {
            toggleRemoteDictation()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        cancelActiveSession()
        releaseWakeLock()
        parakeetEngine.release()
        zipformerEngine.release()
        nsdAdvertiser?.stop()
        nsdAdvertiser = null
        wsServer?.stop()
        wsServer = null
        serviceScope.cancel()
        _uiState.update { it.copy(isRunning = false, nsdStatus = "Stopped", clientStatus = "Stopped", pixelState = PixelState.IDLE) }
        log("SYS", "Service stopped")
        super.onDestroy()
    }

    private fun refreshParakeetAsync() {
        serviceScope.launch {
            val parakeetJob = async(Dispatchers.IO) {
                if (ModelManager.isModelAvailable(this@PixMickeyService)) {
                    _uiState.update { it.copy(parakeetReady = true, modelStatus = "Loading Parakeet...") }
                    val loaded = parakeetEngine.ensureLoaded()
                    _uiState.update {
                        it.copy(
                            parakeetReady = loaded,
                            modelStatus = if (loaded) "Parakeet TDT v2 Ready" else "Failed to load"
                        )
                    }
                } else {
                    _uiState.update { it.copy(parakeetReady = false, modelStatus = "Not downloaded") }
                }
            }

            val zipformerJob = async(Dispatchers.IO) {
                if (ModelManager.isZipformerAvailable(this@PixMickeyService)) {
                    _uiState.update { it.copy(zipformerReady = true, zipformerStatus = "Loading Zipformer...") }
                    val zLoaded = zipformerEngine.ensureLoaded()
                    _uiState.update {
                        it.copy(
                            zipformerReady = zLoaded,
                            zipformerStatus = if (zLoaded) "Streaming Zipformer Ready" else "Failed to load"
                        )
                    }
                } else {
                    _uiState.update { it.copy(zipformerReady = false, zipformerStatus = "Not downloaded") }
                }
            }

            awaitAll(parakeetJob, zipformerJob)
        }
    }

    private fun startNetworking() {
        if (wsServer != null) return

        val ip = NsdAdvertiser.localIpv4Address()
        _uiState.update { it.copy(isRunning = true, localIp = ip, pixelState = PixelState.READY) }

        wsServer = PixMickeyWebSocketServer(
            port = 8765,
            newHandshake = { PhoneHandshake(pairingStore) },
            onPairingCode = { code ->
                log("WS", "A Mac is asking to pair")
                _uiState.update { it.copy(clientStatus = "Mac waiting to pair", macPin = code) }
            },
            onClientConnected = { remote ->
                log("WS", "Mac connected ($remote)")
                _uiState.update {
                    it.copy(clientStatus = "Connected ($remote)", pixelState = PixelState.READY, isPaired = true, macPin = null)
                }
                updateNotification("Connected to Mac")
                sendToMac(PixelMessages.status(PixelState.READY, currentMode))
            },
            onClientDisconnected = {
                log("WS", "Mac disconnected — cancelling active session")
                cancelActiveSession()
                _uiState.update {
                    it.copy(
                        clientStatus = "Waiting for Mac",
                        isPaired = false,
                        macPin = null,
                        pixelState = PixelState.READY,
                        targetFocused = false,
                        targetLabel = "",
                        targetApp = "",
                        liveText = ""
                    )
                }
                updateNotification("Waiting for Mac on :8765")
            },
            onTextReceived = { raw ->
                log("<- Mac", raw)
                handleCommand(raw)
            },
            onError = { err ->
                log("ERR", err)
            }
        ).also { it.start() }

        nsdAdvertiser = NsdAdvertiser(this) { status ->
            log("NSD", status)
            _uiState.update { it.copy(nsdStatus = status) }
        }.also { it.start(8765) }

        log("SYS", "Listening on ws://$ip:8765")
    }

    private fun toggleRemoteDictation() {
        val currentId = activeSessionId
        if (currentId != null) {
            _uiState.update { it.copy(pixelState = PixelState.FINALIZING) }
            sendToMac(PixelMessages.status(PixelState.FINALIZING, currentMode))
            if (sessionUsesParakeet) {
                serviceScope.launch {
                    finishParakeetSession(currentId)
                }
            } else {
                recognizer?.stop()
            }
            return
        }

        val sessionId = UUID.randomUUID().toString().take(8)
        activeSessionId = sessionId
        latestPartialText = ""
        committedSessionText = ""
        seqCounter.set(0)

        acquireWakeLock()
        _uiState.update { it.copy(pixelState = PixelState.LISTENING, liveText = "") }
        updateNotification("Listening (${currentMode.wire})...")
        sendToMac(PixelMessages.remoteStart(sessionId, currentMode))
        sendToMac(PixelMessages.status(PixelState.LISTENING, currentMode))

        serviceScope.launch {
            beginSessionCapture(sessionId, currentMode)
        }
    }

    private fun handleCommand(raw: String) {
        val cmd = runCatching { MacCommand.parse(raw) }.getOrNull() ?: run {
            log("ERR", "Unknown command: $raw")
            return
        }

        when (cmd) {
            is MacCommand.Config -> {
                currentMode = cmd.mode
                _uiState.update { it.copy(mode = cmd.mode) }
                sendToMac(PixelMessages.status(PixelState.READY, currentMode))
            }

            is MacCommand.Target -> {
                _uiState.update { it.copy(targetFocused = cmd.focused, targetLabel = cmd.label, targetApp = cmd.app) }
            }

            is MacCommand.Clear -> {
                // Display only: committedSessionText is never sent to the Mac.
                committedSessionText = ""
                _uiState.update { it.copy(liveText = "") }
            }
            is MacCommand.Start -> {
                cancelActiveSession()
                activeSessionId = cmd.id
                currentMode = cmd.mode
                latestPartialText = ""
                committedSessionText = ""
                seqCounter.set(0)

                acquireWakeLock()
                _uiState.update { it.copy(mode = cmd.mode, pixelState = PixelState.LISTENING, liveText = "") }
                updateNotification("Listening (${cmd.mode.wire})...")
                sendToMac(PixelMessages.status(PixelState.LISTENING, currentMode))

                serviceScope.launch {
                    beginSessionCapture(cmd.id, cmd.mode)
                }
            }

            is MacCommand.Stop -> {
                if (cmd.id == activeSessionId) {
                    _uiState.update { it.copy(pixelState = PixelState.FINALIZING) }
                    sendToMac(PixelMessages.status(PixelState.FINALIZING, currentMode))
                    if (sessionUsesParakeet) {
                        serviceScope.launch {
                            finishParakeetSession(cmd.id)
                        }
                    } else {
                        recognizer?.stop()
                    }
                }
            }
        }
    }

    private var lastVoiceUpdateMs = 0L
    private var smoothedVoiceLevel = 0f
    private val smoothedBands = FloatArray(9)

    private fun updateVoiceMetrics(chunk: FloatArray) {
        if (chunk.isEmpty()) return
        var sumSq = 0.0
        for (s in chunk) sumSq += s * s
        val rms = kotlin.math.sqrt(sumSq / chunk.size).toFloat()
        val normLevel = ((rms - 0.008f) * 9.5f).coerceIn(0f, 1f)
        smoothedVoiceLevel = if (normLevel > smoothedVoiceLevel) {
            smoothedVoiceLevel * 0.45f + normLevel * 0.55f
        } else {
            smoothedVoiceLevel * 0.80f + normLevel * 0.20f
        }

        // 9 speech frequency bands (160Hz..3400Hz) via lightweight Goertzel
        val freqs = floatArrayOf(160f, 300f, 500f, 750f, 1050f, 1450f, 1950f, 2600f, 3400f)
        val n = minOf(chunk.size, 512)
        for (b in 0 until 9) {
            val k = (n * freqs[b] / 16000f)
            val omega = (2.0 * kotlin.math.PI * k / n)
            val coeff = 2.0 * kotlin.math.cos(omega)
            var q1 = 0.0
            var q2 = 0.0
            for (i in 0 until n) {
                val q0 = coeff * q1 - q2 + chunk[i]
                q2 = q1
                q1 = q0
            }
            val mag = kotlin.math.sqrt(maxOf(0.0, q1 * q1 + q2 * q2 - q1 * q2 * coeff)).toFloat() / (n * 0.5f)
            val scaled = (mag * 7.5f).coerceIn(0f, 1f)
            smoothedBands[b] = if (scaled > smoothedBands[b]) {
                smoothedBands[b] * 0.4f + scaled * 0.6f
            } else {
                smoothedBands[b] * 0.78f + scaled * 0.22f
            }
        }

        val now = System.currentTimeMillis()
        if (now - lastVoiceUpdateMs >= 32L) {
            lastVoiceUpdateMs = now
            val bandsCopy = smoothedBands.toList()
            val lvl = smoothedVoiceLevel
            _uiState.update { it.copy(voiceLevel = lvl, voiceBands = bandsCopy) }
        }
    }

    private fun resetVoiceMetrics() {
        smoothedVoiceLevel = 0f
        smoothedBands.fill(0f)
        _uiState.update { it.copy(voiceLevel = 0f, voiceBands = List(9) { 0f }) }
    }

    private suspend fun beginSessionCapture(sessionId: String, mode: DictationMode) {
        val wantParakeet = mode == DictationMode.HYBRID || mode == DictationMode.PARAKEET
        val parakeetLoaded = if (wantParakeet) parakeetEngine.ensureLoaded() else false

        if (wantParakeet && parakeetLoaded) {
            sessionUsesParakeet = true
            _uiState.update { it.copy(parakeetReady = true, modelStatus = "Parakeet TDT v2 Ready") }

            val useZipformerLive = (mode == DictationMode.HYBRID) && zipformerEngine.ensureLoaded()
            if (useZipformerLive) {
                zipformerEngine.startStream()
            }

            val chunker = VadChunker(
                context = this,
                parakeetEngine = parakeetEngine,
                threshold = com.pixmickey.phone.speech.SpeechSettings.vadThreshold(this),
                minSilence = com.pixmickey.phone.speech.SpeechSettings.minSilenceSeconds(this),
                onSegmentDecoded = { text, ms ->
                    log("VAD", "Chunk (${ms}ms): \"$text\"")
                    if (activeSessionId == sessionId) {
                        onChunkDecoded(sessionId, text, useZipformerLive)
                    }
                },
                onSpeaking = { active ->
                    if (activeSessionId == sessionId) sendToMac(PixelMessages.speech(sessionId, active))
                },
                onProcessing = { active ->
                    if (activeSessionId == sessionId) sendToMac(PixelMessages.processing(sessionId, active))
                }
            ).also { it.start(serviceScope) }
            vadChunker = chunker

            val recorder = AudioTeeRecorder()
            val pfd = recorder.start(
                scope = serviceScope,
                createPipe = false,
                onFloatChunk = { chunk ->
                    updateVoiceMetrics(chunk)
                    chunker.feed(chunk)
                    if (useZipformerLive) {
                        val res = zipformerEngine.feed(chunk)
                        if (res != null && activeSessionId == sessionId) {
                            onLiveText(sessionId, res.second)
                        }
                    }
                }
            )
            if (pfd != null) {
                runCatching { pfd.close() }
            }
            audioTee = recorder
        } else {
            sessionUsesParakeet = false
            startLiveOnlyRecognizer(sessionId, emitMissingModel = wantParakeet)
        }
    }

    private fun startLivePipeRecognizer(sessionId: String, pfd: android.os.ParcelFileDescriptor) {
        recognizer = OnDeviceLiveRecognizer(
            context = this,
            onPartial = { text ->
                if (activeSessionId != sessionId) return@OnDeviceLiveRecognizer
                latestPartialText = text
                val seq = seqCounter.incrementAndGet()
                _uiState.update { it.copy(liveText = text) }
                sendToMac(PixelMessages.partial(sessionId, seq, text))
            },
            onFinal = { finalText ->
                if (finalText.isNotBlank()) {
                    latestPartialText = finalText
                }
            },
            onError = { code, name ->
                log("ERR", "Live partial recognizer error $code ($name)")
            }
        ).also { it.start(audioSourcePfd = pfd) }
    }

    private suspend fun finishParakeetSession(sessionId: String) {
        audioTee?.stop()
        audioTee = null
        resetVoiceMetrics()
        recognizer?.cancel()
        recognizer = null

        val t0 = System.currentTimeMillis()
        // Keep the live stream alive until the last chunks are decoded: each chunk callback needs
        // its emitted-char count to erase the raw live words before typing the cleaned text.
        val parakeetText = vadChunker?.finish().orEmpty()
        vadChunker = null
        zipformerEngine.stopStream()
        val finishMs = System.currentTimeMillis() - t0
        log("PKT", "Finalized in ${finishMs}ms: \"$parakeetText\"")

        if (activeSessionId != sessionId) return

        synchronized(this) {
            liveTail = ""
            if (parakeetText.isNotBlank()) pushSync(sessionId)
        }
        if (parakeetText.isBlank() && latestPartialText.isNotBlank()) {
            sendSeq { seq -> PixelMessages.commit(sessionId, seq, latestPartialText, "mlkit_fallback", final = true) }
        } else {
            sendSeq { seq -> PixelMessages.commit(sessionId, seq, "", "parakeet", final = true) }
        }
        sendToMac(PixelMessages.status(PixelState.IDLE, currentMode))

        activeSessionId = null
        releaseWakeLock()
        _uiState.update { it.copy(pixelState = PixelState.IDLE, liveText = parakeetText) }
        updateNotification("Connected to Mac")
    }

    private fun startLiveOnlyRecognizer(sessionId: String, emitMissingModel: Boolean) {
        recognizer = OnDeviceLiveRecognizer(
            context = this,
            onPartial = { text ->
                if (activeSessionId != sessionId) return@OnDeviceLiveRecognizer
                latestPartialText = text
                val seq = seqCounter.incrementAndGet()
                _uiState.update { it.copy(liveText = text) }
                sendToMac(PixelMessages.partial(sessionId, seq, text))
            },
            onFinal = { finalText ->
                if (activeSessionId != sessionId) return@OnDeviceLiveRecognizer
                val seq = seqCounter.incrementAndGet()
                val source = if (currentMode == DictationMode.MLKIT) "mlkit" else "mlkit_fallback"
                if (emitMissingModel) {
                    sendToMac(
                        PixelMessages.error(
                            id = sessionId,
                            code = "model_missing",
                            message = "Parakeet model not downloaded; used ML Kit final"
                        )
                    )
                }
                sendToMac(PixelMessages.commit(sessionId, seq, finalText, source))
                sendToMac(PixelMessages.status(PixelState.IDLE, currentMode))

                activeSessionId = null
                releaseWakeLock()
                _uiState.update { it.copy(pixelState = PixelState.IDLE, liveText = finalText) }
                updateNotification("Connected to Mac")
            },
            onError = { code, name ->
                if (activeSessionId != sessionId) return@OnDeviceLiveRecognizer
                log("ERR", "SpeechRecognizer error $code ($name)")
                sendToMac(PixelMessages.error(sessionId, "speech_$name", "Speech recognizer error $code ($name)"))
                sendToMac(PixelMessages.status(PixelState.IDLE, currentMode))
                activeSessionId = null
                releaseWakeLock()
                _uiState.update { it.copy(pixelState = PixelState.IDLE) }
                updateNotification("Connected to Mac")
            }
        ).also { it.start() }
    }

    private fun cancelActiveSession() {
        activeSessionId = null
        sessionUsesParakeet = false
        audioTee?.stop()
        audioTee = null
        resetVoiceMetrics()
        zipformerEngine.stopStream()
        liveTail = ""
        vadChunker?.cancel()
        vadChunker = null
        recognizer?.cancel()
        recognizer = null
        releaseWakeLock()
    }

    private var liveTail: String = ""

    /** Cleaned Parakeet chunk: becomes permanent text, and the raw live tail is dropped. */
    @Synchronized
    private fun onChunkDecoded(sessionId: String, text: String, usedZipformer: Boolean) {
        if (activeSessionId != sessionId) return
        if (usedZipformer) zipformerEngine.consumeEmittedCharsAndResetStream()
        committedSessionText = if (committedSessionText.isEmpty()) text else "$committedSessionText $text"
        liveTail = ""
        pushSync(sessionId, final = true)
    }

    /** Raw live Zipformer text for the part not yet covered by a cleaned chunk. */
    @Synchronized
    private fun onLiveText(sessionId: String, text: String) {
        if (activeSessionId != sessionId) return
        liveTail = text
        pushSync(sessionId)
    }

    /** Sends the whole desired text (same string the phone shows); the Mac diffs and fixes itself. */
    private fun pushSync(sessionId: String, final: Boolean = false) {
        val target = when {
            committedSessionText.isEmpty() -> liveTail
            liveTail.isEmpty() -> "$committedSessionText "
            else -> "$committedSessionText $liveTail"
        }
        _uiState.update { it.copy(liveText = target.trimEnd()) }
        sendSeq { seq -> PixelMessages.sync(sessionId, seq, target, final) }
    }

    /** Assigns the seq number and enqueues the frame atomically, so frames reach the Mac in seq order. */
    @Synchronized
    private fun sendSeq(build: (Int) -> String) {
        sendToMac(build(seqCounter.incrementAndGet()))
    }

    private fun sendToMac(json: String) {
        log("-> Mac", json)
        wsServer?.send(json)
    }

    private fun acquireWakeLock() {
        wakeLock?.let {
            if (!it.isHeld) it.acquire(10 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        wakeLock?.let {
            if (it.isHeld) it.release()
        }
    }

    private fun log(tag: String, message: String) {
        android.util.Log.i("PixMickey", "[$tag] $message")
        val entry = DebugLogEntry(timeFormat.format(Date()), tag, message)
        _uiState.update { state ->
            val updated = (state.logs + entry).takeLast(120)
            state.copy(logs = updated)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "PixMickey Dictation Service",
            NotificationManager.IMPORTANCE_LOW
        )
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Mickey")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentIntent(openIntent)
            .setOngoing(true)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(text))
    }
}
