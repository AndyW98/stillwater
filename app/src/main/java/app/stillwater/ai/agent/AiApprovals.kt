package app.stillwater.ai.agent

import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.browser.BrowserAction
import app.stillwater.ai.browser.BrowserCapability
import app.stillwater.ai.browser.SiteRules
import app.stillwater.ai.data.AiApprovalEntity
import app.stillwater.ai.data.AiDao
import app.stillwater.ai.data.AiSiteRuleEntity
import app.stillwater.ai.data.AiTier

class AiApprovals(private val dao: AiDao) {
    /** For a [BrowserAction]: the site's rule, else the capability's tier, else its default. */
    suspend fun tierFor(action: AiAction, argumentsJson: String = "{}", currentHost: String? = null): AiTier {
        if (action !is BrowserAction) return dao.getApproval(action.id)?.tier ?: defaultTier(action)
        val host = action.hostFor(argumentsJson, currentHost)
        return SiteRules.resolve(dao.siteRules(), action.capability, host) ?: capabilityTier(action.capability)
    }

    suspend fun capabilityTier(capability: BrowserCapability): AiTier =
        dao.getApproval(capability.id)?.tier ?: capability.defaultTier

    suspend fun setCapabilityTier(capability: BrowserCapability, tier: AiTier) =
        dao.setApproval(AiApprovalEntity(capability.id, tier))

    suspend fun allowOnSite(capability: BrowserCapability, host: String) =
        dao.setSiteRule(AiSiteRuleEntity(host.lowercase(), capability.id, AiTier.ALLOW))

    suspend fun alwaysAllow(actionId: String) = dao.setApproval(AiApprovalEntity(actionId, AiTier.ALLOW))

    companion object {
        fun defaultTier(action: AiAction): AiTier = if (action.readOnly) AiTier.ALLOW else AiTier.ASK
    }
}
