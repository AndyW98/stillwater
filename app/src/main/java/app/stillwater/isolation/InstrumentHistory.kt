package app.stillwater.isolation

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The instruments the owner isolated recently (most recent first, at most [MAX]), kept in SharedPreferences. */
class InstrumentHistory(context: Context) {
    private val prefs = context.getSharedPreferences("isolation", Context.MODE_PRIVATE)
    private val _recent = MutableStateFlow(load())
    val recent: StateFlow<List<String>> = _recent.asStateFlow()

    fun used(name: String) {
        val n = name.trim()
        if (n.isEmpty()) return
        val next = (listOf(n) + _recent.value.filterNot { it.equals(n, ignoreCase = true) }).take(MAX)
        prefs.edit().putString(KEY, next.joinToString("\n")).apply()
        _recent.value = next
    }

    /** Forgets every instrument ("Delete all AI data"). */
    fun clear() {
        prefs.edit().clear().apply()
        _recent.value = emptyList()
    }

    private fun load(): List<String> = prefs.getString(KEY, null)?.split('\n')?.filter { it.isNotBlank() }.orEmpty()

    companion object {
        const val MAX = 8
        private const val KEY = "recent"
    }
}

/** Recent instruments first, then [MvsepStems.suggestions]; filtered by [typed] (case-insensitive contains), de-duplicated. */
fun suggestions(recent: List<String>, typed: String): List<String> {
    val q = typed.trim()
    val seen = HashSet<String>()
    return (recent + MvsepStems.suggestions)
        .filter { q.isEmpty() || it.contains(q, ignoreCase = true) }
        .filter { seen.add(it.lowercase()) }
}
