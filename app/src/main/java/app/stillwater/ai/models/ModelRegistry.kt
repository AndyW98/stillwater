package app.stillwater.ai.models

/**
 * Something the AI does for the owner on this device. Each use case has one default model ([ModelRegistry]).
 * [available] is false until the app can run the use case's engine: such use cases are listed in the registry
 * (and the licences screen) but not offered in Settings yet.
 */
enum class UseCase(val id: String, val title: String, val available: Boolean = true) {
    ISOLATE_PART("isolate-part", "Isolate your part in recordings"),
    SPEAK_TO_ASSISTANT("speak-to-assistant", "Speak to the assistant"),
    TRANSCRIBE_RECORDINGS("transcribe-recordings", "Transcribe recordings"),
    READ_ALOUD("read-aloud", "Read aloud", available = false),
    CHAT_ON_DEVICE("chat-on-device", "Chat on this device", available = false),
}

/** One file to download: [sizeBytes] and [sha256] are checked when known (null skips the check). */
data class ModelDownload(
    val url: String,
    val fileName: String,
    val sizeBytes: Long?,
    val sha256: String?,
)

/** What turns the downloaded files into the installed model file (the engine-specific step runs a [ModelPreparer]). */
enum class ModelPreparation {
    /** The single download is the model file. */
    NONE,

    /** `downloads[0]` is a BS-RoFormer PyTorch checkpoint and `downloads[1]` its YAML config: convert to GGUF. */
    BS_ROFORMER_CHECKPOINT,
}

/** The file format an engine loads; "Use a file from this device" checks a picked file's header against it. */
enum class ModelFormat(val extension: String, val label: String) {
    /** ggml's GGUF container (BSRoformer.cpp, TTS.cpp, llama.cpp). */
    GGUF("gguf", "GGUF"),

    /** whisper.cpp's own ggml model file (`ggml-*.bin`, magic `0x67676d6c`). */
    WHISPER_GGML("bin", "whisper.cpp ggml"),
}

/** A model's licence, shown in Settings → About → Open-source licences. */
data class ModelLicence(val name: String, val url: String)

/** A use case's default model: what to fetch, how to prepare it and what ends up on the phone. */
data class ModelSpec(
    val id: String,
    val name: String,
    val downloads: List<ModelDownload>,
    val preparation: ModelPreparation,
    /** Name of the installed file in the model folder (use cases with the same default model share it). */
    val installedFileName: String,
    /** Approximate size of the installed file. */
    val installedBytes: Long,
    val format: ModelFormat,
    val licence: ModelLicence,
    /** Where the model comes from (its page), for the licences screen. */
    val sourceUrl: String,
) {
    /**
     * Total download size. A file of unknown size counts as the installed size when it is the model itself
     * ([ModelPreparation.NONE]), else as 0.
     */
    val downloadBytes: Long
        get() = downloads.sumOf { it.sizeBytes ?: if (preparation == ModelPreparation.NONE) installedBytes else 0L }
}

object ModelRegistry {
    private const val MVSEP_RELEASE =
        "https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/download/v1.0.21"
    private const val WHISPER_REPO = "https://huggingface.co/ggerganov/whisper.cpp"
    private const val WHISPER_REVISION = "5359861c739e955e79d9a303bcbc70fb988958b1"
    private val MIT_WHISPER = ModelLicence("MIT", "$WHISPER_REPO/blob/main/README.md")

    /** MVSep's public 53-stem BS-RoFormer (MIT), converted on the phone to a `q8_0` GGUF. */
    val isolatePart = ModelSpec(
        id = "mvsep-53stems",
        name = "MVSep Mega 53 Stems",
        downloads = listOf(
            ModelDownload(
                url = "$MVSEP_RELEASE/mvsep_mega_model_bs_roformer_53_stems_v1.ckpt",
                fileName = "mvsep-53stems.ckpt",
                sizeBytes = 1_368_919_887L,
                sha256 = "c62820893bbf86d4e734f966bd142d9157cfc8bb8e79e9d8f9ea553f3ff3519f",
            ),
            ModelDownload(
                url = "$MVSEP_RELEASE/mvsep_mega_model_bs_roformer_53_stems.yaml",
                fileName = "mvsep-53stems.yaml",
                sizeBytes = 4_184L,
                sha256 = "7e198062a251587088adb91215a4f44ab59e67bd62fcc805cf54d6e7dfc51103",
            ),
        ),
        preparation = ModelPreparation.BS_ROFORMER_CHECKPOINT,
        installedFileName = "mvsep-53stems-q8_0.gguf",
        installedBytes = 733_000_000L,
        format = ModelFormat.GGUF,
        licence = ModelLicence("MIT", "https://github.com/ZFTurbo/Music-Source-Separation-Training/blob/main/LICENSE"),
        sourceUrl = "https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/tag/v1.0.21",
    )

    /** Whisper base (multilingual, `q5_1`) for short spoken questions. */
    val whisperBase = ModelSpec(
        id = "whisper-base-q5_1",
        name = "Whisper base (q5_1)",
        downloads = listOf(
            ModelDownload("$WHISPER_REPO/resolve/$WHISPER_REVISION/ggml-base-q5_1.bin", "ggml-base-q5_1.bin",
                sizeBytes = 59_707_625L, sha256 = "422f1ae452ade6f30a004d7e5c6a43195e4433bc370bf23fac9cc591f01a8898"),
        ),
        preparation = ModelPreparation.NONE,
        installedFileName = "ggml-base-q5_1.bin",
        installedBytes = 59_707_625L,
        format = ModelFormat.WHISPER_GGML,
        licence = MIT_WHISPER,
        sourceUrl = WHISPER_REPO,
    )

    /** Whisper small (multilingual, `q5_1`) for recordings, where accuracy matters more than speed. */
    val whisperSmall = ModelSpec(
        id = "whisper-small-q5_1",
        name = "Whisper small (q5_1)",
        downloads = listOf(
            ModelDownload("$WHISPER_REPO/resolve/$WHISPER_REVISION/ggml-small-q5_1.bin", "ggml-small-q5_1.bin",
                sizeBytes = 190_085_487L, sha256 = "ae85e4a935d7a567bd102fe55afc16bb595bdb618e11b2fc7591bc08120411bb"),
        ),
        preparation = ModelPreparation.NONE,
        installedFileName = "ggml-small-q5_1.bin",
        installedBytes = 190_085_487L,
        format = ModelFormat.WHISPER_GGML,
        licence = MIT_WHISPER,
        sourceUrl = WHISPER_REPO,
    )

    /**
     * Kokoro-82M as a GGUF with built-in phonemisation (no espeak-ng). The file name is provisional until the
     * text-to-speech phase checks the repository; the use case isn't offered until then.
     */
    val kokoro = ModelSpec(
        id = "kokoro-no-espeak",
        name = "Kokoro 82M (no espeak)",
        downloads = listOf(
            ModelDownload(
                "https://huggingface.co/mmwillet2/Kokoro_GGUF/resolve/main/Kokoro_no_espeak.gguf", "kokoro-no-espeak.gguf",
                sizeBytes = null, sha256 = null,
            ),
        ),
        preparation = ModelPreparation.NONE,
        installedFileName = "kokoro-no-espeak.gguf",
        installedBytes = 350_000_000L,
        format = ModelFormat.GGUF,
        licence = ModelLicence("Apache-2.0", "https://huggingface.co/hexgrad/Kokoro-82M"),
        sourceUrl = "https://huggingface.co/mmwillet2/Kokoro_GGUF",
    )

    /**
     * A small open-weight chat model (Apache-2.0, ungated). Provisional until the on-device chat phase checks
     * which default downloads without an account; the use case isn't offered until then.
     */
    val chatModel = ModelSpec(
        id = "qwen3.5-2b-q4_k_m",
        name = "Qwen3.5 2B (Q4_K_M)",
        downloads = listOf(
            ModelDownload(
                "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF/resolve/main/Qwen3.5-2B-Q4_K_M.gguf", "qwen3.5-2b-q4_k_m.gguf",
                sizeBytes = null, sha256 = null,
            ),
        ),
        preparation = ModelPreparation.NONE,
        installedFileName = "qwen3.5-2b-q4_k_m.gguf",
        installedBytes = 1_200_000_000L,
        format = ModelFormat.GGUF,
        licence = ModelLicence("Apache-2.0", "https://huggingface.co/Qwen"),
        sourceUrl = "https://huggingface.co/unsloth/Qwen3.5-2B-GGUF",
    )

    fun defaultFor(useCase: UseCase): ModelSpec = when (useCase) {
        UseCase.ISOLATE_PART -> isolatePart
        UseCase.SPEAK_TO_ASSISTANT -> whisperBase
        UseCase.TRANSCRIBE_RECORDINGS -> whisperSmall
        UseCase.READ_ALOUD -> kokoro
        UseCase.CHAT_ON_DEVICE -> chatModel
    }

    /** Every default model once (use cases may share one), for the licences screen. */
    val all: List<ModelSpec> get() = UseCase.entries.map(::defaultFor).distinctBy { it.id }
}

/** "1.4 GB" / "730 MB": decimal units, as phones show storage. */
fun formatModelSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
    else -> "${(bytes / 10_000_000L) * 10} MB"
}

/** The Settings size line, e.g. "1.4 GB download, about 730 MB on the phone", or "About 190 MB" when the download is the model. */
fun sizeLine(spec: ModelSpec): String = when (spec.preparation) {
    ModelPreparation.NONE -> "About ${formatModelSize(spec.installedBytes)} download"
    else -> "${formatModelSize(spec.downloadBytes)} download, about ${formatModelSize(spec.installedBytes)} on the phone"
}
