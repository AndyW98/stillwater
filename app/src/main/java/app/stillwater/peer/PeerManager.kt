package app.stillwater.peer

import app.stillwater.data.db.PeerDao
import app.stillwater.data.db.PeerEntity
import app.stillwater.peer.discovery.DiscoveredDevice
import app.stillwater.peer.discovery.PeerDiscovery
import app.stillwater.peer.protocol.PeerInfoDto
import app.stillwater.peer.protocol.PeerProtocol
import app.stillwater.source.LibrarySource
import app.stillwater.source.SourceEntry
import app.stillwater.source.SourceId
import app.stillwater.source.SourceRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/** An allowlisted peer as shown in the rail. */
data class PeerState(
    val installId: String,
    val name: String,
    val online: Boolean,
    /** Current LAN endpoint, when discovered. */
    val baseUrl: String?,
)

/** Thread-safe snapshot of allowlisted install ids, readable from discovery callbacks. */
class Allowlist {
    @Volatile var ids: Set<String> = emptySet()
        internal set
    fun contains(id: String) = id in ids
}

/** Creates the read-only [LibrarySource] for one allowlisted peer. */
fun interface PeerSourceFactory {
    fun create(installId: String, peer: StateFlow<PeerState?>): LibrarySource
}

/**
 * Joins the persisted allowlist with live discovery and a lightweight health check, and
 * publishes one source per allowlisted peer into the [SourceRegistry]. Devices that are not
 * on the allowlist never become sources.
 */
class PeerManager(
    private val dao: PeerDao,
    private val allowlist: Allowlist,
    private val discovery: PeerDiscovery,
    http: OkHttpClient,
    private val registry: SourceRegistry,
    private val sourceFactory: PeerSourceFactory,
    private val scope: CoroutineScope,
    private val onAllowlistChanged: () -> Unit = {},
    /** Cleanup for a removed peer, e.g. forgetting its cached catalog. */
    private val onPeerRemoved: suspend (installId: String) -> Unit = {},
) {
    private val pingClient = http.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS).readTimeout(3, TimeUnit.SECONDS).build()

    val allowed: StateFlow<List<PeerEntity>> = dao.observeAll()
        .stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** installId -> last health-check result. */
    private val healthy = MutableStateFlow<Map<String, Boolean>>(emptyMap())

    val peers: StateFlow<List<PeerState>> = combine(allowed, discovery.devices, healthy) { list, found, ok ->
        list.map { p ->
            val d = found[p.installId]
            PeerState(p.installId, d?.name ?: p.name, online = d != null && ok[p.installId] == true, baseUrl = d?.baseUrl)
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    /** Nearby installs not yet allowlisted. Only populated while Settings is scanning. */
    val candidates: StateFlow<List<DiscoveredDevice>> = combine(allowed, discovery.devices) { list, found ->
        val ids = list.map { it.installId }.toSet()
        found.values.filter { it.installId !in ids }.sortedBy { it.name.lowercase() }
    }.stateIn(scope, SharingStarted.Eagerly, emptyList())

    private val perPeer = mutableMapOf<String, Pair<MutableStateFlow<PeerState?>, LibrarySource>>()
    private var healthJob: Job? = null

    fun start() {
        scope.launch {
            allowed.collect { list ->
                allowlist.ids = list.map { it.installId }.toSet()
                onAllowlistChanged()
            }
        }
        scope.launch {
            peers.collect { list -> publish(list) }
        }
        scope.launch {
            // Keep stored names in sync with what devices currently advertise.
            combine(allowed, discovery.devices) { list, found -> list to found }.collect { (list, found) ->
                list.forEach { p -> found[p.installId]?.let { d -> if (d.name != p.name) dao.updateName(p.installId, d.name) } }
            }
        }
        scope.launch {
            discovery.devices.distinctUntilChanged { a, b -> a.keys == b.keys && a.values.map { it.baseUrl } == b.values.map { it.baseUrl } }
                .collect { found -> found.values.forEach { d -> scope.launch { check(d) } } }
        }
        healthJob = scope.launch {
            while (isActive) {
                delay(HEALTH_INTERVAL_MS)
                val found = discovery.devices.value
                allowed.value.mapNotNull { found[it.installId] }.forEach { check(it) }
            }
        }
    }

    fun setScanningForNew(enabled: Boolean) = discovery.setScanningForNew(enabled)

    suspend fun add(device: DiscoveredDevice) {
        dao.upsert(PeerEntity(device.installId, device.name, System.currentTimeMillis()))
    }

    suspend fun remove(installId: String) {
        dao.delete(installId)
        healthy.update { it - installId }
        onPeerRemoved(installId)
    }

    private suspend fun check(d: DiscoveredDevice) {
        val ok = withContext(Dispatchers.IO) {
            runCatching {
                pingClient.newCall(Request.Builder().url(d.baseUrl + PeerProtocol.PATH_INFO).build()).execute().use { r ->
                    if (!r.isSuccessful) return@use false
                    // The id must match what NSD advertised; guards against a stale address now used by another device.
                    // A peer on an older protocol is ignored (it needs updating); see [PeerProtocol.VERSION].
                    val info = PeerProtocol.json.decodeFromString(PeerInfoDto.serializer(), r.body.string())
                    info.installId == d.installId && info.protocol >= PeerProtocol.VERSION
                }
            }.getOrDefault(false)
        }
        healthy.update { it + (d.installId to ok) }
    }

    @Synchronized
    private fun publish(list: List<PeerState>) {
        val ids = list.map { it.installId }.toSet()
        perPeer.keys.retainAll(ids)
        val entries = list.map { p ->
            val (state, source) = perPeer.getOrPut(p.installId) {
                val flow = MutableStateFlow<PeerState?>(p)
                flow to sourceFactory.create(p.installId, flow)
            }
            state.value = p
            SourceEntry(SourceId.Peer(p.installId), p.name, p.online) to source
        }
        registry.setRemote(entries)
    }

    private companion object { const val HEALTH_INTERVAL_MS = 15_000L }
}
