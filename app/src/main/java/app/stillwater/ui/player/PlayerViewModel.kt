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
import app.stillwater.source.FileDetail
import app.stillwater.source.OpenTarget
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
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

    val detail: StateFlow<FileDetail?> = (source?.file(videoId) ?: flowOf(null))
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

    private val _isPlaying = MutableStateFlow(false)
    val isPlaying: StateFlow<Boolean> = _isPlaying.asStateFlow()

    /** Emits when the video plays to the end. */
    private val _ended = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val ended: kotlinx.coroutines.flow.SharedFlow<Unit> = _ended

    private val _closed = MutableStateFlow(false)
    /** True once the video is gone (deleted) and the screen should close. */
    val closed: StateFlow<Boolean> = _closed.asStateFlow()

    private var prepared = false

    /** Key for this video's saved position; local and peer items never share one. */
    private val playbackKey: String = when (sourceId) {
        SourceId.ThisDevice -> app.stillwater.playback.PlaybackKeys.local(videoId)
        is SourceId.Peer -> app.stillwater.playback.PlaybackKeys.peer(sourceId.peerId, videoId)
    }

    /** For peer items: the local copy, if the user explicitly downloaded it. */
    val localCopy: StateFlow<app.stillwater.data.local.LocalFile?> =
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
                val request = source?.downloadRequest(videoId) ?: throw IllegalStateException(
                    if (c.sources.entries.value.any { it.id == peer && it.online == true }) "This file isn't on that device any more" else "The device is offline",
                )
                c.localLibrary.ingest(request)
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
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _isPlaying.value = isPlaying
                if (!isPlaying) savePosition()
            }
            override fun onPlaybackParametersChanged(params: androidx.media3.common.PlaybackParameters) {
                // Remember the speed picked in the player's settings menu for the next video.
                c.playerPrefs.update { it.copy(speed = params.speed) }
            }
            override fun onPlaybackStateChanged(state: Int) {
                if (state == Player.STATE_ENDED) {
                    val d = knownDuration()
                    c.appScope.launch { c.playback.save(playbackKey, d ?: 0, d) }
                    _ended.tryEmit(Unit)
                }
            }
        })
        // Save periodically while playing so a crash or swipe-away loses at most a few seconds.
        viewModelScope.launch {
            while (true) {
                kotlinx.coroutines.delay(5_000)
                if (player.isPlaying) savePosition()
            }
        }
        viewModelScope.launch {
            // Wait until the item is playable (an ingest may still be running).
            detail.collect { d ->
                // Something that turned out not to be a video is moved out of the player by the shell.
                if (!prepared && d != null && d.card.status == app.stillwater.core.model.IngestStatus.READY &&
                    d.card.kind == app.stillwater.core.model.FileKind.VIDEO
                ) prepare()
            }
        }
    }

    private suspend fun prepare() {
        val p = source?.open(videoId) as? OpenTarget.Video ?: run {
            _error.value = "This video is not available"
            return
        }
        prepared = true
        val item = MediaItem.Builder().setUri(p.uri).setMediaId(videoId).apply {
            p.mimeType?.let { setMimeType(it) }
            setSubtitleConfigurations(
                p.subtitles.map { (lang, uri) ->
                    MediaItem.SubtitleConfiguration.Builder(android.net.Uri.parse(uri))
                        .setMimeType(androidx.media3.common.MimeTypes.APPLICATION_SUBRIP)
                        .setLanguage(lang)
                        .setLabel(app.stillwater.extract.SubtitleFiles.label(lang))
                        .build()
                },
            )
        }.build()
        val resumeAt = app.stillwater.playback.ResumePolicy.resumeFrom(c.playback.get(playbackKey))
        player.setMediaItem(item, resumeAt ?: 0L)
        player.setPlaybackSpeed(c.playerPrefs.value.value.speed)
        player.prepare()
        resumeAt?.let { _messages.send("Resuming from ${app.stillwater.ui.components.formatDuration(it) ?: "where you left off"}") }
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

    private fun knownDuration(): Long? =
        player.duration.takeIf { it > 0 } ?: detail.value?.card?.durationMs

    private fun savePosition() {
        if (!prepared) return
        val pos = player.currentPosition
        val dur = knownDuration()
        if (pos <= 0) return
        c.appScope.launch { c.playback.save(playbackKey, pos, dur) }
    }

    /** Manually mark watched / unwatched (also clears the resume point). */
    fun toggleWatched() {
        val watched = detail.value?.card?.watched == true
        val dur = knownDuration()
        c.appScope.launch { c.playback.setWatched(playbackKey, !watched, dur) }
    }

    fun seekBy(deltaMs: Long) {
        val d = player.duration.takeIf { it > 0 } ?: Long.MAX_VALUE
        player.seekTo((player.currentPosition + deltaMs).coerceIn(0, d))
    }

    fun retryPlayback() {
        _error.value = null
        player.prepare()
    }

    // ---- local-only actions ----

    fun moveTo(folderId: Long?) = local { c.localLibrary.moveVideo(videoId, folderId); "Moved" }
    fun rename(title: String) = local { c.localLibrary.renameVideo(videoId, title); null }
    /** This video's tags (local library only). */
    val tags: StateFlow<List<String>> =
        (if (sourceId == SourceId.ThisDevice) c.localLibrary.tagsFor(videoId) else flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val allTags: StateFlow<List<String>> =
        (if (sourceId == SourceId.ThisDevice) c.localLibrary.tags().map { l -> l.map { it.name } } else flowOf(emptyList()))
            .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setTags(names: List<String>) = local { c.localLibrary.setTags(videoId, names); null }

    fun toggleFavorite() = local {
        c.localLibrary.setFavorite(videoId, detail.value?.card?.favorite != true); null
    }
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
        savePosition()
        player.release()
    }
}
