package app.stillwater.synth

import android.content.Context
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * The sound set that ships with the app: FluidR3 Mono (MIT), chosen by the owner for its size and clear licence. To
 * change it, replace the asset (an .sf2 or .sf3), its licence text and its line in `OpenSourceNotices`.
 */
object BundledSounds {
    /** The set, opened when a piece is first played and dropped, with every sample it loaded, by whoever holds it. */
    fun whenNeeded(open: () -> SoundSet): SoundSet = object : SoundSet {
        private val set by lazy(open)
        override val name get() = set.name
        override fun regions(bank: Int, program: Int) = set.regions(bank, program)
        override fun prepare(notes: Set<NoteUse>) = set.prepare(notes)
    }

    const val ASSET = "soundfont/FluidR3Mono_GM.sf3"

    /** Maps the set straight from the APK, where it is stored uncompressed, instead of copying it to memory. */
    fun open(context: Context, decoder: SampleDecoder = VorbisSampleDecoder()): SoundFont =
        context.assets.openFd(ASSET).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { file ->
                SoundFont.read(file.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length), decoder)
            }
        }
}
