import unittest

from controller import a11y

DUMP = """<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>
<hierarchy rotation="0">
 <node index="0" text="" resource-id="" class="android.widget.FrameLayout" clickable="false" enabled="true" scrollable="false" long-clickable="false" bounds="[0,0][1080,2400]">
  <node index="0" text="Alpha Etude" class="android.widget.TextView" clickable="true" enabled="true" scrollable="false" long-clickable="true" bounds="[10,100][500,200]" />
  <node index="1" text="" content-desc="Reader options" class="android.view.View" clickable="true" enabled="true" scrollable="false" long-clickable="false" bounds="[900,20][1000,120]" />
  <node index="2" text="" content-desc="" class="android.view.View" clickable="false" enabled="true" scrollable="false" long-clickable="false" bounds="[0,0][5,5]" />
  <node index="3" text="Page 1 of 3" class="android.widget.TextView" clickable="false" enabled="true" scrollable="false" long-clickable="false" bounds="[600,20][800,120]" />
  <node index="4" text="Tiny" class="android.widget.TextView" clickable="false" enabled="true" scrollable="false" long-clickable="false" bounds="[0,0][1,1]" />
 </node>
</hierarchy>
UI hierarchy dumped to: /dev/tty"""


class ParseTest(unittest.TestCase):
    def test_parses_labelled_and_clickable_nodes_only(self):
        nodes = a11y.parse_hierarchy(DUMP)
        self.assertEqual([n.label for n in nodes], ["Alpha Etude", "Reader options", "Page 1 of 3"])
        self.assertEqual([n.index for n in nodes], [0, 1, 2])

    def test_flags_and_geometry(self):
        a, b, _ = a11y.parse_hierarchy(DUMP)
        self.assertTrue(a.clickable and a.long_clickable)
        self.assertEqual(a.center, (255, 150))
        self.assertEqual(b.desc, "Reader options")
        self.assertEqual(b.text, "")

    def test_trailing_status_line_is_ignored(self):
        self.assertEqual(len(a11y.parse_hierarchy(DUMP)), 3)

    def test_no_hierarchy_is_an_error(self):
        with self.assertRaises(ValueError):
            a11y.parse_hierarchy("ERROR: null root node returned by UiTestAutomationBridge.")

    def test_find_and_contains_ignore_case(self):
        nodes = a11y.parse_hierarchy(DUMP)
        self.assertEqual(a11y.find(nodes, ["alpha"]).label, "Alpha Etude")
        self.assertTrue(a11y.contains(nodes, ["PAGE 1 OF"]))
        self.assertFalse(a11y.contains(nodes, ["Concert Mode"]))

    def test_signature_ignores_counters_and_order(self):
        a = a11y.parse_hierarchy(DUMP)
        b = a11y.parse_hierarchy(DUMP.replace("Page 1 of 3", "Page 2 of 3"))
        self.assertEqual(a11y.signature(a), a11y.signature(b))
        c = a11y.parse_hierarchy(DUMP.replace("Alpha Etude", "Beta Etude"))
        self.assertNotEqual(a11y.signature(a), a11y.signature(c))

    def test_render_tree_lists_clickable_flags(self):
        out = a11y.render_tree(a11y.parse_hierarchy(DUMP))
        self.assertIn("'Alpha Etude' (click, long)", out)
        self.assertIn("desc='Reader options'", out)


if __name__ == "__main__":
    unittest.main()
