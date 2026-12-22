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
import androidx.compose.material.icons.rounded.InsertDriveFile
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.PictureAsPdf
import androidx.compose.material.icons.rounded.Piano
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.Star
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.stillwater.core.model.FileKind
import app.stillwater.core.model.IngestStatus
import app.stillwater.source.FileCard
import app.stillwater.ui.components.formatBytes
import app.stillwater.ui.components.formatDuration
import app.stillwater.ui.theme.Sw
import coil3.compose.SubcomposeAsyncImage

@Composable
fun VideoGrid(
    videos: List<FileCard>,
    onOpen: (FileCard) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    /** Optional full-width content above the grid (e.g. "Continue watching"). */
    header: (@Composable () -> Unit)? = null,
    view: ViewMode = ViewMode.GRID,
    selection: Set<String> = emptySet(),
    onLongPress: ((FileCard) -> Unit)? = null,
) {
    val state = androidx.compose.foundation.lazy.grid.rememberLazyGridState()
    // The header's content loads after the files. The grid would keep the first file in place and put the header out of
    // sight above it, so at the top of the list stay at the top.
    // Asked for before the layout that adds the header; afterwards the grid has already moved.
    DisposableEffect(header != null) {
        if (header != null && state.firstVisibleItemIndex == 0 && state.firstVisibleItemScrollOffset == 0) state.requestScrollToItem(0)
        onDispose {}
    }
    LazyVerticalGrid(
        state = state,
        columns = if (view == ViewMode.LIST) GridCells.Adaptive(minSize = 420.dp) else GridCells.Adaptive(minSize = 172.dp),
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
            val selected = v.id in selection
            if (view == ViewMode.LIST) VideoRowView(v, selected, onClick = { onOpen(v) }, onLongClick = onLongPress?.let { { it(v) } })
            else VideoCardView(v, onClick = { onOpen(v) }, selected = selected, onLongClick = onLongPress?.let { { it(v) } })
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun VideoCardView(video: FileCard, onClick: () -> Unit, selected: Boolean = false, onLongClick: (() -> Unit)? = null) {
    Surface(
        color = if (selected) Sw.AccentDeep else Sw.Card,
        shape = MaterialTheme.shapes.medium,
        tonalElevation = 0.dp,
        shadowElevation = 2.dp,
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, Sw.Accent) else null,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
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
                        error = { ThumbPlaceholder(video) },
                        loading = { ThumbPlaceholder(video) },
                    )
                } else {
                    ThumbPlaceholder(video)
                }
                StatusOverlay(video)
                if (video.status == IngestStatus.READY && video.kind == FileKind.VIDEO) WatchIndicator(video, Modifier.align(Alignment.BottomStart))
                Badges(video, selected, Modifier.align(Alignment.TopStart))
                cornerBadge(video)?.let {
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
                    IngestStatus.READY -> cardSubtitle(video)
                    IngestStatus.FAILED -> "Couldn't add · tap for details"
                    IngestStatus.PROBING -> "Reading metadata…"
                    IngestStatus.PAUSED -> "Paused · see Downloads"
                    else -> video.progress?.let { "Adding… ${(it * 100).toInt()}%" } ?: "Adding…"
                }
                if (sub != null) {
                    Text(
                        sub, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        color = if (video.status == IngestStatus.FAILED) Sw.Danger else Sw.TextMuted,
                        modifier = Modifier.padding(top = 2.dp),
                    )
                }
            }
        }
    }
}

/** Selection check and favourite star in a card's corner. */
@Composable
private fun Badges(video: FileCard, selected: Boolean, modifier: Modifier) {
    Row(modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        if (selected) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).background(Sw.Accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Check, "Selected", tint = Sw.OnAccent, modifier = Modifier.size(16.dp))
            }
        }
        if (video.favorite) {
            Box(Modifier.size(24.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xCC0B0D10)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.Star, "Favourite", tint = Sw.Warning, modifier = Modifier.size(15.dp))
            }
        }
    }
}

/** Compact one-line layout for the list view. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun VideoRowView(video: FileCard, selected: Boolean, onClick: () -> Unit, onLongClick: (() -> Unit)?) {
    Surface(
        color = if (selected) Sw.AccentDeep else Sw.Card,
        shape = MaterialTheme.shapes.medium,
        border = if (selected) androidx.compose.foundation.BorderStroke(2.dp, Sw.Accent) else null,
        modifier = Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(128.dp).aspectRatio(16f / 9f).clip(MaterialTheme.shapes.small).background(Sw.Rail)) {
                if (video.thumbnail != null) {
                    SubcomposeAsyncImage(
                        model = video.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(), error = { ThumbPlaceholder(video) }, loading = { ThumbPlaceholder(video) },
                    )
                } else ThumbPlaceholder(video)
                StatusOverlay(video)
                if (video.status == IngestStatus.READY && video.kind == FileKind.VIDEO) WatchIndicator(video, Modifier.align(Alignment.BottomStart))
                Badges(video, selected, Modifier.align(Alignment.TopStart))
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(video.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, color = Sw.Text)
                val meta = listOfNotNull(
                    cornerBadge(video).takeIf { video.kind == FileKind.VIDEO }, cardSubtitle(video),
                    video.addedAt?.let { java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(it)) },
                )
                Text(
                    if (video.status == IngestStatus.READY) meta.joinToString(" · ") else "Adding…",
                    style = MaterialTheme.typography.bodySmall, color = Sw.TextMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Accent bar for partly watched videos; a small check for watched ones. */
@Composable
fun WatchIndicator(video: FileCard, modifier: Modifier = Modifier) {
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
fun ContinueWatchingRow(videos: List<FileCard>, onOpen: (FileCard) -> Unit, modifier: Modifier = Modifier) {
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

/** The scores last opened (#83), as small tiles without pictures so the library stays in view on a phone. */
@Composable
fun RecentScoresRow(scores: List<FileCard>, onOpen: (FileCard) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            "Recent scores", style = MaterialTheme.typography.titleSmall, color = Sw.TextDim,
            modifier = Modifier.padding(start = 4.dp, top = 4.dp, bottom = 8.dp),
        )
        androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(scores.size, key = { "rs-" + scores[it].id }) { i ->
                val s = scores[i]
                Surface(onClick = { onOpen(s) }, color = Sw.Card, shape = MaterialTheme.shapes.medium, modifier = Modifier.width(184.dp)) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
                        Text(s.title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Sw.Text)
                        Text(
                            s.composer ?: cornerBadge(s).orEmpty(), style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, color = Sw.TextMuted,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ThumbPlaceholder(file: FileCard) {
    Box(Modifier.fillMaxSize().background(Sw.CardHigh), contentAlignment = Alignment.Center) {
        val icon = when (file.kind) {
            FileKind.VIDEO -> Icons.Rounded.Movie
            FileKind.PDF -> Icons.Rounded.PictureAsPdf
            FileKind.MARKDOWN -> Icons.Rounded.Description
            FileKind.MIDI -> Icons.Rounded.Piano
            FileKind.OTHER -> Icons.Rounded.InsertDriveFile
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Sw.TextMuted, modifier = Modifier.size(36.dp))
            if (file.kind == FileKind.OTHER) {
                file.extension?.let {
                    Text(it.uppercase(), style = MaterialTheme.typography.labelLarge, color = Sw.TextMuted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun StatusOverlay(video: FileCard) {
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

/** The pill in a card's bottom-right corner: duration for videos, "PDF" for PDFs, the extension otherwise. */
internal fun cornerBadge(file: FileCard): String? = when (file.kind) {
    FileKind.VIDEO -> formatDuration(file.durationMs)
    FileKind.PDF -> "PDF"
    FileKind.MARKDOWN -> "MD"
    FileKind.MIDI -> "MIDI"
    FileKind.OTHER -> file.extension?.uppercase()
}

/** The line under a card's title: "Mozart · 12 pages · 3 versions · 1.2 MB" for PDFs, the size (and versions) for everything else. */
internal fun cardSubtitle(file: FileCard): String? {
    val pages = file.pageCount?.takeIf { it > 0 && file.kind == FileKind.PDF }?.let { if (it == 1) "1 page" else "$it pages" }
    val versions = file.versionCount.takeIf { it > 0 }?.let { if (it == 1) "1 version" else "$it versions" }
    return listOfNotNull(file.composer, pages, versions, formatBytes(file.sizeBytes)).joinToString(" · ").ifEmpty { null }
}
