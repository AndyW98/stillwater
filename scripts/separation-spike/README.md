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
