package com.pixmickey.phone.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class VadChunker(
    private val context: Context,
    private val parakeetEngine: ParakeetEngine,
    private val threshold: Float = 0.15f,
    private val minSilence: Float = 0.30f,
    private val onSegmentDecoded: (String, Long) -> Unit,
    /** true when a finished segment starts being transcribed, false when none are left. */
    private val onProcessing: (Boolean) -> Unit = {},
    /** The voice detector started or stopped hearing speech. */
    private val onSpeaking: (Boolean) -> Unit = {}
) {
    companion object {
        private const val WINDOW_SIZE = 512
    }

    private var vad: Vad? = null
    private var channel: Channel<FloatArray>? = null
    private var workerJob: Job? = null
    private val pending = FloatArray(WINDOW_SIZE)
    private var pendingCount = 0
    private var speaking = false
    private val inFlight = java.util.concurrent.atomic.AtomicInteger(0)
    private val decodedChunks = mutableListOf<String>()

    fun start(scope: CoroutineScope) {
        cancel()
        val silero = SileroVadModelConfig(
            model = "silero_vad.onnx",
            threshold = threshold,
            minSilenceDuration = minSilence,
            minSpeechDuration = 0.1f,
            windowSize = WINDOW_SIZE,
            maxSpeechDuration = 6.0f
        )
        val vadConfig = VadModelConfig(
            sileroVadModelConfig = silero,
            sampleRate = 16000,
            numThreads = 1,
            provider = "cpu",
            debug = false
        )
        vad = Vad(assetManager = context.assets, config = vadConfig)
        pendingCount = 0
        decodedChunks.clear()
        inFlight.set(0)
        speaking = false

        val ch = Channel<FloatArray>(Channel.UNLIMITED)
        channel = ch
        workerJob = scope.launch(Dispatchers.IO) {
            for (samples in ch) {
                val t0 = System.currentTimeMillis()
                val text = parakeetEngine.transcribe(samples)
                val ms = System.currentTimeMillis() - t0
                if (text.isNotBlank()) {
                    synchronized(decodedChunks) {
                        decodedChunks.add(text)
                    }
                    onSegmentDecoded(text, ms)
                }
                // After the text has been sent, so the Mac gets the words first.
                if (inFlight.decrementAndGet() == 0) onProcessing(false)
            }
        }
    }

    @Synchronized
    fun feed(samples: FloatArray) {
        val v = vad ?: return
        var offset = 0
        while (offset < samples.size) {
            val copy = minOf(WINDOW_SIZE - pendingCount, samples.size - offset)
            System.arraycopy(samples, offset, pending, pendingCount, copy)
            pendingCount += copy
            offset += copy

            if (pendingCount == WINDOW_SIZE) {
                v.acceptWaveform(pending)
                pendingCount = 0
                // Before draining, so "stopped talking" arrives ahead of "processing".
                val heard = v.isSpeechDetected()
                if (heard != speaking) {
                    speaking = heard
                    onSpeaking(heard)
                }
                drainVad(v)
            }
        }
    }

    suspend fun finish(): String = withContext(Dispatchers.IO) {
        synchronized(this@VadChunker) {
            val v = vad
            if (v != null) {
                if (pendingCount > 0) {
                    val tail = FloatArray(WINDOW_SIZE)
                    System.arraycopy(pending, 0, tail, 0, pendingCount)
                    v.acceptWaveform(tail)
                    pendingCount = 0
                }
                v.flush()
                drainVad(v)
            }
            channel?.close()
        }
        workerJob?.join()
        cleanup()
        android.util.Log.i("PixMickey", "[VAD] finish: totalChunks=${decodedChunks.size}")
        synchronized(decodedChunks) {
            decodedChunks.joinToString(" ").trim()
        }
    }

    fun cancel() {
        channel?.close()
        workerJob?.cancel()
        cleanup()
    }

    private fun drainVad(v: Vad) {
        while (!v.empty()) {
            val seg = v.front()
            v.pop()
            if (seg.samples.size >= 1600) {
                val ch = channel ?: continue
                if (inFlight.incrementAndGet() == 1) onProcessing(true)
                ch.trySend(seg.samples)
            }
        }
    }

    private fun cleanup() {
        workerJob = null
        channel = null
        vad?.release()
        vad = null
        pendingCount = 0
    }
}
