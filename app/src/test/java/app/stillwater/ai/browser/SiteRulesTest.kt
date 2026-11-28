package app.stillwater.ai.browser

import app.stillwater.ai.data.AiSiteRuleEntity
import app.stillwater.ai.data.AiTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SiteRulesTest {
    private fun rule(host: String, tier: AiTier, capability: BrowserCapability = BrowserCapability.BROWSE) =
        AiSiteRuleEntity(host, capability.id, tier)

    @Test fun `normalize lower-cases the host of a url or a bare host`() {
        assertEquals("sub.example.com", SiteRules.normalizeHost("https://Sub.Example.com/x"))
        assertEquals("example.com", SiteRules.normalizeHost("  Example.COM "))
        assertEquals("example.com", SiteRules.normalizeHost("example.com:8080/path?q=1"))
        assertNull(SiteRules.normalizeHost(""))
        assertNull(SiteRules.normalizeHost("not a host"))
    }

    @Test fun `a rule covers the host and its subdomains only`() {
        assertTrue(SiteRules.matches("example.com", "example.com"))
        assertTrue(SiteRules.matches("example.com", "a.example.com"))
        assertTrue(SiteRules.matches("example.com", "A.B.Example.com"))
        assertFalse(SiteRules.matches("example.com", "notexample.com"))
        assertFalse(SiteRules.matches("a.example.com", "example.com"))
    }

    @Test fun `the most specific rule wins`() {
        val rules = listOf(rule("example.com", AiTier.ALLOW), rule("a.example.com", AiTier.NEVER))
        assertEquals(AiTier.NEVER, SiteRules.resolve(rules, BrowserCapability.BROWSE, "a.example.com"))
        assertEquals(AiTier.NEVER, SiteRules.resolve(rules, BrowserCapability.BROWSE, "x.a.example.com"))
        assertEquals(AiTier.ALLOW, SiteRules.resolve(rules, BrowserCapability.BROWSE, "b.example.com"))
    }

    @Test fun `rules are per capability and need a host`() {
        val rules = listOf(rule("example.com", AiTier.NEVER, BrowserCapability.INTERACT))
        assertNull(SiteRules.resolve(rules, BrowserCapability.BROWSE, "example.com"))
        assertNull(SiteRules.resolve(rules, BrowserCapability.INTERACT, null))
        assertNull(SiteRules.resolve(rules, BrowserCapability.INTERACT, "other.org"))
    }

    @Test fun `trailing dots and userinfo cannot dodge a rule`() {
        assertEquals("example.com", SiteRules.normalizeHost("https://example.com./"))
        assertEquals("evil.com", SiteRules.normalizeHost("https://example.com@evil.com/"))
        assertTrue(SiteRules.matches("example.com", "example.com."))
        assertTrue(SiteRules.matches("example.com", "Sub.Example.com."))
        assertTrue(SiteRules.matches("example.com.", "a.example.com"))
        val rules = listOf(rule("example.com", AiTier.NEVER))
        assertEquals(AiTier.NEVER, SiteRules.resolve(rules, BrowserCapability.BROWSE, "sub.example.com."))
    }

    @Test fun `any matching never wins over a more specific allow`() {
        val parentNever = listOf(rule("example.com", AiTier.NEVER), rule("shop.example.com", AiTier.ALLOW))
        assertEquals(AiTier.NEVER, SiteRules.resolve(parentNever, BrowserCapability.BROWSE, "shop.example.com"))
        val childNever = listOf(rule("example.com", AiTier.ALLOW), rule("shop.example.com", AiTier.NEVER))
        assertEquals(AiTier.NEVER, SiteRules.resolve(childNever, BrowserCapability.BROWSE, "shop.example.com"))
        assertEquals(AiTier.ALLOW, SiteRules.resolve(childNever, BrowserCapability.BROWSE, "other.example.com"))
    }

    @Test fun `ipv6 hosts normalise the same with or without brackets and are idempotent`() {
        assertEquals("::1", SiteRules.normalizeHost("[::1]"))
        assertEquals("::1", SiteRules.normalizeHost("::1"))
        assertEquals("::1", SiteRules.normalizeHost("https://[::1]:8080/x"))
        assertEquals("fe80::1", SiteRules.normalizeHost(SiteRules.normalizeHost("[FE80::1]")!!))
        assertTrue(SiteRules.matches("::1", "::1"))
        assertTrue(SiteRules.matches("[::1]", "::1"))
        assertEquals(AiTier.NEVER, SiteRules.resolve(listOf(rule("[::1]", AiTier.NEVER)), BrowserCapability.BROWSE, "::1"))
    }

    @Test fun `host extraction table is correct and idempotent`() {
        val expected = mapOf(
            "example.com" to "example.com",
            "example.com:8080" to "example.com",
            "sub.example.com." to "sub.example.com",
            "https://Example.com/a:b:c" to "example.com",
            "192.168.1.5:8080" to "192.168.1.5",
            "10.0.0.1" to "10.0.0.1",
            "evil.com/a:b" to "evil.com",
            "evil.com?x=a:b" to "evil.com",
            "user:pw@evil.com:8080" to "evil.com",
            "evil.com:8080/a:b" to "evil.com",
            "::1" to "::1",
            "[::1]" to "::1",
            "[::1]:8080" to "::1",
            "0:0:0:0:0:0:0:1" to "::1",
            "2001:DB8::1" to "2001:db8::1",
            "::ffff:1.2.3.4" to "1.2.3.4",
        )
        for ((input, host) in expected) {
            assertEquals(input, host, SiteRules.normalizeHost(input))
            assertEquals("idempotent: $input", host, SiteRules.normalizeHost(host))
        }
    }
}
