package app.stillwater.ai.actions

import app.stillwater.ai.provider.AiToolSpec

interface AiAction {
    val id: String
    val description: String
    val parametersJsonSchema: String
    val readOnly: Boolean
    suspend fun run(argumentsJson: String): String
}

class AiActionRegistry(
    private val builtIn: List<AiAction>,
    private val dynamic: () -> List<AiAction> = { emptyList() },
) {
    val actions: List<AiAction> get() = builtIn + dynamic()
    operator fun get(id: String): AiAction? = actions.firstOrNull { it.id == id }
}

/** A plugin delegates to built-in actions so each step passes the regular approval policy. */
internal interface AiActionSequence : AiAction {
    fun steps(): List<Pair<String, String>>
}

internal fun AiAction.toolSpec() = AiToolSpec(id, description, parametersJsonSchema)
