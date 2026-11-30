"""Compares two GGUF files with gguf-py's reader: metadata (keys, types, values, order), tensor
infos (names, shapes, types, order, offsets) and tensor bytes. Exit status 0 when they match.

    python -I compare.py ours.gguf reference.gguf
"""

import hashlib
import sys

from gguf import GGUFReader


def field_value(field):
    if not field.types:
        return None
    if field.types[0].name == "ARRAY":
        return [field.contents(i) for i in range(len(field.data))]
    return field.contents()


def describe(path):
    reader = GGUFReader(path)
    fields = [
        (name, [t.name for t in field.types], field_value(field))
        for name, field in reader.fields.items()
        if not name.startswith("GGUF.")  # header pseudo-fields (version, counts)
    ]
    header = {name: field.contents() for name, field in reader.fields.items() if name.startswith("GGUF.")}
    tensors = [
        (t.name, list(map(int, t.shape)), t.tensor_type.name, int(t.data_offset), hashlib.sha256(t.data.tobytes()).hexdigest())
        for t in reader.tensors
    ]
    return header, fields, tensors


def main(ours_path, ref_path):
    ours_header, ours_fields, ours_tensors = describe(ours_path)
    ref_header, ref_fields, ref_tensors = describe(ref_path)
    problems = 0

    if ours_header != ref_header:
        print(f"header differs: {ours_header} vs {ref_header}")
        problems += 1
    print(f"header: {ours_header}")

    if [f[0] for f in ours_fields] != [f[0] for f in ref_fields]:
        print("metadata keys differ (or their order):")
        print("  ours:", [f[0] for f in ours_fields])
        print("  ref: ", [f[0] for f in ref_fields])
        problems += 1
    for ours, ref in zip(ours_fields, ref_fields):
        if ours != ref:
            print(f"metadata differs: {ours} vs {ref}")
            problems += 1
    print(f"metadata: {len(ours_fields)} keys")
    for name, types, value in ours_fields:
        shown = value if not isinstance(value, list) else f"[{len(value)} items: {value[:4]}...]"
        print(f"  {name} ({'/'.join(types)}) = {shown}")

    if len(ours_tensors) != len(ref_tensors):
        print(f"tensor count differs: {len(ours_tensors)} vs {len(ref_tensors)}")
        problems += 1
    mismatched = [(o, r) for o, r in zip(ours_tensors, ref_tensors) if o != r]
    for ours, ref in mismatched[:20]:
        print(f"tensor differs:\n  ours {ours}\n  ref  {ref}")
    problems += len(mismatched)
    types = {}
    for _, _, t, _, _ in ours_tensors:
        types[t] = types.get(t, 0) + 1
    print(f"tensors: {len(ours_tensors)} ({types}); {len(mismatched)} differ in name/shape/type/offset/bytes")

    print("MATCH" if problems == 0 else f"{problems} DIFFERENCES")
    return 0 if problems == 0 else 1


if __name__ == "__main__":
    sys.exit(main(sys.argv[1], sys.argv[2]))
