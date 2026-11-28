package app.stillwater.downloads

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Limits how many ingests run at once. The limit is read on every acquire, so changing it in
 * Settings takes effect for the next item. Waiters suspend (no threads are blocked).
 */
class DownloadGate(private val limit: () -> Int) {
    private val mutex = Mutex()
    private val _active = MutableStateFlow(0)
    val active: StateFlow<Int> = _active.asStateFlow()

    /**
     * Bumped on every release. Waiters watch this rather than [active]: a count that dips and
     * rebounds (2 → 1 → 2) looks unchanged to a StateFlow collector, and waiters would miss the slot.
     */
    private val releases = MutableStateFlow(0L)

    suspend fun <T> withPermit(block: suspend () -> T): T {
        while (true) {
            val seen = releases.value
            val acquired = mutex.withLock {
                if (_active.value < limit().coerceAtLeast(1)) { _active.update { it + 1 }; true } else false
            }
            if (acquired) break
            releases.first { it != seen }
        }
        try {
            return block()
        } finally {
            _active.update { it - 1 }
            releases.update { it + 1 }
        }
    }
}
