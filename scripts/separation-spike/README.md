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
