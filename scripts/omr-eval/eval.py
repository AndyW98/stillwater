"""Render the scan suite or time one recognizer invocation with a four-thread budget."""
import argparse
import json
import os
from pathlib import Path
import subprocess
import sys
import time

import psutil

PAGES = {
    "rose": (3, 4, 5, 6),
    "andersen": (4, 5, 6, 7),
    "ferling": (4, 5, 6, 7),
    "bach": (6, 7),
}


def oemer(image, output):
    import cv2
    import onnxruntime as ort
    from oemer.ete import main

    cv2.setNumThreads(4)
    original = ort.InferenceSession

    def cpu_session(path, *args, **kwargs):
        options = ort.SessionOptions()
        options.intra_op_num_threads = 4
        options.inter_op_num_threads = 1
        return original(path, sess_options=options, providers=["CPUExecutionProvider"])

    ort.InferenceSession = cpu_session
    sys.argv = ["oemer", image, "-o", output]
    main()


def render(root):
    output = root / "png"
    output.mkdir(exist_ok=True)
    for score, pages in PAGES.items():
        for page in pages:
            subprocess.run(
                ["pdftoppm", "-f", str(page), "-l", str(page), "-r", "300", "-png",
                 "-singlefile", str(root / "pdf" / f"{score}.pdf"), str(output / f"{score}-{page:03}")],
                check=True,
            )


def evaluate(root, engine, images):
    output = root / "out" / engine
    output.mkdir(parents=True, exist_ok=True)
    result = []
    masks = os.environ.get("PYTHONPATH", "")
    for image in images:
        base = output / image.stem
        xml = base.with_suffix(".musicxml")
        env = dict(os.environ, OMP_NUM_THREADS="4", OPENBLAS_NUM_THREADS="4",
                   MKL_NUM_THREADS="4", PYTHONDONTWRITEBYTECODE="1",
                   JAVA_TOOL_OPTIONS="-XX:ActiveProcessorCount=4")
        if engine == "oemer":
            env["PYTHONPATH"] = str(root / "oemer") + os.pathsep + masks
            command = [sys.executable, str(Path(__file__).resolve()), "oemer-worker", str(image), str(output)]
        else:
            env["PYTHONPATH"] = str(root / "score-packages")
            command = [str(root / "score-packages" / "bin" / "score-reader.exe"),
                       str(image), "-o", str(base.with_suffix(".json")), "--musicxml", str(xml)]
        peak = 0
        start = time.perf_counter()
        with base.with_suffix(".log").open("wb") as log:
            with subprocess.Popen(command, stdout=log, stderr=subprocess.STDOUT, env=env) as child:
                process = psutil.Process(child.pid)
                while child.poll() is None:
                    working_set = 0
                    try:
                        processes = [process, *process.children(recursive=True)]
                    except psutil.NoSuchProcess:
                        break
                    for worker in processes:
                        try:
                            working_set += worker.memory_info().rss
                        except psutil.NoSuchProcess:
                            pass
                    peak = max(peak, working_set)
                    time.sleep(0.05)
        row = dict(engine=engine, image=image.name, seconds=time.perf_counter() - start,
                   peak_tree_rss_bytes=peak, exit_code=child.returncode, exported=xml.is_file())
        result.append(row)
        print(json.dumps(row), flush=True)
        (output / "metrics.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    if sys.argv[1:2] == ["oemer-worker"]:
        oemer(*sys.argv[2:])
    else:
        parser = argparse.ArgumentParser(description=__doc__)
        parser.add_argument("root", type=Path)
        parser.add_argument("engine", choices=("render", "oemer", "score-reader"))
        parser.add_argument("images", nargs="*", type=Path)
        args = parser.parse_args()
        if args.engine == "render":
            render(args.root)
        else:
            scans = [args.root / "png" / f"{name}-{page:03}.png" for name, pages in PAGES.items() for page in pages]
            evaluate(args.root, args.engine, args.images or scans)
