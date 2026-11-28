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
    val imageOutput: Boolean get() = false

    /** The host the call would act on, or null when unknown. */
    fun hostFor(argumentsJson: String, currentHost: String?): String?

    fun elementDocument(): String? = null

    fun elementLabel(argumentsJson: String): String? = null

    suspend fun runBrowser(argumentsJson: String, approvedHost: String?): BrowserResult =
        BrowserResult(run(argumentsJson))
}

data class BrowserResult(val text: String, val image: ByteArray? = null)
internal class BrowserHostChanged : IllegalStateException()

object SiteRules {
    /** Canonical host (lower case, no trailing dot) from a URL or bare host name; null when there is none. */
    fun normalizeHost(input: String): String? {
        val text = input.trim()
        if (text.isEmpty()) return null
        val url = (if ("://" in text) text else "https://$text").toHttpUrlOrNull()
            // A bare IPv6 literal ("::1") only parses once bracketed: its "port" would contain colons.
            ?: text.takeIf { s -> s.none { it in "[@/?#" } && "://" !in s }?.let { "https://[$it]".toHttpUrlOrNull() }
            ?: return null
        return url.host.lowercase().trimEnd('.').takeIf { it.isNotEmpty() }
    }

    /** A rule for `example.com` covers it and its subdomains, never `notexample.com`. */
    fun matches(ruleHost: String, host: String): Boolean {
        val rule = normalizeHost(ruleHost) ?: return false
        val target = normalizeHost(host) ?: return false
        return target == rule || target.endsWith(".$rule")
    }

    /** Never from any matching rule wins; otherwise the most specific (longest) matching rule. */
    fun resolve(rules: List<AiSiteRuleEntity>, capability: BrowserCapability, host: String?): AiTier? {
        val target = host?.let(::normalizeHost) ?: return null
        val matching = rules.filter { it.capability == capability.id && matches(it.host, target) }
        if (matching.any { it.tier == AiTier.NEVER }) return AiTier.NEVER
        return matching.maxByOrNull { normalizeHost(it.host)?.length ?: 0 }?.tier
    }
}
