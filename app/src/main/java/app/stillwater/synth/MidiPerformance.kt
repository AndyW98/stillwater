package app.stillwater.synth

import app.stillwater.midi.MidiDivision
import app.stillwater.midi.MidiEvent
import app.stillwater.midi.MidiFile
import app.stillwater.midi.MidiFormat
import app.stillwater.midi.MidiTimeline
import app.stillwater.midi.timeline
import app.stillwater.score.Meter
import kotlin.math.roundToLong

private const val BANK_SELECT = 0

/** More than two days of beats at 60 to the minute: a file claiming a longer silence gets no clicks for the rest. */
private const val MAX_BEATS = 200_000

/**
 * This file ready to play, with its tracks merged and its tempo changes applied. A file of independent patterns
 * plays one [track] at a time. Slow for a large file: call it off the main thread.
 */
fun MidiFile.performance(track: Int? = null): Performance {
    val timeline = timeline(track)
    val playing = if (track != null) listOf(tracks[track]) else tracks
    val out = Performance.Builder()
    val events = playing.flatMap { t -> t.events.filterIsInstance<MidiEvent.Channel>() }
    // A track can set up another track's channel, so at one moment instruments are chosen before anything sounds.
    for (e in events.sortedWith(compareBy({ it.tick }, { if (it.choosesInstrument) 0 else 1 }))) {
        val at = timeline.microsAt(e.tick)
        when (e) {
            is MidiEvent.NoteOn -> out.noteOn(at, e.channel, e.key, e.velocity)
            is MidiEvent.NoteOff -> out.noteOff(at, e.channel, e.key)
            is MidiEvent.KeyPressure -> out.keyPressure(at, e.channel, e.key, e.pressure)
            is MidiEvent.ControlChange -> out.control(at, e.channel, e.controller, e.value)
            is MidiEvent.ProgramChange -> out.program(at, e.channel, e.program)
            is MidiEvent.ChannelPressure -> out.channelPressure(at, e.channel, e.pressure)
            is MidiEvent.PitchBend -> out.pitchBend(at, e.channel, e.value)
        }
    }
    // Clock-timed files have no beats, and a pattern's metre is its own.
    (division as? MidiDivision.Ppq)?.let { d ->
        val signed = if (format == MidiFormat.INDEPENDENT) playing else tracks
        addBeats(out, timeline, d.ticksPerQuarter, signed.flatMap { it.events.filterIsInstance<MidiEvent.TimeSignature>() })
    }
    return out.build(timeline.durationMicros)
}

private val MidiEvent.Channel.choosesInstrument get() =
    this is MidiEvent.ProgramChange || (this is MidiEvent.ControlChange && controller == BANK_SELECT)

/** 4/4 until the file says otherwise. A time signature always starts a bar, even one that cuts the last bar short. */
private fun addBeats(out: Performance.Builder, timeline: MidiTimeline, ticksPerQuarter: Int, signatures: List<MidiEvent.TimeSignature>) {
    val changes = sortedMapOf(0L to Meter.COMMON)
    for (s in signatures) if (s.numerator >= 1 && s.denominator >= 1) changes[s.tick] = Meter(s.numerator, s.denominator)
    val starts = changes.entries.toList()
    var count = 0
    starts.forEachIndexed { i, (start, meter) ->
        val end = starts.getOrNull(i + 1)?.key ?: timeline.endTick
        val length = ticksPerQuarter * 4.0 / meter.beatType
        var beat = 0
        while (count < MAX_BEATS) {
            val tick = start + (beat * length).roundToLong()
            if (tick >= end) break
            out.beat(timeline.microsAt(tick), beat % meter.beats, meter)
            beat++; count++
        }
    }
}
