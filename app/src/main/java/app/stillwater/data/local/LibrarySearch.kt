package app.stillwater.data.local

import java.text.Normalizer

/**
 * What was typed in a search box (#83). It matches a file when every word is somewhere in the file's title or in one of
 * its names (composer, instrument, genre, group, tag), in any order: "clarinet mozart" finds a piece called
 * "Concerto in A" labelled Mozart and Clarinet. Case and accents don't matter ("dvorak" finds Dvořák).
 */
class LibrarySearch(query: String) {
    private val words = fold(query).split(' ', '\t', '\n').filter { it.isNotEmpty() }

    /** Nothing to look for: everything matches. */
    val isBlank: Boolean get() = words.isEmpty()

    fun matches(title: String, names: Collection<String> = emptyList()): Boolean {
        if (isBlank) return true
        val texts = (names + title).map(::fold)
        return words.all { w -> texts.any { w in it } }
    }

    private companion object {
        val MARKS = Regex("\\p{Mn}+")

        fun fold(text: String): String {
            val plain = if (text.all { it.code < 128 }) text else Normalizer.normalize(text, Normalizer.Form.NFD).replace(MARKS, "")
            return plain.lowercase()
        }
    }
}
