package app.stillwater.ui.player

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.stillwater.AppContainer
import app.stillwater.data.local.FolderOverview
import app.stillwater.source.SourceId
import app.stillwater.source.VideoDetail
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Owns the ExoPlayer for one video so playback survives rotation. Local files, content URIs and
 * peer HTTP streams all go through the same player; OkHttp handles http(s) with range requests.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
class PlayerViewModel(
    private val c: AppContainer,
    context: Context,
    val sourceId: SourceId,
    val videoId: String,
) : ViewModel() {

    private val source = c.sources.source(sourceId)
    val readOnly: Boolean = source?.readOnly ?: true

    val detail: StateFlow<VideoDetail?> = (source?.video(videoId) ?: flowOf(null))
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val folders: StateFlow<FolderOverview?> =
        (if (sourceId == SourceId.ThisDevice) c.localLibrary.folderOverview() else emptyFlow())
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val player: ExoPlayer = ExoPlayer.Builder(context.applicationContext)
        .setMediaSourceFactory(
            DefaultMediaSourceFactory(
                DefaultDataSource.Factory(context.applicationContext, OkHttpDataSource.Factory(c.http)),
            ),
        )
        .build()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _messages = Channel<String>(Channel.BUFFERED)
    val messages: Flow<String> = _messages.receiveAsFlow()

    private val _closed = MutableStateFlow(false)
    /** True once the video is gone (deleted) and the screen should close. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    private var prepared = false

    /** For peer items: the local copy, if the user explicitly downloaded it. */
    val localCopy: StateFlow<app.stillwater.data.local.LocalVideo?> =
        (if (sourceId is SourceId.Peer) c.localLibrary.copyOf(app.stillwater.source.PeerLinks.provenance(sourceId.peerId, videoId)) else flowOf(null))
            .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /**
     * Explicit, per-item copy of a peer's video into this device's library, through the same
     * ingestion pipeline as a pasted link. Never triggered automatically by viewing.
     */
    fun download() {
        val peer = sourceId as? SourceId.Peer ?: return
        viewModelScope.launch {
            try {
                val p = source?.playback(videoId) ?: throw IllegalStateException("The device is offline")
                c.localLibrary.ingest(
                    app.stillwater.ingest.IngestRequest.Link(
                        url = p.uri,
                        title = p.title,
                        provenanceUrl = app.stillwater.source.PeerLinks.provenance(peer.peerId, videoId),
                    ),
                )
                _messages.send("Downloading to this device…")
            } catch (e: Exception) {
                _messages.send(e.message ?: "Download failed")
            }
        }
    }

    init {
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                _error.value = error.localizedMessage ?: "Playback failed"
            }
        })
        viewModelScope.launch {
            // Wait until the item is playable (an ingest may still be running).
            detail.collect { d ->
                if (!prepared && d != null && d.card.status == app.stillwater.core.model.IngestStatus.READY) prepare()
            }
        }
    }

    private suspend fun prepare() {
        val p = source?.playback(videoId) ?: run {
            _error.value = "This video is not available"
            return
        }
        prepared = true
        val item = MediaItem.Builder().setUri(p.uri).setMediaId(videoId).apply {
            p.mimeType?.let { setMimeType(it) }
        }.build()
        player.setMediaItem(item)
        player.prepare()
        player.playWhenReady = true
    }

    /** Retries a failed explicit download (the existing local row), without creating a duplicate. */
    fun retryDownload(localId: String) {
        viewModelScope.launch { c.localLibrary.retry(localId) }
    }

    /** Name of the peer a local copy came from, if it was downloaded from one. */
    fun peerNameFor(sourceUrl: String?): String? {
        val id = sourceUrl?.removePrefix("stillwater-peer://")?.takeIf { it != sourceUrl }?.substringBefore('/') ?: return null
        return c.peerManager.allowed.value.firstOrNull { it.installId == id }?.name ?: "another device"
    }

    fun retryPlayback() {
        _error.value = null
        player.prepare()
    }

    // ---- local-only actions ----

    fun moveTo(folderId: Long?) = local { c.localLibrary.moveVideo(videoId, folderId); "Moved" }
    fun rename(title: String) = local { c.localLibrary.renameVideo(videoId, title); null }
    fun retryIngest() = local { c.localLibrary.retry(videoId); null }
    fun reindex() = local { c.localLibrary.reindex(videoId); "Re-indexed" }
    fun delete() = local {
        player.stop()
        c.localLibrary.deleteVideo(videoId)
        _closed.value = true
        "Deleted"
    }

    private fun local(block: suspend () -> String?) {
        check(sourceId == SourceId.ThisDevice) { "Remote libraries are read-only" }
        viewModelScope.launch {
            try {
                block()?.let { _messages.send(it) }
            } catch (e: Exception) {
                _messages.send(e.message ?: "Something went wrong")
            }
        }
    }

    override fun onCleared() {
        player.release()
    }
}
