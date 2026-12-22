package app.stillwater.concerts

import app.stillwater.core.model.ContentRole
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.data.db.ConcertDao
import app.stillwater.data.db.ConcertEntity
import app.stillwater.data.db.ConcertPieceEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import java.time.format.DateTimeParseException

/** A concert (#28, #64) as the screens show it. [date] null: not dated yet (counted as upcoming). */
data class Concert(
    val id: Long,
    val name: String,
    val date: LocalDate? = null,
    val venue: String? = null,
    val notes: String? = null,
    val pieceCount: Int = 0,
)

/** A score in a concert: a link to the library file, in the performance order ([ordered]) or still Unordered. */
data class ConcertPiece(
    val fileId: String,
    val title: String,
    val ordered: Boolean,
    val kind: FileKind = FileKind.PDF,
    val mimeType: String? = null,
    val status: IngestStatus = IngestStatus.READY,
) {
    val isMusicXml: Boolean get() = app.stillwater.score.MusicXml.isMusicXml(mimeType)
    val isMidi: Boolean get() = kind == FileKind.MIDI
}

/** Which of this device's files can be in a concert: PDFs not marked as something other than sheet music, MusicXML and MIDI. */
object ConcertEligibility {
    fun canAdd(kind: FileKind, mimeType: String?, role: ContentRole?): Boolean =
        (kind == FileKind.PDF && ContentRole.isMusic(role)) || kind == FileKind.MIDI || app.stillwater.score.MusicXml.isMusicXml(mimeType)
}

/**
 * This device's concerts and their programmes. Pieces are links to library files: adding one never copies the file,
 * removing one (or deleting the concert) never deletes it, and deleting the file takes it out of every concert.
 */
class ConcertLibrary(private val dao: ConcertDao, private val clock: () -> Long = System::currentTimeMillis) {

    fun concerts(): Flow<List<Concert>> = dao.observeWithCounts().map { list ->
        list.map { Concert(it.id, it.name, parseDate(it.date), it.venue, it.notes, it.pieceCount) }
    }

    fun concert(id: Long): Flow<Concert?> = dao.observe(id).map { e -> e?.let { Concert(it.id, it.name, parseDate(it.date), it.venue, it.notes) } }

    /** The performance order first, then Unordered. */
    fun pieces(concertId: Long): Flow<List<ConcertPiece>> = dao.observePieces(concertId).map { rows -> rows.map { it.toPiece() } }

    suspend fun piecesNow(concertId: Long): List<ConcertPiece> = dao.pieces(concertId).map { it.toPiece() }

    /** Each concert's file ids, for the Add to concert checkboxes. */
    fun memberships(): Flow<Map<Long, Set<String>>> = dao.observeAllPieces().map { rows ->
        rows.groupBy({ it.concertId }, { it.fileId }).mapValues { it.value.toSet() }
    }

    /** Creates a concert; null when [name] is blank. */
    suspend fun create(name: String, date: LocalDate? = null, venue: String? = null, notes: String? = null): Long? {
        val clean = cleanName(name) ?: return null
        return dao.insert(ConcertEntity(name = clean, date = date?.toString(), venue = venue.clean(), notes = notes.clean(), createdAt = clock()))
    }

    /** False when [name] is blank (nothing changes). */
    suspend fun update(id: Long, name: String, date: LocalDate?, venue: String?, notes: String?): Boolean {
        val clean = cleanName(name) ?: return false
        dao.update(id, clean, date?.toString(), venue.clean(), notes.clean())
        return true
    }

    /** Deletes the concert and its programme; the files stay in the library. */
    suspend fun delete(id: Long) = dao.delete(id)

    /**
     * Adds [fileIds] at the end of the performance order ([ordered]) or of Unordered. Files already in the concert stay
     * where they are: a score is in a concert at most once, and never copied.
     */
    suspend fun add(concertId: Long, fileIds: Collection<String>, ordered: Boolean) {
        if (fileIds.isEmpty()) return
        val start = dao.lastPosition(concertId, ordered) + 1
        dao.insertPieces(fileIds.distinct().mapIndexed { i, id -> ConcertPieceEntity(concertId, id, start + i, ordered) })
    }

    /** Takes [fileIds] out of the concert; the files themselves are untouched. */
    suspend fun remove(concertId: Long, fileIds: Collection<String>) {
        if (fileIds.isNotEmpty()) dao.removePieces(concertId, fileIds.toList())
    }

    /** "Add to concert" from the library: [on] adds the files to Unordered (#64), off takes them out. */
    suspend fun setMembership(concertId: Long, fileIds: Collection<String>, on: Boolean) =
        if (on) add(concertId, fileIds, ordered = false) else remove(concertId, fileIds)

    /**
     * Saves a new arrangement: [ordered] is the performance order, [unordered] the rest. Ids not already in the concert
     * are ignored (this never adds a piece), and pieces left out of both stay in their section, after the ones given.
     */
    suspend fun arrange(concertId: Long, ordered: List<String>, unordered: List<String>) {
        val current = dao.pieces(concertId)
        val known = current.map { it.fileId }.toSet()
        val mentioned = (ordered + unordered).toSet()
        val o = (ordered.filter { it in known } + current.filter { it.ordered && it.fileId !in mentioned }.map { it.fileId }).distinct()
        val u = (unordered.filter { it in known && it !in o } + current.filter { !it.ordered && it.fileId !in mentioned }.map { it.fileId })
            .distinct()
        dao.replacePieces(
            concertId,
            o.mapIndexed { i, id -> ConcertPieceEntity(concertId, id, i, true) } +
                u.mapIndexed { i, id -> ConcertPieceEntity(concertId, id, i, false) },
        )
    }

    private fun app.stillwater.data.db.ConcertPieceRow.toPiece() = ConcertPiece(
        fileId, title, ordered, app.stillwater.data.local.currentKind(kind, status, mimeType, location), mimeType, status,
    )

    companion object {
        fun parseDate(text: String?): LocalDate? = text?.let {
            try { LocalDate.parse(it) } catch (_: DateTimeParseException) { null }
        }

        fun cleanName(name: String): String? = name.trim().replace(Regex("\\s+"), " ").take(80).ifEmpty { null }

        private fun String?.clean(): String? = this?.trim()?.ifEmpty { null }
    }
}
