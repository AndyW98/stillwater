package app.stillwater.ai.agent

import app.stillwater.core.model.FileKind
import app.stillwater.source.FileDetail
import kotlinx.serialization.json.JsonPrimitive

object AiContext {
    /** Appended to the assistant's built-in instructions. */
    const val BROWSER_NOTE = "For anything on the web, use the browser_* tools; the owner can see the browser."

    fun systemMessage(builtIn: String, customInstructions: String, chatPrompt: String?): String {
        val parts = listOfNotNull(builtIn, customInstructions, chatPrompt).map(String::trim).filter(String::isNotEmpty)
        return if (parts.size < 2) parts.joinToString("") else
            (parts + "If these instructions conflict, the later instruction takes precedence.").joinToString("\n\n")
    }

    fun describe(item: FileDetail?, tags: List<String>, deviceName: String): String {
        val card = item?.card ?: return ""
        return buildString {
            appendLine("Current file metadata")
            appendLine("Title ${JsonPrimitive(card.title)}")
            appendLine("Kind ${card.kind}")
            if (card.kind == FileKind.VIDEO) card.durationMs?.let { appendLine("Duration ${it / 1000} seconds") }
            if (card.kind == FileKind.PDF) card.pageCount?.let { appendLine("Length $it pages") }
            item.folderName?.let { appendLine("Folder ${JsonPrimitive(it)}") }
            if (tags.isNotEmpty()) appendLine("Tags ${tags.joinToString { JsonPrimitive(it).toString() }}")
            append("Device ${JsonPrimitive(deviceName)}")
        }
    }
}
