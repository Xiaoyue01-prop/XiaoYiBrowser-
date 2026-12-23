"""Source contracts for the unified native sheet surface (not a GPU/device test)."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge'
def source(name): return (SRC / (name + '.kt')).read_text()

class UnifiedSheetGlassPolicyTest(unittest.TestCase):
    def test_late_source_and_single_attachment(self):
        s = source('BrowserBottomSheet')
        self.assertIn('if (!released && canUseGlass)', s)
        self.assertIn('activity.window.decorView.viewTreeObserver.also { it.addOnDrawListener(sourceDraw) }', s)
        self.assertIn('target == null || attachPending || target === failedSource', s)
        self.assertIn('attachPending = true\n                windowRoot.post', s)
        self.assertIn('if (disposedGlass || eligibleSource() !== target || surfaceGlass != null) return@post', s)
        self.assertIn('surface.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))', s)
        self.assertIn('glass.width > 0 && glass.height > 0', s)
        self.assertNotIn('postDelayed(', s)

    def test_source_loss_disables_before_detaching(self):
        s = source('BrowserBottomSheet')
        detach = s.split('fun detachSurfaceGlass()',1)[1].split('fun updateSurfaceGlass()',1)[0]
        self.assertLess(detach.index('glass.setBlurEnabled(false)'), detach.index('surface.removeView(glass)'))
        update = s.split('fun updateSurfaceGlass()',1)[1].split('val sheetGlassPreDraw',1)[0]
        self.assertIn('if (target == null || target !== source)', update)
        self.assertIn('if (surfaceGlass != null) detachSurfaceGlass()', update)
        self.assertIn('secureModalActive = secure', s)
        self.assertIn('if (!secureContent && BrowserLockPolicy.allowBrowserWindow(activity)) window.clearFlags(flag)', s)

    def test_chrome_uses_same_surface_state(self):
        s = source('BrowserBottomSheet')
        chrome = s.split('fun refreshChromeSurface(',1)[1].split('fun eligibleSource()',1)[0]
        self.assertIn('if (glassActive) Color.TRANSPARENT else GlassSystem.pageSurfaceColor(color)', chrome)
        self.assertIn('pinnedFooter?.setBackgroundColor(fill)', chrome)
        self.assertIn('if (primaryScroll == null) dragZone.setBackgroundColor(fill)', chrome)
        self.assertIn('navigation.setBackdropGlassActive(glassActive)', chrome)
        self.assertIn('refreshChromeSurface(color)', s)
        self.assertIn('refreshChromeSurface()', s)
        self.assertIn('if (primaryScroll == null || pinnedFooter != null) topMargin = headerPx', s)

    def test_choice_page_inherits_glass_without_text_overlap(self):
        s = source('SheetChoiceNavigation')
        self.assertIn('if (backdropGlassActive) Color.TRANSPARENT else GlassSystem.pageSurfaceColor(color)', s)
        self.assertIn('setBackgroundColor(pageFill())', s)
        self.assertIn('child.setBackgroundColor(pageFill(color))', s)
        self.assertIn('child.left + child.translationX - parentContent.left', s)
        self.assertIn('parentContent.clipBounds = bounds', s)
        self.assertIn('parentContent.clipBounds = savedParentClip', s)
        self.assertIn('updateParentClip(child)', s.split('addUpdateListener',1)[1])
        self.assertIn('restoreParentClip()', s.split('private fun clearPage()',1)[1])

if __name__ == '__main__': unittest.main(verbosity=2)
