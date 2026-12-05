package app.stillwater.ai.agent

import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.actions.AiActionRegistry
import app.stillwater.ai.actions.AiActionSequence
import app.stillwater.ai.actions.toolSpec
import app.stillwater.ai.data.AiRole
import app.stillwater.ai.data.AiTier
import app.stillwater.ai.provider.AiEvent
import app.stillwater.ai.provider.AiMessage
import app.stillwater.ai.provider.AiProvider
import app.stillwater.ai.provider.AiRequest
import app.stillwater.ai.provider.AiToolCall
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

enum class Decision { ALLOW_ONCE, ALWAYS_ALLOW, DENY }

sealed interface AgentEvent {
    data class Text(val delta: String) : AgentEvent
    data class Context(val images: Int, val tools: Int, val reportedTokens: Long? = null) : AgentEvent
    data class ActionStarted(val id: String) : AgentEvent
    data class ActionResult(val id: String, val text: String) : AgentEvent
    data class NeedsApproval(val approval: PendingApproval) : AgentEvent
    data class ToolRound(val calls: List<AiToolCall>, val results: List<AiMessage>) : AgentEvent
    data object Done : AgentEvent
    data class Failed(val message: String) : AgentEvent
}

class AiAgent(
    private val registry: AiActionRegistry,
    private val approvals: AiApprovals,
    private val maxRounds: Int = 8,
) {
    fun run(
        provider: AiProvider,
        model: String,
        history: List<AiMessage>,
        toolsEnabled: Boolean,
        decide: suspend (PendingApproval) -> Decision,
    ): Flow<AgentEvent> = flow {
        val messages = history.toMutableList()
        repeat(maxRounds + 1) { round ->
            val offered = if (toolsEnabled) {
                registry.actions.filter { provider.allowsTool(it.id) && approvals.tierFor(it) != AiTier.NEVER }
            } else emptyList()
            val requestMessages = messages.toList()

            val text = StringBuilder()
            var calls = emptyList<AiToolCall>()
            var failure: String? = null
            val context = AgentEvent.Context(requestMessages.sumOf { it.images.size }, offered.size)
            emit(context)
            provider.chat(AiRequest(model, requestMessages, offered.map { it.toolSpec() })).collect { event ->
                when (event) {
                    is AiEvent.Text -> {
                        text.append(event.delta)
                        emit(AgentEvent.Text(event.delta))
                    }
                    is AiEvent.ToolCalls -> calls = event.calls
                    is AiEvent.InputUsage -> emit(context.copy(reportedTokens = event.tokens))
                    is AiEvent.Failed -> failure = event.message
                    is AiEvent.RequestId, AiEvent.Done -> Unit
                }
            }
            failure?.let { emit(AgentEvent.Failed(it)); return@flow }
            if (calls.isEmpty()) {
                emit(AgentEvent.Done)
                return@flow
            }
            if (round == maxRounds) {
                emit(AgentEvent.Failed("Stopped after $maxRounds steps"))
                return@flow
            }

            messages += AiMessage(AiRole.ASSISTANT, text.toString(), toolCalls = calls)
            val results = calls.map { call ->
                val action = registry[call.name]?.takeIf { toolsEnabled && provider.allowsTool(it.id) }
                val result = runAction(action, call.argumentsJson, decide)
                AiMessage(AiRole.TOOL, result, toolCallId = call.id)
            }
            messages += results
            emit(AgentEvent.ToolRound(calls, results))
        }
    }

    private suspend fun FlowCollector<AgentEvent>.runAction(
        action: AiAction?,
        arguments: String,
        decide: suspend (PendingApproval) -> Decision,
    ): String {
        val objectArgs = runCatching { Json.parseToJsonElement(arguments) }.getOrNull() as? JsonObject
        if (action == null || objectArgs == null) return INVALID
        when (approvals.tierFor(action)) {
            AiTier.NEVER -> return DENIED
            AiTier.ALLOW -> Unit
            AiTier.ASK -> {
                val approval = PendingApproval(action, arguments)
                emit(AgentEvent.NeedsApproval(approval))
                when (decide(approval)) {
                    Decision.DENY -> return DENIED
                    Decision.ALLOW_ONCE -> Unit
                    Decision.ALWAYS_ALLOW -> approvals.alwaysAllow(action.id)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        if (registry[action.id] == null) return DENIED
        emit(AgentEvent.ActionStarted(action.id))
        val result = try {
            if (action is AiActionSequence) {
                action.steps().joinResults { id, args ->
                    val delegate = registry[id]?.takeUnless { it is AiActionSequence }
                    if (delegate == null && id in REMOVED_ACTIONS) REMOVED_ACTIONS.getValue(id)
                    else runAction(delegate, args, decide)
                }
            } else action.run(arguments)
        } catch (_: IllegalArgumentException) {
            INVALID
        }
        emit(AgentEvent.ActionResult(action.id, result))
        return result
    }

    private suspend fun List<Pair<String, String>>.joinResults(
        run: suspend (String, String) -> String,
    ): String = buildString {
        for ((id, args) in this@joinResults) {
            val result = run(id, args)
            appendLine("$id: $result")
            if (result == DENIED || result == INVALID || result in REMOVED_ACTIONS.values) break
        }
    }.trimEnd()

    private companion object {
        const val INVALID = "The model sent an invalid action"
        const val DENIED = "The action was denied"
        val REMOVED_ACTIONS = mapOf("web_search" to "web_search is no longer available")
    }
}
