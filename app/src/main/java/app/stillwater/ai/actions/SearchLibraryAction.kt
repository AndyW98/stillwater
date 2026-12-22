package app.stillwater.ai.actions

import app.stillwater.core.model.FileKind
import app.stillwater.data.local.FolderFilter
import app.stillwater.data.local.LocalLibrary
import kotlinx.coroutines.flow.first
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

class SearchLibraryAction(private val library: LocalLibrary) : AiAction {
    override val id = "search_library"
    override val description = "Search the library on this device by title, composer, instrument, genre, group or tag."
    override val readOnly = true
    override val parametersJsonSchema = """
        {"type":"object","properties":{"query":{"type":"string"},"kind":{"type":"string","enum":["VIDEO","PDF","MIDI","OTHER"]}},"required":["query"]}
    """.trimIndent()

    @Serializable
    private data class Arguments(val query: String, val kind: FileKind? = null)

    override suspend fun run(argumentsJson: String): String {
        val args = Json.decodeFromString<Arguments>(argumentsJson)
        return library.videos(FolderFilter.All, args.query).first().asSequence()
            .filter { args.kind == null || it.kind == args.kind }
            .take(20)
            .joinToString("\n") { "${it.id} · ${it.kind} · ${it.title}" }
            .ifEmpty { "No matches" }
    }
}
