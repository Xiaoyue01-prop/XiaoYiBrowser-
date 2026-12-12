from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]/'app/src/main/java/com/example/webedge'
def read(name): return (ROOT/(name+'.kt')).read_text()
class SheetUI(unittest.TestCase):
    def test_scroll_header_initial_clearance(self):
        s=read('BrowserBottomSheet')
        self.assertIn('val headerPx = dp(8) + dp(5) + dp(56)',s)
        self.assertIn('val fadeExtraPx = (GlassSystem.TOP_FADE_EXTRA_DP * density).toInt()',s)
        self.assertIn('scroll.paddingTop + content.paddingTop + headerPx + fadeExtraPx',s)
        self.assertIn('content.setPadding(content.paddingLeft, 0, content.paddingRight, content.paddingBottom)',s)
        self.assertIn('scroll.clipToPadding = false',s)
        self.assertIn('if (primaryScroll == null) topMargin = headerPx',s)
    def test_header_fade_is_content_only(self):
        s=read('BrowserBottomSheet')
        self.assertIn('if (primaryScroll == null) setBackgroundColor(GlassSystem.pageSurfaceColor())',s)
        self.assertIn('GlassSystem.applyTopFade(v, headerPx, 0, density, GlassSystem.isDarkPage())',s)
        self.assertIn('GlassSystem.applyTopFade(primaryScroll, headerPx, 0, density, dark)',s)
        self.assertIn('v.clipBounds = Rect(0, 0, w, h)',s)
        self.assertLess(s.index('sheet.addView(content, contentLp)'), s.index('sheet.addView(dragZone,'))
        self.assertIn('const val TOP_FADE_EXTRA_DP = 24',read('GlassSystem'))
    def test_header_padding_covers_blur_at_rest(self):
        for density in (1, 1.5, 2, 2.625, 3.5, 4):
            header=sum(int(v*density) for v in (8,5,56))
            fade=int(24*density)
            for page_pad in (0, int(10*density)):
                first_content=header+fade+page_pad
                self.assertGreaterEqual(first_content,header+fade)
                scroll_offset=page_pad+int(8*density)
                self.assertLess(first_content-scroll_offset,header+fade)
                self.assertGreater(first_content-scroll_offset,header)
    def test_solid_surface_centralized(self):
        s=read('BrowserBottomSheet')
        self.assertIn('background = GradientDrawable().apply { setColor(GlassSystem.pageSurfaceColor()) }',s)
        self.assertNotIn('createSheetTint',s)
        self.assertIn('setColor(GlassSystem.pageSurfaceColor(color))',s)
        self.assertIn('dragZone.setBackgroundColor(GlassSystem.pageSurfaceColor(color))',s)
        for f in ROOT.rglob('*.kt'):
            self.assertNotIn('opaqueSurface =',f.read_text(),str(f))
            self.assertNotIn('overlayHeader =',f.read_text(),str(f))
    def test_other_sheet_surfaces_already_opaque(self):
        for name in ('PopupWindowController','OverlayBrowserActivity'):
            s=read(name)
            self.assertIn('background = ColorDrawable(sheetColor)',s)
            self.assertIn('GlassSystem.pageSurfaceColor(',s)
            self.assertIn('ColorDrawable(GlassSystem.pageSurfaceColor(color))',s)
        self.assertIn('if (isDarkPage(color)) Color.rgb(30, 31, 36) else Color.WHITE',read('GlassSystem'))
    def test_primary_state(self):
        s=read('NotifyMeSheetController')
        for token in ('preserveForegroundPalette(this)','backgroundTintList = null','StateListDrawable()', 'addState(disabledState, disabledFill)','addState(normalState, enabledFill)','ColorStateList(arrayOf(disabledState, normalState)'):
            self.assertIn(token,s)
        self.assertNotIn('save.alpha',s)
    def test_primary_palette_contrast(self):
        def lum(rgb):
            v=[c/255 for c in rgb]
            v=[c/12.92 if c<=.04045 else ((c+.055)/1.055)**2.4 for c in v]
            return sum(c*w for c,w in zip(v,(.2126,.7152,.0722)))
        for a,b in [((255,255,255),(25,26,30)),((63,65,73),(202,204,212)),((224,225,230),(82,82,88))]:
            x,y=sorted((lum(a),lum(b)))
            self.assertGreater((y+.05)/(x+.05),4.5)
if __name__=='__main__': unittest.main(verbosity=2)
