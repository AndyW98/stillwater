package app.stillwater.ai.agent

import app.stillwater.ai.data.AiChatEntity
import app.stillwater.ai.data.AiMessageEntity
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.provider.AiToolCall
import java.time.Instant
import java.time.ZoneId

object ChatExport {
    fun toMarkdown(
        chat: AiChatEntity,
        messages: List<AiMessageEntity>,
        connectionName: String?,
        model: String?,
        customInstructions: String?,
    ): String = buildString {
        appendLine("# ${chat.title}")
        appendLine()
        appendLine("Date · ${Instant.ofEpochMilli(chat.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()}")
        connectionName?.let { appendLine("Connection · $it") }
        model?.let { appendLine("Model · $it") }
        fun section(title: String, body: String) {
            appendLine()
            appendLine("## $title")
            appendLine()
            appendLine(body)
        }
        chat.systemPrompt?.takeIf(String::isNotBlank)?.let { section("Chat instructions", it) }
        customInstructions?.takeIf(String::isNotBlank)?.let { section("Custom instructions", it) }

        var calls = emptyMap<String, AiToolCall>()
        messages.forEach { message ->
            val details = MessageDetails.decode(message.toolCallJson)
            when (message.role) {
                AiRole.USER -> {
                    val page = details.attachedPage?.let { "[page $it attached]" }
                    val frames = details.attachedVideoPositions.takeIf(List<Long>::isNotEmpty)
                        ?.joinToString(prefix = "[video frames at ", postfix = " ms]")
                    section("You", listOfNotNull(message.content.takeIf(String::isNotBlank), page, frames).joinToString("\n\n"))
                }
                AiRole.ASSISTANT -> {
                    calls = details.toolCalls.associateBy { it.id }
                    if (message.content.isNotBlank()) section("Assistant", message.content)
                }
                AiRole.TOOL -> {
                    appendLine()
                    val call = calls[details.toolCallId]
                    if (call != null) appendLine("Action: ${call.name}(${call.argumentsJson}) → ${message.content}")
                    else appendLine("Action result → ${message.content}")
                }
                AiRole.SYSTEM -> Unit
            }
        }
    }
}
