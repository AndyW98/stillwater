# Separation spike (throwaway)

Off-device check for the part-isolation design
(`docs/superpowers/specs/2026-11-30-part-isolation-design.md`): can a model isolate **one instrument
from an ensemble** (the use case is clarinet and other winds in a concert)? Nothing here ships in
the app. Audio, datasets and model weights are never committed.

## Test setup

- **Data:** [Bach10](https://labsites.rochester.edu/air/datasets/Bach10%20Dataset_v1.0.pdf): ten
  Bach chorales by violin, clarinet, saxophone and bassoon, with each instrument recorded
  separately (copy used: `github.com/flippy-fyp/Bach10_v1.1`). The mix is the sum of the four
  tracks; the real clarinet track is the reference. Licence unconfirmed: test use only, never
  redistributed.
- **"Phone" condition:** synthetic hall echo (RT60 1.2 s), light noise, AAC 128 kbps round trip;
  reference = the clarinet track with the same echo.
- **Metric:** SI-SDR (dB) of the output against the reference, compared with the untouched mix.
  "Improvement" = output − mix; 0 means no separation. Real-time factor = processing time ÷ audio
  length, on 4 CPU threads.
- **Diagnostics:** other wordings; duets (clarinet + one instrument); clarinet + non-musical
  noise (ailia's demo thunder/rain).

## Run

```sh
python3 -m venv venv && venv/bin/pip install onnxruntime librosa soundfile numpy scipy transformers
# Layout expected under $S: dl/{audiosep_resunet.onnx,audiosep_text.onnx,tokenizer/{vocab.json,merges.txt},
#   demo_input.wav,bach/repo/<Bach10 folders>}, out/
venv/bin/python -I audiosep_bach10.py $S       # writes $S/out/results.json and sample WAVs
venv/bin/python -I audiosep_diagnose.py $S
```

Model files: `https://storage.googleapis.com/ailia-models/audiosep/` (MIT,
[ailia-models](https://github.com/ailia-ai/ailia-models/tree/master/audio_processing/audiosep)).

## Results: AudioSep (2026-11-30)

| Test | SI-SDR mix → output |
|---|---|
| Clarinet from the quartet, 10 pieces, clean | mean improvement −0.1 dB |
| Same, phone condition, 4 pieces | mean improvement +0.5 dB |
| Saxophone / violin / bassoon from the quartet (piece 1) | −4.8→−4.9 / −4.6→−4.9 / −5.0→−4.8 |
| Clarinet from a duet with violin / bassoon / saxophone | 0.0→0.0 / 0.0→−0.1 / 0.0→−0.2 |
| Other wordings ("solo clarinet", "the sound of a clarinet", "woodwind") | −4.4 to −4.6 (mix −4.8) |
| Clarinet from thunder/rain noise | −0.0 → **20.4** |
| Speed (4 CPU threads, this container) | real-time factor **0.175** (7.8 min of audio in 82 s); text encoder 14 ms per prompt |

**Conclusion:** AudioSep separates music from non-musical sound very well but cannot separate one
instrument from another (it treats any instrument prompt as "music"). Ruled out for this use
case. Its speed suggests a model of this size could approach real time on a phone (unmeasured).

## Results: SAM Audio

| Test | SI-SDR mix → output |
|---|---|
| All SAM Audio conditions | Unrun. Access to the gated Small checkpoint was unverified. |

[SAM Audio Small](https://huggingface.co/facebook/sam-audio-small) is 5.10 GB and
[Base](https://huggingface.co/facebook/sam-audio-base) is 7.73 GB. Meta's
[paper](https://arxiv.org/html/2512.18099v1) reports about 500M and 1B parameters, respectively.
The [official inference code](https://github.com/facebookresearch/sam-audio/blob/main/sam_audio/model/model.py)
uses 16 midpoint ODE steps by default, one candidate, and span prediction disabled. The public
`ode_opt` argument exposes the step size (`1 / steps` for midpoint on `[0, 1]`).
Checkpoint revisions, native sample rate, quality, note fidelity, and phone feasibility remain unverified.

The [SAM License](https://github.com/facebookresearch/sam-audio/blob/main/LICENSE) was last
updated November 19, 2025. It permits private personal use subject to its terms. Distribution of
SAM Materials or derivatives requires the same agreement and an accompanying copy. Published
research using the materials must acknowledge their use.

## Results: Banquet

Banquet takes an audio example. This run used the first ten seconds of the isolated clarinet
from Bach10 piece 2 (`02-AchLiebenChristen`) to separate the piece 1 quartet
(`01-AchGottundHerr`). The official Bandit separator and PaSST query encoder run through
the [authors' inference implementation](https://github.com/kwatcharasupat/query-bandit).
The recommended [checkpoint](https://zenodo.org/records/13694558), `ev-pre-aug.ckpt`, is 645.5 MB
and is licensed [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).
The code is [MIT licensed](https://github.com/kwatcharasupat/query-bandit/blob/main/LICENSE).
The authors report 24.9M trainable parameters. The official loader also fetched a 341.5 MB
PaSST checkpoint during setup. The run used [Bach10 revision
`2a53cdc`](https://github.com/flippy-fyp/Bach10_v1.1/tree/2a53cdc6495bb82f03f943b77ca3b11ddf7f5a31).

Run `python scripts/separation-spike/banquet_bach10.py <root> --results <results.json>` with
Python 3.11, PyTorch and torchaudio 2.5.1, torchvision 0.20.1, librosa, soundfile,
psutil, onnxruntime, transformers, pandas, tqdm, OmegaConf, PyTorch Lightning,
torch-audiomentations, and hear21passt. Put the official inference checkout at
`<root>/query-bandit`, Bach10 at `<root>/bach/repo`, and the Banquet checkpoint at
`<root>/dl/ev-pre-aug.ckpt`. The runner checks the published checkpoint MD5.

Scoring uses the AudioSep SI-SDR function at 32 kHz. Mono inputs are duplicated to stereo and
resampled to Banquet's 44.1 kHz, and outputs are averaged across channels and resampled back.
Any excess sample from resampling is trimmed at the end. No sample offset was applied.
A cross-correlation check against the clean reference over ±100 ms peaked at zero lag.
The desktop run used a Ryzen 5 5600X, Windows, four CPU threads, float32, seed 42, and the
official overlap-add routine with 6 s chunks, 3 s overlap, and batch size 1. The altered hop and
batch size keep the amount of repeated work and batch memory practical on CPU. Timing includes
the query encoding and overlap-add inside inference. It excludes model load, a separate
single-chunk warmup, resampling, and writing clips. Peak host RAM covers the whole process,
including startup and model load.

| Test | SI-SDR mix → output |
|---|---|
| Clarinet from the clean quartet, piece 1 | −4.8 → −19.1 dB (−14.4 dB improvement) |
| Speed, clean quartet, 4 desktop CPU threads | Real-time factor **4.74** (119.5 s for 25.2 s), about 27× AudioSep's published 0.175 on a different host |
| Clarinet absent, piece 1 trio | Output RMS **−6.94 dB** relative to mix (45% of mix RMS); real-time factor 4.53 |
| Peak desktop process working set | **1.83 GB**; cached model load 2.63 s |

The target-absent level uses `20 * log10(RMS(output) / RMS(mix))` at 32 kHz with
no loudness normalization. It shows substantial output with no clarinet in the mix.
Listening for invented notes in the target-absent output was unrun.

The three local 32 kHz float WAVs are in `D:\AI\stillwater-benchmark\out` as
`banquet-piece1-mix.wav`, `banquet-piece1-isolated.wav`, and
`banquet-piece1-real-clarinet.wav`. They preserve the original relative levels.

**Conclusion:** Banquet degraded the clarinet estimate on the clean quartet and took almost
five times the clip length on the desktop CPU. These results do not support pursuing this
configuration for near-live playback. Phone performance is unmeasured. GPU performance,
phone-condition mixes, other chorales and instruments, duets, and thunder/rain are unrun.

## Results: MVSep

Mega 53 Stems is the BS-RoFormer from ZFTurbo's v1.0.21 release, source revision
`ea7eb9c20ea0e3f94368a30fc1654b51cdd55789`. The checkpoint and config downloaded anonymously
from GitHub with no access request or terms gate. The checkpoint is
1,368,919,887 bytes (1.27 GiB), SHA-256
`c62820893bbf86d4e734f966bd142d9157cfc8bb8e79e9d8f9ea553f3ff3519f`.
The loaded model has **681,662,892 parameters**.
[Release](https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/tag/v1.0.21) ·
[Checkpoint download](https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/download/v1.0.21/mvsep_mega_model_bs_roformer_53_stems_v1.ckpt) ·
[Config download](https://github.com/ZFTurbo/Music-Source-Separation-Training/releases/download/v1.0.21/mvsep_mega_model_bs_roformer_53_stems.yaml)

The code and weights are both MIT. The checkpoint author confirms the weight license
separately and disclaims warranties regarding the training data.
[Code license](https://github.com/ZFTurbo/Music-Source-Separation-Training/blob/v1.0.21/LICENSE) ·
[Weight license confirmation](https://github.com/ZFTurbo/Music-Source-Separation-Training/issues/245)

The pretrained model list and community submissions yielded no smaller qualifying checkpoint.
The community MDX23C orchestra candidates mention clarinet and saxophone in their training
data. Their published config defines only `inst` and `orch` outputs.
[Pretrained model list](https://github.com/ZFTurbo/Music-Source-Separation-Training/blob/main/docs/pretrained_models.md) ·
[Community submissions](https://github.com/ZFTurbo/Music-Source-Separation-Training/issues/1) ·
[Community MDX23C config](https://drive.google.com/file/d/1OTuF3534Ax5SJSsk08e2QLgoxiljqelH/view)

Run `python scripts/separation-spike/mvsep_bach10.py <root> --mode fp32 --results <results.json>`.
Reuse the Banquet environment and Bach10 layout, with FFmpeg on PATH and PyYAML,
beartype 0.14.1, rotary-embedding-torch 0.3.5, einops 0.8.1, and ONNX 1.17.0 for export.
Put the v1.0.21 source at `<root>/mvsep/upstream`, the release assets at
`<root>/mvsep/config.yaml` and `<root>/mvsep/model.ckpt`, and create `<root>/out`.
Modes `int8` and `fp16` use piece 1 clean for the precision comparison, and `onnx`
attempts a fixed-length waveform-to-clarinet export.

The Windows Ryzen 5 5600X run used four CPU threads, PyTorch 2.5.1, seed 42, a batch of one,
2 s chunks and 0.5 s linear overlap. The upstream config specifies 20 s inference chunks.
The run uses the official model's `active_stem_ids` to evaluate only scored stems, with
the full checkpoint loaded and attention using the CPU math path. Mono is duplicated to
stereo at 44.1 kHz and the two output channels are averaged and resampled to 32 kHz.
The end is trimmed to the input length. The score uses zero sample offset. The clean
piece 1 cross-correlation peak was at zero lag within ±100 ms. Wall-clock
timing covers inference and overlap-add and excludes loading, one warmup chunk,
resampling, scoring, and file writes. Peak RAM is the Windows process working set,
including checkpoint load.

| Test | SI-SDR mix → output | Change |
|---|---:|---:|
| Clarinet, 10 clean quartets (mean) | −4.8 → +2.6 dB | +7.3 dB |
| Clarinet, first 4 phone-condition quartets (mean) | −1.7 → −4.8 dB | −3.1 dB |
| Piece 1 clean clarinet | −4.8 → +4.6 dB | +9.3 dB |
| Piece 1 clean saxophone | −4.8 → −2.6 dB | +2.2 dB |
| Piece 1 clean bassoon | −5.0 → +1.6 dB | +6.6 dB |
| Piece 1 clean violin | −4.6 → +4.7 dB | +9.3 dB |
| Piece 1 clarinet with saxophone | 0.0 → +8.9 dB | +8.9 dB |
| Piece 1 clarinet with bassoon | 0.0 → +11.2 dB | +11.3 dB |
| Piece 1 clarinet with violin | 0.0 → +12.8 dB | +12.8 dB |

The clean clarinet SI-SDR improved on all ten pieces. With clarinet absent from the piece 1
trio, the unnormalised output was **−25.16 dB** relative to mix RMS, about 5.5% of mix RMS.
FP32 real-time factor was **2.95** over the ten clean pieces and **2.91** over the four
phone simulations. Peak process working set was **4.49 GB**.

The three clean piece 1 clips are in `D:\AI\stillwater-benchmark\out` as
`mvsep-piece1-mix.wav`, `mvsep-piece1-isolated.wav`, and `mvsep-piece1-real-clarinet.wav`.
All use the same 32 kHz float format and preserve their relative levels.

| Piece 1 clean precision | Output SI-SDR | Real-time factor | Peak process working set |
|---|---:|---:|---:|
| FP32 | +4.57 dB | 2.99 | 4.49 GB |
| Dynamic INT8 linear layers (FBGEMM) | +3.80 dB | 2.17 | 4.86 GB |
| FP16 | First chunk failed. CPU reflection padding rejected half precision. | — | — |

Dynamic INT8 quantised 6,754 linear modules and lost **0.77 dB** on clean piece 1.
It cut wall time by 27% on that piece. The host peak includes checkpoint loading and
in-process conversion to INT8. INT8 quality in the phone simulation was unmeasured.

The end-to-end clarinet ONNX export failed. PyTorch 2.5.1's legacy exporter at opset 18
rejected the model's complex-valued STFT. No ONNX Runtime benchmark was possible from
that attempt.

**Conclusion:** MVSep isolated clarinet from the clean Bach10 quartet and duets at the
tested chunk length. It left some signal in the clarinet-absent case and made the phone
simulations worse on average. On a 12–16 GB flagship phone, a comparable 4.5–4.9 GB
process could plausibly fit if enough RAM is available and a compatible runtime is ported.
At half to equal the desktop's sustained throughput, a minute of audio would take
**3–6 minutes in FP32** or **2.2–4.3 minutes in INT8**. This is a throughput scenario,
with no Android execution, memory, or thermal measurements. The phone-condition quality
and measured speed give no basis for choosing this configuration as Stillwater's default.
