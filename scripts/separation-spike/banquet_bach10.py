"""Run the official Banquet inference pipeline against the Bach10 AudioSep baseline."""

import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import sys
import time

import librosa
import numpy as np
import psutil
import soundfile as sf
import torch
from torchaudio.functional import resample

import audiosep_bach10 as baseline


def load_stems(piece):
    stems = {}
    for instrument in ("clarinet", "violin", "saxophone", "bassoon"):
        suffix = "saxphone" if instrument == "saxophone" else instrument
        stems[instrument] = librosa.load(
            piece / f"{piece.name}-{suffix}.wav", sr=baseline.SR, mono=True
        )[0]
    length = min(map(len, stems.values()))
    return {instrument: audio[:length] for instrument, audio in stems.items()}


def rms(audio):
    return float(np.sqrt(np.mean(np.square(audio, dtype=np.float64))))


def run(args):
    root = args.root.resolve()
    upstream = root / "query-bandit"
    checkpoint = root / "dl" / "ev-pre-aug.ckpt"
    with checkpoint.open("rb") as source:
        digest = hashlib.file_digest(source, "md5").hexdigest()
    if digest != "4dfb91d6d27c2dfd4992a15070915541":
        raise ValueError(f"Unexpected Banquet checkpoint MD5: {digest}")
    os.environ["CONFIG_ROOT"] = str(upstream / "config")
    sys.path.insert(0, str(upstream))
    import train as official
    from core.types import SimpleishNamespace

    if args.device == "cuda" and not torch.cuda.is_available():
        raise RuntimeError("This PyTorch runtime has no GPU backend available")
    device = torch.device(args.device)
    torch.set_num_threads(4)
    torch.set_num_interop_threads(1)
    torch.manual_seed(42)
    torch.set_float32_matmul_precision("highest")
    torch.backends.cudnn.benchmark = False
    config = official._load_config(str(upstream / "expt" / "bandit-everything-test.yml"))
    inference = config.data.inference_kwargs
    inference.batch_size = 1
    inference.hop_size_seconds = 3.0
    native_rate = inference.fs

    def synchronize():
        if device.type == "cuda":
            torch.cuda.synchronize()

    load_start = time.perf_counter()
    system = official.EndToEndLightningSystem.load_from_checkpoint(
        checkpoint,
        map_location="cpu",
        strict=True,
        model=official._build_model(config),
        loss_handler=official._build_loss(config),
        metrics=official._dummy_metrics(config),
        augmentation_handler=official._dummy_augmentation(),
        inference_handler=inference,
        optimization_bundle=official._build_optimization_bundle(config),
        fast_run=config.fast_run,
        batch_size=config.data.batch_size,
        effective_batch_size=config.data.get("effective_batch_size"),
    ).to(device).eval()
    synchronize()
    load_seconds = time.perf_counter() - load_start

    def stereo_native(audio):
        mono = torch.as_tensor(audio, dtype=torch.float32, device=device)
        return resample(mono, baseline.SR, native_rate).expand(1, 2, -1)

    @torch.inference_mode()
    def separate(mix, query):
        batch = {
            "mixture": {"audio": stereo_native(mix)},
            "query": {"audio": query},
            "metadata": {"stem": ["target"]},
            "estimates": {},
        }
        synchronize()
        start = time.perf_counter()
        result = system.chunked_inference(batch)
        synchronize()
        seconds = time.perf_counter() - start
        estimate = result["estimates"]["target"]["audio"].mean(dim=1).cpu()
        estimate = resample(estimate, native_rate, baseline.SR).flatten().numpy()
        # Resampling can round up by a sample. Keep the original time origin.
        if len(estimate) < len(mix):
            raise ValueError("Resampled output is shorter than the input")
        return estimate[:len(mix)], seconds

    pieces = sorted((root / "bach" / "repo").glob("[0-9][0-9]-*"))
    first = load_stems(pieces[0])
    query_piece = pieces[1]
    query_stems = load_stems(query_piece)
    query = stereo_native(query_stems["clarinet"][:10 * baseline.SR])
    mix = sum(first.values())
    with torch.inference_mode():
        system.forward(SimpleishNamespace(
            mixture={"audio": stereo_native(mix[:6 * baseline.SR])},
            query={"audio": query},
            estimates={},
        ))
    synchronize()
    if device.type == "cuda":
        torch.cuda.reset_peak_memory_stats()

    rows = []

    def score(condition, mixture, reference):
        output, seconds = separate(mixture, query)
        duration = len(mixture) / baseline.SR
        row = {
            "piece": pieces[0].name,
            "condition": condition,
            "query_instrument": "clarinet",
            "audio_seconds": duration,
            "processing_seconds": seconds,
            "real_time_factor": seconds / duration,
        }
        if reference is None:
            row["output_mix_rms_db"] = 20 * np.log10(rms(output) / rms(mixture))
        else:
            row["mix_sisdr"] = baseline.si_sdr(mixture, reference)
            row["output_sisdr"] = baseline.si_sdr(output, reference)
            row["improvement"] = row["output_sisdr"] - row["mix_sisdr"]
        rows.append(row)
        print(json.dumps(row), flush=True)
        return output

    output_dir = root / "out"
    output_dir.mkdir(exist_ok=True)
    reference = first["clarinet"]
    estimate = score("clean", mix, reference)
    for label, audio in (("mix", mix), ("isolated", estimate), ("real-clarinet", reference)):
        sf.write(output_dir / f"banquet-piece1-{label}.wav", audio, baseline.SR, subtype="FLOAT")
    absent = sum(audio for name, audio in first.items() if name != "clarinet")
    score("clarinet_absent", absent, None)

    result = {
        "checkpoint": checkpoint.name,
        "checkpoint_bytes": checkpoint.stat().st_size,
        "checkpoint_md5": digest,
        "upstream_commit": subprocess.check_output(
            ["git", "-C", str(upstream), "rev-parse", "HEAD"], text=True
        ).strip(),
        "query_piece": query_piece.name,
        "query_seconds": 10,
        "seed": 42,
        "device": args.device,
        "torch": torch.__version__,
        "precision": "float32",
        "threads": torch.get_num_threads(),
        "sample_rate": native_rate,
        "scoring_rate": baseline.SR,
        "chunk_seconds": inference.chunk_size_seconds,
        "overlap_seconds": inference.chunk_size_seconds - inference.hop_size_seconds,
        "batch_size": inference.batch_size,
        "load_seconds": load_seconds,
        "peak_host_rss_bytes": getattr(psutil.Process().memory_info(), "peak_wset", None),
        "peak_gpu_allocated_bytes": torch.cuda.max_memory_allocated() if device.type == "cuda" else None,
        "rows": rows,
    }
    args.results.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--results", type=Path, required=True)
    parser.add_argument("--device", choices=("cpu", "cuda"), default="cpu")
    run(parser.parse_args())
