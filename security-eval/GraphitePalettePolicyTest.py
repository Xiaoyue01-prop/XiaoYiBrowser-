"""Source invariants for graphite palette and safe optional compositor blur."""
from pathlib import Path
import unittest
SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge'
def source(name): return (SRC / (name + '.kt')).read_text()
class GraphitePalettePolicyTest(unittest.TestCase):
    def test_palette(self):
        s=source('GlassSystem')
        self.assertIn('Color.rgb(42, 42, 44) else Color.rgb(242, 242, 244)', s)
        self.assertIn('Color.rgb(54, 54, 56) else Color.WHITE', s)
        self.assertIn('Color.rgb(69, 69, 71) else Color.rgb(229, 229, 232)', s)
    def test_surface_shared(self):
        for n in ['BrowserBottomSheet','PopupWindowController','OverlayBrowserActivity','SheetChoiceNavigation','TabSwitcherController','BiometricBrowserActivity','RecoveryArchiveActivity']:
            with self.subTest(n=n): self.assertIn('GlassSystem.pageSurfaceColor(', source(n))
        for n in ['BrowserToolsController','EntryListSheet','FootballSheetController','SenseSheetStyle']:
            with self.subTest(n=n): self.assertIn('GlassSystem.pageCardColor(', source(n))
    def test_sheet_blur_fallback(self):
        s=source('BrowserBottomSheet')
        self.assertIn('var blurAvailable = false', s)
        self.assertIn('!secureContent && window != null', s)
        self.assertIn('(activity.window.attributes.flags and secureFlag) == 0', s)
        self.assertIn('(window.attributes.flags and secureFlag) == 0', s)
        self.assertIn('if (blurAvailable && safeToReveal)', s)
        self.assertIn('0xD9000000.toInt() else surface', s)
        self.assertIn('addCrossWindowBlurEnabledListener(blurListener)', s)
        self.assertIn('removeCrossWindowBlurEnabledListener(blurListener)', s)
        self.assertIn('if (observingBlur)', s)
        self.assertNotIn('PixelCopy', s)
    def test_opaque_lock(self):
        s=source('BiometricBrowserActivity')
        self.assertIn('lockBackground(): Drawable = ColorDrawable(GlassSystem.pageSurfaceColor(Color.BLACK))',s)
if __name__ == '__main__': unittest.main(verbosity=2)
