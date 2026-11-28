package app.stillwater.ingest

/** Pulls the link out of text shared from other apps ("Check this out: https://…"). */
object SharedText {
    private val url = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)
    private val trailing = charArrayOf('.', ',', ')', ']', '}', '!', '?', ';', ':', '\'', '"')

    fun firstUrl(text: String?): String? =
        text?.let { url.find(it)?.value?.trimEnd(*trailing) }?.takeIf { it.length > "https://".length }
}
