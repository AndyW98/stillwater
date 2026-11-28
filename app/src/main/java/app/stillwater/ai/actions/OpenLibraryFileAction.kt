package app.stillwater.ai.actions

import app.stillwater.core.model.IngestStatus
import app.stillwater.source.FileCard
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.job
import kotlinx.coroutines.Job
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Routes approved open requests through the same navigation as library taps. */
class OpenLibraryFileAction(
    private val find: suspend (String?, String?) -> List<FileCard>,
) : AiAction {
    override val id = "open_library_file"
    override val description = "Open a local library file on screen. Prefer the file ID returned by search_library, or specify its exact title."
    override val readOnly = false
    override val parametersJsonSchema = """
        {"type":"object","properties":{"file_id":{"type":"string"},"title":{"type":"string"}},"additionalProperties":false}
    """.trimIndent()

    data class Request(val card: FileCard, val owner: Job, val accepted: CompletableDeferred<Boolean>)

    private val pending = Channel<Request>(Channel.RENDEZVOUS)
    val requests = pending.receiveAsFlow()

    @Serializable
    private data class Arguments(val file_id: String? = null, val title: String? = null)

    override suspend fun run(argumentsJson: String): String {
        val args = Json.decodeFromString<Arguments>(argumentsJson)
        val id = args.file_id?.trim()?.takeIf(String::isNotEmpty)
        val title = args.title?.trim()?.takeIf(String::isNotEmpty)
        require((id == null) != (title == null))
        val matches = find(id, title)
        if (matches.isEmpty()) return "No matching file in this device's library."
        if (matches.size > 1) return "Multiple files have that title. Use search_library and specify one file ID."
        val card = matches.single()
        if (card.status != IngestStatus.READY) return "This file is not ready to open."
        val opened = withTimeoutOrNull(2_000) {
            val request = Request(card, currentCoroutineContext().job, CompletableDeferred())
            pending.send(request)
            request.accepted.await()
        } == true
        return if (opened) "Opening ${card.title}." else "The app is not ready to open this file."
    }
}
