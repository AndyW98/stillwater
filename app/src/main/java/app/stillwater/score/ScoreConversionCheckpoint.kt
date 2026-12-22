package app.stillwater.score

import android.util.AtomicFile
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.util.UUID
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** A single approved conversion. The submission record is committed before opening the first provider call. */
internal class ScoreConversionCheckpoint(root: File, jobId: UUID) {
    private val directory = File(root, jobId.toString())
    private val submission = AtomicFile(File(directory, "submitted.json"))
    private val draft = AtomicFile(File(directory, "draft.json"))

    fun submitted(): Boolean = submission.present()
    fun hasDraft(): Boolean = draft.present()
    fun markSubmitted() = synchronized(journalLock) {
        if (!submitted()) submission.write(Submission())
        if (!submitted()) throw IOException("Stillwater could not record the submission.")
    }

    fun recordRequestId(id: String) {
        val old = submission.read<Submission>() ?: return
        if (id !in old.providerRequestIds) submission.write(old.copy(providerRequestIds = old.providerRequestIds + id))
    }

    fun requestIds(): List<String> = submission.read<Submission>()?.providerRequestIds.orEmpty()
    fun readDraft(): StoredScoreDraft? = draft.read()
    fun writeDraft(result: ScoreDraft) = draft.write(
        StoredScoreDraft(result.musicXml, result.lines, result.measures, result.warnings, result.provenance),
    )
    fun clearDraft() = synchronized(journalLock) { draft.delete() }

    @Serializable
    private data class Submission(val providerRequestIds: List<String> = emptyList())
}

// AtomicFile protects against partial writes; readers and writers in this process still need to be serialized.
private val journalLock = Any()

@Serializable
internal data class StoredScoreDraft(
    val xml: String, val lines: Int, val measures: Int, val warnings: List<String>,
    /** Null in drafts saved before this was recorded (#120). */
    val provenance: ScoreProvenance? = null,
)

/** If Android stops the job after its first send, a saved draft can still be imported; the provider is never retried. */
internal suspend fun ScoreConversionCheckpoint.recoverOrConvert(
    saveOnly: Boolean,
    convert: suspend (beforeSubmit: () -> Unit, requestId: (String) -> Unit) -> ScoreDraft,
): StoredScoreDraft {
    readDraft()?.let { return it }
    if (saveOnly) throw IOException("The saved draft is no longer available.")
    if (submitted()) throw InterruptedScoreConversion()
    writeDraft(convert(::markSubmitted, ::recordRequestId))
    return checkNotNull(readDraft())
}

internal class InterruptedScoreConversion : IOException(
    "The previous request may have reached your provider. Stillwater could not recover its result.",
)

private fun AtomicFile.present(): Boolean = synchronized(journalLock) {
    try { openRead().use { true } } catch (_: FileNotFoundException) { false }
}

private inline fun <reified T> AtomicFile.read(): T? = synchronized(journalLock) {
    try { Json.decodeFromString<T>(readFully().decodeToString()) } catch (_: FileNotFoundException) { null }
}

private inline fun <reified T> AtomicFile.write(value: T) = synchronized(journalLock) {
    val bytes = Json.encodeToString(value).encodeToByteArray()
    val stream = startWrite()
    try {
        stream.write(bytes)
        finishWrite(stream)
    } catch (e: IOException) {
        failWrite(stream)
        throw e
    }
}
