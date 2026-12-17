"""Writes the synthetic fixtures the scenarios use. Nothing here is real or copyrighted music or documents.

    python3 tests/ai-usability/fixtures/generate.py OUT_DIR
"""
from __future__ import annotations

import sys
from pathlib import Path


def pdf(label: str, pages: int = 3) -> bytes:
    """A small valid PDF with a correct xref table; page N reads '<label> page N'."""
    out = bytearray()
    offsets = []

    def w(s: str) -> None:
        out.extend(s.encode("latin-1"))

    def obj(n: int, body: str) -> None:
        offsets.append(len(out))
        w(f"{n} 0 obj\n{body}\nendobj\n")

    w("%PDF-1.4\n")
    kids = " ".join(f"{4 + i * 2} 0 R" for i in range(pages))
    obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
    obj(2, f"<< /Type /Pages /Kids [{kids}] /Count {pages} >>")
    obj(3, "<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    for i in range(pages):
        content = f"BT /F1 48 Tf 72 700 Td ({label} page {i + 1}) Tj ET"
        obj(4 + i * 2, f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents {5 + i * 2} 0 R "
                       "/Resources << /Font << /F1 3 0 R >> >> >>")
        obj(5 + i * 2, f"<< /Length {len(content)} >>\nstream\n{content}\nendstream")
    xref = len(out)
    count = len(offsets) + 1
    w(f"xref\n0 {count}\n0000000000 65535 f \n")
    for o in offsets:
        w(f"{o:010d} 00000 n \n")
    w(f"trailer\n<< /Size {count} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n")
    return bytes(out)


def musicxml(title: str) -> bytes:
    def note(step: str, octave: int) -> str:
        return f"<note><pitch><step>{step}</step><octave>{octave}</octave></pitch><duration>1</duration><type>quarter</type></note>"
    m1 = "".join(note(s, o) for s, o in (("C", 4), ("D", 4), ("E", 4), ("F", 4)))
    m2 = "".join(note(s, o) for s, o in (("G", 4), ("A", 4), ("B", 4), ("C", 5)))
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<score-partwise version="4.0">
  <work><work-title>{title}</work-title></work>
  <part-list><score-part id="P1"><part-name>Piano</part-name></score-part></part-list>
  <part id="P1">
    <measure number="1"><attributes><divisions>1</divisions><key><fifths>0</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><clef><sign>G</sign><line>2</line></clef></attributes>{m1}</measure>
    <measure number="2">{m2}</measure>
  </part>
</score-partwise>
""".encode()


def write_all(out: Path) -> list:
    out.mkdir(parents=True, exist_ok=True)
    files = {"Alpha Etude.pdf": pdf("Alpha Etude"), "Beta Etude.pdf": pdf("Beta Etude"),
             "Gamma Etude.pdf": pdf("Gamma Etude"), "Delta Scale.musicxml": musicxml("Delta Scale")}
    for name, data in files.items():
        (out / name).write_bytes(data)
    return sorted(files)


if __name__ == "__main__":
    target = Path(sys.argv[1] if len(sys.argv) > 1 else "fixtures-out")
    print("\n".join(str(target / n) for n in write_all(target)))
