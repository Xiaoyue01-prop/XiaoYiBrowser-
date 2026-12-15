"""Host-side regression model and source guards; not an Android rendering test."""
import math
import unittest
from pathlib import Path

SOURCE = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge/AnchoredChoiceMenu.kt'

def pixel(x):
    return math.floor(x + .5)

class ChoiceAnchor(unittest.TestCase):
    def test_old_rounding_can_invalidate_stationary_layout(self):
        origin = 420.35
        old = {pixel(pixel(origin + 45 * (1 - scale)) - 45 * (1 - scale))
               for scale in (.85, .9, .97, 1., 1.03, 1.06)}
        self.assertGreater(len(old), 1)
        self.assertEqual({pixel(origin)}, {420})

    def test_layout_anchor_ignores_source_spring_but_follows_parent_scroll(self):
        for density in (1., 1.5, 2.625, 3.5, 4.):
            left, top = 80 * density, 200 * density
            w, h = 70 * density, 44 * density
            def bounds(scroll=0, parent_y=0):
                return tuple(map(pixel, (left, top - scroll + parent_y, left + w, top + h - scroll + parent_y)))
            before = bounds()
            for scale in (.85, .95, 1., 1.05, 1.1):
                # The source's own scale/pivot is deliberately not an input.
                self.assertEqual(bounds(), before)
            self.assertNotEqual(bounds(scroll=10), before)
            self.assertNotEqual(bounds(parent_y=10), before)

    def test_source_uses_layout_and_keeps_safety_guard(self):
        s = SOURCE.read_text()
        helper = s.split('private fun layoutAnchorBounds',1)[1].split('private fun geometry',1)[0]
        for token in ('LiveAffineCoordinates.toGlobal(parent, anchorMatrix)', 'root.transformMatrixToLocal(anchorMatrix)', 'anchor.left - parent.scrollX', 'anchor.top - parent.scrollY', 'anchorMatrix.mapRect(anchorRect)'):
            self.assertIn(token, helper)
        self.assertNotIn('LiquidMotionEngine.boundsOnScreen(anchor)',s)
        self.assertIn('if (geometry(anchor) != initial) dismiss()',s)
        self.assertIn('anchor.getGlobalVisibleRect(visible)',s)
        self.assertIn('root.resources.configuration.orientation',s)
        self.assertIn('LiquidMotionEngine.close(panel, AnimationSystem.MENU_MORPH_CLOSE)',s)

if __name__ == '__main__':
    unittest.main(verbosity=2)
