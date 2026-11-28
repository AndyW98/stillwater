package app.stillwater.ai.actions

import app.stillwater.ai.provider.AiToolSpec

interface AiAction {
    val id: String
    val description: String
    val parametersJsonSchema: String
    val readOnly: Boolean
    suspend fun run(argumentsJson: String): String
}

class AiActionRegistry(val actions: List<AiAction>) {
    private val byId = actions.associateBy { it.id }
    operator fun get(id: String): AiAction? = byId[id]
}

internal fun AiAction.toolSpec() = AiToolSpec(id, description, parametersJsonSchema)
