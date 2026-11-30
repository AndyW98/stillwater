package app.stillwater.isolation

/**
 * The hyper-parameters [CheckpointConverter] writes into the GGUF, read from a BS-RoFormer training config
 * (YAML) with the same keys and defaults as BSRoformer.cpp's `scripts/convert_to_gguf.py` (`--arch bs`):
 * `model.*`, plus the inference defaults `inference.chunk_size` (else `audio.chunk_size`, else 352 800) and
 * `inference.num_overlap` (else 0).
 *
 * One deliberate difference: the Python converter only warns when `freqs_per_bands` doesn't add up to
 * `stft_n_fft / 2 + 1`, but such a model can't run, so [parse] rejects it.
 */
data class BsRoformerConfig(
    val dim: Int,
    val depth: Int,
    val stftNFft: Int = 2048,
    val stftHopLength: Int = 441,
    val stftWinLength: Int = 2048,
    val stftNormalized: Boolean = false,
    val zeroDc: Boolean = true,
    val numStems: Int = 1,
    val stereo: Boolean = false,
    val sampleRate: Int = 44_100,
    val timeTransformerDepth: Int = 0,
    val freqTransformerDepth: Int = 0,
    val linearTransformerDepth: Int = 0,
    val maskEstimatorDepth: Int = 1,
    val dimHead: Int = 64,
    val heads: Int = 8,
    val mlpExpansionFactor: Int = 4,
    val skipConnection: Boolean = false,
    val defaultChunkSize: Int = 352_800,
    val defaultNumOverlap: Int = 0,
    val freqsPerBands: List<Int> = DEFAULT_FREQS_PER_BANDS,
) {
    /** The layout `checkpoint_converter_jni.cpp` reads (booleans as 0/1). */
    internal fun nativeParams(): IntArray = intArrayOf(
        dim, depth, stftNFft, stftHopLength, stftWinLength, stftNormalized.bit(), zeroDc.bit(), numStems,
        stereo.bit(), sampleRate, timeTransformerDepth, freqTransformerDepth, linearTransformerDepth,
        maskEstimatorDepth, dimHead, heads, mlpExpansionFactor, skipConnection.bit(), defaultChunkSize,
        defaultNumOverlap,
    )

    companion object {
        /** bs_roformer.py's default band split (the converter's fallback when the config has none). */
        val DEFAULT_FREQS_PER_BANDS: List<Int> =
            List(24) { 2 } + List(12) { 4 } + List(8) { 12 } + List(8) { 24 } + List(8) { 48 } + listOf(128, 129)

        /** Parses a YAML training config; throws [IllegalArgumentException] saying what is wrong. */
        fun parse(yaml: String): BsRoformerConfig {
            val root = ConfigYaml.parse(yaml)
            val model = root.section("model") ?: throw IllegalArgumentException("config has no model section")
            val inference = root.section("inference") ?: emptyMap()
            val audio = root.section("audio") ?: emptyMap()
            val d = BsRoformerConfig(dim = 0, depth = 0)
            val config = BsRoformerConfig(
                dim = model.int("dim") ?: throw IllegalArgumentException("config has no model.dim"),
                depth = model.int("depth") ?: throw IllegalArgumentException("config has no model.depth"),
                stftNFft = model.int("stft_n_fft") ?: d.stftNFft,
                stftHopLength = model.int("stft_hop_length") ?: d.stftHopLength,
                stftWinLength = model.int("stft_win_length") ?: d.stftWinLength,
                stftNormalized = model.bool("stft_normalized") ?: d.stftNormalized,
                zeroDc = model.bool("zero_dc") ?: d.zeroDc,
                numStems = model.int("num_stems") ?: d.numStems,
                stereo = model.bool("stereo") ?: d.stereo,
                sampleRate = model.int("sample_rate") ?: d.sampleRate,
                timeTransformerDepth = model.int("time_transformer_depth") ?: d.timeTransformerDepth,
                freqTransformerDepth = model.int("freq_transformer_depth") ?: d.freqTransformerDepth,
                linearTransformerDepth = model.int("linear_transformer_depth") ?: d.linearTransformerDepth,
                maskEstimatorDepth = model.int("mask_estimator_depth") ?: d.maskEstimatorDepth,
                dimHead = model.int("dim_head") ?: d.dimHead,
                heads = model.int("heads") ?: d.heads,
                mlpExpansionFactor = model.int("mlp_expansion_factor") ?: d.mlpExpansionFactor,
                skipConnection = model.bool("skip_connection") ?: d.skipConnection,
                defaultChunkSize = inference.int("chunk_size", "inference.") ?: audio.int("chunk_size", "audio.")
                    ?: d.defaultChunkSize,
                defaultNumOverlap = inference.int("num_overlap", "inference.") ?: d.defaultNumOverlap,
                freqsPerBands = model.intList("freqs_per_bands") ?: DEFAULT_FREQS_PER_BANDS,
            )
            val expected = config.stftNFft / 2 + 1
            require(config.freqsPerBands.isNotEmpty() && config.freqsPerBands.all { it > 0 }) {
                "config's model.freqs_per_bands must be positive numbers"
            }
            require(config.freqsPerBands.sum() == expected) {
                "config's model.freqs_per_bands add up to ${config.freqsPerBands.sum()}, not stft_n_fft / 2 + 1 = $expected"
            }
            require(config.dim > 0 && config.depth > 0 && config.numStems > 0) {
                "config's model.dim, depth and num_stems must be positive"
            }
            return config
        }

        private fun Boolean.bit() = if (this) 1 else 0

        @Suppress("UNCHECKED_CAST")
        private fun Map<String, Any?>.section(name: String): Map<String, Any?>? = when (val v = this[name]) {
            null -> null
            is Map<*, *> -> v as Map<String, Any?>
            else -> throw IllegalArgumentException("config's $name is not a section")
        }

        /** A present key must hold a whole number in 0..Int.MAX_VALUE (it is written as a uint32). */
        private fun Map<String, Any?>.int(key: String, prefix: String = "model."): Int? {
            if (key !in this) return null
            val v = this[key]
            require(v is Long && v in 0..Int.MAX_VALUE) { "config's $prefix$key must be a whole number, not $v" }
            return v.toInt()
        }

        private fun Map<String, Any?>.bool(key: String): Boolean? {
            if (key !in this) return null
            val v = this[key]
            require(v is Boolean) { "config's model.$key must be true or false, not $v" }
            return v
        }

        private fun Map<String, Any?>.intList(key: String): List<Int>? {
            if (key !in this) return null
            val v = this[key]
            require(v is List<*> && v.all { it is Long && it in 1..Int.MAX_VALUE }) {
                "config's model.$key must be a list of whole numbers"
            }
            return v.map { (it as Long).toInt() }
        }
    }
}
