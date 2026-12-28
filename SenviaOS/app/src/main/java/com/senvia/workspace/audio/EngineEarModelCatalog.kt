package com.senvia.workspace.audio

import android.os.Environment
import java.io.File

object EngineEarModelCatalog {

    enum class SizeTier(val label: String) {
        SMALL("SMALL"),
        LARGE("LARGE"),
    }

    enum class TaskFocus {
        DSP_REFLEX,
        VAD_GATE,
        ACOUSTIC_TAGGING,
        SPEECH_ASR,
    }

    data class AudioModelSpec(
        val id: String,
        val shortName: String,
        val title: String,
        val tier: SizeTier,
        val focus: TaskFocus,
        val diskSizeMb: Int,
        val minFreeRamMb: Int,
        val nominalRtf: Float,
        val fileName: String,
        val downloadUrl: String,
        val builtIn: Boolean = false,
        val summary: String,
    )

    val ALL_MODELS: List<AudioModelSpec> = listOf(
        AudioModelSpec(
            id = "ear-c11-reflex",
            shortName = "C11 Reflex (0MB)",
            title = "C11 Hilbert + 16-Band Goertzel Reflex",
            tier = SizeTier.SMALL,
            focus = TaskFocus.DSP_REFLEX,
            diskSizeMb = 0,
            minFreeRamMb = 32,
            nominalRtf = 0.01f,
            fileName = "libsenviapty.so",
            downloadUrl = "",
            builtIn = true,
            summary = "Always-on sub-millisecond C11 harmonic (lf/mf/hf), Kurtosis spall & ZCR classifier",
        ),
        AudioModelSpec(
            id = "ear-silero-vad",
            shortName = "Silero VAD (2MB)",
            title = "Sherpa-ONNX Silero Voice Activity Gate",
            tier = SizeTier.SMALL,
            focus = TaskFocus.VAD_GATE,
            diskSizeMb = 2,
            minFreeRamMb = 180,
            nominalRtf = 0.03f,
            fileName = "silero_vad.onnx",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
            summary = "Ultra-light 16 kHz speech gate preventing false wakeups on steady fan/motor hum",
        ),
        AudioModelSpec(
            id = "ear-yamnet-small",
            shortName = "YAMNet 521 (4MB)",
            title = "MediaPipe / LiteRT YAMNet Audio Classifier",
            tier = SizeTier.SMALL,
            focus = TaskFocus.ACOUSTIC_TAGGING,
            diskSizeMb = 4,
            minFreeRamMb = 260,
            nominalRtf = 0.06f,
            fileName = "yamnet.tflite",
            downloadUrl = "https://huggingface.co/litert-community/MediaPipe-AudioClassifier-YAMNet/resolve/main/yamnet.tflite",
            summary = "Classifies 521 AudioSet events (motors, tools, alarms, impacts, speech) in ~12 ms",
        ),
        AudioModelSpec(
            id = "ear-ced-mini",
            shortName = "CED-Mini Tag (27MB)",
            title = "Sherpa-ONNX CED-Mini AudioSet Tagger",
            tier = SizeTier.SMALL,
            focus = TaskFocus.ACOUSTIC_TAGGING,
            diskSizeMb = 27,
            minFreeRamMb = 420,
            nominalRtf = 0.12f,
            fileName = "ced_mini.ready",
            downloadUrl = "https://github.com/k2-fsa/sherpa-onnx/releases/download/audio-tagging-models/sherpa-onnx-ced-mini-audio-tagging-2024-09-14.tar.bz2",
            summary = "Higher-precision transformer acoustic event tagger for machinery & environment",
        ),
        AudioModelSpec(
            id = "ear-whisper-tiny-en",
            shortName = "Whisper Tiny.en (75MB)",
            title = "Whisper.cpp Tiny.en Fast Command ASR",
            tier = SizeTier.SMALL,
            focus = TaskFocus.SPEECH_ASR,
            diskSizeMb = 75,
            minFreeRamMb = 650,
            nominalRtf = 0.24f,
            fileName = "ggml-tiny.en.bin",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-tiny.en.bin",
            summary = "Low-latency offline English voice command transcription under tight RAM/thermal budgets",
        ),
        AudioModelSpec(
            id = "ear-whisper-base-en",
            shortName = "Whisper Base.en (142MB)",
            title = "Whisper.cpp Base.en Balanced Dictation ASR",
            tier = SizeTier.LARGE,
            focus = TaskFocus.SPEECH_ASR,
            diskSizeMb = 142,
            minFreeRamMb = 1250,
            nominalRtf = 0.42f,
            fileName = "ggml-base.en.bin",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-base.en.bin",
            summary = "Large-tier conversational & engineering dictation model when SNR and RAM allow",
        ),
        AudioModelSpec(
            id = "ear-whisper-small-en",
            shortName = "Whisper Small.en (466MB)",
            title = "Whisper.cpp Small.en High-Precision Studio ASR",
            tier = SizeTier.LARGE,
            focus = TaskFocus.SPEECH_ASR,
            diskSizeMb = 466,
            minFreeRamMb = 2100,
            nominalRtf = 0.72f,
            fileName = "ggml-small.en.bin",
            downloadUrl = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/ggml-small.en.bin",
            summary = "Heavy flagship offline ASR model; auto-selected only with cool thermals & >=2.1 GB free RAM",
        ),
    )

    fun findById(id: String): AudioModelSpec? =
        ALL_MODELS.firstOrNull { it.id == id }

    fun byId(id: String): AudioModelSpec =
        findById(id) ?: ALL_MODELS.first()

    fun audioModelsRoot(): File =
        File(Environment.getExternalStorageDirectory(), "Senvia/Models/Audio")

    fun resolveModelFile(spec: AudioModelSpec): File? {
        if (spec.builtIn) return File("/system/lib64/libc.so")
        val candidates = listOf(
            File(audioModelsRoot(), spec.fileName),
            File("/data/media/0/Senvia/Models/Audio/${spec.fileName}"),
            File("/data/local/senvia/models/${spec.fileName}"),
        )
        return candidates.firstOrNull { it.isFile && it.length() > 16L }
    }

    fun isInstalled(spec: AudioModelSpec): Boolean =
        spec.builtIn || resolveModelFile(spec) != null

    fun installedModels(): List<AudioModelSpec> =
        ALL_MODELS.filter { isInstalled(it) }
}
