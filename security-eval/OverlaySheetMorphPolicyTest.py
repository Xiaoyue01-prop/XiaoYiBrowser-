"""Source guards for the overlay browser's real overflow anchor and lifecycle."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt'

class OverlaySheetMorphPolicyTest(unittest.TestCase):
    def setUp(self):
        self.s = SRC.read_text()
        self.show = self.s.split('private fun showMenu(', 1)[1].split('private fun dismissMenu(', 1)[0]
        self.close = self.s.split('private fun dismissMenu(', 1)[1].split('private fun openInSummit(', 1)[0]

    def test_header_draws_above_webview_without_reordering_layout(self):
        drag = self.s.split('val dragZone = LinearLayout(this).apply {', 1)[1].split('val grabber', 1)[0]
        self.assertIn('translationZ = dp(2).toFloat()', drag)
        self.assertIn('clipChildren = false', drag)
        self.assertIn('clipToPadding = false', drag)
        self.assertLess(self.s.index('sheetView.addView(dragZone,'), self.s.index('sheetView.addView(view,'))
        self.assertIn('moreBtn.bringToFront()', self.s)
        self.assertIn('val surface = floating.surface.apply', self.s)
        self.assertIn('clipToOutline = true', SRC.with_name('FloatingSheetFrame.kt').read_text())

    def test_anchor_uses_rest_bounds_and_single_animation_owner(self):
        self.assertIn('LiquidMotionEngine.boundsOnScreen(anchor)', self.show)
        self.assertLess(self.show.index('AnimationSystem.cancel(anchor)'), self.show.index('LiquidMotionEngine.open('))
        self.assertIn('anchor.scaleX = 1f', self.show)
        self.assertIn('anchor.scaleY = 1f', self.show)
        self.assertIn('popScale = Constants.MENU_POP_SCALE', self.show)
        self.assertIn('popTowardTarget = Constants.MENU_POP_TOWARD', self.show)

    def test_close_owns_source_until_handoff_and_can_be_interrupted(self):
        self.assertIn('if (closing || menuClosing) return', self.show)
        self.assertIn('if (menuPanel !== card || menuClosing || started) return', self.show)
        self.assertIn('if (menuClosing && animate) return', self.close)
        self.assertIn('if (menuPanel !== card) return', self.close)
        self.assertIn('LiquidMotionEngine.close(card, AnimationSystem.MENU_MORPH_CLOSE) { remove() }', self.close)
        self.assertIn('LiquidMotionEngine.cancel(card)', self.close)
        self.assertLess(self.close.index('fun remove()'), self.close.index('menuPanel = null'))
        self.assertIn('source.alpha = 1f', self.close)
        self.assertIn('menuClosing = false', self.close)

if __name__ == '__main__': unittest.main(verbosity=2)
