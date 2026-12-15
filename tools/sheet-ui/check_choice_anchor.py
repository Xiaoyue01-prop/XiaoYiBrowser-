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
        self.assertIn('if (geometry(anchor, sourceHiddenByMorph = hiddenByMorph) != initial) dismiss()',s)
        self.assertIn('anchor.getGlobalVisibleRect(visible)',s)
        self.assertIn('root.resources.configuration.orientation',s)
        self.assertIn('LiquidMotionEngine.close(panel, AnimationSystem.MENU_MORPH_CLOSE)',s)

    def test_real_source_uses_existing_morph_and_hide_lease(self):
        s = SOURCE.read_text()
        engine = SOURCE.with_name('LiquidMotionEngine.kt').read_text()
        self.assertIn('LiquidMotionEngine.open(panel, origin = anchor,', s)
        self.assertNotIn('originRect =', s)
        self.assertIn('LiquidMotionEngine.isSourceHiddenBy(panel, anchor)', s)
        self.assertIn('(!sourceHiddenByMorph && anchor.alpha <= 0f)', s)
        self.assertIn('it.held && it.source?.get() === source', engine)
        self.assertIn('src.alpha = 0f', engine)
        self.assertIn('src.alpha = lease.alpha', engine)
        self.assertIn('panel?.let(LiquidMotionEngine::cancel)', s)
        self.assertIn('sourceVisible(s, true)', engine)

    def test_morph_owns_press_scale_without_canceling_elastic_pull(self):
        s = SOURCE.read_text()
        motion = SOURCE.with_name('AnimationSystem.kt').read_text()
        self.assertLess(s.index('settlePressScaleForMorph(anchor)'), s.index('LiquidMotionEngine.open(panel, origin = anchor'))
        helper = motion.split('fun settlePressScaleForMorph', 1)[1].split('fun scaleTo', 1)[0]
        for axis in ('X', 'Y'):
            self.assertIn(f'isSpringingTo(view, DynamicAnimation.SCALE_{axis}, 1f)', helper)
            self.assertIn(f'cancel(view, DynamicAnimation.SCALE_{axis})', helper)
        self.assertNotIn('ElasticPull', helper)
        self.assertNotIn('cancel(view)', helper)

    def test_hidden_source_only_bypasses_alpha(self):
        def valid(alpha, held=False, attached=True, shown=True, visible=True, same_geometry=True):
            return attached and shown and visible and same_geometry and (held or alpha > 0)
        self.assertTrue(valid(0, held=True))
        self.assertFalse(valid(0, held=False))
        for key in ('attached', 'shown', 'visible', 'same_geometry'):
            self.assertFalse(valid(0, held=True, **{key: False}))

if __name__ == '__main__':
    unittest.main(verbosity=2)
