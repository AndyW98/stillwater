"""Compare local Chat Completions image-to-notation output on the OMR corpus."""
import argparse
import base64
import json
import mimetypes
import os
from pathlib import Path
import re
import time
from urllib.request import Request, urlopen

from cpms_score import distance, output_features, reference_features
from eval import PAGES
from music21 import converter

PROMPT = (
    "Transcribe the printed music in this image into {format}. Preserve written pitches, "
    "accidentals, octaves, key, time, clef, note lengths, rests, barlines, ties and slurs. "
    "Use the visible notation only and preserve the order of the music. "
    "Return one complete score as raw {format}, with no Markdown or explanation."
)


def run(args):
    output = args.root / "out" / "vlm"
    output.mkdir(parents=True, exist_ok=True)
    photos = sorted((args.root / "cpms" / "semantic" / "test").glob("*-1-1/*.jpeg"))[:2]
    scans = [args.root / "png" / f"{name}-{page:03}.png"
             for name, pages in PAGES.items() if name != "bach" for page in pages]
    inputs = args.images or photos + scans
    rows = []
    key = os.environ.get("OMR_API_KEY")
    headers = {"Content-Type": "application/json"}
    if key:
        headers["Authorization"] = "Bearer " + key
    for path in inputs:
        image = base64.b64encode(path.read_bytes()).decode("ascii")
        data_url = f"data:{mimetypes.guess_type(path)[0]};base64,{image}"
        semantic = path.with_suffix(".semantic")
        for fmt in ("MusicXML", "ABC"):
            prompt = PROMPT.format(format=fmt)
            body = {
                "model": args.model, "temperature": 0, "max_tokens": args.max_tokens,
                "messages": [{"role": "user", "content": [
                    {"type": "text", "text": prompt},
                    {"type": "image_url", "image_url": {"url": data_url}},
                ]}],
            }
            request = Request(args.base.rstrip("/") + "/chat/completions",
                              data=json.dumps(body).encode(), headers=headers)
            start = time.perf_counter()
            with urlopen(request, timeout=600) as response:
                data = json.load(response)
            seconds = time.perf_counter() - start
            choice = data["choices"][0]
            content = choice["message"].get("content") or ""
            base = output / f"{path.stem}-{fmt.lower()}"
            base.with_suffix(".txt").write_text(content, encoding="utf-8")
            text = re.sub(r"\A[ ]*~~~[^\n]*\n|\n~~~[ ]*\Z", "", content.strip().replace(chr(96) * 3, "~~~"))
            row = dict(model=data.get("model", args.model), format=fmt, image=path.name,
                       condition="photo_crop" if semantic.exists() else "scan",
                       seconds=seconds, tokens=data.get("usage"), finish=choice.get("finish_reason"),
                       parsed=False)
            try:
                xml = base.with_suffix(".musicxml")
                if fmt == "ABC":
                    converter.parseData(text, format="abc").write("musicxml", fp=xml)
                else:
                    xml.write_text(text, encoding="utf-8")
                actual = output_features(xml)
                row.update(parsed=True, events=len(actual["events"]), bars=actual["bars"],
                           part_count=actual["parts"], clef=actual["clef"], key=actual["key"],
                           meter=actual["meter"], ties=actual["ties"], slurs=actual["slurs"])
                if semantic.exists():
                    expected = reference_features(semantic)
                    for field, projection in (
                        ("event", lambda e: e), ("pitch", lambda e: e[0]),
                        ("duration", lambda e: e[1]), ("rest", lambda e: not e[0]),
                    ):
                        a = [projection(e) for e in expected["events"]]
                        b = [projection(e) for e in actual["events"]]
                        row[field + "_error_rate"] = distance(a, b) / len(a)
                    row["reference"] = {k: expected[k] for k in ("bars", "ties", "clef", "key", "meter")}
            except Exception as exc:
                row["parse_error"] = type(exc).__name__
            rows.append(row)
            print(json.dumps(row), flush=True)
            args.results.write_text(json.dumps(rows, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("images", type=Path, nargs="*")
    parser.add_argument("--base", default="http://127.0.0.1:18150/v1")
    parser.add_argument("--model", required=True)
    parser.add_argument("--results", type=Path, required=True)
    parser.add_argument("--max-tokens", type=int, default=3072)
    run(parser.parse_args())
