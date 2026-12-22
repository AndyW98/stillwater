package app.stillwater.midi

/** What to tell a person about a MIDI file without playing it. */
data class MidiSummary(
    /** The piece's own name; null when it has none, or for independent patterns (each has its own). */
    val title: String?,
    /** Null for independent patterns; see each track's. */
    val durationMs: Long?,
    val tempos: List<MidiEvent.Tempo>,
    val meters: List<MidiEvent.TimeSignature>,
    val keys: List<MidiEvent.KeySignature>,
    val tracks: List<MidiTrackSummary>,
) {
    val noteCount: Int get() = tracks.sumOf { it.noteCount }
}

data class MidiTrackSummary(
    /** Position in [MidiFile.tracks]. */
    val index: Int,
    val name: String?,
    /** 0 to 15, lowest first. */
    val channels: List<Int>,
    /** General MIDI names of the sounds the file asks for; empty when it doesn't say. */
    val instruments: List<String>,
    val noteCount: Int,
    val lowestKey: Int?,
    val highestKey: Int?,
    /** Independent patterns only. */
    val durationMs: Long?,
)

fun MidiFile.summary(): MidiSummary {
    val independent = format == MidiFormat.INDEPENDENT
    // Tracks that play together can set each other's channels; patterns can't.
    val shared = if (independent) emptyMap() else tracks.programs()
    val summaries = tracks.mapIndexed { i, track ->
        val struck = track.events.filterIsInstance<MidiEvent.NoteOn>()
        val channels = struck.map { it.channel }.distinct().sorted()
        val own = listOf(track).programs()
        MidiTrackSummary(
            index = i,
            name = track.firstText(MidiEvent.Text.TRACK_NAME) ?: track.firstText(MidiEvent.Text.INSTRUMENT_NAME),
            channels = channels,
            instruments = channels.flatMap { c ->
                if (c == MIDI_PERCUSSION_CHANNEL) listOf("Drums")
                else (own[c] ?: shared[c]).orEmpty().map { GeneralMidi.PROGRAMS[it] }
            }.distinct(),
            noteCount = struck.size,
            lowestKey = struck.minOfOrNull { it.key },
            highestKey = struck.maxOfOrNull { it.key },
            durationMs = if (independent) timeline(i).durationMicros / 1000 else null,
        )
    }
    return MidiSummary(
        title = if (independent) null else tracks.firstOrNull()?.firstText(MidiEvent.Text.TRACK_NAME),
        durationMs = if (independent) null else timeline().durationMicros / 1000,
        tempos = inOrder(), meters = inOrder(), keys = inOrder(), tracks = summaries,
    )
}

private inline fun <reified T : MidiEvent> MidiFile.inOrder(): List<T> =
    tracks.flatMap { it.events.filterIsInstance<T>() }.sortedBy { it.tick }

private fun List<MidiTrack>.programs(): Map<Int, List<Int>> =
    flatMap { it.events.filterIsInstance<MidiEvent.ProgramChange>() }.groupBy({ it.channel }, { it.program }).mapValues { it.value.distinct() }

private fun MidiTrack.firstText(type: Int): String? =
    events.firstNotNullOfOrNull { (it as? MidiEvent.Text)?.takeIf { t -> t.type == type }?.text?.trim()?.ifEmpty { null } }

object GeneralMidi {
    /** Level 1 sound names by program, 0 to 127. */
    val PROGRAMS: List<String> = """
        Acoustic Grand Piano|Bright Acoustic Piano|Electric Grand Piano|Honky-tonk Piano|Electric Piano 1|Electric Piano 2|Harpsichord|Clavinet
        Celesta|Glockenspiel|Music Box|Vibraphone|Marimba|Xylophone|Tubular Bells|Dulcimer
        Drawbar Organ|Percussive Organ|Rock Organ|Church Organ|Reed Organ|Accordion|Harmonica|Tango Accordion
        Acoustic Guitar (nylon)|Acoustic Guitar (steel)|Electric Guitar (jazz)|Electric Guitar (clean)|Electric Guitar (muted)|Overdriven Guitar|Distortion Guitar|Guitar Harmonics
        Acoustic Bass|Electric Bass (finger)|Electric Bass (pick)|Fretless Bass|Slap Bass 1|Slap Bass 2|Synth Bass 1|Synth Bass 2
        Violin|Viola|Cello|Contrabass|Tremolo Strings|Pizzicato Strings|Orchestral Harp|Timpani
        String Ensemble 1|String Ensemble 2|Synth Strings 1|Synth Strings 2|Choir Aahs|Voice Oohs|Synth Voice|Orchestra Hit
        Trumpet|Trombone|Tuba|Muted Trumpet|French Horn|Brass Section|Synth Brass 1|Synth Brass 2
        Soprano Sax|Alto Sax|Tenor Sax|Baritone Sax|Oboe|English Horn|Bassoon|Clarinet
        Piccolo|Flute|Recorder|Pan Flute|Blown Bottle|Shakuhachi|Whistle|Ocarina
        Lead 1 (square)|Lead 2 (sawtooth)|Lead 3 (calliope)|Lead 4 (chiff)|Lead 5 (charang)|Lead 6 (voice)|Lead 7 (fifths)|Lead 8 (bass + lead)
        Pad 1 (new age)|Pad 2 (warm)|Pad 3 (polysynth)|Pad 4 (choir)|Pad 5 (bowed)|Pad 6 (metallic)|Pad 7 (halo)|Pad 8 (sweep)
        FX 1 (rain)|FX 2 (soundtrack)|FX 3 (crystal)|FX 4 (atmosphere)|FX 5 (brightness)|FX 6 (goblins)|FX 7 (echoes)|FX 8 (sci-fi)
        Sitar|Banjo|Shamisen|Koto|Kalimba|Bagpipe|Fiddle|Shanai
        Tinkle Bell|Agogo|Steel Drums|Woodblock|Taiko Drum|Melodic Tom|Synth Drum|Reverse Cymbal
        Guitar Fret Noise|Breath Noise|Seashore|Bird Tweet|Telephone Ring|Helicopter|Applause|Gunshot
    """.trim().lines().flatMap { it.trim().split('|') }
}
