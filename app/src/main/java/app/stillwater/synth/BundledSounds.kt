package app.stillwater.synth

import android.content.Context
import java.io.FileInputStream
import java.nio.channels.FileChannel

/**
 * The sound set that ships with the app: FluidR3 Mono (MIT), chosen by the owner for its size and clear licence. To
 * change it, replace the asset (an .sf2 or .sf3), its licence text and its line in `OpenSourceNotices`.
 */
object BundledSounds {
    const val ASSET = "soundfont/FluidR3Mono_GM.sf3"

    /** Maps the set straight from the APK, where it is stored uncompressed, instead of copying it to memory. */
    fun open(context: Context, decoder: SampleDecoder = VorbisSampleDecoder()): SoundFont =
        context.assets.openFd(ASSET).use { fd ->
            FileInputStream(fd.fileDescriptor).channel.use { file ->
                SoundFont.read(file.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.length), decoder)
            }
        }
}
