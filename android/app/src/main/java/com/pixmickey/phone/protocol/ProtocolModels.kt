package com.pixmickey.phone.protocol

import org.json.JSONObject

enum class DictationMode(val wire: String) {
    HYBRID("hybrid"),
    MLKIT("mlkit"),
    PARAKEET("parakeet");

    companion object {
        fun fromWire(value: String?): DictationMode =
            entries.firstOrNull { it.wire == value } ?: HYBRID
    }
}

enum class PixelState(val wire: String) {
    READY("ready"),
    LISTENING("listening"),
    FINALIZING("finalizing"),
    POLISHING("polishing"),
    IDLE("idle")
}

sealed class MacCommand {
    data class Start(
        val id: String,
        val mode: DictationMode,
        val polish: Boolean,
        val trigger: String
    ) : MacCommand()

    data class Stop(val id: String) : MacCommand()

    data class Config(
        val mode: DictationMode,
        val polish: Boolean
    ) : MacCommand()

    data class Target(
        val focused: Boolean,
        val label: String,
        val app: String = ""
    ) : MacCommand()

    /** Mac saw Return/Enter: the message was sent, start the on-screen transcript fresh. */
    object Clear : MacCommand()

    companion object {
        fun parse(raw: String): MacCommand? {
            val obj = JSONObject(raw)
            return when (obj.optString("type")) {
                "start" -> Start(
                    id = obj.optString("id"),
                    mode = DictationMode.fromWire(obj.optString("mode", "hybrid")),
                    polish = obj.optBoolean("polish", false),
                    trigger = obj.optString("trigger", "ptt")
                )
                "stop" -> Stop(id = obj.optString("id"))
                "config" -> Config(
                    mode = DictationMode.fromWire(obj.optString("mode", "hybrid")),
                    polish = obj.optBoolean("polish", false)
                )
                "target" -> Target(
                    focused = obj.optBoolean("focused", false),
                    label = obj.optString("label", ""),
                    app = obj.optString("app", "")
                )
                "clear" -> Clear
                else -> null
            }
        }
    }
}

object PixelMessages {
    fun status(state: PixelState, mode: DictationMode): String = JSONObject().apply {
        put("type", "status")
        put("state", state.wire)
        put("mode", mode.wire)
    }.toString()

    fun partial(id: String, seq: Int, text: String): String = JSONObject().apply {
        put("type", "partial")
        put("id", id)
        put("seq", seq)
        put("text", text)
    }.toString()

    fun commit(id: String, seq: Int, text: String, source: String, final: Boolean = true): String = JSONObject().apply {
        put("type", "commit")
        put("id", id)
        put("seq", seq)
        put("text", text)
        put("source", source)
        put("final", final)
    }.toString()

    /** The user started or stopped talking. */
    fun speech(id: String, active: Boolean): String = JSONObject().apply {
        put("type", "speech")
        put("id", id)
        put("active", active)
    }.toString()

    /** A spoken chunk is being transcribed (active) or all of them are done. */
    fun processing(id: String, active: Boolean): String = JSONObject().apply {
        put("type", "processing")
        put("id", id)
        put("active", active)
    }.toString()

    /** Full desired text of the dictation so far; the Mac diffs it against what it has typed. */
    fun sync(id: String, seq: Int, text: String, final: Boolean = false): String = JSONObject().apply {
        put("type", "sync")
        put("id", id)
        put("seq", seq)
        put("text", text)
        // final = ends on a cleaned chunk; the Mac shows its tick
        if (final) put("final", true)
    }.toString()

    fun replaceLast(
        id: String,
        seq: Int,
        backspaces: Int,
        text: String,
        wordBackspaces: Int = 0,
        raw: Boolean = false
    ): String = JSONObject().apply {
        put("type", "replace_last")
        put("id", id)
        put("seq", seq)
        put("backspaces", backspaces)
        if (wordBackspaces > 0) put("word_backspaces", wordBackspaces)
        // raw = live words that a later cleaned segment will replace
        if (raw) put("raw", true)
        put("text", text)
    }.toString()

    fun remoteStart(id: String, mode: DictationMode): String = JSONObject().apply {
        put("type", "remote_start")
        put("id", id)
        put("mode", mode.wire)
    }.toString()

    fun error(id: String?, code: String, message: String): String = JSONObject().apply {
        put("type", "error")
        if (id != null) put("id", id)
        put("code", code)
        put("message", message)
    }.toString()
}
