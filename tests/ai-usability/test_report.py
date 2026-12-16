import json
import tempfile
import unittest
from pathlib import Path

from agent import report
from fixtures import generate

TRACE = {
    "scenario": "S1", "title": "Find it", "persona": "p", "goal": "g", "completed": False, "end_reason": "budget",
    "metrics": {"completion": False, "steps": 3, "seconds": 4.5, "backtracks": 1, "dead_ends": 2, "cost_usd": 0.0, "findings": 1},
    "findings": [{"kind": "invariant", "id": "musicxml-action-missing", "message": "action missing", "step": 2}],
    "steps": [{"step": 0, "described": "tap 'Alpha'", "action": {"kind": "tap", "reason": "matches"}},
              {"step": 1, "described": None, "action": None}],
}
HEADER = report.run_header(sha="abcdef1234567890", device={"model": "sdk_gphone", "sdk": "35", "abi": "x86_64"},
                           policy="heuristic", model=None, prompt_version="v1")


class ReportTest(unittest.TestCase):
    def test_scenario_markdown_has_metrics_findings_and_provenance(self):
        md = report.scenario_markdown(TRACE, HEADER)
        for needle in ("S1: Find it", "not completed", "3 actions", "1 backtracks", "2 dead ends",
                       "musicxml-action-missing", "`abcdef123456`", "API 35", "prompt v1"):
            self.assertIn(needle, md)

    def test_summary_table_and_headlines(self):
        md = report.summary_markdown([TRACE], HEADER)
        self.assertIn("| S1 | no | 3 |", md)
        self.assertIn("Headline findings", md)
        self.assertIn("action missing", md)
        self.assertIn("Nothing here files issues", md)

    def test_write_run_creates_json_and_markdown(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = report.write_run(Path(tmp) / "run", HEADER, [TRACE])
            data = json.loads((root / "summary.json").read_text())
            self.assertEqual(data["header"]["build_sha"], "abcdef1234567890")
            self.assertTrue((root / "S1" / "report.md").exists())
            self.assertTrue((root / "summary.md").exists())

    def test_build_sha_prefers_ci_environment(self):
        import os
        old = os.environ.get("GITHUB_SHA")
        os.environ["GITHUB_SHA"] = "deadbeef"
        try:
            self.assertEqual(report.build_sha(Path(".")), "deadbeef")
        finally:
            if old is None:
                del os.environ["GITHUB_SHA"]
            else:
                os.environ["GITHUB_SHA"] = old


class FixtureTest(unittest.TestCase):
    def test_pdf_xref_offsets_point_at_their_objects(self):
        data = generate.pdf("X", pages=3)
        self.assertTrue(data.startswith(b"%PDF-1.4"))
        xref_at = int(data.rsplit(b"startxref\n", 1)[1].split(b"\n")[0])
        self.assertTrue(data[xref_at:].startswith(b"xref\n0 "))
        lines = data[xref_at:].split(b"\n")
        count = int(lines[1].split()[1])
        entries = lines[3:2 + count]
        for n, entry in enumerate(entries, start=1):
            self.assertEqual(len(entry) + 1, 20)
            offset = int(entry[:10])
            self.assertTrue(data[offset:].startswith(f"{n} 0 obj".encode()), n)

    def test_musicxml_is_well_formed(self):
        import xml.etree.ElementTree as ET
        root = ET.fromstring(generate.musicxml("T"))
        self.assertEqual(root.tag, "score-partwise")
        self.assertEqual(len(root.findall(".//note")), 8)


if __name__ == "__main__":
    unittest.main()
