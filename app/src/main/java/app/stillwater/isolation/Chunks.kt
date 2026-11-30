package app.stillwater.isolation

/**
 * Splits [totalSamples] into windows of [chunkSamples] + [overlapSamples] that start every [chunkSamples],
 * so neighbouring windows share [overlapSamples] samples. The last window is dropped when it would only
 * repeat the previous window's overlap.
 */
data class ChunkPlan(val totalSamples: Long, val chunkSamples: Int, val overlapSamples: Int) {
    init {
        require(chunkSamples > 0 && overlapSamples in 0 until chunkSamples) { "need 0 <= overlap < chunk" }
    }

    val chunks: List<LongRange> by lazy {
        val list = ArrayList<LongRange>()
        var start = 0L
        while (start < totalSamples) {
            val endExclusive = minOf(start + chunkSamples + overlapSamples, totalSamples)
            list += start until endExclusive
            if (endExclusive >= totalSamples) break
            start += chunkSamples
        }
        list
    }
}

/**
 * Streams the stitched signal of [plan] to [out]: [chunk] (i) returns window i of the plan, requested lazily and in
 * order, and at most two windows are alive at once. Each overlap is cross-faded linearly (fade-out of window i plus
 * fade-in of window i+1 sums to 1).
 */
fun crossfade(plan: ChunkPlan, chunk: (Int) -> FloatArray, out: (FloatArray) -> Unit) {
    val count = plan.chunks.size
    if (count == 0) return
    val overlap = plan.overlapSamples
    var current = chunk(0)
    var headSkip = 0
    for (i in 0 until count) {
        if (i == count - 1) {
            if (headSkip < current.size) out(current.copyOfRange(headSkip, current.size))
            return
        }
        val bodyEnd = current.size - overlap
        if (bodyEnd > headSkip) out(current.copyOfRange(headSkip, bodyEnd))
        val next = chunk(i + 1)
        val mixed = FloatArray(overlap) { k ->
            val fadeIn = (k + 1f) / (overlap + 1f)
            current[bodyEnd + k] * (1f - fadeIn) + next[k] * fadeIn
        }
        if (overlap > 0) out(mixed)
        current = next
        headSkip = overlap
    }
}
