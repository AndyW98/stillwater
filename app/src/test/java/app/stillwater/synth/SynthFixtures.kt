package app.stillwater.synth

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

const val RATE = 44_100

fun Synth.play(frames: Int) = FloatArray(frames).also { render(it, 0, frames) }

fun FloatArray.rms(from: Int = 0, to: Int = size): Double {
    var sum = 0.0
    for (i in from until to) sum += this[i] * this[i].toDouble()
    return sqrt(sum / (to - from))
}

/** The strength of [hz] in this audio (one Fourier bin). */
fun FloatArray.strength(hz: Double, from: Int = 0, to: Int = size): Double {
    var re = 0.0
    var im = 0.0
    for (i in from until to) {
        val w = 0.5 - 0.5 * cos(2 * PI * (i - from) / (to - from))
        re += w * this[i] * cos(2 * PI * hz * i / RATE); im += w * this[i] * sin(2 * PI * hz * i / RATE)
    }
    return 4 * sqrt(re * re + im * im) / (to - from)
}

/** The strongest pitch near [key], in MIDI key numbers, to about a cent. */
fun FloatArray.pitchNear(key: Double, from: Int = 0, to: Int = size): Double =
    (-150..150).map { key + it / 100.0 }.maxBy { strength(440 * Math.pow(2.0, (it - 69) / 12), from, to) }

fun hz(key: Int) = 440 * Math.pow(2.0, (key - 69) / 12.0)

/** The largest step between two frames: a click stands far above the music's own. */
fun FloatArray.largestStep(from: Int = 1, to: Int = size) = (from until to).maxOf { abs(this[it] - this[it - 1]) }

/** A looped sine at key 69, 100 frames a cycle, as an instrument with the given generators. */
fun sineRegion(vararg set: Pair<Int, Int>, keys: IntRange = 0..127, velocities: IntRange = 0..127): Region {
    val sample = Sample("sine", 44_000, 69, 0, 100, 900, ShortArray(1000) { (sin(2 * PI * it / 100) * 20_000).toInt().toShort() })
    return Region(keys, velocities, sample, Gen.defaults().also { g -> g[Gen.SAMPLE_MODES] = 1; for ((k, v) in set) g[k] = v })
}

class FakeSounds(private val find: (bank: Int, program: Int) -> List<Region>) : SoundSet {
    constructor(vararg regions: Region) : this({ _, _ -> regions.toList() })
    override val name = "Fake"
    val prepared = ArrayList<Set<NoteUse>>()
    override fun regions(bank: Int, program: Int) = find(bank, program)
    override fun prepare(notes: Set<NoteUse>) { prepared += notes }
}

/** Writes a tiny SoundFont, record by record. */
class SoundFontBuilder(private val compressed: Boolean = false) {
    class Zone(val gens: List<Pair<Int, Int>>, val mods: List<IntArray> = emptyList())
    private class Smp(val name: String, val data: ByteArray, val loopStart: Int, val loopEnd: Int, val rate: Int, val root: Int, val correction: Int)
    private val samples = ArrayList<Smp>()
    private val instruments = ArrayList<List<Zone>>()
    private val presets = ArrayList<Triple<String, Pair<Int, Int>, List<Zone>>>()

    fun sample(name: String, pcm: ShortArray, loopStart: Int, loopEnd: Int, rate: Int = RATE, root: Int = 60, correction: Int = 0) =
        sample(name, ByteBuffer.allocate(pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(pcm) }.array(), loopStart, loopEnd, rate, root, correction)
    fun sample(name: String, data: ByteArray, loopStart: Int, loopEnd: Int, rate: Int = RATE, root: Int = 60, correction: Int = 0) =
        apply { samples += Smp(name, data, loopStart, loopEnd, rate, root, correction) }
    fun instrument(vararg zones: Zone) = apply { instruments += zones.toList() }
    fun preset(name: String, bank: Int, program: Int, vararg zones: Zone) = apply { presets += Triple(name, bank to program, zones.toList()) }

    private class Out { val o = ByteArrayOutputStream()
        fun u16(v: Int) = apply { o.write(v and 0xFF); o.write(v shr 8 and 0xFF) }
        fun u32(v: Int) = apply { u16(v and 0xFFFF); u16(v ushr 16) }
        fun name(s: String) = apply { o.write(s.toByteArray().copyOf(20)) }
        fun raw(b: ByteArray) = apply { o.write(b) }
    }

    private fun chunk(id: String, body: ByteArray) =
        Out().raw(id.toByteArray()).u32(body.size).raw(body).raw(ByteArray(body.size and 1)).o.toByteArray()

    private fun zones(all: List<List<Zone>>, bag: String, mod: String, gen: String): Pair<List<Int>, ByteArray> {
        val bags = Out(); val mods = Out(); val gens = Out()
        var b = 0; var m = 0; var g = 0
        val starts = all.map { list ->
            b.also { for (z in list) { bags.u16(g).u16(m); b++; z.gens.forEach { (k, v) -> gens.u16(k).u16(v); g++ }; z.mods.forEach { x -> x.forEach { mods.u16(it) }; m++ } } }
        } + b
        bags.u16(g).u16(m); mods.raw(ByteArray(10)); gens.raw(ByteArray(4))
        return starts to chunk(bag, bags.o.toByteArray()) + chunk(mod, mods.o.toByteArray()) + chunk(gen, gens.o.toByteArray())
    }

    fun bytes(): ByteArray {
        val audio = Out(); val shdr = Out()
        for (s in samples) {
            val at = audio.o.size()
            audio.raw(s.data)
            val unit = if (compressed) 1 else 2
            val base = if (compressed) 0 else at / 2
            shdr.name(s.name).u32(at / unit).u32((at + s.data.size) / unit).u32(base + s.loopStart).u32(base + s.loopEnd).u32(s.rate)
            shdr.raw(byteArrayOf(s.root.toByte(), s.correction.toByte())).u16(0).u16(if (compressed) 17 else 1)
            if (!compressed) audio.raw(ByteArray(92))
        }
        shdr.raw(ByteArray(46))
        val (pb, presetZones) = zones(presets.map { it.third }, "pbag", "pmod", "pgen")
        val (ib, instrumentZones) = zones(instruments, "ibag", "imod", "igen")
        val phdr = Out()
        presets.forEachIndexed { i, p -> phdr.name(p.first).u16(p.second.second).u16(p.second.first).u16(pb[i]).u32(0).u32(0).u32(0) }
        phdr.name("EOP").u16(0).u16(0).u16(pb.last()).u32(0).u32(0).u32(0)
        val inst = Out()
        instruments.indices.forEach { inst.name("i$it").u16(ib[it]) }
        inst.name("EOI").u16(ib.last())
        val info = "INFO".toByteArray() + chunk("INAM", "Test set\u0000".toByteArray())
        val sdta = "sdta".toByteArray() + chunk("smpl", audio.o.toByteArray())
        val pdta = "pdta".toByteArray() + chunk("phdr", phdr.o.toByteArray()) + presetZones + chunk("inst", inst.o.toByteArray()) +
            instrumentZones + chunk("shdr", shdr.o.toByteArray())
        return chunk("RIFF", "sfbk".toByteArray() + chunk("LIST", info) + chunk("LIST", sdta) + chunk("LIST", pdta))
    }
}
