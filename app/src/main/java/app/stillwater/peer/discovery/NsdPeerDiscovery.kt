package app.stillwater.peer.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import app.stillwater.peer.protocol.PeerProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * mDNS/DNS-SD via Android's NsdManager. Advertises this install as `_stillwater._tcp` with its
 * install id in the TXT record, browses for others, and resolves them one at a time (the
 * pre-API-34 resolver can't run concurrent resolves).
 */
class NsdPeerDiscovery(
    context: Context,
    private val selfInstallId: String,
    /** Allowlist check; evaluated on every resolve so allowlist edits apply immediately. */
    private val isAllowed: (installId: String) -> Boolean,
) : PeerDiscovery {
    private val nsd = context.getSystemService(NsdManager::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val _devices = MutableStateFlow<Map<String, DiscoveredDevice>>(emptyMap())
    override val devices: StateFlow<Map<String, DiscoveredDevice>> = _devices.asStateFlow()

    @Volatile private var scanningForNew = false
    private val toResolve = Channel<NsdServiceInfo>(Channel.UNLIMITED)
    private var discoveryListener: NsdManager.DiscoveryListener? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    /** Services seen but filtered out; re-resolved if the allowlist or scan mode changes. */
    private val seen = mutableMapOf<String, NsdServiceInfo>()

    init {
        scope.launch {
            for (info in toResolve) resolve(info)?.let(::onResolved)
        }
    }

    override fun start() {
        if (discoveryListener != null) return
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {}
            override fun onDiscoveryStopped(serviceType: String) {}
            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "discovery failed: $errorCode")
                discoveryListener = null
            }
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(seen) { seen[info.serviceName] = info }
                toResolve.trySend(info)
            }
            override fun onServiceLost(info: NsdServiceInfo) {
                synchronized(seen) { seen.remove(info.serviceName) }
                _devices.update { m -> m.filterValues { it.serviceName != info.serviceName } }
            }
        }
        discoveryListener = l
        runCatching { nsd.discoverServices(PeerProtocol.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { Log.w(TAG, "discoverServices", it); discoveryListener = null }
    }

    override fun stop() {
        discoveryListener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        discoveryListener = null
        synchronized(seen) { seen.clear() }
        _devices.value = emptyMap()
    }

    override fun setScanningForNew(enabled: Boolean) {
        scanningForNew = enabled
        refilter()
    }

    /** Re-applies the allowlist: drops now-disallowed devices and re-resolves filtered ones. */
    fun refilter() {
        _devices.update { m -> m.filterKeys { scanningForNew || isAllowed(it) } }
        val pending = synchronized(seen) { seen.values.toList() }
        val known = _devices.value.values.map { it.serviceName }.toSet()
        pending.filter { it.serviceName !in known }.forEach { toResolve.trySend(it) }
    }

    override fun advertise(name: String, port: Int) {
        stopAdvertising()
        val info = NsdServiceInfo().apply {
            serviceName = name
            serviceType = PeerProtocol.SERVICE_TYPE
            setPort(port)
            setAttribute(PeerProtocol.TXT_INSTALL_ID, selfInstallId)
            setAttribute(PeerProtocol.TXT_VERSION, PeerProtocol.VERSION.toString())
        }
        val l = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) {}
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) { Log.w(TAG, "register failed: $errorCode") }
            override fun onServiceUnregistered(info: NsdServiceInfo) {}
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) {}
        }
        registrationListener = l
        runCatching { nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, l) }.onFailure { Log.w(TAG, "registerService", it) }
    }

    override fun stopAdvertising() {
        registrationListener?.let { runCatching { nsd.unregisterService(it) } }
        registrationListener = null
    }

    private fun onResolved(info: NsdServiceInfo) {
        val id = info.attributes[PeerProtocol.TXT_INSTALL_ID]?.toString(Charsets.UTF_8) ?: return
        if (id == selfInstallId) return
        // Allowlist gate: unknown devices are not retained unless the user is adding one.
        if (!scanningForNew && !isAllowed(id)) return
        val host = hostOf(info) ?: return
        val device = DiscoveredDevice(id, info.serviceName, host, info.port, info.serviceName)
        _devices.update { it + (id to device) }
    }

    @Suppress("DEPRECATION")
    private fun hostOf(info: NsdServiceInfo): String? =
        if (Build.VERSION.SDK_INT >= 34) {
            (info.hostAddresses.firstOrNull { it is java.net.Inet4Address } ?: info.hostAddresses.firstOrNull())?.hostAddress
        } else {
            info.host?.hostAddress
        }

    @Suppress("DEPRECATION")
    private suspend fun resolve(info: NsdServiceInfo): NsdServiceInfo? = withTimeoutOrNull(10_000) {
        suspendCancellableCoroutine { cont ->
            runCatching {
                nsd.resolveService(info, object : NsdManager.ResolveListener {
                    override fun onResolveFailed(si: NsdServiceInfo, errorCode: Int) { if (cont.isActive) cont.resume(null) }
                    override fun onServiceResolved(si: NsdServiceInfo) { if (cont.isActive) cont.resume(si) }
                })
            }.onFailure { if (cont.isActive) cont.resume(null) }
        }
    }

    private companion object { const val TAG = "NsdPeerDiscovery" }
}
