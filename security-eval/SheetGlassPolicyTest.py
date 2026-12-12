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
        self.assertIn('GlassSystem.createTopFade(activity, night, GlassSystem.pageSurfaceColor())', s)
        self.assertIn('BrowserSheetMotion.applyCenteredSafeMargins', s)
        self.assertNotIn('applyEdgeBlur(', s)
if __name__ == '__main__': unittest.main(verbosity=2)
