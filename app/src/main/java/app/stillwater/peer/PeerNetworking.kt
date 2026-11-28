package app.stillwater.peer

import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import app.stillwater.peer.discovery.PeerDiscovery
import app.stillwater.peer.server.LibraryServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Serves this library and discovers peers while the app is in the foreground
 * (process-level lifecycle). Start/stop are serialized so quick app switches can't race.
 */
class PeerNetworking(
    private val server: LibraryServer,
    private val discovery: PeerDiscovery,
    private val advertisedName: () -> String,
    private val scope: CoroutineScope,
) : DefaultLifecycleObserver {
    private val mutex = Mutex()
    @Volatile var port: Int? = null
        private set

    override fun onStart(owner: LifecycleOwner) = start()
    override fun onStop(owner: LifecycleOwner) = stop()

    fun start() {
        scope.launch {
            mutex.withLock {
                runCatching {
                    val p = server.start()
                    port = p
                    discovery.advertise(advertisedName(), p)
                    discovery.start()
                }
            }
        }
    }

    fun stop() {
        scope.launch {
            mutex.withLock {
                discovery.stop()
                discovery.stopAdvertising()
                server.stop()
                port = null
            }
        }
    }

    /** E.g. after the local-network permission is granted. */
    fun restart() { stop(); start() }
}
