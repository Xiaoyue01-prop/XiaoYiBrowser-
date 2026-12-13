"""Regression guard for the unrotated history/bookmark morph source."""
from pathlib import Path
import re
import unittest

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge'

class RowMenuAnchorPolicyTest(unittest.TestCase):
    def test_row_menu_uses_vertical_glyph_without_view_rotation(self):
        src = (SRC / 'EntryListSheet.kt').read_text()
        body = src.split('private fun buildActions(', 1)[1].split('private fun deleteRow(', 1)[0]
        self.assertIn('circleButton(Icons.MORE_VERT,', body)
        self.assertNotRegex(body, r'\brotation\s*=|setRotation\s*\(')
        self.assertIn('showRowMenu(entry, more, row)', body)
        menu = src.split('private fun showRowMenu(', 1)[1].split('private fun closeRowMenu(', 1)[0]
        self.assertIn('LiquidMotionEngine.boundsOnScreen(anchor)', menu)
        self.assertRegex(menu, r'LiquidMotionEngine\.open\(\s*card,\s*anchor,')

    def test_vertical_glyph_is_centered_and_keeps_three_dots(self):
        src = (SRC / 'SummitSymbols.kt').read_text()
        path = re.search(r'const val MORE_VERT = "([^"]+)"', src).group(1)
        self.assertEqual(re.findall(r'M([\d.]+) ([\d.]+)', path), [('12', '3.2'), ('12', '10.2'), ('12', '17.2')])
        self.assertEqual(path.count('A1.8 1.8'), 6)
        self.assertEqual(path.count('Z'), 3)

if __name__ == '__main__': unittest.main(verbosity=2)
