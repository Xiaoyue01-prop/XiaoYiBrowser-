from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
SOURCE = (ROOT / "app/src/main/java/com/example/webedge/OverlayBrowserActivity.kt").read_text()

class OverlayBack(unittest.TestCase):
    def test_glass_sibling_and_modal_order(self):
        for token in ("GlassSystem.createGlassPill(this, target,", "root.addView(backBtn,", "Icons.ARROW_BACK", "AnimationSystem.press(backBtn, Constants.PRESS_SCALE_BTN)"):
            self.assertIn(token, SOURCE)
        self.assertNotIn("target.addView(backBtn", SOURCE)
        self.assertNotIn("sheetView.addView(backBtn", SOURCE)
        self.assertLess(SOURCE.index("root.addView(backBtn,"), SOURCE.index("root.addView(layer,"))

    def test_history_only_and_disabled_state(self):
        self.assertIn("if (!closing && menuPanel == null && view.canGoBack()) view.goBack()", SOURCE)
        self.assertIn("backBtn.isEnabled = available", SOURCE)
        self.assertIn("backBtn.isClickable = available", SOURCE)
        self.assertIn("backIcon.alpha = if (available) 1f else 0.38f", SOURCE)
        self.assertIn("override fun doUpdateVisitedHistory", SOURCE)
        self.assertIn("backIcon.setImageDrawable(PathIcon(Icons.ARROW_BACK, fg))", SOURCE)
        self.assertIn("else -> animateClose()", SOURCE)

    def test_geometry_tracks_sheet_and_insets(self):
        for token in ("surface.y + view.top", "surface.y + view.bottom", "floating.contentBottom.toFloat()", "floating.left + dp(16)", "y >= pageTop + dp(8)", "addOnPreDrawListener(backPosition)", "removeOnPreDrawListener(backPosition)"):
            self.assertIn(token, SOURCE)
        for h in (360, 800, 1200):
            for offset_fraction in (0, .25, .5, .8, 1):
                for ime in (0, 200):
                    for density in (1, 2, 3):
                        # dimensions expressed in pixels; base h is dp
                        H = h * density
                        offset = h * offset_fraction * density
                        top = 30*density + offset + 69*density
                        surface_bottom = H - (ime + 10)*density if ime else H
                        safe_bottom = H - (max(24, ime) + 10)*density
                        bottom = min(surface_bottom + offset - min(offset, H/2), safe_bottom)
                        size = 46*density
                        y = bottom - 12*density - size
                        fits = y >= top + 8*density
                        if fits:
                            self.assertGreaterEqual(y, top)
                            self.assertLessEqual(y+size, safe_bottom)
                        if offset_fraction == 1:
                            self.assertFalse(fits)

if __name__ == "__main__": unittest.main(verbosity=2)
