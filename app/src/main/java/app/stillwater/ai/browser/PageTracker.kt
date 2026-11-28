package app.stillwater.ai.browser

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID

/**
 * Which document the assistant has actually read. Every navigation (started or committed) starts
 * a new generation and leaves a pending state with no elements; a read only counts if no
 * navigation happened while it ran. Main thread, except [currentHost].
 */
internal class PageTracker {
    private val _state = MutableStateFlow<PageState?>(null)
    val state: StateFlow<PageState?> = _state.asStateFlow()
    private var generation = 0
    var documentKey: String = UUID.randomUUID().toString()
        private set
    private var stopped = false

    /** Host of the committed document: what approvals check, never a lagging read. */
    @Volatile var currentHost: String? = null
        private set
    var committedUrl: String? = null
        private set

    fun started(url: String, owner: Boolean = false) {
        if (owner) ownerRequestStarted()
        changed(url)
    }

    fun committed(url: String) {
        committedUrl = url
        currentHost = SiteRules.normalizeHost(url)
        changed(url)
    }

    private fun changed(url: String) {
        generation++
        documentKey = UUID.randomUUID().toString()
        if (!stopped) _state.value = PageState(url, "", emptyList(), challenge = false, ready = false)
    }

    /** Taken before a read; pass it to [accept]. */
    fun token() = generation

    fun invalidateElements() { committedUrl?.let(::changed) }

    /** [read] if nothing navigated since [token], else the pending state; null once stopped. */
    fun accept(token: Int, read: PageState, seenByAssistant: Boolean = true): PageState? {
        if (stopped) return null
        if (token == generation) {
            if (seenByAssistant) {
                _state.value = read
            } else if (_state.value?.ready != true) {
                _state.value = read.copy(elements = emptyList(), ready = false)
            } else if (read.challenge) {
                _state.value = read.copy(elements = emptyList(), ready = false)
            }
        }
        return _state.value
    }

    fun requireReady(): PageState = _state.value?.takeIf { it.ready } ?: throw IllegalStateException(PageModel.PAGE_CHANGED)

    /** Set while a navigation the owner started is still loading; any thread. */
    @Volatile private var ownerNavigation = false

    /**
     * Whether this navigation event is the owner's: they have control now, or it belongs to a
     * navigation they started before handing back (so a login post isn't cut off mid-flight).
     */
    fun ownerDriving(ownerInControl: Boolean): Boolean = ownerInControl || ownerNavigation

    fun ownerRequestStarted() { ownerNavigation = true }

    fun navigationFinished() { ownerNavigation = false }

    /** The assistant's own action: whatever navigates from here on is gated again. */
    fun assistantActing() { ownerNavigation = false }

    fun stop() {
        stopped = true
        _state.value = null
    }
}
