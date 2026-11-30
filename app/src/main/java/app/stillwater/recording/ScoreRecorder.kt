package app.stillwater.recording

import android.os.SystemClock
import androidx.annotation.MainThread
import androidx.core.net.toUri
import app.stillwater.core.model.FileKind
import app.stillwater.data.local.LocalFile
import app.stillwater.data.local.LocalLibrary
import app.stillwater.data.local.FileLinkTo
import app.stillwater.ingest.IngestRequest
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

data class Recording(val scoreId: String, val elapsedMs: Long = 0)
data class RecordingMessage(val scoreId: String, val text: String)

/** One microphone session per install. The reader owns its lifetime, and ingest can finish after it closes. */
class ScoreRecorder(
    private val recorder: Recorder,
    private val library: LocalLibrary,
    private val storage: LibraryStorage,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val elapsedClock: () -> Long = SystemClock::elapsedRealtime,
) {
    private data class Session(val score: LocalFile, val file: File, val startedAt: Long)

    private val recording = MutableStateFlow<Recording?>(null)
    val state = recording.asStateFlow()
    private val messages = MutableStateFlow<RecordingMessage?>(null)
    val message = messages.asStateFlow()
    private var active: Session? = null
    private var timer: Job? = null

    @MainThread
    fun start(score: LocalFile, microphoneAllowed: Boolean) {
        if (active != null) return
        messages.value = null
        if (!microphoneAllowed) {
            messages.value = RecordingMessage(score.id, "Allow the microphone to record")
            return
        }
        var file: File? = null
        try {
            val output = storage.newRecordingInput()
            file = output
            recorder.start(output)
            active = Session(score, output, clock())
        } catch (_: Exception) {
            file?.delete()
            messages.value = RecordingMessage(score.id, "Couldn't start recording")
            return
        }
        val started = elapsedClock()
        recording.value = Recording(score.id)
        timer = scope.launch {
            while (true) {
                delay(250)
                recording.update { it?.copy(elapsedMs = (elapsedClock() - started).coerceAtLeast(0)) }
            }
        }
    }

    /** Stops the microphone immediately. The returned job submits and links the finished recording. */
    @MainThread
    fun stop(scoreId: String): Job? {
        val session = active?.takeIf { it.score.id == scoreId } ?: return null
        active = null
        try {
            recorder.stop()
            check(session.file.length() > 0)
        } catch (_: Exception) {
            session.file.delete()
            messages.value = RecordingMessage(scoreId, "Couldn't finish recording")
            return null
        } finally {
            timer?.cancel()
            timer = null
            recording.value = null
        }
        return scope.launch {
            val timestamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(zone)
                .format(Instant.ofEpochMilli(session.startedAt))
            try {
                library.ingest(
                    IngestRequest.File(
                        session.file.toUri().toString(), keepInPlace = false, folderId = session.score.folderId,
                        title = "${session.score.title} — recording $timestamp", expectedKind = FileKind.VIDEO, // audio counts as video
                    ),
                    FileLinkTo(scoreId, "recording_of"),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                messages.value = RecordingMessage(scoreId, "Couldn't add the recording to your library")
            }
        }
    }
}
