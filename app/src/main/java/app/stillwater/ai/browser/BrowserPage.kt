package app.stillwater.ai.browser

import kotlinx.coroutines.flow.StateFlow

/** One page the assistant drives. Every call runs on the main thread. */
interface BrowserPage {
    val state: StateFlow<PageState?>

    /** Asked before the page leaves for another host; false blocks the navigation. Fails closed until set. */
    var navigationGate: suspend (host: String) -> Boolean

    /** Called (on the main thread) when the page can't be used any more, e.g. its renderer died. */
    var onStopped: () -> Unit

    /** Whether the owner has taken over; read from any thread. While true no navigation is gated. */
    var ownerInControl: () -> Boolean

    /** @throws IllegalArgumentException for anything but http(s). */
    suspend fun open(url: String): PageState
    /** back | forward | reload */
    suspend fun navigate(direction: String): PageState
    suspend fun readText(find: String?): String
    /** @throws StaleElementException when [id] isn't in the current elements. */
    suspend fun click(id: Int): PageState
    /** @throws StaleElementException when [id] isn't in the current elements. */
    suspend fun type(id: Int, text: String, submit: Boolean): PageState
    suspend fun scroll(up: Boolean): PageState
    /** A JPEG of the viewport, or null when there's nothing to show. */
    suspend fun screenshot(): ByteArray?
    fun destroy()
}
