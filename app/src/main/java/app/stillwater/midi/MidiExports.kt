package app.stillwater.midi

import app.stillwater.conversions.ConversionCoordinator
import app.stillwater.conversions.ConversionKind
import app.stillwater.conversions.ConversionRequest
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.local.LocalLibrary
import app.stillwater.score.MusicXmlScore
import app.stillwater.score.ScoreTransposition
import app.stillwater.versions.VersionDao
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext

/** An export that reached the library. */
data class MidiExport(val fileId: String, val measures: Int, val warnings: List<String>)

/**
 * Exports a MusicXML score as MIDI (#97) on this device: no AI, no network, no cost. [request] puts it on the shared
 * conversion queue; the queue's worker calls [export]. The MIDI file belongs to the MusicXML it was made from
 * ([RELATION]), so the library doesn't list it beside the score, and a new export replaces the last one.
 */
class MidiExports(
    private val library: LocalLibrary,
    private val links: VersionDao,
    private val queue: () -> ConversionCoordinator,
    /** The score as it is now: its newest saved version. Null when it can't be read. */
    private val currentScore: suspend (musicXmlId: String) -> String?,
    private val transposition: (musicXmlId: String) -> ScoreTransposition,
    /** Waits for an added file to finish joining the library. */
    private val awaitReady: suspend (fileId: String) -> Boolean,
) {
    /**
     * Makes sure an export of the score as it is now exists or is on its way, and returns its job's id. Asking again
     * for an unchanged score gives the export it already has.
     */
    suspend fun request(musicXmlId: String): String {
        val file = score(musicXmlId)
        val content = withContext(Dispatchers.Default) {
            sha256(listOf(CONVERTER, transposition(musicXmlId).encode(), text(musicXmlId)).joinToString("\u0000"))
        }
        queue().submit(ConversionRequest.onDevice(ConversionKind.MIDI, musicXmlId, file.title, content))
        return checkNotNull(queue().latest(musicXmlId, ConversionKind.MIDI).first()) { "The export was not queued" }.id
    }

    /** Converts the score and adds it to the library as [resultId]. Safe to run again after an interruption. */
    suspend fun export(musicXmlId: String, resultId: String): MidiExport {
        val file = score(musicXmlId)
        val xml = text(musicXmlId)
        val (midi, bytes) = withContext(Dispatchers.Default) {
            val score = try {
                MusicXmlScore.parse(xml)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                throw ScoreToMidiException(UNREADABLE)
            }
            val midi = ScoreToMidi.convert(score, transposition(musicXmlId))
            midi to MidiWriter.write(midi.file)
        }
        library.addMidi(musicXmlId, bytes, title(file.title), file.folderId, resultId)
        if (!awaitReady(resultId)) throw ScoreToMidiException("The MIDI file could not be added to the library yet.")
        links.linkedFrom(musicXmlId, RELATION).filter { it != resultId }.forEach { library.deleteVideo(it) }
        return MidiExport(resultId, midi.measures, midi.warnings)
    }

    private suspend fun score(musicXmlId: String) = library.get(musicXmlId)?.takeIf { it.status == IngestStatus.READY }
        ?: throw ScoreToMidiException("The score is no longer available.")

    private suspend fun text(musicXmlId: String) = currentScore(musicXmlId) ?: throw ScoreToMidiException(UNREADABLE)

    companion object {
        /** Links a MIDI file to the MusicXML it was made from. */
        const val RELATION = "midi_of"

        /** Bump when the same score should convert differently, so earlier exports are made again. */
        private const val CONVERTER = "1"
        private const val UNREADABLE = "This score can't be read."

        private fun sha256(text: String) =
            java.security.MessageDigest.getInstance("SHA-256").digest(text.encodeToByteArray()).joinToString("") { "%02x".format(it) }

        internal fun title(scoreTitle: String) = scoreTitle.removeSuffix(" (MusicXML)") + " (MIDI)"
    }
}
