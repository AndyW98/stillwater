package app.stillwater.ui.note

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import app.stillwater.ui.appContainer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.commonmark.CommonMarkFlavourDescriptor
import org.intellij.markdown.parser.CancellationToken
import org.intellij.markdown.parser.MarkdownParser
import java.io.IOException

@Composable
internal fun NoteReadAloud(text: String, voice: String, onMessage: (String) -> Unit) {
    val reader = appContainer().localReadAloud
    val scope = rememberCoroutineScope()
    var playback by remember(text, voice) { mutableStateOf<Job?>(null) }
    val job = playback
    DisposableEffect(job) { onDispose { job?.cancel() } }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { playback?.cancel() }
    IconButton(onClick = {
        if (job != null) {
            job.cancel()
        } else {
            playback = scope.launch {
                try {
                    val words = withContext(Dispatchers.Default) { markdownForSpeech(text) }
                    reader.speak(words, voice)
                } catch (e: IOException) {
                    onMessage(e.message ?: "Couldn't read this note aloud.")
                } finally {
                    playback = null
                }
            }
        }
    }) {
        if (job == null) Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Read aloud")
        else Icon(Icons.Rounded.Stop, "Stop reading")
    }
}

/** Reads visible words while skipping link destinations, markup and blocks of code. */
internal suspend fun markdownForSpeech(text: CharSequence): String = buildString {
    val context = currentCoroutineContext()
    val parser = MarkdownParser(CommonMarkFlavourDescriptor(), cancellationToken = object : CancellationToken {
        override fun checkCancelled() = context.ensureActive()
    })
    fun appendWords(node: ASTNode) {
        when (node.type) {
            MarkdownElementTypes.INLINE_LINK, MarkdownElementTypes.FULL_REFERENCE_LINK,
            MarkdownElementTypes.SHORT_REFERENCE_LINK -> {
                node.children.firstOrNull { it.type == MarkdownElementTypes.LINK_TEXT }?.let(::appendWords)
                return
            }
            MarkdownTokenTypes.LBRACKET, MarkdownTokenTypes.RBRACKET ->
                if (node.parent?.type == MarkdownElementTypes.LINK_TEXT) return
            MarkdownElementTypes.CODE_BLOCK, MarkdownElementTypes.CODE_FENCE, MarkdownElementTypes.HTML_BLOCK,
            MarkdownElementTypes.LINK_DEFINITION, MarkdownElementTypes.LINK_DESTINATION, MarkdownElementTypes.LINK_TITLE,
            MarkdownElementTypes.LINK_LABEL, MarkdownElementTypes.IMAGE, MarkdownTokenTypes.HTML_TAG -> return
            MarkdownTokenTypes.ATX_HEADER, MarkdownTokenTypes.EMPH, MarkdownTokenTypes.BACKTICK,
            MarkdownTokenTypes.LIST_BULLET, MarkdownTokenTypes.LIST_NUMBER -> return
        }
        if (node.children.isNotEmpty()) {
            node.children.forEach(::appendWords)
        } else {
            append(text, node.startOffset, node.endOffset)
        }
    }
    appendWords(parser.buildMarkdownTreeFromString(text))
}.trim()
