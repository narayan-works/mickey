package com.pixmickey.phone.speech

import android.content.Context
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class ParakeetEngine(private val context: Context) {
    private val mutex = Mutex()
    private var recognizer: OfflineRecognizer? = null
    private var loadedDirPath: String? = null

    suspend fun ensureLoaded(): Boolean = withContext(Dispatchers.IO) {
        mutex.withLock {
            val modelDir = ModelManager.resolveModelDir(context) ?: return@withContext false
            if (recognizer != null && loadedDirPath == modelDir.absolutePath) {
                return@withContext true
            }
            recognizer?.release()
            val transducer = OfflineTransducerModelConfig(
                encoder = File(modelDir, "encoder.int8.onnx").absolutePath,
                decoder = File(modelDir, "decoder.int8.onnx").absolutePath,
                joiner = File(modelDir, "joiner.int8.onnx").absolutePath
            )
            val modelConfig = OfflineModelConfig(
                transducer = transducer,
                tokens = File(modelDir, "tokens.txt").absolutePath,
                numThreads = 4,
                debug = false,
                provider = "cpu",
                modelType = "nemo_transducer"
            )
            val config = OfflineRecognizerConfig(modelConfig = modelConfig)
            recognizer = OfflineRecognizer(assetManager = null, config = config)
            loadedDirPath = modelDir.absolutePath
            true
        }
    }

    suspend fun transcribe(samples: FloatArray): String = withContext(Dispatchers.IO) {
        if (samples.isEmpty()) return@withContext ""
        mutex.withLock {
            val rec = recognizer ?: return@withContext ""
            val stream = rec.createStream()
            try {
                stream.acceptWaveform(samples, 16000)
                rec.decode(stream)
                rec.getResult(stream).text.trim()
            } finally {
                stream.release()
            }
        }
    }

    fun release() {
        recognizer?.release()
        recognizer = null
        loadedDirPath = null
    }
}
