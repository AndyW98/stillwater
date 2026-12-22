package app.stillwater.ingest

import android.content.ContentResolver
import androidx.core.net.toUri
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.MediaLocation
import app.stillwater.midi.MidiFormatException
import app.stillwater.midi.MidiParser
import app.stillwater.midi.summary
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException

/** MIDI files (#99): reads the whole file (they are small), so one that can't be opened fails to import, with the reason. */
class MidiProber(private val resolver: ContentResolver, private val storage: LibraryStorage) : FileProber {
    override suspend fun probe(location: MediaLocation, thumbnailOut: File): ProbeResult = withContext(Dispatchers.IO) {
        val input = when (location) {
            is MediaLocation.Managed -> storage.resolve(location.relativePath).inputStream()
            is MediaLocation.Reference -> resolver.openInputStream(location.uri.toUri()) ?: throw FileNotFoundException("Can't read ${location.uri}")
        }
        val summary = try {
            input.use { MidiParser.read(it) }.summary()
        } catch (e: MidiFormatException) {
            throw UnreadableFileException(e.message!!, e)
        }
        ProbeResult(
            durationMs = summary.durationMs, width = null, height = null, embeddedTitle = summary.title,
            mimeType = "audio/midi", wroteThumbnail = false, kind = FileKind.MIDI,
        )
    }
}
