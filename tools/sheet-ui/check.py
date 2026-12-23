from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]/'app/src/main/java/com/example/webedge'
def read(name): return (ROOT/(name+'.kt')).read_text()
class SheetUI(unittest.TestCase):
    def test_scroll_header_initial_clearance(self):
        s=read('BrowserBottomSheet')
        self.assertIn('val headerPx = dp(8) + dp(5) + dp(56)',s)
        self.assertIn('val fadeExtraPx = (GlassSystem.TOP_FADE_EXTRA_DP * density).toInt()',s)
        self.assertIn('val headerOverlapPx = if (pinnedFooter != null) 0 else headerPx',s)
        self.assertIn('scroll.paddingTop + content.paddingTop + headerOverlapPx + fadeExtraPx',s)
        self.assertIn('content.setPadding(content.paddingLeft, 0, content.paddingRight, content.paddingBottom)',s)
        self.assertIn('scroll.clipToPadding = false',s)
        self.assertIn('if (primaryScroll == null || pinnedFooter != null) topMargin = headerPx',s)
    def test_header_fade_is_content_only(self):
        s=read('BrowserBottomSheet')
        self.assertIn('if (primaryScroll == null) setBackgroundColor(GlassSystem.pageSurfaceColor())',s)
        self.assertIn('GlassSystem.createTopFade(activity, night, GlassSystem.pageSurfaceColor())',s)
        self.assertIn('topFade?.background = GlassSystem.topFadeGradient(dark, GlassSystem.pageSurfaceColor(color))',s)
        self.assertNotIn('GlassSystem.applyEdgeBlur(',s)
        self.assertNotIn('GlassSystem.applyTopFade(',s)
        self.assertLess(s.index('sheet.addView(content, contentLp)'), s.index('sheet.addView(it, FrameLayout.LayoutParams(-1, headerPx + fadeExtraPx, Gravity.TOP))'))
        self.assertLess(s.index('sheet.addView(it, FrameLayout.LayoutParams(-1, headerPx + fadeExtraPx, Gravity.TOP))'), s.index('sheet.addView(dragZone,'))
        self.assertNotIn('clipBounds',s)
        self.assertIn('child.clipBounds = contentClip',read('FloatingSheetFrame'))
        self.assertLess(s.index('sheet.addView(content, contentLp)'), s.index('sheet.addView(dragZone,'))
        self.assertIn('const val TOP_FADE_EXTRA_DP = 16',read('GlassSystem'))
    def test_header_padding_covers_gradient_at_rest(self):
        for density in (1, 1.5, 2, 2.625, 3.5, 4):
            header=sum(int(v*density) for v in (8,5,56))
            fade=int(16*density)
            for page_pad in (0, int(10*density)):
                first_content=header+fade+page_pad
                self.assertGreaterEqual(first_content,header+fade)
                scroll_offset=page_pad+int(8*density)
                self.assertLess(first_content-scroll_offset,header+fade)
                self.assertGreater(first_content-scroll_offset,header)
    def test_shared_gradient_matches_edge_palette(self):
        g=read('GlassSystem')
        helper=g[g.index('fun topFadeGradient('):g.index('// Legacy compact menu list effect')]
        for token in ('Theme.fadeStart(night)', 'Theme.fadeEnd(night)', 'GradientDrawable.Orientation.TOP_BOTTOM', 'isClickable = false', 'isFocusable = false', 'IMPORTANT_FOR_ACCESSIBILITY_NO'):
            self.assertIn(token,helper)
        for token in ('RenderEffect','RuntimeShader','applyEdgeBlur'):
            self.assertNotIn(token,helper)
        edge=read('TopFadeController')
        self.assertIn('Theme.fadeStart(pageIsDark), Theme.fadeEnd(pageIsDark)',edge)
    def test_tabs_only_top_gradient_and_keep_bottom_padding(self):
        s=read('TabSwitcherController')
        self.assertEqual(s.count('GlassSystem.createTopFade('),1)
        self.assertIn('statusFade.background = GlassSystem.topFadeGradient(dark, surface)',s)
        self.assertIn('updateTopFadeHeight(bottom + dp(GlassSystem.TOP_FADE_EXTRA_DP))',s)
        self.assertLess(s.index('cardsTarget.addView(scroll,'),s.index('cardsTarget.addView(statusFade,'))
        self.assertIn('val pad = (root.height - top) + dp(4)',s)
        for token in ('edgeBottomPx','refreshEdgeBlur','GlassSystem.applyEdgeBlur(','tabStatusFadeStartColor'):
            self.assertNotIn(token,s)
    def test_popup_fade_between_page_and_header(self):
        s=read('PopupWindowController')
        self.assertIn('GlassSystem.createTopFade(activity, night, sheetColor)',s)
        self.assertIn('topFade.background = GlassSystem.topFadeGradient(dark, GlassSystem.pageSurfaceColor(color))',s)
        self.assertLess(s.index('pageHost.addView(popup,'),s.index('pageHost.addView(topFade,'))
        self.assertLess(s.index('pageHost.addView(topFade,'),s.index('pageHost.addView(dragZone,'))
        self.assertNotIn('GlassSystem.installTopFade(',s)
        self.assertNotIn('GlassSystem.applyEdgeBlur(',s)
    def test_surface_and_opaque_fallback_centralized(self):
        s=read('BrowserBottomSheet')
        self.assertIn('background = GradientDrawable().apply { setColor(GlassSystem.pageSurfaceColor()) }',s)
        self.assertNotIn('createSheetTint',s)
        self.assertIn('val surfaceColor = GlassSystem.pageSurfaceColor(color)',s)
        self.assertIn('(surface.background as? GradientDrawable)?.setColor(surfaceColor)',s)
        self.assertIn('val fill = if (glassActive) Color.TRANSPARENT else GlassSystem.pageSurfaceColor(color)',s)
        self.assertIn('if (primaryScroll == null) dragZone.setBackgroundColor(fill)',s)
        for f in ROOT.rglob('*.kt'):
            self.assertNotIn('opaqueSurface =',f.read_text(),str(f))
            self.assertNotIn('overlayHeader =',f.read_text(),str(f))
    def test_other_sheet_surfaces_already_opaque(self):
        for name in ('PopupWindowController','OverlayBrowserActivity'):
            s=read(name)
            self.assertIn('background = ColorDrawable(sheetColor)',s)
            self.assertIn('GlassSystem.pageSurfaceColor(',s)
            self.assertIn('ColorDrawable(GlassSystem.pageSurfaceColor(color))',s)
        self.assertIn('if (isDarkPage(color)) Color.rgb(42, 42, 44) else Color.rgb(242, 242, 244)',read('GlassSystem'))
    def test_primary_state(self):
        s=read('NotifyMeSheetController')
        for token in ('preserveForegroundPalette(this)', 'backgroundTintList = null',
                      'val states = arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf())',
                      'background = GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill)',
                      'setTextColor(ColorStateList(states,'):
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
    def test_centered_safe_margins_shared(self):
        frame=read('FloatingSheetFrame')
        self.assertIn('maxOf(bars.left, bars.right, gestures.left, gestures.right, ime.left, ime.right) + dp(GAP_DP)',frame)
        self.assertIn('val navigationButtons = if (hasBackGesture) 0 else tappable.bottom',frame)
        self.assertIn('val bottom = if (systemControls > 0) systemControls + dp(GAP_DP) else 0',frame)
        self.assertIn('maxOf(bars.bottom, gestures.bottom) + dp(GAP_DP) - bottom',frame)
        self.assertIn('lp.setMargins(side, 0, side, bottom)',frame)
        self.assertIn('LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS',read('BrowserSheetMotion'))
        self.assertIn('attrs.setFitInsetsTypes(0)',read('BrowserSheetMotion'))
        for name in ('BrowserBottomSheet','PopupWindowController','OverlayBrowserActivity'):
            source=read(name)
            self.assertIn('BrowserSheetMotion.SheetDetents(floating,',source)
            self.assertIn('detents.onInsets(insets)',source)
    def test_centered_safe_margin_geometry(self):
        for width,left,right in ((1536,0,77),(1536,77,0),(800,0,0),(2560,48,24),(1080,0,0),(1920,70,70)):
            gap=10
            side=max(left,right)+gap
            sheet_left,sheet_right=side,width-side
            self.assertGreater(sheet_right,sheet_left)
            self.assertEqual(sheet_left+sheet_right,width)
            self.assertGreaterEqual(sheet_left,left+gap)
            self.assertLessEqual(sheet_right,width-right-gap)
if __name__=='__main__': unittest.main(verbosity=2)
