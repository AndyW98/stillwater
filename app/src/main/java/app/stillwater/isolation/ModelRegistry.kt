package app.stillwater.isolation

/**
 * Something the AI does for the owner on this device. Each use case has one default model ([ModelRegistry]);
 * later use cases (speech to text, text to speech, chat) are added here and in the registry, as data.
 */
enum class UseCase(val id: String, val title: String) {
    ISOLATE_PART("isolate-part", "Isolate your part in recordings"),
}

/** One file to download: [sizeBytes] and [sha256] are checked when known (null skips the check). */
data class ModelDownload(
    val url: String,
    val fileName: String,
    val sizeBytes: Long?,
    val sha256: String?,
)

/** What turns the downloaded files into the installed model file. */
enum class ModelPreparation {
    /** The single download is the model file. */
    NONE,

    /** `downloads[0]` is a BS-RoFormer PyTorch checkpoint and `downloads[1]` its YAML config: convert to GGUF. */
    BS_ROFORMER_CHECKPOINT,
}

/** A use case's default model: what to fetch, how to prepare it and what ends up on the phone. */
data class ModelSpec(
    val id: String,
    val name: String,
    val downloads: List<ModelDownload>,
    val preparation: ModelPreparation,
    /** Name of the installed file in the model folder. */
    val installedFileName: String,
    /** Approximate size of the installed file. */
    val installedBytes: Long,
) {
    /** Total download size (files of unknown size count as 0). */
    val downloadBytes: Long get() = downloads.sumOf { it.sizeBytes ?: 0L }
}

object ModelRegistry {
    private const val MVSEP_RELEASE =
        "https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/download/v1.0.21"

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
    )

    fun defaultFor(useCase: UseCase): ModelSpec = when (useCase) {
        UseCase.ISOLATE_PART -> isolatePart
    }
}

/** "1.4 GB" / "730 MB": decimal units, as phones show storage. */
fun formatModelSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> "%.1f GB".format(java.util.Locale.ROOT, bytes / 1e9)
    else -> "${(bytes / 10_000_000L) * 10} MB"
}

/** The Settings size line, e.g. "1.4 GB download, about 730 MB on the phone". */
fun sizeLine(spec: ModelSpec): String =
    "${formatModelSize(spec.downloadBytes)} download, about ${formatModelSize(spec.installedBytes)} on the phone"
