package app.stillwater.source

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** An entry in the source rail. */
data class SourceEntry(
    val id: SourceId,
    val name: String,
    /** null = not applicable (this device); true/false = peer reachability. */
    val online: Boolean?,
)

/**
 * The set of sources shown in the rail: "This device" first, then each allowlisted peer.
 * Peers are contributed by the peer layer; nothing here knows about networking.
 */
class SourceRegistry(private val local: LibrarySource, deviceName: () -> String) {
    private val localEntry = SourceEntry(SourceId.ThisDevice, deviceName(), online = null)
    private val _entries = MutableStateFlow(listOf(localEntry))
    val entries: StateFlow<List<SourceEntry>> = _entries.asStateFlow()

    private val remote = mutableMapOf<SourceId, LibrarySource>()

    @Synchronized
    fun setRemote(sources: List<Pair<SourceEntry, LibrarySource>>) {
        remote.clear()
        sources.forEach { (e, s) -> remote[e.id] = s }
        _entries.value = listOf(localEntry) + sources.map { it.first }
    }

    @Synchronized
    fun source(id: SourceId): LibrarySource? = if (id == SourceId.ThisDevice) local else remote[id]
}
