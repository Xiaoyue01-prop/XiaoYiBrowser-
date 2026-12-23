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
        self.assertIn('window.clearFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)', s)
        self.assertNotIn('window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)', s)
        self.assertNotIn('blurBehindRadius =', s)
        self.assertNotIn('addCrossWindowBlurEnabledListener', s)
        self.assertIn('allowSecureDestinationGlass: Boolean = false', s)
        self.assertIn('allowSecureDestinationGlass && destinationSecure else !destinationSecure', s)
        self.assertIn('disposedGlass || !canUseGlass || secureModalActive || !destinationAllowed', s)
        self.assertIn('(activity.window.attributes.flags and secureFlag) != 0', s)
        self.assertIn('(window.attributes.flags and secureFlag) != 0', s)
        self.assertIn('browser?.visibleToolSheetBackdropTarget()?.takeIf', s)
        self.assertIn('SummitBackdrop.displayList(target).hasDisplayList()', s)
        self.assertIn('if (secureContent) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)', s)
        self.assertIn('if (!secureContent && BrowserLockPolicy.allowBrowserWindow(activity)) window.clearFlags(flag)', s)
        self.assertIn('glass.visibility = if (allowed) View.VISIBLE else View.INVISIBLE', s)
        self.assertIn('0xA6000000.toInt()', s)
        self.assertNotIn('PixelCopy.request', s)
    def test_local_glass_layers_and_cleanup(self):
        s=source('BrowserBottomSheet')
        self.assertIn('dp(FloatingSheetFrame.CORNER_RADIUS_DP).toFloat()', s)
        self.assertIn('setupWith(target, 1f, false)', s)
        self.assertIn('configureLocalBackdropBlur(10f)', s)
        self.assertIn('surface.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))', s)
        self.assertIn('floating.setContent(sheet)', s)
        self.assertIn('activity, contentTarget, PathIcon(Icons.CLOSE', s)
        self.assertIn('removeOnDrawListener(sourceDraw)', s)
        self.assertIn('removeOnPreDrawListener(sheetGlassPreDraw)', s)
        self.assertIn('releaseSurfaceGlass()', s)
    def test_private_and_secure_source_blocked(self):
        activity=source('MainActivity')
        policy=activity.split('private fun allowsToolSheetBackdrop()',1)[1].split('/**',1)[0]
        self.assertIn('!isLockUiActive()', policy)
        self.assertIn('!tabManager.isPrivateMode', policy)
        self.assertIn('tabManager.getForWebView(web)?.isPrivate == false', policy)
        self.assertIn('FLAG_SECURE) == 0', policy)
        web=activity.split('internal fun toolSheetBackdropTarget()',1)[1].split('/**',1)[0]
        self.assertIn('if (!allowsToolSheetBackdrop()) return null', web)
        self.assertIn('web.isAttachedToWindow && web.isShown', web)
        visible=activity.split('internal fun visibleToolSheetBackdropTarget()',1)[1].split('/**',1)[0]
        self.assertIn('if (!allowsToolSheetBackdrop()) return null', visible)
        self.assertIn('if (menuTabsVisible()) return tabSwitcherController.normalSheetSamplingTarget', visible)
        self.assertIn('it.isAttachedToWindow && it.isShown', visible)
        self.assertIn('return toolSheetBackdropTarget()', visible)
        grid=source('TabSwitcherController')
        self.assertIn('!samplingTargetHasPrivateHistory && !tabManager.isPrivateMode', grid)
        self.assertIn('samplingTargetHasPrivateHistory = tabManager.isPrivateMode', grid)
        self.assertIn('if (tabManager.isPrivateMode || allTabs.any { it.isPrivate }) samplingTargetHasPrivateHistory = true', grid)
        for name in ('SmartOrganizerController','EchoHistorySheet'):
            self.assertIn('secureContent = true, allowSecureDestinationGlass = true', source(name))
        for name in ('LinguaSenseSheetController','VisualIntelligenceController'):
            self.assertIn('secureContent = privateTab', source(name))
            self.assertNotIn('allowSecureDestinationGlass = true', source(name))
    def test_opaque_lock(self):
        s=source('BiometricBrowserActivity')
        self.assertIn('lockBackground(): Drawable = ColorDrawable(GlassSystem.pageSurfaceColor(Color.BLACK))',s)
if __name__ == '__main__': unittest.main(verbosity=2)
