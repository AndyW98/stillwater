"""Compare monophonic MusicXML with a CPMS semantic reference."""
import argparse
from fractions import Fraction
import json
from pathlib import Path

from music21 import chord, clef, converter, key, meter, note, pitch, spanner, stream

DURATIONS = {
    "whole": 4, "half": 2, "quarter": 1, "eighth": Fraction(1, 2),
    "sixteenth": Fraction(1, 4), "thirty_second": Fraction(1, 8),
}


def distance(reference, output):
    previous = list(range(len(output) + 1))
    for index, wanted in enumerate(reference, 1):
        current = [index]
        for column, found in enumerate(output, 1):
            current.append(min(previous[column] + 1, current[-1] + 1,
                               previous[column - 1] + (wanted != found)))
        previous = current
    return previous[-1]


def reference_features(path):
    features = dict(events=[], key=[], meter=[], clef=[], bars=0, ties=0)
    for token in path.read_text(encoding="utf-8").split():
        if token.startswith(("note-", "rest-")):
            value, duration = token.split("_", 1) if token.startswith("note-") else ("rest", token[5:])
            name = pitch.Pitch(value[5:].replace("b", "-")).nameWithOctave if value != "rest" else None
            plain = duration.rstrip(".")
            dots = len(duration) - len(plain)
            length = DURATIONS[plain] * sum(Fraction(1, 2 ** n) for n in range(dots + 1))
            features["events"].append(((name,) if name is not None else (), length))
        elif token == "barline":
            features["bars"] += 1
        elif token == "tie":
            features["ties"] += 1
        elif token.startswith("keySignature-"):
            signature = token.removeprefix("keySignature-")
            tonic = signature[:-1].replace("b", "-")
            features["key"].append(key.Key(tonic, "major" if signature[-1] == "M" else "minor").sharps)
        elif token.startswith("timeSignature-"):
            features["meter"].append(token.removeprefix("timeSignature-"))
        elif token.startswith("clef-"):
            features["clef"].append(token.removeprefix("clef-"))
        else:
            raise ValueError(f"Unsupported CPMS token {token!r}")
    return features


def changes(values):
    return [value for index, value in enumerate(values) if not index or values[index - 1] != value]


def output_features(path):
    score = converter.parse(path)
    parts = list(score.parts)
    if not parts:
        raise ValueError("MusicXML contains no parts")
    items = list(score.recurse().notesAndRests)
    events = []
    ties = 0
    for item in items:
        notes = list(item.notes) if isinstance(item, chord.Chord) else [item]
        notes = [component for component in notes if isinstance(component, note.Note)]
        ties += sum(n.tie is not None and n.tie.type in ("start", "continue") for n in notes)
        events.append((tuple(sorted(n.pitch.nameWithOctave for n in notes)), Fraction(item.duration.quarterLength)))
    return dict(
        events=events,
        key=changes([s.sharps for s in score.recurse().getElementsByClass(key.KeySignature)]),
        meter=changes([s.ratioString for s in score.recurse().getElementsByClass(meter.TimeSignature)]),
        clef=changes([f"{s.sign}{s.line}" for s in score.recurse().getElementsByClass(clef.Clef)]),
        bars=len(list(score.recurse().getElementsByClass(stream.Measure))),
        ties=ties, parts=len(parts), slurs=len(list(score.recurse().getElementsByClass(spanner.Slur))),
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("reference", type=Path)
    parser.add_argument("musicxml", type=Path)
    args = parser.parse_args()
    ref, result = reference_features(args.reference), output_features(args.musicxml)
    measures = ("bars", "ties", "key", "meter", "clef")
    summary = {field: {"expected": ref[field], "output": result[field]} for field in measures}
    summary.update(output_parts=result["parts"], output_slurs=result["slurs"],
                   reference_events=len(ref["events"]), output_events=len(result["events"]))
    for field, project in (
        ("event", lambda x: x), ("pitch", lambda x: x[0]), ("duration", lambda x: x[1]),
        ("rest_pattern", lambda x: not x[0]),
    ):
        expected, observed = ([project(event) for event in group] for group in (ref["events"], result["events"]))
        summary[field + "_error_rate"] = distance(expected, observed) / len(expected)
    print(json.dumps(summary, indent=2))


if __name__ == "__main__":
    main()
