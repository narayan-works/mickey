package com.pixmickey.phone.speech

import android.content.Context

/**
 * The two voice settings people can change (see the settings card in the app):
 *  - Background noise: how sure the voice detector must be before it treats sound as speech.
 *  - Talking speed: how long a pause may last before a sentence is closed.
 * Stored as step numbers so the UI stays simple; the real values are mapped here.
 */
object SpeechSettings {
    private const val PREFS = "pixmickey_prefs"
    private const val KEY_NOISE = "noise_step"
    private const val KEY_PACE = "pace_step"

    // Quiet, Normal, Loud, Very loud
    private val thresholds = floatArrayOf(0.15f, 0.25f, 0.40f, 0.55f)
    // 0.25x, 0.5x, 1x, 1.5x, 2x   (pause length in seconds)
    private val pauses = floatArrayOf(0.90f, 0.55f, 0.30f, 0.22f, 0.16f)

    const val NOISE_STEPS = 4
    const val PACE_STEPS = 5
    const val DEFAULT_NOISE = 0   // Quiet = the original behaviour
    const val DEFAULT_PACE = 2    // 1x = the original behaviour

    fun noiseStep(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_NOISE, DEFAULT_NOISE).coerceIn(0, NOISE_STEPS - 1)

    fun paceStep(context: Context): Int =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_PACE, DEFAULT_PACE).coerceIn(0, PACE_STEPS - 1)

    fun setNoiseStep(context: Context, step: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_NOISE, step).apply()
    }

    fun setPaceStep(context: Context, step: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_PACE, step).apply()
    }

    fun vadThreshold(context: Context): Float = thresholds[noiseStep(context)]
    fun minSilenceSeconds(context: Context): Float = pauses[paceStep(context)]
}
