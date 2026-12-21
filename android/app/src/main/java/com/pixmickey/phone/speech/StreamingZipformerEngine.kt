package com.pixmickey.phone.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class StreamingZipformerEngine(private val context: Context) {
    private val mutex = Mutex()
    private var recognizer: OnlineRecognizer? = null
    private var activeStream: OnlineStream? = null
    private var lastText: String = ""
    private var emittedWords: Int = 0
    private var emittedChars: Int = 0

    suspend fun ensureLoaded(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (recognizer != null) return@withContext true
            val dir = ModelManager.resolveZipformerDir(context) ?: return@withContext false
            val transducer = OnlineTransducerModelConfig(
                encoder = File(dir, "encoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx").absolutePath,
                decoder = File(dir, "decoder-epoch-99-avg-1-chunk-16-left-128.int8.onnx").absolutePath,
                joiner = File(dir, "joiner-epoch-99-avg-1-chunk-16-left-128.int8.onnx").absolutePath
            )
            val modelConfig = OnlineModelConfig(
                transducer = transducer,
                tokens = File(dir, "tokens.txt").absolutePath,
                numThreads = 2,
                debug = false,
                provider = "cpu",
                modelType = "zipformer2"
            )
            val config = OnlineRecognizerConfig(
                modelConfig = modelConfig,
                enableEndpoint = false,
                decodingMethod = "greedy_search"
            )
            recognizer = OnlineRecognizer(assetManager = null, config = config)
            true
        }
    }

    @Synchronized
    fun startStream() {
        val rec = recognizer ?: return
        activeStream?.release()
        activeStream = rec.createStream("")
        lastText = ""
        emittedWords = 0
        emittedChars = 0
    }

    /**
     * Feeds audio to OnlineRecognizer and returns (newStableWordsAppend, fullLiveText)
     * whenever at least one new completed word is ready (holding back the last unstable word).
     */
    @Synchronized
    fun feed(samples: FloatArray): Pair<String?, String>? {
        val rec = recognizer ?: return null
        val stream = activeStream ?: return null
        stream.acceptWaveform(samples, 16000)
        while (rec.isReady(stream)) {
            rec.decode(stream)
        }
        val raw = rec.getResult(stream).text.trim()
        if (raw.isEmpty() || raw == lastText) return null
        lastText = raw

        val formatted = raw.lowercase()
        val words = formatted.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val stableCount = words.size - 1
        var delta: String? = null
        if (stableCount > emittedWords) {
            val d = words.subList(emittedWords, stableCount).joinToString(" ") + " "
            delta = d
            emittedWords = stableCount
            emittedChars += d.length
        }
        return delta to formatted
    }

    @Synchronized
    fun consumeEmittedCharsAndResetStream(): Int {
        val count = emittedChars
        emittedWords = 0
        emittedChars = 0
        lastText = ""
        val rec = recognizer
        val stream = activeStream
        if (rec != null && stream != null) {
            rec.reset(stream)
        }
        return count
    }

    @Synchronized
    fun stopStream() {
        activeStream?.release()
        activeStream = null
        lastText = ""
        emittedWords = 0
        emittedChars = 0
    }

    fun release() {
        stopStream()
        recognizer?.release()
        recognizer = null
    }
}
