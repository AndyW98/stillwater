# Desktop OMR evaluation for Stillwater #50

Early benchmark checkpoint. The decision remains open. The scan and photo groups
use different repertoire. Real matched phone photos of the IMSLP pages are still pending.

## Test set

Local assets are under D:/AI/stillwater-omr. The runner uses Poppler at 300 dpi.
Page numbers below are one-based PDF indices. Exact-edition MusicXML references
are pending for these scans. Outputs from a recognizer cannot serve as its own truth.

| Local PDF | Source | Pages | Role |
|---|---|---|---|
| andersen.pdf | [Andersen, 24 Etudes for Flute, Op. 33](https://s9.imslp.org/files/imglnks/usimg/7/76/IMSLP25281-PMLP56739-24_Etudes%2C_Op_33.pdf) | 4–7 | Single staff |
| ferling.pdf | [Ferling, 48 Studies for Oboe, Op. 31](https://commons.wikimedia.org/wiki/File:48_Studies_for_Oboe,_Op.31_(IA_imslp-studies-for-oboe-op31-ferling-franz-wilhelm).pdf) | 4–7 | Single staff, oboe and sax study repertoire |
| klose.pdf | [Klosé clarinet method, 1898 edition](https://s9.imslp.org/files/imglnks/usimg/8/81/IMSLP981906-PMLP77801-klose_celebrated_method_cfischer1898.pdf) | 181–184 | Visually identified as two-staff duets, excluded from wind accuracy |
| bach.pdf | [Bach, Inventions, 1903 edition](https://s9.imslp.org/files/imglnks/usimg/5/5b/IMSLP454125-PMLP738107-twothreepartinve1903bach.pdf) | 6–7 | Piano stress |

Public [CPMS](https://github.com/itec-hust/CPMS) test crops IMG_1609-1-1 and
IMG_1610-1-1 are real phone captures. They are single-staff sight-singing excerpts
with semantic labels and serve as a separate proxy for wind-part photos. They
have no matched clean scan in this benchmark. CPMS assets stay local.

## Candidate and licence audit

| Candidate and source revision | Code | Published weights | Training data evidence |
|---|---|---|---|
| oemer dbe2a933d630d0f74805d717960eb259473f5978 | [MIT](https://github.com/BreezeWhite/oemer/blob/main/LICENSE) | [Public ONNX](https://github.com/BreezeWhite/oemer/releases/tag/checkpoints), checkpoint licence unspecified in the sources checked. [Open licensing question](https://github.com/BreezeWhite/oemer/issues/84) | [CVC-MUSCIMA](https://pages.cvc.uab.es/cvcmuscima/index_database.html) says “Creative Commons Attribution-NonCommercial-ShareAlike 4.0 International License.” [DeepScoresV2](https://zenodo.org/records/4012193), the upstream source for the extended selection, lists CC BY 4.0. [Training pairing](https://github.com/BreezeWhite/oemer/blob/main/README.md) |
| SMT 20d8240c47b4a1851e9a5aa5a0ca3d0ddbc16da8 | [MIT](https://github.com/antoniorv6/SMT/blob/main/LICENSE) | [smt-grandstaff](https://huggingface.co/antoniorv6/smt-grandstaff) 2eb5a45c29d63bdf063cd0427175f57675e7da9e, [smt-camera-grandstaff](https://huggingface.co/antoniorv6/smt-camera-grandstaff) 9c1355631fbddc297d3d10fe4e6e5d3b5d3126b7. Both cards say MIT, anonymous download verified. Each weight file is 85,544,056 bytes. | [GrandStaff training variants](https://huggingface.co/collections/antoniorv6/smt-datasets-66defa88d50145aa1a518822). Dataset licence audit incomplete. |
| SMT++ e49345abccc77d3b030b84fcdec7387204563736 | [MIT](https://github.com/antoniorv6/SMT-plusplus) | [smtpp_mozarteum](https://huggingface.co/antoniorv6/smtpp_mozarteum) 7c295090a7f5e6a62bdc878915e3ececd018707c and [smtpp_polish_scores](https://huggingface.co/antoniorv6/smtpp_polish_scores) fb78984ae1b55189642b2cd9134ff86ccba2b0b8. MIT cards, manual gates. Skipped. | Dataset licences unverified. |
| Score Reader 0.1.9, project checkout 088935372f564b0a5e34e2a9cd0db78563e2ea5c | [Apache-2.0](https://github.com/Luckolite/Sheet-Music-Recognition) | [Apache-2.0 model card](https://github.com/Luckolite/Sheet-Music-Recognition/blob/main/models/MODEL_CARD.md). Bundled v4 FP16 TFLite, 3,907,460 bytes, installed anonymously. | Author describes a synthetic training lineage in model card. |
| Legato | [Code repository](https://github.com/guang-yng/legato) | [Model card](https://huggingface.co/guangyangmusic/legato) requires accepting the Llama 3.2 licence for its base. Skipped. | Unverified. |
| Audiveris 7a36078e7ba0c006052c1f661b949cf9b729f505 / homr e7195088105cc9329acf62d7ef5d226953dc1f95 | AGPL baselines only | Benchmark setup pending. | Unverified. |

The dataset terms and checkpoint terms above are separate. CVC-MUSCIMA's
noncommercial restriction is evidence about the dataset, while the grant for the
oemer checkpoint itself remains unverified.

## Reproduce

Windows desktop Ryzen 5 5600X. Python 3.11. Poppler must be on PATH.
Install packages with uv pip install --target ROOT/packages "numpy<2" psutil onnxruntime oemer
and uv pip install --target ROOT/score-packages score-reader==0.1.9 musicdiff.
Place the PDFs under ROOT/pdf with the names above and the oemer source at ROOT/oemer.
Place 1st_model.onnx in oemer/oemer/checkpoints/unet_big/model.onnx and 2nd_model.onnx
in oemer/oemer/checkpoints/seg_net/model.onnx from the public release assets.
Set PYTHONPATH to ROOT/packages. Run:

    python scripts/omr-eval/eval.py ROOT render
    python scripts/omr-eval/eval.py ROOT oemer
    python scripts/omr-eval/eval.py ROOT score-reader PATH_TO_PNG PATH_TO_PHOTO

The harness includes per-page process startup and export in wall time. RAM is the
peak sampled sum of working sets for the process tree. ONNX Runtime uses four
intra-op threads and one inter-op thread. Score Reader has a four-thread environment
and Java processor hint. Its native runtime's worker count has not been verified.

For SMT, convert the decoded Humdrum with
music21.converter.parse(path, format="humdrum").write("musicxml", fp=output).
Verovio accepts Humdrum input with the Humdrum importer, and MusicXML is absent from
its documented output format options. [Verovio toolkit options](https://book.verovio.org/toolkit-reference/toolkit-options.html)

## Early results

oemer's two ONNX files total 109,216,219 bytes. The first session fails before
recognition on the installed desktop runtime. The error is ConvTranspose
ShapeInferenceError: Attribute pads must not contain negative values. Failure
latencies are not recognition timings. Logs are under ROOT/out/oemer.

Score Reader exported MusicXML on some scans and failed on others. Andersen page
7 reached the MusicXML export step and reported “Grace written clock outside
measure.” Example local evidence is ROOT/png/andersen-007.png and
ROOT/out/score-reader/andersen-007.log.

Pitch and duration error, rests, ties/slurs, bars, meter and clef accuracy require
a reference-scored run. For full notation, use OMR-NED through the authors'
musicdiff tool on matching MusicXML files, alongside event-level alignment.
[OMR-NED](https://arxiv.org/abs/2506.10488)

No phone time is measured. Score Reader already has a small mobile-format model,
though its desktop postprocessing and its accuracy on single-staff parts still
need validation. Export, INT8 and device measurements are pending.

## Measured Score Reader checkpoint

The primary corpus now includes [Rose's 32 Etudes for Clarinet](https://s9.imslp.org/files/imglnks/usimg/d/d8/IMSLP248657-SIBLEY1802.22147.352f-39087023672902score.pdf),
PDF pages 3–6, alongside the eight flute and oboe pages. Save it as rose.pdf.
These four clarinet pages were added after the initial timings below. The two
piano pages are the stress set.

| Model and condition | XML exports | Event error | Wall seconds per input | Peak RAM | Weights |
|---|---:|---:|---:|---:|---:|
| Score Reader, 8 flute and oboe scans | 3/8 | Unscored, exact-edition references pending | 65.33–96.76 | 1.15 GB | 3.91 MB |
| Score Reader, 2 real CPMS crops of the same excerpt | 2/2 | 64.7%, 41.2% | 8.37, 7.38 | 619, 563 MB | 3.91 MB |
| Score Reader, 2 piano stress scans | 2/2 | Unscored | 53.22, 55.46 | 1.12 GB | 3.91 MB |

The CPMS scorer counts insertions, deletions and substitutions divided by the
reference length. A joint event contains spelled pitches including octave and a
duration. Pitch-only, duration-only and rest-pattern projections use the same
distance. Pitch error was 47.1% and 41.2%, duration error was 52.9% and 35.3%.
Both exports had the right key signature, clef, measure count and tie count but
wrote 4/4 for printed 3/4. Slurs are not scored from these CPMS labels. The two
crops share notation and are not two independent compositions. Run
python scripts/omr-eval/cpms_score.py REFERENCE.semantic OUTPUT.musicxml to reproduce.

The published Score Reader TFLite model card specifies two CPU threads by
default. The benchmark passes four-thread environment hints, but the internal
TFLite worker count remains unverified. Cropped photo timings do not estimate
whole-page photo throughput or Android latency. The small model is practical to
investigate, while the event errors and clean export failure rate rule out
recommending a port from this checkpoint.

## Final checkpoint before stopping

- **oemer compatibility retry.** ONNX Runtime 1.20.1 loaded the public models on
  the same Andersen page. The pipeline reached measure construction, then failed
  with IndexError in get_key when there were no accidental candidates. No MusicXML
  was written. This attempt took 356 s and peaked at 5.80 GB sampled process RAM.
  Local evidence is ROOT/out/oemer/andersen-004.log. Other pages on 1.20.1 are unrun.
- **SMT clean clarinet.** The current source checkout failed with checkpoint
  key mismatches and positional tensor shape errors. The older upstream revision
  d25acd4373ad868a1e0f1c352d2f5dc8ffa94f54 ran the public grandstaff checkpoint on
  Rose PDF page 3 in 30.26 s at 3.58 GB peak working set. Music21 wrote MusicXML,
  but the decoded Humdrum contained two empty staves, zero notes and a 9/16
  header for a single treble staff printed in common time. The notation failure
  was verified against local crop ROOT/rose-003-top.png.
- **Remaining.** Completed paired wind-part photo measurements, exact-edition
  page-wide accuracy, full Audiveris and homr baselines, SMT camera validation,
  ONNX export, INT8 and a phone estimate remain pending. The evidence collected
  supports holding off on a port. No Android app changes were made.
