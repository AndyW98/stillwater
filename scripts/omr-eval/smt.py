"""Run an ungated SMT checkpoint on CPU and convert its Humdrum output."""
import argparse
import json
from pathlib import Path
import sys
import time

import cv2
from music21 import converter
import psutil
import torch


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("model", choices=("smt-grandstaff", "smt-camera-grandstaff"))
    parser.add_argument("image", type=Path)
    args = parser.parse_args()
    sys.path.insert(0, str(args.root / "SMT"))
    from data_augmentation.data_augmentation import convert_img_to_tensor
    from smt_model import SMTModelForCausalLM

    torch.set_num_threads(4)
    torch.set_num_interop_threads(1)
    cv2.setNumThreads(4)
    output = args.root / "out" / args.model
    output.mkdir(parents=True, exist_ok=True)
    base = output / args.image.stem
    image = cv2.imread(str(args.image))
    if image is None:
        raise ValueError(f"Cannot read {args.image}")
    start = time.perf_counter()
    model = SMTModelForCausalLM.from_pretrained(args.root / args.model, local_files_only=True).eval()
    with torch.inference_mode():
        tokens, _ = model.predict(convert_img_to_tensor(image).unsqueeze(0), convert_to_str=True)
    kern = "".join(tokens).replace("<b>", "\n").replace("<s>", " ").replace("<t>", "\t")
    base.with_suffix(".krn").write_text(kern, encoding="utf-8")
    row = {"model": args.model, "image": args.image.name, "tokens": len(tokens)}
    try:
        converter.parseData(kern, format="humdrum").write("musicxml", fp=base.with_suffix(".musicxml"))
        row["exported"] = True
    except Exception as exc:
        row.update(exported=False, error_type=type(exc).__name__)
    row.update(seconds=time.perf_counter() - start, peak_wset_bytes=psutil.Process().memory_info().peak_wset)
    base.with_suffix(".result.json").write_text(json.dumps(row, indent=2) + "\n", encoding="utf-8")
    print(row)


if __name__ == "__main__":
    main()
