package app.stillwater.score

/** A source's linked MusicXML ready to play along with: the file, its current text and the map checked against it. */
class LinkedScore(val musicXmlId: String, val xml: String, val score: MusicXmlScore, val playAlong: PlayAlong?) {
    /** The same file with the same MusicXML, so a fresh lookup needn't replace it (and restart playback). */
    fun sameAs(other: LinkedScore): Boolean = musicXmlId == other.musicXmlId && xml == other.xml
}

/**
 * Finds the MusicXML converted from a PDF or photo (linked `musicxml_of` it, #71) and its [ScoreMap] (#75). The
 * newest conversion with a map wins; without any map, the newest MusicXML still plays (with no tracking). The
 * MusicXML is read as it is now (its newest saved version, #72), and the map from the file it was converted into, so
 * edits are checked against what was mapped. Ports keep this testable without the database.
 */
class PlayAlongSources(
    /** MusicXML file ids linked to [sourceId], with when each was added. Only files ready in the library. */
    private val linked: suspend (sourceId: String) -> List<Pair<String, Long>>,
    /** The MusicXML as converted. */
    private val original: suspend (musicXmlId: String) -> String?,
    /** The MusicXML as it is now (its newest version), or the original when it has none. */
    private val current: suspend (musicXmlId: String) -> String?,
) {
    suspend fun forSource(sourceId: String): LinkedScore? {
        val candidates = linked(sourceId).sortedByDescending { it.second }.map { it.first }
        var fallback: LinkedScore? = null
        for (id in candidates) {
            val now = runCatching { current(id) }.getOrNull() ?: continue
            val score = runCatching { MusicXmlScore.parse(now) }.getOrNull() ?: continue
            val map = runCatching { original(id) }.getOrNull()?.let(ScoreMap::extract) ?: ScoreMap.extract(now)
            if (map != null) return LinkedScore(id, now, score, PlayAlong(map, score))
            if (fallback == null) fallback = LinkedScore(id, now, score, null)
        }
        return fallback
    }

    companion object {
        const val RELATION = "musicxml_of"
    }
}
