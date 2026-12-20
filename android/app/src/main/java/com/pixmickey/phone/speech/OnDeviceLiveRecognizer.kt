package com.pixmickey.phone.speech

import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

class OnDeviceLiveRecognizer(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (Int, String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var recognizer: SpeechRecognizer? = null
    private var audioPfd: ParcelFileDescriptor? = null
    private var latestPartial: String = ""
    private var finished = false
    private var stopTimeoutRunnable: Runnable? = null

    fun start(audioSourcePfd: ParcelFileDescriptor? = null) {
        mainHandler.post {
            cleanupLocked()
            latestPartial = ""
            finished = false
            audioPfd = audioSourcePfd

            val rec = if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            recognizer = rec

            rec.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {}
                override fun onBeginningOfSpeech() {}
                override fun onRmsChanged(rmsdB: Float) {}
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {}

                override fun onPartialResults(partialResults: Bundle?) {
                    if (finished) return
                    val text = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        ?: return
                    if (text.isNotEmpty() && text != latestPartial) {
                        latestPartial = text
                        onPartial(text)
                    }
                }

                override fun onResults(results: Bundle?) {
                    if (finished) return
                    finished = true
                    cancelStopTimeoutLocked()
                    val text = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        ?.ifEmpty { latestPartial }
                        ?: latestPartial
                    cleanupLocked()
                    onFinal(text)
                }

                override fun onError(error: Int) {
                    if (finished) return
                    finished = true
                    cancelStopTimeoutLocked()
                    val fallback = latestPartial
                    cleanupLocked()
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        onFinal(fallback)
                    } else {
                        onError(error, errorName(error))
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                if (audioSourcePfd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, audioSourcePfd)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
                }
            }
            rec.startListening(intent)
        }
    }

    fun stop() {
        mainHandler.post {
            if (finished) return@post
            recognizer?.stopListening()
            val timeout = Runnable {
                if (!finished) {
                    finished = true
                    val fallback = latestPartial
                    cleanupLocked()
                    onFinal(fallback)
                }
            }
            stopTimeoutRunnable = timeout
            mainHandler.postDelayed(timeout, 1500)
        }
    }

    fun cancel() {
        mainHandler.post {
            finished = true
            cancelStopTimeoutLocked()
            recognizer?.cancel()
            cleanupLocked()
        }
    }

    private fun cancelStopTimeoutLocked() {
        stopTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        stopTimeoutRunnable = null
    }

    private fun cleanupLocked() {
        cancelStopTimeoutLocked()
        recognizer?.destroy()
        recognizer = null
        runCatching { audioPfd?.close() }
        audioPfd = null
    }

    private fun errorName(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "AUDIO"
        SpeechRecognizer.ERROR_CLIENT -> "CLIENT"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "INSUFFICIENT_PERMISSIONS"
        SpeechRecognizer.ERROR_NETWORK -> "NETWORK"
        SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "NETWORK_TIMEOUT"
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "RECOGNIZER_BUSY"
        SpeechRecognizer.ERROR_SERVER -> "SERVER"
        SpeechRecognizer.ERROR_NO_MATCH -> "NO_MATCH"
        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "SPEECH_TIMEOUT"
        else -> "CODE_$code"
    }
}
