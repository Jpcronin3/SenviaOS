package com.senvia.workspace.shell

enum class SenviaSourceId(val wireName: String, val reasonBit: Int) {
    AI_STATE("ai.state", SenviaReason.AI),
    LLM_STATE("llm.state", SenviaReason.LLM),
    FIREWALL_STATE("firewall.state", SenviaReason.FIREWALL),
    GROVE_STATE("grove.state", SenviaReason.GROVE),
    TRIADIC_STATE("triadic.state", SenviaReason.TRIADIC),
    CPU_LOAD("cpu.load", SenviaReason.CPU),
    CPU_SAMPLES("cpu.samples", SenviaReason.SAMPLES),
    MEMORY_USED("memory.used", SenviaReason.MEMORY),
    DISK_USED("disk.used", SenviaReason.DISK),
    THERMAL_LEVEL("thermal.level", SenviaReason.THERMAL),
    AUDIO_LEVEL("audio.level", SenviaReason.AUDIO),
    NET_BANDWIDTH("net.bandwidth", SenviaReason.NETWORK),
    COMPASS_POSE("compass.pose", SenviaReason.COMPASS);

    companion object {
        private val BY_NAME = values().associateBy { it.wireName }
        fun fromWire(raw: String): SenviaSourceId? = BY_NAME[raw.trim()]
    }
}

enum class SenviaActionId(val wireName: String) {
    NONE("none"),
    TOGGLE_AI("toggle_ai"),
    OPEN_APPS("open_apps"),
    OPEN_WORKSPACE("open_workspace"),
    OPEN_GROVE("open_grove"),
    OPEN_TERMINAL("open_terminal"),
    OPEN_WEBUI("open_webui"),
    OPEN_FIREWALL("open_firewall"),
    OPEN_AUDIO("open_audio"),
    OPEN_MEDIA_PLAYER("open_media_player"),
    OPEN_CONFIG("open_config"),
    OPEN_KEYPAD("open_keypad"),
    TOGGLE_OLLAMA("toggle_ollama"),
    RELOAD_CONFIG("reload_config"),
    SYNC_WALLPAPER("sync_wallpaper"),
    OPEN_SENVIA_SETTINGS("open_senvia_settings"),
    SHOW_TELEMETRY("show_telemetry");

    companion object {
        private val BY_NAME = values().associateBy { it.wireName }
        fun fromWire(raw: String): SenviaActionId? = BY_NAME[raw.trim()]
    }
}

enum class SenviaNodeType(val wireName: String) {
    HEX_CORE("hex-core"),
    METER("meter"),
    WAVEFORM("waveform"),
    MATRIX("matrix"),
    TRIADIC_MATRIX("triadic-matrix"),
    NET_INTERFACES("net-interfaces"),
    INTEGRITY("integrity"),
    LAUNCHER("launcher");

    companion object {
        private val BY_NAME = values().associateBy { it.wireName }
        fun fromWire(raw: String): SenviaNodeType? = BY_NAME[raw.trim()]
    }
}

enum class SenviaUpdatePolicy(val wireName: String) {
    CHANGE("change"),
    STATIC("static");

    companion object {
        private val BY_NAME = values().associateBy { it.wireName }
        fun fromWire(raw: String): SenviaUpdatePolicy? = BY_NAME[raw.trim()]
    }
}

object SenviaReason {
    const val NONE = 0
    const val CONFIG = 1 shl 0
    const val CPU = 1 shl 1
    const val SAMPLES = 1 shl 2
    const val MEMORY = 1 shl 3
    const val THERMAL = 1 shl 4
    const val AI = 1 shl 5
    const val AUDIO = 1 shl 6
    const val LLM = 1 shl 7
    const val FIREWALL = 1 shl 8
    const val TOUCH = 1 shl 9
    const val VISIBILITY = 1 shl 10
    const val SURFACE_SIZE = 1 shl 11
    const val FORCE_REDRAW = 1 shl 12
    const val IDLE_TICK = 1 shl 13
    const val GROVE = 1 shl 14
    const val TRIADIC = 1 shl 15
    const val NETWORK = 1 shl 16
    const val COMPASS = 1 shl 17
    const val DISK = 1 shl 18
}

data class Invalidation(
    val changed: Boolean,
    val reasonMask: Int,
    val configGeneration: Long,
    val telemetryRevisionSum: Long,
)

fun interface SenviaActionHandler {
    fun onAction(action: SenviaActionId, nodeId: String)
}
