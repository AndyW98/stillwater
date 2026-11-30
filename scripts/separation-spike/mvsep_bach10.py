"""Benchmark the official MVSep Mega 53-stem checkpoint on Bach10."""

import argparse
import json
from pathlib import Path
import sys
import time

import numpy as np
import psutil
import soundfile as sf
import torch
from torchaudio.functional import resample
import yaml


class SelectedStems(torch.nn.Module):
    def __init__(self, model, indices):
        super().__init__()
        self.model = model
        self.indices = indices

    def forward(self, audio):
        return self.model(audio, active_stem_ids=self.indices)


def run(args):
    import audiosep_bach10 as baseline
    from banquet_bach10 import load_stems, rms

    root = args.root.resolve()
    baseline.OUT = str(root / "out")
    release = root / "mvsep"
    sys.path.insert(0, str(release / "upstream"))
    from models.bs_roformer.bs_roformer import BSRoformer

    torch.set_num_threads(4)
    torch.set_num_interop_threads(1)
    torch.manual_seed(42)
    config = yaml.full_load((release / "config.yaml").read_text())
    native_rate = config["audio"]["sample_rate"]
    names = config["training"]["instruments"]
    model_config = {**config["model"], "flash_attn": False}
    start = time.perf_counter()
    model = BSRoformer(**model_config).eval()
    checkpoint = release / "model.ckpt"
    model.load_state_dict(torch.load(checkpoint, map_location="cpu", weights_only=True, mmap=True))
    load_seconds = time.perf_counter() - start
    chunk_size = round(args.chunk_seconds * native_rate)
    overlap = chunk_size // 4
    hop = chunk_size - overlap
    result = {
        "mode": args.mode, "parameters": sum(p.numel() for p in model.parameters()),
        "checkpoint_bytes": checkpoint.stat().st_size, "torch": torch.__version__,
        "threads": torch.get_num_threads(), "seed": 42, "native_rate": native_rate,
        "scoring_rate": baseline.SR, "chunk_samples": chunk_size,
        "overlap_samples": overlap, "load_seconds": load_seconds, "rows": [],
    }

    def save():
        result["peak_working_set_bytes"] = psutil.Process().memory_info().peak_wset
        args.results.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")

    save()
    sample = torch.zeros(1, 2, chunk_size)
    clarinet = names.index("clarinet")
    if args.mode == "onnx":
        export_path = release / "clarinet.onnx"
        try:
            with torch.inference_mode():
                torch.onnx.export(
                    SelectedStems(model, [clarinet]), sample, export_path,
                    opset_version=18, dynamo=False,
                )
            result["export"] = "succeeded"
        except (RuntimeError, ValueError, TypeError, ImportError) as exc:
            message = str(exc).splitlines()[0].partition("  [Caused")[0]
            result["export"] = f"{type(exc).__name__}: {message}"
        save()
        return
    if args.mode == "fp16":
        try:
            with torch.inference_mode():
                model.half()(sample.half(), active_stem_ids=[clarinet])
        except RuntimeError as exc:
            result["error"] = str(exc)
            save()
            return
    if args.mode == "int8":
        try:
            torch.backends.quantized.engine = "fbgemm"
            torch.ao.quantization.quantize_dynamic(model, {torch.nn.Linear}, inplace=True)
            with torch.inference_mode():
                model(sample, active_stem_ids=[clarinet])
        except RuntimeError as exc:
            result["error"] = str(exc)
            save()
            return
        result["quantized_linear_modules"] = sum(
            isinstance(module, torch.ao.nn.quantized.dynamic.Linear) for module in model.modules()
        )
    dtype = torch.float16 if args.mode == "fp16" else torch.float32
    if args.mode == "fp32":
        with torch.inference_mode():
            model(sample, active_stem_ids=[clarinet])

    @torch.inference_mode()
    def separate(mix, targets):
        native = resample(torch.from_numpy(mix.astype(np.float32)), baseline.SR, native_rate)
        indices = [names.index(target) for target in targets]
        output = torch.zeros(len(indices), native.numel())
        fade = torch.linspace(0, 1, overlap)
        start = time.perf_counter()
        for offset in range(0, native.numel(), hop):
            segment = native[offset:offset + chunk_size]
            length = segment.numel()
            if offset > 0 and length <= overlap:
                break
            padded = torch.nn.functional.pad(segment, (0, chunk_size - length))
            stereo = padded.to(dtype).expand(1, 2, -1)
            estimate = model(stereo, active_stem_ids=indices)[0, :, :, :length].mean(dim=1).float()
            if offset:
                estimate[:, :overlap] *= fade
            if offset + length < native.numel():
                estimate[:, -overlap:] *= 1 - fade
            output[:, offset:offset + length] += estimate
        elapsed = time.perf_counter() - start
        audio = resample(output, native_rate, baseline.SR).numpy()
        return audio[:, :len(mix)], elapsed

    def score(piece, condition, mix, references):
        estimates, seconds = separate(mix, list(references))
        duration = len(mix) / baseline.SR
        rows = []
        for (target, ref), output in zip(references.items(), estimates, strict=True):
            row = dict(
                piece=piece.name, condition=condition, target=target, audio_seconds=duration,
                processing_seconds=seconds, real_time_factor=seconds / duration,
                heads_per_pass=len(references),
            )
            if ref is None:
                row["output_mix_rms_db"] = 20 * np.log10(rms(output) / rms(mix))
            else:
                row["mix_sisdr"] = baseline.si_sdr(mix, ref)
                row["output_sisdr"] = baseline.si_sdr(output, ref)
                row["improvement"] = row["output_sisdr"] - row["mix_sisdr"]
            rows.append(row)
            print(json.dumps(row), flush=True)
        result["rows"].extend(rows)
        save()
        return estimates

    pieces = sorted((root / "bach" / "repo").glob("[0-9][0-9]-*"))
    ir = baseline.room()
    for index, piece in enumerate(pieces[:args.pieces]):
        stems = load_stems(piece)
        quartet = sum(stems.values())
        ref = stems["clarinet"]
        estimates = score(piece, "clean", quartet, {"clarinet": ref})
        if index == 0 and args.mode == "fp32":
            for label, audio in (("mix", quartet), ("isolated", estimates[0]), ("real-clarinet", ref)):
                sf.write(root / "out" / f"mvsep-piece1-{label}.wav", audio, baseline.SR, subtype="FLOAT")
        if args.mode != "fp32":
            break
        if index == 0:
            others = {name: stems[name] for name in ("saxophone", "bassoon", "violin")}
            score(piece, "other_instruments", quartet, others)
            for name, audio in others.items():
                score(piece, f"duet_with_{name}", ref + audio, {"clarinet": ref})
            score(piece, "clarinet_absent", sum(others.values()), {"clarinet": None})
        if index < args.phone_pieces:
            mix = baseline.phone(quartet, ir, piece.name)
            score(piece, "phone", mix, {"clarinet": np.convolve(ref, ir)[:len(ref)]})


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--results", type=Path, required=True)
    parser.add_argument("--mode", choices=("fp32", "int8", "fp16", "onnx"), default="fp32")
    parser.add_argument("--chunk-seconds", type=float, default=2)
    parser.add_argument("--pieces", type=int, default=10)
    parser.add_argument("--phone-pieces", type=int, default=4)
    run(parser.parse_args())
