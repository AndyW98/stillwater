package app.stillwater.synth

import java.nio.ByteBuffer
import java.nio.ByteOrder

class SoundFontException(message: String) : Exception(message)

/** Decodes one compressed SF3 sample (an Ogg Vorbis file) to mono PCM16. */
fun interface SampleDecoder {
    fun decode(ogg: ByteArray): ShortArray
}

/**
 * A SoundFont 2 bank, or an SF3 one, whose samples are Ogg Vorbis and need [decoder]. Reading it only indexes the
 * file; [prepare] loads the samples a piece uses, because a whole set can be over 100 MB once decoded.
 *
 * [data] can be a mapped file and must stay readable while the set is in use.
 */
class SoundFont private constructor(
    override val name: String, private val data: ByteBuffer, private val decoder: SampleDecoder?,
    private val sampleStart: Int, private val sampleBytes: Int,
    private val headers: List<SampleHeader>, private val presets: Map<Int, Preset>,
) : SoundSet {
    private class SampleHeader(val sample: Sample, val start: Long, val end: Long, val compressed: Boolean)
    private class Zone(val generators: Map<Int, Int>, val modulators: List<Modulator>)
    private class Preset(val name: String, val zones: List<Zone>, val instruments: List<List<Zone>>) {
        @Volatile var regions: List<Region>? = null
    }

    val presetCount: Int get() = presets.size

    /** The instrument's name in the file, or null when the set has no such preset. */
    fun presetName(bank: Int, program: Int): String? = presets[bank shl 8 or program]?.name

    override fun regions(bank: Int, program: Int): List<Region> {
        val preset = find(bank, program) ?: return emptyList()
        return preset.regions ?: build(preset).also { preset.regions = it }
    }

    /** A missing variation falls back to the standard instrument, and a missing drum kit to the standard kit. */
    private fun find(bank: Int, program: Int): Preset? {
        presets[bank shl 8 or program]?.let { return it }
        return if (bank == SoundSet.PERCUSSION_BANK) presets[bank shl 8] else presets[program] ?: presets[0]
    }

    override fun prepare(notes: Set<NoteUse>) {
        val needed = notes.flatMapTo(HashSet()) { n ->
            regions(n.bank, n.program).filter { it.matches(n.key, n.velocity) }.map { it.sample }
        }
        for (h in headers) if (h.sample in needed && h.sample.pcm == null) h.sample.pcm = load(h)
    }

    private fun load(h: SampleHeader): ShortArray {
        if (h.compressed) {
            val decoder = decoder ?: throw SoundFontException("$name has compressed samples and no decoder")
            val from = h.start.coerceIn(0, sampleBytes.toLong()).toInt()
            val ogg = ByteArray((h.end.coerceIn(from.toLong(), sampleBytes.toLong()) - from).toInt())
            slice(sampleStart + from, ogg.size).get(ogg)
            return closeLoop(decoder.decode(ogg), h.sample)
        }
        val from = h.start.coerceIn(0, sampleBytes / 2L).toInt()
        val pcm = ShortArray((h.end.coerceIn(from.toLong(), sampleBytes / 2L) - from).toInt())
        slice(sampleStart + from * 2, pcm.size * 2).asShortBuffer().get(pcm)
        return pcm
    }

    /**
     * Vorbis decoders disagree about a file's last few hundred frames, and one that stops short of the loop's end
     * would leave a held note with no loop at all. The missing end of the loop is what comes before its start.
     */
    private fun closeLoop(pcm: ShortArray, sample: Sample): ShortArray {
        val length = sample.loopEnd - sample.loopStart
        val missing = sample.loopEnd - pcm.size
        if (length < 2 || missing !in 1..MAX_MISSING || pcm.size < length) return pcm
        return pcm.copyOf(sample.loopEnd).also { for (i in pcm.size until it.size) it[i] = it[i - length] }
    }

    private fun slice(at: Int, size: Int): ByteBuffer = data.duplicate().run {
        clear(); position(at); limit(at + size); slice().order(ByteOrder.LITTLE_ENDIAN)
    }

    /** Preset values are added to instrument values (section 9.4), and key and velocity ranges are intersected. */
    private fun build(preset: Preset): List<Region> = preset.zones.flatMapIndexed { i, outer ->
        preset.instruments[i].mapNotNull { inner ->
            val keys = overlap(outer.range(Gen.KEY_RANGE), inner.range(Gen.KEY_RANGE)) ?: return@mapNotNull null
            val velocities = overlap(outer.range(Gen.VELOCITY_RANGE), inner.range(Gen.VELOCITY_RANGE)) ?: return@mapNotNull null
            val header = headers.getOrNull(inner.generators.getValue(Gen.SAMPLE_ID)) ?: return@mapNotNull null
            val g = Gen.defaults()
            for ((k, v) in inner.generators) if (k < g.size) g[k] = v
            for ((k, v) in outer.generators) if (k < g.size && k !in Gen.INSTRUMENT_ONLY) g[k] += v
            val modulators = Modulator.DEFAULTS.replacedBy(inner.modulators) + outer.modulators
            Region(keys, velocities, header.sample, g, modulators)
        }
    }

    private fun Zone.range(gen: Int): IntRange = generators[gen]?.let { (it and 0xFF)..(it shr 8 and 0xFF) } ?: 0..127

    private fun overlap(a: IntRange, b: IntRange): IntRange? =
        (maxOf(a.first, b.first)..minOf(a.last, b.last)).takeUnless { it.isEmpty() }

    companion object {
        /** One long Vorbis block. */
        private const val MAX_MISSING = 2048
        private const val COMPRESSED = 0x10
        private const val ROM = 0x8000

        /** @throws SoundFontException when [data] isn't a usable SoundFont. */
        fun read(data: ByteBuffer, decoder: SampleDecoder? = null): SoundFont = try {
            Reader(data, decoder).read()
        } catch (e: IndexOutOfBoundsException) {
            throw SoundFontException("The SoundFont is damaged: ${e.message}")
        } catch (e: java.nio.BufferUnderflowException) {
            throw SoundFontException("The SoundFont ends too early")
        }

        private fun List<Modulator>.replacedBy(own: List<Modulator>) = filterNot { d -> own.any(d::sameAs) } + own
    }

    private class Chunk(val at: Int, val size: Int)

    private class Reader(data: ByteBuffer, private val decoder: SampleDecoder?) {
        private val b: ByteBuffer = data.duplicate().apply { clear() }.order(ByteOrder.LITTLE_ENDIAN)
        private val chunks = HashMap<String, Chunk>()

        private fun id(at: Int) = String(CharArray(4) { (b.get(at + it).toInt() and 0xFF).toChar() })
        private fun u8(at: Int) = b.get(at).toInt() and 0xFF
        private fun u16(at: Int) = b.getShort(at).toInt() and 0xFFFF
        private fun u32(at: Int) = b.getInt(at).toLong() and 0xFFFFFFFFL
        private fun text(at: Int, max: Int): String =
            (0 until max).map { u8(at + it).toChar() }.takeWhile { it != '\u0000' }.joinToString("").trim()

        private fun scan(from: Int, to: Int, visit: (String, Chunk) -> Unit) {
            var p = from
            while (p + 8 <= to) {
                val size = u32(p + 4)
                if (p + 8 + size > to) throw SoundFontException("The SoundFont ends too early")
                visit(id(p), Chunk(p + 8, size.toInt()))
                p += 8 + size.toInt() + (size.toInt() and 1)
            }
        }

        private fun chunk(id: String) = chunks[id] ?: throw SoundFontException("The SoundFont has no $id data")

        /** Each list ends with a terminal record that only marks where the previous one stops. */
        private fun count(id: String, record: Int): Int {
            val c = chunk(id)
            if (c.size % record != 0 || c.size < record) throw SoundFontException("The SoundFont's $id data is damaged")
            return c.size / record - 1
        }

        fun read(): SoundFont {
            if (b.limit() < 12 || id(0) != "RIFF" || id(8) != "sfbk") throw SoundFontException("This isn't a SoundFont")
            scan(12, b.limit()) { id, c -> if (id == "LIST") scan(c.at + 4, c.at + c.size) { inner, x -> chunks[inner] = x } }
            val samples = chunk("smpl")
            val headers = List(count("shdr", 46)) { header(chunk("shdr").at + it * 46) }
            val inst = chunk("inst")
            val instruments = List(count("inst", 22)) { i ->
                zones("ibag", "igen", "imod", u16(inst.at + i * 22 + 20), u16(inst.at + i * 22 + 42), Gen.SAMPLE_ID)
            }
            val phdr = chunk("phdr")
            val presets = HashMap<Int, Preset>()
            repeat(count("phdr", 38)) { i ->
                val at = phdr.at + i * 38
                val zones = zones("pbag", "pgen", "pmod", u16(at + 24), u16(at + 62), Gen.INSTRUMENT)
                val used = zones.map { instruments.getOrNull(it.generators.getValue(Gen.INSTRUMENT)).orEmpty() }
                presets.putIfAbsent(u16(at + 22) shl 8 or u16(at + 20), Preset(text(at, 20), zones, used))
            }
            if (presets.isEmpty()) throw SoundFontException("The SoundFont has no instruments")
            val name = chunks["INAM"]?.let { text(it.at, it.size) }.orEmpty().ifEmpty { "SoundFont" }
            return SoundFont(name, b, decoder, samples.at, samples.size, headers, presets)
        }

        private fun header(at: Int): SampleHeader {
            val type = u16(at + 44)
            val compressed = type and COMPRESSED != 0
            val start = u32(at + 20)
            // SF3 counts loop points from the sample's own start, SF2 from the start of all samples.
            val base = if (compressed) 0 else start
            val root = u8(at + 40).let { if (it > 127) 60 else it }
            val sample = Sample(
                text(at, 20), u32(at + 36).coerceIn(400, 192_000).toInt(), root, b.get(at + 41).toInt(),
                (u32(at + 28) - base).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
                (u32(at + 32) - base).coerceIn(0, Int.MAX_VALUE.toLong()).toInt(),
            )
            // A ROM sample's audio lives in a sound card: it stays silent.
            if (type and ROM != 0) sample.pcm = ShortArray(0)
            return SampleHeader(sample, start, u32(at + 24), compressed)
        }

        /**
         * The zones in bags [from] until [to]. A zone without the [link] generator is only valid first, where it holds
         * defaults for the others.
         */
        private fun zones(bags: String, gens: String, mods: String, from: Int, to: Int, link: Int): List<Zone> {
            val bag = chunk(bags)
            val bagCount = count(bags, 4)
            if (from > to || to > bagCount) throw SoundFontException("The SoundFont's $bags data is damaged")
            var global = Zone(emptyMap(), emptyList())
            val result = ArrayList<Zone>()
            for (i in from until to) {
                val g = generators(gens, u16(bag.at + i * 4), u16(bag.at + i * 4 + 4), link)
                val m = modulators(mods, u16(bag.at + i * 4 + 2), u16(bag.at + i * 4 + 6))
                if (link in g) result += Zone(global.generators + g, global.modulators.replacedBy(m))
                else if (i == from) global = Zone(g, m)
            }
            return result
        }

        private fun generators(id: String, from: Int, to: Int, link: Int): Map<Int, Int> {
            val c = chunk(id)
            if (from > to || to > c.size / 4) throw SoundFontException("The SoundFont's $id data is damaged")
            val result = HashMap<Int, Int>()
            for (i in from until to) {
                val gen = u16(c.at + i * 4)
                val at = c.at + i * 4 + 2
                result[gen] = if (gen == Gen.KEY_RANGE || gen == Gen.VELOCITY_RANGE || gen == link) u16(at) else b.getShort(at).toInt()
                if (gen == link) break // anything after it is to be ignored
            }
            return result
        }

        private fun modulators(id: String, from: Int, to: Int): List<Modulator> {
            val c = chunk(id)
            if (from > to || to > c.size / 10) throw SoundFontException("The SoundFont's $id data is damaged")
            return (from until to).map { c.at + it * 10 }.mapNotNull { at ->
                val target = u16(at + 2)
                // A target with the top bit set is another modulator; those chains aren't followed.
                if (target >= Gen.COUNT) null
                else Modulator(u16(at), target, b.getShort(at + 4).toInt(), u16(at + 6), u16(at + 8) == 2)
            }
        }
    }
}
