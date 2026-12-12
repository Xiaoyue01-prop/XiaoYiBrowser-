"""Source and geometry checks; not an Android rendering test."""
from pathlib import Path
import math
import re
import unittest

ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'

def source(name):
    return (ROOT / name).read_text()

def number(name):
    return float(re.search(r'const val ' + name + r'\s*=\s*([\d.]+)', source('UiKit.kt')).group(1))

class ToolbarSizing(unittest.TestCase):
    def test_height_and_font(self):
        self.assertEqual(number('BOTTOM_BAR_HEIGHT_DP'), 46)
        self.assertEqual(number('ADDRESS_TEXT_SIZE_SP'), 17)
        for name in ('ToolbarController.kt', 'ReaderModeController.kt'):
            self.assertIn('textSize = Constants.ADDRESS_TEXT_SIZE_SP', source(name))

    def test_pill_width(self):
        h = number('BOTTOM_BAR_HEIGHT_DP')
        for screen in (320, 360, 390, 412, 600):
            old = screen - 2*14 - 2*40 - 2*8
            new = screen - 2*14 - 2*h - 2*8
            self.assertEqual(old-new, 12)
            self.assertGreater(new-2*8-2*34, 0)
        self.assertIn('dp(34)', source('ToolbarController.kt'))

    def test_orb_spacing(self):
        h = number('BOTTOM_BAR_HEIGHT_DP')
        s = number('ORB_SUB_BUTTON_DP')
        r = number('ORB_EXPAND_RADIUS_DP')
        self.assertEqual((h-s)/2, 5)
        self.assertGreater(r-(h+s)/2, 0)
        self.assertGreater(2*r*math.sin(math.pi/8)-s, 0)
        self.assertIn('subButtonInset()', source('OrbMenuController.kt'))
        self.assertIn('dp(Constants.ORB_EXPAND_RADIUS_DP)', source('OrbMenuController.kt'))

    def test_adaptive_reserve(self):
        self.assertEqual(number('BOTTOM_BAR_HEIGHT_DP')+10+number('WEB_TOOLBAR_GAP_DP'), 62)
        self.assertIn('insetBottom + dp(BOTTOM_BAR_HEIGHT_DP) + dp(10) + dp(Constants.WEB_TOOLBAR_GAP_DP)', source('MainActivity.kt'))
        self.assertIn('bottomBarHeightDp * 0.62f', source('PageEdgeController.kt'))

    def test_menu_viewport_limit(self):
        self.assertIn('maxRowsHeight = rowHeight * 5', source('MenuController.kt'))

if __name__ == '__main__':
    unittest.main(verbosity=2)
