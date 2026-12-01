"""Inspect LiteRT model operators and time the desktop reference pipeline."""
import argparse
import json
from pathlib import Path
import subprocess
import sys
import time

import psutil


def worker(root, threads):
    from ai_edge_litert import schema_py_generated as schema
    from sheet_music_recognition import Interpreter

    model = root / "score-omr" / "models" / "music_sheets_v4_float16.tflite"
    model_data = schema.Model.GetRootAsModel(model.read_bytes(), 0)
    builtin_names = {v: k for k, v in vars(schema.BuiltinOperator).items() if isinstance(v, int)}
    graph = model_data.Subgraphs(0)
    operators = []
    for index in range(graph.OperatorsLength()):
        code = model_data.OperatorCodes(graph.Operators(index).OpcodeIndex())
        operators.append((builtin_names[code.BuiltinCode()], code.Version()))
    print(json.dumps({"operators": sorted(set(operators)), "model_bytes": model.stat().st_size}), flush=True)
    start = time.perf_counter()
    engine = Interpreter(threads=threads)
    document = engine.interpret_document(root / "png" / "rose-003.png")
    print(json.dumps({"threads": threads, "seconds": time.perf_counter() - start,
                      "pages": len(document["pages"])}), flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("root", type=Path)
    parser.add_argument("--worker", type=int)
    args = parser.parse_args()
    if args.worker:
        worker(args.root, args.worker)
        return
    rows = []
    output = args.root / "out" / "score-reader-smoke.json"
    for threads in (2, 4):
        peak = 0
        log = output.with_name(f"score-reader-{threads}.log")
        with log.open("wb") as sink:
            with subprocess.Popen([sys.executable, __file__, str(args.root), "--worker",
                                   str(threads)], stdout=sink, stderr=subprocess.STDOUT) as child:
                process = psutil.Process(child.pid)
                while child.poll() is None:
                    try:
                        children = [process, *process.children(recursive=True)]
                        peak = max(peak, sum(p.memory_info().rss for p in children if p.is_running()))
                    except psutil.NoSuchProcess:
                        pass
                    time.sleep(0.05)
        rows.append(dict(threads=threads, exit_code=child.returncode, peak_tree_rss_bytes=peak,
                         output=[json.loads(line) for line in log.read_text(errors="replace").splitlines()
                                 if line.startswith("{")]))
        output.write_text(json.dumps(rows, indent=2) + "\n", encoding="utf-8")
        print(rows[-1], flush=True)


if __name__ == "__main__":
    main()
