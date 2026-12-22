package app.stillwater.ai.models

/** One line of Settings → About → Open-source licences. */
data class OpenSourceNotice(val name: String, val licence: String, val url: String, val detail: String)

/**
 * What Settings → About → Open-source licences lists: the engines and instrument sounds built into the app
 * and the models it can download (only for use cases it offers). Engines of later phases are added with them.
 */
object OpenSourceNotices {
    val engines = listOf(
        OpenSourceNotice("ggml", "MIT", "https://github.com/ggml-org/ggml", "Machine-learning library under every engine"),
        OpenSourceNotice(
            "BSRoformer.cpp", "MIT", "https://github.com/chenmozhijin/BSRoformer.cpp",
            "Part isolation engine (vendored, with changes)",
        ),
        OpenSourceNotice("whisper.cpp", "MIT", "https://github.com/ggml-org/whisper.cpp", "Speech to text engine (v1.9.6)"),
        OpenSourceNotice("llama.cpp", "MIT", "https://github.com/ggml-org/llama.cpp/blob/v1.1.0/LICENSE", "On-device chat engine (v1.1.0)"),
        OpenSourceNotice("TTS.cpp", "MIT", "https://github.com/mmwillet/TTS.cpp/blob/c04c77a/LICENSE", "Kokoro speech synthesis engine"),
        OpenSourceNotice("OpenSheetMusicDisplay", "BSD-3-Clause", "https://github.com/opensheetmusicdisplay/opensheetmusicdisplay", "MusicXML viewer (v3.0.0; bundles VexFlow, JSZip and pako, MIT)"),
        OpenSourceNotice("FluidR3 Mono", "MIT", "https://github.com/musescore/MuseScore/blob/2.1/share/sound/FluidR3Mono_License.md", "Instrument sounds for MIDI (v2.312; Frank Wen, Michael Cowgill, Ethan Winer and Michael Schorsch)"),
    )

    /** Downloadable default models, each once, with the use cases it serves. */
    fun models(): List<OpenSourceNotice> = UseCase.entries.filter { it.available }
        .groupBy { ModelRegistry.defaultFor(it) }
        .map { (spec, uses) ->
            OpenSourceNotice(spec.name, spec.licence.name, spec.licence.url, "For: ${uses.joinToString { it.title }} · ${spec.sourceUrl}")
        } + ModelRegistry.compactChatModel.let { spec ->
            OpenSourceNotice(spec.name, spec.licence.name, spec.licence.url, "For: Chat on this device · ${spec.sourceUrl}")
        }
}
