package app.stillwater.extract

import java.io.File
import java.util.Locale

/** Naming and discovery of subtitle files written by yt-dlp (`<base>.<lang>.srt`). */
object SubtitleFiles {
    fun collect(dir: File, baseName: String): Map<String, File> =
        dir.listFiles { f -> f.name.startsWith("$baseName.") && f.name.endsWith(".srt") }.orEmpty()
            .mapNotNull { f -> f.name.removePrefix("$baseName.").removeSuffix(".srt").takeIf { it.isNotBlank() && '.' !in it }?.let { it to f } }
            .toMap()

    /** The device language first, then English, without duplicates. */
    fun preferredLanguages(locale: Locale = Locale.getDefault()): List<String> =
        listOf(locale.language, "en").filter { it.isNotBlank() }.distinct()

    /** Display name for a language code ("en" → "English"). */
    fun label(lang: String): String =
        Locale.forLanguageTag(lang).getDisplayLanguage(Locale.getDefault()).ifBlank { lang }
}
