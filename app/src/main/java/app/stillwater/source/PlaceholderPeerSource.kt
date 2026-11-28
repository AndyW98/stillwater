package app.stillwater.source

import app.stillwater.core.model.Provenance
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.FolderOverview
import app.stillwater.peer.PeerState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf

/** Discovery-only stand-in until remote browsing lands; lists nothing. */
class PlaceholderPeerSource(private val peer: StateFlow<PeerState?>) : LibrarySource {
    override val id: SourceId = SourceId.Peer(peer.value?.installId.orEmpty())
    override val provenance = Provenance.PEER
    override val readOnly = true
    override fun folders(): Flow<FolderOverview> = flowOf(FolderOverview(0, 0, emptyList()))
    override fun videos(filter: FolderFilter, query: String): Flow<List<VideoCard>> = flowOf(emptyList())
    override fun video(videoId: String): Flow<VideoDetail?> = flowOf(null)
    override suspend fun playback(videoId: String): Playback? = null
}
