package app.stillwater.ai.connect

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * True when an API key would travel unencrypted off the owner's network: there is a key, the scheme is
 * `http`, and the host isn't loopback, private, link-local, unique-local or a `.local`/`.lan`/`.home.arpa` name.
 * Pure string parsing; never resolves a name.
 */
fun keyNeedsWarning(baseUrl: String, hasKey: Boolean): Boolean {
    if (!hasKey) return false
    val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
    if (url.scheme != "http") return false
    return !isLocalHost(url.host)
}

private fun isLocalHost(rawHost: String): Boolean {
    val host = rawHost.trim('[', ']').trimEnd('.').lowercase()
    if (host.isEmpty()) return false
    if (':' in host) return isLocalIpv6(host)
    ipv4(host)?.let { return isLocalIpv4(it) }
    return host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") ||
        host.endsWith(".lan") || host == "home.arpa" || host.endsWith(".home.arpa")
}

private fun ipv4(host: String): IntArray? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    val nums = parts.map { p -> p.takeIf { it.isNotEmpty() && it.all(Char::isDigit) }?.toIntOrNull() ?: return null }
    return if (nums.all { it in 0..255 }) nums.toIntArray() else null
}

private fun isLocalIpv4(o: IntArray): Boolean = o[0] == 127 || o[0] == 10 ||
    (o[0] == 172 && o[1] in 16..31) || (o[0] == 192 && o[1] == 168) || (o[0] == 169 && o[1] == 254)

/** [host] is OkHttp's canonical, lower-case IPv6 text (compressed groups, hex). */
private fun isLocalIpv6(host: String): Boolean {
    if (host == "::1") return true
    val first = host.substringBefore(':').takeIf { it.isNotEmpty() }?.toIntOrNull(16) ?: return false
    // fc00::/7 unique-local, fe80::/10 link-local. IPv4-mapped addresses are treated as non-local.
    return (first and 0xFE00) == 0xFC00 || (first and 0xFFC0) == 0xFE80
}
