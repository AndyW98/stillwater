package app.stillwater.ai.agent

import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiTier

class AiApprovals(private val dao: AiDao) {
    suspend fun tierFor(action: AiAction): AiTier =
        dao.getApproval(action.id)?.tier ?: defaultTier(action)

    suspend fun alwaysAllow(actionId: String) = dao.setApproval(AiApprovalEntity(actionId, AiTier.ALLOW))

    companion object {
        fun defaultTier(action: AiAction): AiTier = if (action.readOnly) AiTier.ALLOW else AiTier.ASK
    }
}
