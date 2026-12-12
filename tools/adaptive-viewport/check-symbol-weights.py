"""Source/geometry regression checks (not an Android rendering test)."""
from pathlib import Path
import re
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'

def src(name):
    return (ROOT / name).read_text()

class SymbolWeights(unittest.TestCase):
    def test_common_navigation_stroke(self):
        s = src('SummitSymbols.kt')
        self.assertIn('const val STROKE_WIDTH = 2.1f', s)
        strokes = s.split('private val strokes = setOf(', 1)[1].split(')', 1)[0].split(', ')
        for icon in ('ARROW_BACK', 'ARROW_FORWARD', 'HOME', 'PAGE_MENU', 'TABS'):
            self.assertIn(icon, strokes)
        cases = s.split('internal fun strokeWidth', 1)[1].split('internal fun live', 1)[0]
        self.assertNotRegex(cases, r'ARROW_BACK|ARROW_FORWARD|HOME|PAGE_MENU|TABS')
        self.assertIn('if (path in strokes) STROKE_WIDTH else 0f', cases)

    def test_detail_exceptions_and_filled_icons(self):
        s = src('SummitSymbols.kt')
        self.assertIn('FOOTBALL, TRANSLATE -> 1.65f', s)
        self.assertIn('TRASH, PRINT, PASTE, TUNE, COPY -> 1.9f', s)
        self.assertIn('style = if (width > 0f) Paint.Style.STROKE else Paint.Style.FILL', s)

    def test_equal_display_weights(self):
        orb, toolbar, kit = map(src, ('OrbMenuController.kt', 'ToolbarController.kt', 'UiKit.kt'))
        self.assertIn('setPadding(dp(7), dp(7), dp(7), dp(7))', orb)
        self.assertIn('const val ORB_SUB_BUTTON_DP = 36', kit)
        self.assertIn('pageMenuBtn.setPadding(dp(6), dp(6), dp(6), dp(6))', toolbar)
        self.assertIn('urlPill.addView(pageMenuBtn, LinearLayout.LayoutParams(dp(34), dp(34)))', toolbar)
        self.assertAlmostEqual((36-14)*2.1/24, (34-12)*2.1/24)

    def test_ring_gyro_and_morph(self):
        s = src('OrbGlyph.kt')
        self.assertIn('min(b.width(), b.height()) * (1.65f / 26f)', s)
        self.assertIn('ringPaint.strokeWidth = strokeWidth', s)
        self.assertIn('val baseStroke = ringPaint.strokeWidth', s)
        self.assertIn('baseStroke * SEC_STROKE', s)
        self.assertIn('const val SEC_STROKE = 0.8f', s)
        self.assertAlmostEqual(26*(1.65/26), 1.65)
        self.assertAlmostEqual(1.65*.8, 1.32)

    def test_animation_timing(self):
        s = src('OrbGlyph.kt')
        for value in ('REST_MS = 170L', 'SPIN_MS = 1000L', 'SHAPE_MS = 714L', 'SPIN_OUT_MS = 1500L', 'SEC_ALPHA = 0.62f'):
            self.assertIn(value, s)

if __name__ == '__main__':
    unittest.main(verbosity=2)
