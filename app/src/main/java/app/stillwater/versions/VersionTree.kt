package app.stillwater.versions

/** Where a version's parent lives: on this device or on a peer. */
sealed interface VersionRef {
    data class Local(val id: String) : VersionRef
    data class Remote(val peerId: String, val id: String) : VersionRef
}

/** One version of a file, from this device or a peer; [parent] null means "from the original". */
data class VersionNode(
    val id: String,
    val parent: VersionRef?,
    val name: String?,
    val device: String,
    val createdAt: Long,
    /** False when the device holding it is offline. */
    val available: Boolean,
    val local: Boolean,
    /** The device holding a peer's version; null for this device's. */
    val peerId: String? = null,
    val remoteFileId: String? = null,
) {
    /** How a new version made on top of this one refers to it. */
    val ref: VersionRef get() = if (peerId == null) VersionRef.Local(id) else VersionRef.Remote(peerId, id)
}

/** Pure tree logic over versions. Version ids are unique UUIDs, so parents are looked up by id. */
object VersionTree {
    private fun VersionRef.versionId() = when (this) {
        is VersionRef.Local -> id
        is VersionRef.Remote -> id
    }

    /** Latest available [VersionNode.createdAt], with the larger id breaking ties. */
    fun newest(nodes: List<VersionNode>): VersionNode? =
        nodes.asSequence().filter { it.available }.maxWithOrNull(compareBy<VersionNode> { it.createdAt }.thenBy { it.id })

    /** Root-to-[node] list; null if any ancestor is missing or unavailable (its ink can't be drawn). */
    fun chain(node: VersionNode, all: List<VersionNode>): List<VersionNode>? {
        val byId = all.associateBy { it.id }
        val out = ArrayDeque<VersionNode>()
        val seen = HashSet<String>()
        var current: VersionNode? = node
        while (current != null) {
            if (!current.available || !seen.add(current.id)) return null
            out.addFirst(current)
            val parent = current.parent ?: break
            current = byId[parent.versionId()] ?: return null
        }
        return out.toList()
    }

    /**
     * The version that stops [node]'s ink from being drawn: the first ancestor (or [node]) that is unavailable,
     * or null when the chain is complete or the missing one isn't known here at all.
     */
    fun blocker(node: VersionNode, all: List<VersionNode>): VersionNode? {
        val byId = all.associateBy { it.id }
        val seen = HashSet<String>()
        var current: VersionNode? = node
        while (current != null && seen.add(current.id)) {
            if (!current.available) return current
            current = current.parent?.let { byId[it.versionId()] }
        }
        return null
    }

    /** Depth-first, parents before children, siblings oldest first; orphans (unknown parent) are roots. */
    fun indented(nodes: List<VersionNode>): List<Pair<VersionNode, Int>> {
        val ids = nodes.mapTo(HashSet()) { it.id }
        val order = compareBy<VersionNode> { it.createdAt }.thenBy { it.id }
        val children = nodes.filter { it.parent != null && it.parent.versionId() in ids }
            .groupBy { it.parent!!.versionId() }
        val out = ArrayList<Pair<VersionNode, Int>>()
        fun visit(n: VersionNode, depth: Int) {
            out += n to depth
            children[n.id]?.sortedWith(order)?.forEach { visit(it, depth + 1) }
        }
        nodes.filter { it.parent == null || it.parent.versionId() !in ids }.sortedWith(order).forEach { visit(it, 0) }
        return out
    }
}
