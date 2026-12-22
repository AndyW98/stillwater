package app.stillwater.versions

import androidx.room.Entity
import androidx.room.ForeignKey
import app.stillwater.data.db.LocalFileEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** What a jump in a score is called (#32). */
@Serializable
enum class JumpKind(val label: String) {
    REPEAT("Repeat"),
    DAL_SEGNO("D.S."),
    DA_CAPO("D.C."),

    /** Only followed on the way back through the score, once a D.S. or D.C. has been taken. */
    TO_CODA("To Coda"),
}

/** A place on a page: [page] is 0-based, [x] and [y] are fractions of its width and height. */
@Serializable
data class JumpSpot(val page: Int, val x: Float, val y: Float)

/** A link from one spot in a score to a spot on another page. */
@Serializable
data class JumpLink(val id: String, val kind: JumpKind, val from: JumpSpot, val to: JumpSpot)

/**
 * The links of one version of a score. A version without a row uses its nearest ancestor's links, so drawing on a
 * version (which saves a new one) keeps them; a row with no links means they were all removed. [versionId] is
 * [JumpLinks.ORIGINAL] for the untouched file, so it can't be a foreign key.
 */
@Entity(
    tableName = "jump_link_sets",
    primaryKeys = ["fileId", "versionId"],
    foreignKeys = [ForeignKey(entity = LocalFileEntity::class, parentColumns = ["id"], childColumns = ["fileId"], onDelete = ForeignKey.CASCADE)],
)
data class JumpLinkSetEntity(
    val fileId: String,
    val versionId: String,
    /** The links as JSON ([JumpLinks.encode]): always read and replaced as a whole. */
    val links: String,
)

/** Which links belong to which version, as pure functions over the stored sets (version id to links). */
object JumpLinks {
    /** The version id the original file's links are stored under. */
    const val ORIGINAL = ""

    private val json = Json { ignoreUnknownKeys = true }

    fun encode(links: List<JumpLink>): String = json.encodeToString(links)

    /** Reads [encode]'s format; anything malformed is no links. */
    fun decode(text: String): List<JumpLink> = runCatching { json.decodeFromString<List<JumpLink>>(text) }.getOrDefault(emptyList())

    /** The links shown for [node] (null: the original): its own, or else its nearest ancestor's. */
    fun of(node: VersionNode?, all: List<VersionNode>, sets: Map<String, List<JumpLink>>): List<JumpLink> {
        val byId = all.associateBy { it.id }
        val seen = HashSet<String>()
        var id = node?.id ?: ORIGINAL
        var current = node
        while (seen.add(id)) {
            sets[id]?.let { return it }
            // The original, or an ancestor not known here.
            val at = current ?: return emptyList()
            id = at.parentId()
            current = byId[id]
        }
        return emptyList()
    }

    /**
     * The sets to store so that [node] shows [links] and nothing else changes: versions made from [node] that were
     * using its links keep the ones they had.
     */
    fun edited(
        node: VersionNode?, all: List<VersionNode>, sets: Map<String, List<JumpLink>>, links: List<JumpLink>,
    ): Map<String, List<JumpLink>> {
        val id = node?.id ?: ORIGINAL
        val before = of(node, all, sets)
        return all.filter { it.id != id && it.parentId() == id && it.id !in sets }.associate { it.id to before } + (id to links)
    }

    private fun VersionNode.parentId(): String = when (val p = parent) {
        null -> ORIGINAL
        is VersionRef.Local -> p.id
        is VersionRef.Remote -> p.id
    }
}

/** Where the reader keeps a score's links; a port so tests can keep them in memory. */
interface JumpLinkStore {
    /** Every stored set of [fileId], by version id. */
    fun observe(fileId: String): Flow<Map<String, List<JumpLink>>>

    /** Stores [sets], replacing those of the same versions, all or nothing. */
    suspend fun save(fileId: String, sets: Map<String, List<JumpLink>>)
}

class LocalJumpLinks(private val dao: VersionDao) : JumpLinkStore {
    override fun observe(fileId: String): Flow<Map<String, List<JumpLink>>> =
        dao.observeJumpLinks(fileId).map { rows -> rows.associate { it.versionId to JumpLinks.decode(it.links) } }

    override suspend fun save(fileId: String, sets: Map<String, List<JumpLink>>) =
        dao.putJumpLinks(sets.map { (version, links) -> JumpLinkSetEntity(fileId, version, JumpLinks.encode(links)) })
}
