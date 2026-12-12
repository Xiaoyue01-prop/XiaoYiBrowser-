"""Static checks for sheet button material; not a rendering or device test."""
from pathlib import Path
import unittest
SRC = Path(__file__).resolve().parents[1] / 'app/src/main/java/com/example/webedge'
def source(name):
    return (SRC / (name + '.kt')).read_text()
class SheetGlassPolicyTest(unittest.TestCase):
    def test_material_shared_without_per_row_capture(self):
        s = source('GlassSystem')
        body = s.split('fun sheetControlBackground(', 1)[1].split('private fun sheetControlColors', 1)[0]
        self.assertIn('GradientDrawable', body)
        self.assertIn('createBorder(', body)
        self.assertIn('sheetControlSurfaces[surface]', body)
        self.assertNotIn('createBlurView', body)
        self.assertIn('surface.setColors(sheetControlColors(accent))', s)
    def test_scroll_header_live_glass_sibling(self):
        s = source('BrowserBottomSheet')
        self.assertIn('val useLiveChrome = onChromeReady != null || primaryScroll != null', s)
        self.assertIn('activity, contentTarget, PathIcon(Icons.CLOSE', s)
        self.assertIn('contentTarget.addView(content,', s)
        self.assertIn('sheet.addView(contentTarget, contentLp)', s)
        self.assertIn('sheet.addView(dragZone,', s)
        self.assertIn('if (useLiveChrome) contentTarget else content', s)
    def test_sheet_controls_use_material(self):
        for name in ['BrowserToolsController','EntryListSheet','ListeningSpaceSheet','EchoHistorySheet',
                     'NotifyMeSheetController','LinguaSenseSheetController','FootballSheetController',
                     'VisualIntelligenceController','SmartOrganizerController','SheetChoiceNavigation',
                     'PopupWindowController','OverlayBrowserActivity']:
            with self.subTest(name=name):
                self.assertIn('GlassSystem.sheetControlBackground(', source(name))
    def test_primary_notify_keeps_disabled_contrast(self):
        s = source('NotifyMeSheetController')
        self.assertIn('intArrayOf(-android.R.attr.state_enabled)', s)
        self.assertIn('setColor(fill)', s)
        self.assertIn('foreground = GlassSystem.createBorder(PILL_RADIUS_DP', s)
    def test_sheet_surface_and_top_fade_preserved(self):
        s = source('BrowserBottomSheet')
        self.assertIn('setColor(GlassSystem.pageSurfaceColor())', s)
        # The header must remain opaque through the title, then fade over 20dp.
        self.assertIn('val fadeExtraPx = dp(20)', s)
        fade = s.split('fun sheetHeaderFade(', 1)[1].split('val dragZone', 1)[0]
        self.assertIn('color: Int = GlassSystem.pageSurfaceColor()', fade)
        self.assertIn('val rgb = color and 0x00ffffff', fade)
        self.assertIn('setColors(intArrayOf(color, color, rgb)', fade)
        self.assertIn('headerPx.toFloat() / (headerPx + fadeExtraPx), 1f', fade)
        self.assertIn('background = sheetHeaderFade()', s)
        self.assertIn('sheet.addView(it, FrameLayout.LayoutParams(-1, headerPx + fadeExtraPx, Gravity.TOP))', s)
        self.assertIn('scroll.paddingTop + content.paddingTop + headerPx + fadeExtraPx', s)
        self.assertIn('topFade?.background = sheetHeaderFade(GlassSystem.pageSurfaceColor(color))', s)
        self.assertLess(s.index('sheet.addView(it, FrameLayout.LayoutParams(-1, headerPx + fadeExtraPx, Gravity.TOP))'), s.index('sheet.addView(dragZone,'))
        self.assertIn('BrowserSheetMotion.applyCenteredSafeMargins', s)
        self.assertNotIn('applyEdgeBlur(', s)
if __name__ == '__main__': unittest.main(verbosity=2)
