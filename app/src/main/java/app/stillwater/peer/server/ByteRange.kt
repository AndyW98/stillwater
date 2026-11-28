package app.stillwater.peer.server

/** Result of interpreting an HTTP Range header against a resource of known length. */
sealed interface ByteRange {
    data object Full : ByteRange
    data class Partial(val start: Long, val endInclusive: Long) : ByteRange {
        val length get() = endInclusive - start + 1
    }
    data object Unsatisfiable : ByteRange

    companion object {
        /**
         * Supports the single-range forms players use: `bytes=a-b`, `bytes=a-`, `bytes=-n`.
         * Multi-range or malformed headers fall back to a full response, which RFC 9110 allows.
         */
        fun parse(header: String?, length: Long): ByteRange {
            if (header.isNullOrBlank()) return Full
            val spec = header.trim()
            if (!spec.startsWith("bytes=", ignoreCase = true)) return Full
            val ranges = spec.substring(6).split(',')
            if (ranges.size != 1) return Full
            val r = ranges[0].trim()
            val dash = r.indexOf('-')
            if (dash < 0) return Full
            val a = r.substring(0, dash).trim()
            val b = r.substring(dash + 1).trim()
            if (length <= 0) return Unsatisfiable
            return when {
                a.isEmpty() && b.isEmpty() -> Full
                a.isEmpty() -> { // suffix: last n bytes
                    val n = b.toLongOrNull() ?: return Full
                    if (n <= 0) Unsatisfiable else Partial(maxOf(0, length - n), length - 1)
                }
                else -> {
                    val start = a.toLongOrNull() ?: return Full
                    val end = if (b.isEmpty()) length - 1 else (b.toLongOrNull() ?: return Full)
                    when {
                        start >= length -> Unsatisfiable
                        end < start -> Full
                        else -> Partial(start, minOf(end, length - 1))
                    }
                }
            }
        }
    }
}
