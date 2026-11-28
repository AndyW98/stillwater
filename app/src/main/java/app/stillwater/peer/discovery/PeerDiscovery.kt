package app.stillwater.peer.discovery

import kotlinx.coroutines.flow.StateFlow

/** A Stillwater install found on the LAN and resolved to an address. */
data class DiscoveredDevice(
    val installId: String,
    val name: String,
    val host: String,
    val port: Int,
    /** NSD service instance name, needed to match "service lost" callbacks. */
    val serviceName: String,
) {
    val baseUrl: String get() = if (host.contains(':')) "http://[$host]:$port" else "http://$host:$port"
}

/**
 * LAN discovery port. Implementations must drop devices that [isAllowed] rejects, unless
 * [setScanningForNew] is on (only while the user is adding a device in Settings).
 */
interface PeerDiscovery {
    val devices: StateFlow<Map<String, DiscoveredDevice>>
    fun start()
    fun stop()
    fun setScanningForNew(enabled: Boolean)
    fun advertise(name: String, port: Int)
    fun stopAdvertising()
}
