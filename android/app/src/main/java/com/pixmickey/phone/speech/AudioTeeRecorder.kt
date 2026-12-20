package com.pixmickey.phone.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.io.OutputStream

class AudioTeeRecorder {
    companion object {
        const val SAMPLE_RATE = 16000
        private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    }

    private var audioRecord: AudioRecord? = null
    private var readJob: Job? = null
    private var pipeWriteStream: OutputStream? = null
    private val pcmBytes = ByteArrayOutputStream(64 * 1024)

    @SuppressLint("MissingPermission")
    fun start(
        scope: CoroutineScope,
        createPipe: Boolean,
        onFloatChunk: ((FloatArray) -> Unit)? = null
    ): ParcelFileDescriptor? {
        stop()
        pcmBytes.reset()

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        val bufferSize = maxOf(minBuf * 2, 4096)

        val record = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            bufferSize
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            return null
        }

        var readEnd: ParcelFileDescriptor? = null
        if (createPipe) {
            val pipe = ParcelFileDescriptor.createPipe()
            readEnd = pipe[0]
            pipeWriteStream = ParcelFileDescriptor.AutoCloseOutputStream(pipe[1])
        }

        audioRecord = record
        record.startRecording()

        readJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(2048)
            var samplesSinceLog = 0
            var maxAbs = 0f
            while (isActive) {
                val n = record.read(buf, 0, buf.size)
                if (n > 0) {
                    if (onFloatChunk != null) {
                        val count = n / 2
                        val floats = FloatArray(count)
                        for (i in 0 until count) {
                            val lo = buf[i * 2].toInt() and 0xFF
                            val hi = buf[i * 2 + 1].toInt()
                            val v = ((hi shl 8) or lo) / 32768.0f
                            floats[i] = v
                            val av = kotlin.math.abs(v)
                            if (av > maxAbs) maxAbs = av
                        }
                        samplesSinceLog += count
                        if (samplesSinceLog >= SAMPLE_RATE) {
                            android.util.Log.i("PixMickey", "[AUD] 1s peak=%.4f".format(maxAbs))
                            samplesSinceLog = 0
                            maxAbs = 0f
                        }
                        onFloatChunk(floats)
                    } else {
                        synchronized(pcmBytes) {
                            pcmBytes.write(buf, 0, n)
                        }
                    }
                    pipeWriteStream?.let { out ->
                        runCatching { out.write(buf, 0, n) }
                    }
                } else if (n < 0) {
                    break
                }
            }
        }
        return readEnd
    }

    fun stopAndGetSamples(): FloatArray {
        stop()
        val raw = synchronized(pcmBytes) { pcmBytes.toByteArray() }
        val sampleCount = raw.size / 2
        val floats = FloatArray(sampleCount)
        for (i in 0 until sampleCount) {
            val lo = raw[i * 2].toInt() and 0xFF
            val hi = raw[i * 2 + 1].toInt()
            val s = (hi shl 8) or lo
            floats[i] = s / 32768.0f
        }
        return floats
    }

    fun stop() {
        readJob?.cancel()
        readJob = null
        runCatching { audioRecord?.stop() }
        runCatching { audioRecord?.release() }
        audioRecord = null
        runCatching { pipeWriteStream?.close() }
        pipeWriteStream = null
    }
}
