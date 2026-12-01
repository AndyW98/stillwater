package app.stillwater.ai.connect

import org.junit.Assert.assertEquals
import org.junit.Test

class KeyWarningTest {
    private fun warn(url: String, key: Boolean = true) = keyNeedsWarning(url, key)

    @Test fun `public http with a key warns`() {
        assertEquals(true, warn("http://api.example.com/v1"))
        assertEquals(true, warn("http://8.8.8.8:1234/v1"))
        assertEquals(true, warn("http://172.32.0.1/v1"))
        assertEquals(true, warn("http://[2001:db8::1]/v1"))
    }

    @Test fun `https, no key and unparsable urls never warn`() {
        assertEquals(false, warn("https://api.example.com/v1"))
        assertEquals(false, warn("http://api.example.com/v1", key = false))
        assertEquals(false, warn("not a url"))
    }

    @Test fun `loopback and private IPv4 do not warn`() {
        listOf("localhost", "127.0.0.1", "127.8.9.1", "10.1.2.3", "172.16.0.1", "172.31.255.1", "192.168.1.20", "169.254.1.1")
            .forEach { assertEquals(it, false, warn("http://$it:1234/v1")) }
    }

    @Test fun `local names do not warn`() {
        listOf("mac.local", "box.lan", "nas.home.arpa", "LOCALHOST", "mac.local.")
            .forEach { assertEquals(it, false, warn("http://$it/v1")) }
    }

    @Test fun `IPv6 loopback, unique-local and link-local do not warn`() {
        listOf("[::1]", "[fd12:3456::1]", "[fc00::1]", "[fe80::1]", "[febf::1]")
            .forEach { assertEquals(it, false, warn("http://$it:8080/v1")) }
    }
}
