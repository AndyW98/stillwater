package app.stillwater.versions

import app.stillwater.source.RemotePeerSource
import app.stillwater.source.SourceId
import app.stillwater.source.SourceRegistry
import app.stillwater.storage.LibraryStorage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.IOException

/** Joins version metadata by content hash. Peer ink is decoded in memory and never written here. */
@OptIn(ExperimentalCoroutinesApi::class)
class PeerVersions<S>(
    private val dao: VersionDao,
    private val storage: LibraryStorage,
    private val sources: () -> SourceRegistry,
    private val ink: InkStore<S>,
) {
    fun observe(hash: String): Flow<List<VersionNode>> {
        val registry = sources()
        val catalogs = registry.entries.flatMapLatest { entries ->
            val peers = entries.mapNotNull { (registry.source(it.id) as? RemotePeerSource)?.versionCatalogReady() }
            if (peers.isEmpty()) flowOf(entries) else combine(peers) { entries }
        }
        return combine(dao.observeRemoteForHash(hash), catalogs) { rows, entries ->
            val allowed = entries.filter { it.id is SourceId.Peer }.associateBy { (it.id as SourceId.Peer).peerId }
            rows.mapNotNull { row ->
                val peer = allowed[row.peerId] ?: return@mapNotNull null
                VersionNode(
                    id = row.versionId,
                    parent = row.parentId?.let { VersionRef.Remote(row.parentPeerId ?: row.peerId, it) },
                    name = row.name, device = row.deviceName, createdAt = row.createdAt, available = peer.online == true,
                    local = false, peerId = row.peerId, remoteFileId = row.remoteFileId,
                )
            }.sortedByDescending { it.available }.distinctBy { it.id }
        }.distinctUntilChanged()
    }

    fun reader(peerId: String): Versions<S> = object : Versions<S> {
        override val writable = false

        override fun observe(fileId: String) = dao.observeRemoteHash(peerId, fileId).distinctUntilChanged().flatMapLatest { hash ->
            if (hash == null) flowOf(emptyList()) else combine(dao.observeLocalForHash(hash), this@PeerVersions.observe(hash)) { local, remote ->
                (local.map { it.toNode() } + remote).distinctBy { it.id }
            }
        }

        override suspend fun save(fileId: String, parent: VersionRef?, layer: InkLayer<S>, name: String?): String =
            error("Another device's files are read-only")

        override fun layerFile(node: VersionNode) =
            storage.resolve(LocalVersions.payloadPath(node.id)).takeIf { node.local }

        override suspend fun loadPeerLayer(node: VersionNode) = load(node)
    }

    suspend fun load(node: VersionNode): InkLayer<S> = withContext(Dispatchers.IO) { ink.decode(loadBytes(node).inputStream()) }

    /** A peer's version payload, read into memory (never stored here). */
    suspend fun loadBytes(node: VersionNode): ByteArray = withContext(Dispatchers.IO) {
        val source = node.peerId?.let { sources().source(SourceId.Peer(it)) } as? RemotePeerSource
            ?: throw IOException("Device unavailable")
        val fileId = node.remoteFileId ?: throw IOException("Unknown version source")
        source.versionInk(fileId, node.id)
    }

    /** Another device's note: its versions (and this device's of the same text), read-only here. */
    fun notes(peerId: String): NoteVersions = object : NoteVersions {
        private val tree = reader(peerId)
        override val writable = false
        override fun observe(fileId: String) = tree.observe(fileId)
        override suspend fun read(node: VersionNode): String =
            file(node)?.let { withContext(Dispatchers.IO) { it.readText() } } ?: loadBytes(node).decodeToString()
        override fun file(node: VersionNode) =
            storage.resolve(LocalVersions.payloadPath(node.id, LocalVersions.KIND_MARKDOWN_TEXT)).takeIf { node.local }
        override suspend fun save(fileId: String, parent: VersionRef?, text: String, name: String?): String =
            error("Another device's files are read-only")
    }
}
