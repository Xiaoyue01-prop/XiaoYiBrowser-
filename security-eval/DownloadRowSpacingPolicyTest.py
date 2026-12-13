"""Static invariants for reused download cards; not a device layout test."""
from pathlib import Path
import unittest
SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge'
class DownloadRowSpacingPolicyTest(unittest.TestCase):
    def test_gap_for_new_and_reused_rows(self):
        s = (SRC / 'BrowserToolsController.kt').read_text().split('private fun renderDownloadItems(', 1)[1].split('private fun createDownloadRow(', 1)[0]
        self.assertIn('LinearLayout.LayoutParams(-1, -2).apply { topMargin = if (index == 0) 0 else dp(10) }', s)
        self.assertIn('val gap = if (index == 0) 0 else dp(10)', s)
        self.assertIn('if (lp.topMargin != gap)', s)
        self.assertIn('lp.topMargin = gap', s)
        self.assertIn('row.card.layoutParams = lp', s)
        self.assertIn('downloadRows.getOrPut(item.id)', s)
        self.assertIn('bindDownloadRow(row, item)', s)
    def test_diagnostics_only_on_state_change(self):
        s = (SRC / 'BrowserBottomSheet.kt').read_text()
        self.assertIn('ApplicationInfo.FLAG_DEBUGGABLE', s)
        self.assertIn('if (debugBackdrop && lastReportedGlass != allowed)', s)
        self.assertIn('lastReportedGlass = allowed', s)
        self.assertIn('local backdrop eligible; tint=65%; blurDp=10', s)
if __name__ == '__main__': unittest.main(verbosity=2)
