package app.stillwater.isolation

/** Stems of the default 53-stem separation model, in the model's output order, and instrument-name lookup. */
object MvsepStems {
    val names: List<String> = listOf(
        "accordion", "acoustic-guitar", "back-vocal", "banjo", "bass", "bassoon", "bells", "bowed_strings", "brass",
        "cello", "clarinet", "congas", "digital-piano", "dobro", "double-bass", "drums", "electric-guitar", "flute",
        "french-horn", "glockenspiel", "guitar", "harmonica", "harp", "harpsichord", "hh", "keys", "kick", "lead-vocal",
        "mandolin", "marimba", "oboe", "organ", "percussion", "piano", "saxophone", "sitar", "snare", "strings", "synth",
        "tambourine", "timpani", "toms", "triangle", "trombone", "trumpet", "tuba", "ukulele", "viola", "violin", "vocal",
        "wind", "wind-chimes", "woodwind",
    )

    /** Instrument names offered in the "Isolate a part" sheet, winds first; each one maps to a stem. */
    val suggestions: List<String> = listOf(
        "Clarinet", "Flute", "Oboe", "Bassoon", "Saxophone", "French horn", "Trumpet", "Trombone", "Tuba",
        "Violin", "Viola", "Cello", "Double bass", "Piano", "Guitar", "Bass", "Drums", "Vocals",
    )

    private val aliases: Map<String, String> = mapOf(
        "bass clarinet" to "clarinet", "e flat clarinet" to "clarinet", "eb clarinet" to "clarinet",
        "piccolo" to "flute", "alto flute" to "flute",
        "cor anglais" to "oboe", "english horn" to "oboe",
        "contrabassoon" to "bassoon",
        "sax" to "saxophone",
        "soprano sax" to "saxophone", "alto sax" to "saxophone", "tenor sax" to "saxophone", "baritone sax" to "saxophone",
        "soprano saxophone" to "saxophone", "alto saxophone" to "saxophone", "tenor saxophone" to "saxophone",
        "baritone saxophone" to "saxophone",
        "horn" to "french-horn",
        "voice" to "vocal", "singer" to "vocal", "vocals" to "vocal",
        "lead vocals" to "lead-vocal", "backing vocal" to "back-vocal", "backing vocals" to "back-vocal",
        "back vocals" to "back-vocal",
        "double bass" to "double-bass", "upright bass" to "double-bass", "contrabass" to "double-bass",
        "violoncello" to "cello",
        "hi hat" to "hh", "hihat" to "hh",
        "kick drum" to "kick", "bass drum" to "kick", "snare drum" to "snare",
        "keyboard" to "keys", "keyboards" to "keys",
    )

    private val byKey: Map<String, Int> = names.withIndex().associate { (i, name) -> key(name) to i }

    /**
     * Stem index for [instrument], or null when the model has no matching stem. Case-, hyphen- and
     * underscore-insensitive; knows common aliases (e.g. "piccolo" → flute) and a trailing plural "s".
     */
    fun stemFor(instrument: String): Int? {
        val k = key(instrument)
        if (k.isEmpty()) return null
        lookup(k)?.let { return it }
        return if (k.endsWith("s")) lookup(k.dropLast(1)) else lookup(k + "s")
    }

    private fun lookup(k: String): Int? = byKey[k] ?: aliases[k]?.let { byKey[key(it)] }

    private fun key(name: String): String =
        name.trim().lowercase().replace(Regex("[\\s_\\-]+"), " ").replace(Regex("[^a-z0-9 ]"), "").trim()
}
