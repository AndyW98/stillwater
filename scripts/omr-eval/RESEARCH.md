# OMR research for Stillwater issue #50

Research snapshot, 2026-11-30. The earlier local OMR measurements and corpus are in [README.md](README.md).

## 1. Field survey

### Papers

**OmniScore-Bench.** Strict Table S9 results below are OMR normalized edit distance / character error rate, multiplied by 100. NED compares notation derived from MusicXML. CER here is calculated on a derived ABC sequence, so the table does not compare ABC generation with direct XML generation. A dash is an incomplete aggregate. T4.1 is monophonic excerpts, T4.2 single-staff polyphony, and T4.3 whole pages across mixed textures. The whole-page column is not a piano-only score. GPT-6 Astra had the lowest NED in all three columns. On multipage input Claude Opus 5.5 instead led NED at 39.9, versus Astra at 50.6. This supports explicitly measuring target scope, rather than using a piano aggregate to predict solo-wind results. [Paper, Tables S9–S10 and §4.2.6](https://arxiv.org/html/2611.17870)

| Paper model | T4.1 | T4.2 | T4.3 |
|---|---:|---:|---:|
| DeepSeek V4.1 Flash | 89.6 / 66.1 | 86.1 / 67.6 | 86.4 / 68.7 |
| Qwen 3.7 Plus | 90.8 / 72.2 | 89.9 / — | 91.8 / 84.2 |
| Qwen 3.8 Max | 81.1 / 59.6 | 81.1 / 59.9 | 76.1 / 65.8 |
| Kimi K3 | 71.7 / 57.8 | 69.3 / 61.2 | 70.9 / 62.4 |
| Kimi K3.1 Pro | 64.4 / 53.2 | 64.1 / 59.0 | 62.8 / 56.3 |
| GLM 5.3 Flash | 89.6 / 73.7 | 86.9 / — | 83.7 / — |
| Claude Fable 5.1 | 64.4 / 51.9 | 69.2 / 59.0 | 59.3 / 52.5 |
| Claude Opus 5.5 | 46.3 / 45.4 | 55.1 / 51.9 | 43.5 / 47.8 |
| Gemini 3.8 Flash | 84.4 / 58.9 | 79.8 / 61.7 | 85.7 / 77.6 |
| Gemini 4 Argon | 46.2 / 34.3 | 29.0 / 34.0 | 52.0 / 44.5 |
| GPT-6.1 Sol | 28.0 / 30.8 | 23.5 / 30.5 | 30.5 / — |
| GPT-6 Astra | 23.5 / 27.4 | 21.4 / 29.5 | 26.8 / 33.8 |

**WoRMS 2026, Luna-Barahona et al.** The programme confirms the title. GitHub's REST API confirmed the bibliography entry and abstract. The full workshop paper and its tables were not verified. The author's accessible Alicante poster is a related primary source. It tests questions about images rather than end-to-end MusicXML transcription. Its easy/medium/hard table reports Claude 80/92/85 and GPT 66/91/93, percentages. These poster values should not be treated as WoRMS transcription results. [Programme](https://sites.google.com/view/worms2026/programme) · [Bibliography issue](https://github.com/OMR-Research/omr-research.github.io/issues/2) · [Author poster PDF](https://web.ua.es/en/phdinf/documentos/jdi-2026/noelialunabarahona.pdf)

**LEGATO 2.** YOLOv8m (about 26M parameters) crops systems. The recognizer retains the Llama 3.2 Vision encoder and trains a smaller decoder and projection, 113.7M trainable parameters. That figure excludes the frozen encoder. It emits system-level ABC conditioned on preceding systems. Table 1 OMR-NED, lower is better, is shown below. GPT is used in comprehension comparisons, and Table 1 does not report GPT, Claude or Qwen recognition baselines. The published LEGATO 2 repository is gated and is labelled llama3.2-and-agpl-3.0. Its files list a 1.9 GB recognizer and a 52 MB segmenter. [LEGATO 2 files and access terms](https://huggingface.co/guang-yang/legato-2/tree/main) [LEGATO 2 paper, Table 1 and Appendix A](https://arxiv.org/html/2607.05769) · [LEGATO 1 card and files](https://huggingface.co/guangyangmusic/legato/tree/main)

| Corpus | Audiveris | Gemini 3.1 Pro | LEGATO 1 | LEGATO 2 |
|---|---:|---:|---:|---:|
| PDMX-Synth | 56.3 | 90.3 | 28.6 | 23.5 |
| Rendered quartets | 64.6 | 93.5 | 32.9 | 17.1 |
| Camera quartets | 75.4 | 94.1 | 58.2 | 31.6 |
| Rendered Lieder | 76.9 | 90.9 | 39.5 | 27.6 |
| Camera Lieder | 85.8 | 91.7 | 44.9 | 43.6 |
| IMSLP piano | 71.5 | 89.1 | 44.3 | 34.2 |

**Full-Page OMR of Handwritten Monophonic Scores.** A holistic Sheet Music Transformer with typeset synthetic pretraining scored 31.6 ± 9.9, 32.8 ± 8.7 and 26.9 ± 3.4% SER on FMT-C, FMT-M and Jazzmus, respectively, in ten-fold validation. Handwritten-style pretraining scored 38.4 ± 10.4, 32.9 ± 5.2 and 30.6 ± 3.1%. This is handwritten repertoire, with a different metric from OMR-NED. The paper is CC BY 4.0. A paper licence does not identify a code or weight grant, and I did not verify one for this experiment. [Paper, Table 2](https://arxiv.org/html/2609.05662)

**Sheet Music Benchmark.** The authors' five-fold SMT baseline with kern reports OMR-NED / SER of 94.1 / 57.1 for monophony, 57.4 / 31.4 for pianoform, 92.3 / 39.8 for quartets, and 89.6 / 60.2 for other textures. The corresponding ekern NED is 98.8, 77.2, 93.3 and 93.7. These are reference baselines, not a current universal leaderboard. LEGATO 2's lower results above are on different corpora. [Paper, Tables 2–3](https://arxiv.org/html/2506.10488) · [MusicDiff implementation](https://github.com/gregchapman-dev/musicdiff)

### Commercial and community software

Prices below are observed listings, and capabilities are vendor claims unless stated otherwise. Where the vendor leaves the execution location, engine, or price undisclosed, the table says so.

| App | Recognition and export | Pricing evidence |
|---|---|---|
| Opuscan | Tutteo says it runs its own model in the cloud. PDF/photo to MusicXML or MIDI. | $9.99 for 30 page credits to start. [Vendor](https://www.opuscan.com/desktop/windows/) |
| Sheetlytic | Vendor claims on-device offline photo recognition to MusicXML. Engine undisclosed. | Listed as free. [Google Play](https://play.google.com/store/apps/details?id=verbosus.sheetlytic) |
| MuseScan | Vendor requires internet for recognition, with local editing and playback. Server inference is inferred. Engine undisclosed. MusicXML, MIDI, MP3, MP4 and PDF. | Paid entitlement or price unverified. [Google Play](https://play.google.com/store/apps/details?id=com.hmis.musescan) |
| PlayScore 2 | Photo/image/PDF recognition. On-device per the cited review. Engine implementation undisclosed. Professional tier exports MusicXML and MIDI. | Free download with Productivity and Professional subscriptions. [Vendor App Store listing](https://apps.apple.com/us/app/playscore-2/id1449591118) · [Review](https://www.sheetmusicapps.com/guides/pdf-to-musicxml/) |
| Sheet Music Scanner | Vendor lists camera/PDF import and MusicXML/MIDI export. Engine undisclosed and execution location unverified here. | US listing shows multiple Notation Scanner purchases, e.g. $4.99 and $22.99, with no mapping to entitlements in the price list. [Vendor listing](https://apps.apple.com/us/app/sheet-music-scanner/id884984324) |
| Newzik Maestria | Vendor advertises its Maestria AI conversion and MusicXML/MIDI export. Imported files sync to Newzik Cloud. The cited listing does not isolate where inference executes. | Vendor lists €29.99 and €49.99 options. Verify local terms and quotas before comparing per-page cost. [Vendor](https://newzik.com/en) |
| Soundslice | Upload-based PDF/photo conversion, inferred server-side. Engine undisclosed. MusicXML export on paid plans. | Plus $5/month or $50/year. [Scanner](https://www.soundslice.com/help/en/creating/pdf-import/293/overview/) · [Pricing](https://www.soundslice.com/plans/) |
| MuseScore PDF import | Hosted experimental PDF → MSCZ. MuseScore community describes an Audiveris-based service. MuseScore Studio can then export the resulting score. | Described as free in the support thread. [PDF import discussion](https://musescore.org/en/node/364671) · [Audiveris project](https://musescore.org/en/project/audiveris) |

### Intermediate format

Use MusicXML as interchange and measure direct MusicXML against ABC as a compact, single-staff generation target. ABC has empirical precedent with LEGATO 2; kern has precedent with SMT. Neither result isolates encoding from model training and segmentation, and the existing local SMT trial shows that a syntactically acceptable kern export can still contain no notes. MEI is useful for richer notation representation but adds a conversion step without evidence of better VLM output here. Test written pitch, meter, key, rests and span endpoints after conversion. Verovio supports Humdrum input, but its published output options omit MusicXML. [LEGATO 2 §2.3](https://arxiv.org/html/2607.05769#S2.SS3) · [SMB Table 2](https://arxiv.org/html/2506.10488) · [Verovio options](https://book.verovio.org/toolkit-reference/toolkit-options.html)

**Additional 2026 work.** Transcoda reports 18.46% OMR-NED on its synthetic test,
against LEGATO at 43.91%, and 63.97% on historical Polish scans, against SMT++
at 80.16%. The shift in absolute error is a reason to keep real wind scans
and phone capture as separate test groups. Measure for Measure releases a 184M
DINOv2-based recognizer and a measure-aligned metric to complement OMR-NED. The authors report zero-shot 6.38% MCR on SMB versus LEGATO at 35.92%, and 9.91% versus 56.23% on camera quartets. These are MCR results, with a different denominator from OMR-NED.
[Transcoda paper](https://arxiv.org/html/2605.10835) ·
[Measure for Measure source](https://github.com/tobiashornbogen/page-omr) ·
[ISMIR presentation](https://ismir2026program.ismir.net/poster_520.html)

## 2. Path A — local vision model

The owner selected local testing only. No OpenAI, Gemini, or Anthropic requests were made.
For a later comparison, the vendor-documented candidates on 2026-11-30 were GPT-6.2
Astra, Gemini 4 Argon and Claude Fable 5.2. Those are candidate IDs to verify against
a configured provider, not measured rankings on this corpus. No hosted cost per page
was incurred or estimated without a token trace. Provider cost per page would be the
sum of billed token counts times their respective verified rates, including any
billed reasoning or cache tokens. [OpenAI catalogue and pricing](https://developers.openai.com/api/docs/models) ·
[Gemini model and pricing](https://ai.google.dev/gemini-api/docs/pricing) ·
[Anthropic model and pricing](https://platform.claude.com/docs/en/models/fable-5-2/overview)

Tested **Qwen/Qwen3-VL-2B-Instruct-GGUF**, revision
52d6c8ffea26cc873ac5ad116f8631268d7eb503, Q4_K_M, with the F16 image projector.
The files measured 1,107,409,952 and 819,394,848 bytes, respectively, downloaded
anonymously. Qwen publishes the model under Apache-2.0. The localhost llama.cpp
server was build 11095, commit 58367713a. The harness used temperature zero and a
3,072-token output cap. No provider token charge applies to the local endpoint.
Electricity and hosting cost were not measured. [Pinned model files](https://huggingface.co/Qwen/Qwen3-VL-2B-Instruct-GGUF/tree/52d6c8ffea26cc873ac5ad116f8631268d7eb503) ·
[llama.cpp source](https://github.com/ggml-org/llama.cpp/tree/58367713a)

Prompt verbatim, with each of the two placeholders replaced by MusicXML or ABC:

> Transcribe the printed music in this image into {format}. Preserve written pitches, accidentals, octaves, key, time, clef, note lengths, rests, barlines, ties and slurs. Use the visible notation only and preserve the order of the music. Return one complete score as raw {format}, with no Markdown or explanation.

`vlm_eval.py` uses image data URLs in Chat Completions. It writes output text
and any parsed XML outside the repo. It converts ABC via music21, validates
event and structural fields, and uses the prior CPMS semantic scorer when a
matching reference exists. Exact-edition MusicXML for the scans and matching
wind-part phone photos were unavailable. The CPMS pair are real crops of the
same sight-singing excerpt, so phone results are crop results rather than
whole wind-page results. No local VLM accuracy can be calculated for invalid
outputs. Count those explicitly as failed drafts rather than omitting them.

Reproduce with llama-server pointed at the two local GGUFs, bound to localhost
on port 18150, with four host threads, 8,192 context and `-ngl 99`. With the
prior evaluation packages on PYTHONPATH, run:

    python scripts/omr-eval/vlm_eval.py ROOT --model Qwen3VL-2B-Instruct-Q4_K_M.gguf --results ROOT/qwen-vl/results.json

The completed run covers Rose pages 3–6, Andersen and Ferling pages 4–7, and two CPMS crops. All 28 requests reached the 3,072-token cap and failed parsing. Per-request timings, token counts and parser errors are in vlm-results.json. These results apply to the specified prompt and cap. Raising the cap and using system crops were unrun. Some photo ABC replies began with LilyPond-style commands, so there is also direct evidence of format confusion.

| Condition | Output | Parseable / requests | Reached token cap | Wall seconds per request |
|---|---|---:|---:|---:|
| photo_crop | ABC | 0/2 | 2 | 15.78–16.11 |
| photo_crop | MusicXML | 0/2 | 2 | 16.57–17.87 |
| scan | ABC | 0/12 | 12 | 21.28–23.48 |
| scan | MusicXML | 0/12 | 12 | 21.30–23.51 |

## 3. Path B — Score Reader on Android

### Pinned source and dependencies

Inspected and built the existing upstream checkout at
088935372f564b0a5e34e2a9cd0db78563e2ea5c. The main Java source tree contains
792 files, 349,053 total lines and 333,984 nonblank lines, counted locally.
The standalone build uses javac with release 17 and JDK-only compilation.
The built standalone JAR measured 7,585,552 bytes. On that JAR, jdeps reports
java.base, java.desktop and java.xml, and no third-party library dependency.
Tests and Android adapters are separate from those production classes.
[Pinned tree](https://github.com/Luckolite/Sheet-Music-Recognition/tree/088935372f564b0a5e34e2a9cd0db78563e2ea5c) ·
[Build script](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/scripts/build_java.py)

| Surface | What the source uses | Android impact and replacement estimate |
|---|---|---|
| Java language and libraries | Java 17 target, records, local var, switch expressions and pattern matching. Base library imports cover IO, NIO, collections, streams, concurrency, security, regex, compression, networking, text and math. | Compile with the app toolchain. Audit actual method references with D8 and an API 26 runtime. Source search finds 1,290 .toList() call sites across production source, including stream terminal operations. Check desugaring support or mechanically replace unsupported calls with an equivalent preserving mutability and null semantics. Check String.isBlank/strip, InputStream.readNBytes, and constructor references as well. Effort is moderate and touches shared source. [Android desugaring](https://developer.android.com/studio/write/java8-support-table) |
| Bitmap and glyph I/O | GlyphResources uses BufferedImage and ImageIO, NativeDynamicGlyphs and NativeOrnamentGlyphs consume BufferedImage, and MusicalOcr references ImageIO. | Android lacks this desktop module. Replace glyph decode with BitmapFactory or packed grayscale bytes and adapt the few consumers. The PNG resources and OFL notices can remain bundled. Effort is localized, with pixel parity tests. |
| Font rasterization | MeterFontMatcher uses Graphics2D, FontRenderContext, GlyphVector and byte rasters, and NativeOrnamentGlyphs renders desktop font candidates. | Replace runtime font drawing with a checked-in precomputed glyph atlas or Android Canvas/Typeface. Compare the fallback meter and ornaments on the same pages before adopting. Moderate effort, since pixel changes can change recognition. |
| CLI, filesystem and subprocesses | Main, NavigationBridge and PerformanceBridge use java.nio.file. The Python host launches the JVM, and optionally launches engraving/audio programs. | Keep the CLI out of the integration. Path/Files exist on API 26, but audit newer methods such as Files.writeString and replace any incompatible helpers with streams. In-process Android calls take byte arrays. Android's ProcessBuilder does not supply a desktop JVM, Python or LilyPond. Little effort for the CLI boundary, more for export parity. [Android Files API](https://developer.android.com/reference/java/nio/file/Files) |
| XML and UI | DOM Element/Node are used by MusicXmlDivisionGrid, MusicXmlWrittenDuration and TabGuitarXml. No Swing import was found in the main Java tree. | Android provides the DOM interfaces. Use an Android XML writer for the full score and test escaping, namespaces and schema output. The presence of Java XML helpers does not supply a full writer. [Android DOM](https://developer.android.com/reference/org/w3c/dom/package-summary) |
| Optional Android adapters | ML Kit text-recognition 16.0.1 and Play Services Tasks 18.2.0. Tests use JUnit 4.13.2 and AndroidX runner 1.6.2. The PDF text adapter requires API 35+. Standalone Java tests also use JUnit/Hamcrest and Gson. | Keep adapters optional. For API 26, rasterize PDFs with PdfRenderer and pass empty OCR annotations or supply a separately validated OCR implementation. ML Kit and its footprint are excluded from the size estimate. [Pinned adapter README](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/android-adapters/README.md) · [Android PdfRenderer](https://developer.android.com/reference/android/graphics/pdf/PdfRenderer) |

### Android runtime, export and packaging

The v4 FP16-storage TFLite file is 3,907,460 bytes. Inspecting the flatbuffer
found only ARG_MAX v1, CONCATENATION v1, CONV_2D v1, DEQUANTIZE v3,
MAX_POOL_2D v1, MUL v1, RESHAPE v1, RESIZE_NEAREST_NEIGHBOR v3 and
STRIDED_SLICE v1. No custom op is used by the inspected graph. CPU desktop
LiteRT ran the model. Android compatibility is inferred from the builtin
graph and runtime, pending a real Android inference smoke test.
The published input is float32 NCHW [1,3,320,320], and the output is an int64
label plane. Reproduce the upstream grayscale normalization, resize, tiling
and merge rather than feeding a raw camera bitmap directly.
[Model card](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/models/MODEL_CARD.md) ·
[Google LiteRT Android](https://developers.google.com/edge/litert/android)

A specific candidate is com.google.ai.edge.litert:litert:1.4.2 plus its
transitive litert-api:1.4.2. The downloaded AAR is 8,305,790 bytes across
ABIs. Its arm64 native library is 4,475,256 bytes unpacked, 1,820,761
bytes compressed in the AAR. Its manifest declares minSdk 21.
Model plus uncompressed arm64 native library alone is about 8.38 MB.
Actual APK delta is unmeasured and also depends on DEX, ABI splits, packing,
glyphs, OCR and R8. The 7.59 MB desktop JAR is a separate size measurement.
[AAR](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert/1.4.2/litert-1.4.2.aar) ·
[POM and Apache licence](https://dl.google.com/dl/android/maven2/com/google/ai/edge/litert/litert/1.4.2/litert-1.4.2.pom)

SheetInterpreter.analyze(labels, gray, width, height) returns structured
ScorePageInterpretation. Python currently rasterizes PDFs with PDFium,
runs tiling and OCR, handles document-level state and assembles MusicXML.
Java also has a separate optional OCR path and XML editing helpers. The
public analyze API does not emit a complete MusicXML file. A minimal
single-staff port needs a Kotlin or Java writer for written pitches,
durations and divisions, rests, clefs, attributes, ties/slurs and bar
structure, and parity tests for multipage context. LilyPond is optional
engraved PDF export and is outside the MusicXML path. MP3 and its
FFmpeg dependency are likewise optional.
[Java interface](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/docs/integration.md) ·
[Python source](https://github.com/Luckolite/Sheet-Music-Recognition/tree/088935372f564b0a5e34e2a9cd0db78563e2ea5c/src/sheet_music_recognition)

The demo is Music Sheets on Google Play, package com.musicsheets. Its
privacy policy says processing is on-device by default. The requested
Luckolite/Library releases endpoint returned 404. The author's public
Sheet-Music-Hub is an optional Windows companion, not the Android OMR
SDK. The public Android adapters are source examples for resource
ownership and PDF text. I did not find a published full demo source or
Android decoder AAR, so the demo's code licence is unverified.
[Google Play](https://play.google.com/store/apps/details?id=com.musicsheets) ·
[Privacy policy](https://gist.github.com/Luckolite?direction=desc&sort=created) ·
[Hub releases](https://github.com/Luckolite/Sheet-Music-Hub/releases)

Bundle the upstream Apache-2.0 licence and applicable NOTICE, retain
attribution and mark modified files. Keep the Bravura and Leland glyph
raster OFL 1.1 notices, plus notices for the actual LiteRT binary and any
additional bundled dependencies. The training font and desktop tooling
licences remain separate. Check the pinned build's resources, since its
build script includes a Bravura font asset as well as glyph resources.
Avoid dragging in desktop dependencies when reusing the decoder.
[Apache-2.0 §4](https://www.apache.org/licenses/LICENSE-2.0) ·
[Upstream NOTICE](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/NOTICE) ·
[Third-party notices](https://github.com/Luckolite/Sheet-Music-Recognition/blob/088935372f564b0a5e34e2a9cd0db78563e2ea5c/THIRD_PARTY_NOTICES.md)

### Rose page 3 smoke test

| Threads requested | Desktop page pipeline | Peak sampled process-tree RSS | Returned pages |
|---|---:|---:|---:|
| 2 | 77.48 s | 1,147,883,520 bytes | 1 |
| 4 | 54.47 s | 1,169,915,904 bytes | 1 |

This is the pinned Java decoder with the Python host, CPU LiteRT and
desktop OCR on the Ryzen 5 5600X. The clock includes interpreter creation
and page interpretation, excluding Python process import and any XML
serialization. The smoke test checked page return, with no reference-scored
accuracy for Rose page 3. It did not run on Android or on a JVM restricted
to Android APIs. The local vision-model batch was active, so these are
observed desktop timings under that workload. For reproduction, build the
pinned checkout with scripts/build_java.py, put its src and evaluation
packages on PYTHONPATH, then run:

    python scripts/omr-eval/score_reader_smoke.py ROOT

## 4. Recommendation

| Path | Accuracy evidence | Latency | Cost | Size and licence | Integration effort |
|---|---|---|---|---|---|
| A. Existing AI connection | Local Qwen did not deliver a usable draft in either format. Hosted accuracy is unmeasured. | Local desktop per-request timings above. Phone/network latency unmeasured. | Local run incurred no provider charges. Electricity, hosting and hosted cost per page unmeasured. | This server used approximately 1.93 GB across both files, Apache-2.0 per the card. No model needs bundling on the phone. | Lower transport effort. Crop/ordering, structured validation, retries, review, and per-backend capability checks still needed. |
| B. Score Reader | Earlier trial exported 3/8 clean flute/oboe pages and had 41–65% event error on the two related real photo crops. The pinned Rose smoke measured execution only. | 54.47 s per page in the four-thread desktop smoke. Android time and memory unmeasured. | No per-page API cost for local inference. Integration and device costs unmeasured. | 3.91 MB Apache-2.0 model. About 8.38 MB model plus unpacked arm64 LiteRT native library, excluding DEX/OCR. Actual APK delta unmeasured. | Higher effort. Remove desktop APIs, reproduce pixel/glyph behavior, and implement MusicXML export, then verify on API 26 and the Fold. |

**Path A.** Keep the existing connection as the transport, but leave this Qwen
configuration out of an editable-draft workflow. The current application
serializes JPEG image data URLs and uses a streaming Chat Completions response.
This harness used original PNG or JPEG input and non-streaming responses, so
validate the app's actual image encoding and timeout behavior before release.
Test a stronger vision-capable endpoint with one system at a time and explicit
carried key, clef and meter. A compact ABC prompt with explicit headers is a
reasonable first experiment because specialized ABC pipelines have supporting
evidence. Retain direct MusicXML as the control. Require a nonempty parse and
validate measure totals, key/meter/clef changes and cross-system ties before
showing a draft. Use a second image-backed correction pass only on flagged
systems and measure its incremental benefit and cost. Never silently correct
the score to be musically plausible. [Stillwater transport and image payload](https://github.com/AndyW98/stillwater/blob/9a348d4/app/src/main/java/app/stillwater/ai/provider/ChatCompletionsJson.kt) · [LEGATO 2 system context](https://arxiv.org/html/2607.05769)

**Path B.** Start with a standalone Android proof of the LiteRT tile pass, then
port the pixel-array decoder boundary and a minimal single-staff MusicXML
writer. Verify meter, duration and pitch on matched wind-part pages before
investing in optional OCR, ornament or multipage parity. The desktop smoke
confirms the pipeline can execute with modest model storage, while the earlier
recognition errors and the java.desktop dependency are the key risks. Neither
path currently supports an unreviewed conversion. Match issue #50's explicit
Convert action, original image retention and review before playback.
[Issue #50](https://github.com/AndyW98/stillwater/issues/50)
