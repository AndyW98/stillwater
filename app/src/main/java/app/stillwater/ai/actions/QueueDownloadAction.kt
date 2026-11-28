package app.stillwater.ai.actions

import app.stillwater.data.local.LocalLibrary
import app.stillwater.extract.Quality
import app.stillwater.ingest.IngestRequest
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * Adds web links to the download queue through the normal ingest pipeline, exactly as if the
 * owner had pasted them. It changes the library, so it defaults to "Ask every time".
 *
 * It never downloads from the owner's other devices: locked decision 2 keeps those downloads an
 * explicit, per-item choice made by the owner, so peer stream links are refused.
 */
class QueueDownloadAction(private val library: LocalLibrary) : AiAction {
    override val id = "queue_download"
    override val description =
        "Add web links (videos, PDFs or other files) to this device's download queue, like pasting them. " +
            "Optional: an existing folder name, and a video quality."
    override val readOnly = false
    override val parametersJsonSchema = """
        {"type":"object","properties":{
        "urls":{"type":"array","items":{"type":"string"},"minItems":1,"maxItems":$MAX_URLS},
        "folder":{"type":"string","description":"Name of an existing folder; omit for Unsorted"},
        "quality":{"type":"string","enum":[${Quality.entries.joinToString(",") { "\"${it.name}\"" }}]}
        },"required":["urls"],"additionalProperties":false}
    """.trimIndent()

    @Serializable
    private data class Arguments(val urls: List<String>, val folder: String? = null, val quality: Quality? = null)

    override suspend fun run(argumentsJson: String): String {
        val args = Json.decodeFromString<Arguments>(argumentsJson)
        if (args.urls.size > MAX_URLS) return "Send at most $MAX_URLS links at a time."
        val folderId = args.folder?.trim()?.takeIf { it.isNotEmpty() }?.let { name ->
            library.folderOverview().first().folders.firstOrNull { it.name.equals(name, ignoreCase = true) }?.id
                ?: return "No folder named \"$name\". Nothing was queued."
        }
        val notes = mutableListOf<String>()
        var queued = 0
        for (raw in args.urls.map { it.trim() }.distinct()) {
            val url = raw.toHttpUrlOrNull()
            when {
                url == null -> notes += "Not a web link: $raw"
                url.pathSegments.take(3) in PEER_ROUTES ->
                    notes += "Files on your other devices can only be downloaded by you: $raw"
                library.findByUrl(raw) != null -> notes += "Already in the library: $raw"
                else -> {
                    library.ingest(IngestRequest.Link(raw, folderId, quality = args.quality?.name))
                    queued++
                }
            }
        }
        return (listOf("Queued $queued download${if (queued == 1) "" else "s"}.") + notes).joinToString("\n")
    }

    private companion object {
        const val MAX_URLS = 20
        val PEER_ROUTES = setOf(listOf("api", "v1", "files"), listOf("api", "v1", "videos"))
    }
}
