package app.stillwater.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stillwater.core.model.IngestStatus
import app.stillwater.source.VideoCard
import app.stillwater.ui.components.formatBytes
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.theme.Sw
import coil3.compose.SubcomposeAsyncImage

@Composable
fun VideoGrid(
    videos: List<VideoCard>,
    onOpen: (VideoCard) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    /** Optional full-width content above the grid (e.g. "Continue watching"). */
    header: (@Composable () -> Unit)? = null,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 172.dp),
        modifier = modifier.fillMaxSize(),
        contentPadding = contentPadding,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (header != null) {
            item(key = "header", span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
                header()
            }
        }
        items(videos, key = { "${it.sourceId}/${it.id}" }) { v ->
            VideoCardView(v, onClick = { onOpen(v) })
        }
    }
}

@Composable
fun VideoCardView(video: VideoCard, onClick: () -> Unit) {
    Surface(
        color = Sw.Card,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick),
    ) {
        Column {
            Box(
                Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Sw.Rail),
                contentAlignment = Alignment.Center,
            ) {
                if (video.thumbnail != null) {
                    SubcomposeAsyncImage(
                        model = video.thumbnail,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        error = { ThumbPlaceholder() },
                        loading = { ThumbPlaceholder() },
                    )
                } else {
                    ThumbPlaceholder()
                }
                StatusOverlay(video)
                if (video.status == IngestStatus.READY) WatchIndicator(video, Modifier.align(Alignment.BottomStart))
                formatDuration(video.durationMs)?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp)
                            .clip(RoundedCornerShape(6.dp)).background(Color(0xCC0B0D10))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(
                    video.title, style = MaterialTheme.typography.titleSmall, maxLines = 2,
                    overflow = TextOverflow.Ellipsis, color = Sw.Text,
                )
                val sub = when (video.status) {
                    IngestStatus.READY -> formatBytes(video.sizeBytes)
                    IngestStatus.FAILED -> "Couldn't add · tap for details"
                    IngestStatus.PROBING -> "Reading metadata…"
                    IngestStatus.PAUSED -> "Paused · see Downloads"
                    else -> video.progress?.let { "Adding… ${(it * 100).toInt()}%" } ?: "Adding…"
                }
                if (sub != null) {
                    Text(
                        sub, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        color = if (video.status == IngestStatus.FAILED) Sw.Danger else Sw.TextMuted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/** Accent bar for partly watched videos; a small check for watched ones. */
@Composable
fun WatchIndicator(video: VideoCard, modifier: Modifier = Modifier) {
    when {
        video.watched -> Box(
            modifier.padding(8.dp).size(22.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xCC0B0D10)),
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Rounded.Check, "Watched", tint = Sw.Accent, modifier = Modifier.size(15.dp)) }
        (video.watchFraction ?: 0f) > 0f -> Box(modifier.fillMaxWidth().height(4.dp).background(Color(0x66000000))) {
            Box(Modifier.fillMaxWidth(video.watchFraction!!).height(4.dp).background(Sw.Accent))
        }
    }
}

/** Compact horizontal row of in-progress videos. */
@Composable
fun ContinueWatchingRow(videos: List<VideoCard>, onOpen: (VideoCard) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            "Continue watching", style = MaterialTheme.typography.titleSmall, color = Sw.TextDim,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp),
        )
        androidx.compose.foundation.lazy.LazyRow(
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(videos.size, key = { "cw-" + videos[it].id }) { i ->
                Box(Modifier.width(220.dp)) { VideoCardView(videos[i], onClick = { onOpen(videos[i]) }) }
            }
        }
    }
}

@Composable
private fun ThumbPlaceholder() {
    Box(Modifier.fillMaxSize().background(Sw.CardHigh), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Movie, null, tint = Sw.TextMuted, modifier = Modifier.size(36.dp))
    }
}

@Composable
private fun StatusOverlay(video: VideoCard) {
    when (video.status) {
        IngestStatus.READY -> Unit
        IngestStatus.PAUSED -> Box(Modifier.fillMaxSize().background(Color(0x99000000)), Alignment.Center) {
            Icon(Icons.Rounded.Pause, null, tint = Sw.TextDim, modifier = Modifier.size(32.dp))
        }
        IngestStatus.FAILED -> Box(Modifier.fillMaxSize().background(Color(0x99000000)), Alignment.Center) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = Sw.Danger, modifier = Modifier.size(32.dp))
        }
        else -> Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
            if (video.progress == null) {
                CircularProgressIndicator(Modifier.align(Alignment.Center).size(28.dp), strokeWidth = 3.dp)
            } else {
                Icon(Icons.Rounded.Link, null, tint = Sw.TextDim, modifier = Modifier.align(Alignment.Center).size(28.dp))
            }
            val p = video.progress
            if (p != null) {
                LinearProgressIndicator(
                    progress = { p },
                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp),
                    trackColor = Color(0x33FFFFFF),
                )
            }
        }
    }
}
