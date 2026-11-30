#!/usr/bin/env bash
# Checks the app's on-device checkpoint converter (app/src/main/cpp/convert/) against
# BSRoformer.cpp's scripts/convert_to_gguf.py on the host: builds the converter with a tiny CLI,
# converts the checkpoint with both, and compares the two GGUFs with gguf-py's reader.
#
#   scripts/ckpt-to-gguf/run.sh <model.ckpt> <params.txt> <reference.gguf> <work dir>
#
# <reference.gguf>: made beforehand with the Python converter (needs torch, numpy, pyyaml,
#   librosa, einops, gguf):  python -I convert_to_gguf.py --ckpt <model.ckpt> --config <yaml>
#   --out <reference.gguf> --arch bs --dtype q8_0
# <params.txt>: the config's hyper-parameters as key=value lines (see main.cpp).
# Needs cmake, a C++17 compiler and python3 with the gguf package. Set GGML_SRC to a ggml
# checkout at the pinned commit to build offline.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
ckpt=$1 params=$2 ref=$3 work=$4
mkdir -p "$work"
extra=()
if [[ -n "${GGML_SRC:-}" ]]; then extra=(-DFETCHCONTENT_SOURCE_DIR_GGML="$GGML_SRC"); fi
cmake -S "$here" -B "$work/build" "${extra[@]}" >/dev/null
cmake --build "$work/build" -j >/dev/null
"$work/build/ckpt_to_gguf" "$ckpt" "$params" "$work/ours.gguf"
python3 -I "$here/compare.py" "$work/ours.gguf" "$ref"
