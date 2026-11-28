package app.stillwater.ai.browser

import app.stillwater.ai.actions.AiAction
import app.stillwater.ai.data.AiSiteRuleEntity
import app.stillwater.ai.data.AiTier
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

enum class BrowserCapability(val id: String) {
    BROWSE("browser.browse"),
    INTERACT("browser.interact");

    /** What applies when the owner has chosen nothing. */
    val defaultTier: AiTier get() = if (this == BROWSE) AiTier.ALLOW else AiTier.ASK
}

/** An action whose approval depends on its capability and on the site it acts on. */
interface BrowserAction : AiAction {
    val capability: BrowserCapability

    /** The host the call would act on, or null when unknown. */
    fun hostFor(argumentsJson: String, currentHost: String?): String?
}

object SiteRules {
    /** Lower-case host from a URL or bare host name; null when there is none. */
    fun normalizeHost(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull() ?: return null
        return url.host.takeIf { it.isNotEmpty() }
    }

    /** A rule for `example.com` covers it and its subdomains, never `notexample.com`. */
    fun matches(ruleHost: String, host: String): Boolean {
        val rule = ruleHost.lowercase()
        val target = host.lowercase()
        return target == rule || target.endsWith(".$rule")
    }

    /** The tier of the most specific (longest) matching rule, or null when none applies. */
    fun resolve(rules: List<AiSiteRuleEntity>, capability: BrowserCapability, host: String?): AiTier? {
        if (host == null) return null
        return rules
            .filter { it.capability == capability.id && matches(it.host, host) }
            .maxByOrNull { it.host.length }?.tier
    }
}
