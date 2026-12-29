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
        self.assertIn('LocalOpticalDrawable(density, radiusDp * density, sheetControlColors(accentFill))', body)
        self.assertIn('LayerDrawable(arrayOf(surface, createBorder(', body)
        self.assertNotIn('GradientDrawable', body)
        self.assertIn('createBorder(', body)
        self.assertIn('sheetControlSurfaces[surface]', body)
        self.assertNotIn('createBlurView', body)
        self.assertIn('surface.setColors(sheetControlColors(accent))', s)
        local = source('LocalGlassLens')
        self.assertIn('RuntimeShader(LiquidGlassBlurView.REFRACTION_AGSL)', local)
        self.assertIn('shader.setInputShader("backdrop", source)', local)
        self.assertIn('LinearGradient(', local)
        self.assertIn('lens.draw(canvas, path, shape, backdrop, paint)', local)
        for capture in ('BlurTarget', 'setupWith(', 'createBlurView(', 'drawToBitmap(', 'PixelCopy', 'rootView'):
            self.assertNotIn(capture, local)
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
    def test_standalone_action_keeps_touch_target_and_pull_room(self):
        button = source('SheetActionButton')
        self.assertIn('minHeight = pixels(48)', button)
        self.assertIn('InsetDrawable(surface, 0, inset, 0, inset)', button)
        self.assertIn('AnimationSystem.GLASS_PRESS_SCALE', button)
        self.assertIn('Gravity.CENTER_HORIZONTAL', button)
        notify = source('NotifyMeSheetController')
        self.assertIn('parent.addView(view, view.sheetItemParams()', notify)
        self.assertIn('if (inRow) TextView(activity) else SheetActionButton(activity)', notify)
        self.assertIn('button("Xem ngay", inRow = true)', notify)

    def test_primary_notify_keeps_disabled_contrast(self):
        s = source('NotifyMeSheetController')
        self.assertIn('intArrayOf(-android.R.attr.state_enabled)', s)
        self.assertIn('setActionSurface(GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill))', s)
        self.assertIn('foreground = null', s)
        self.assertIn('GlassSystem.preserveForegroundPalette(this)', s)
        self.assertIn('setTextColor(ColorStateList(states, intArrayOf(', s)
        self.assertIn('refreshDrawableState()', s)
        # Preserve both light/dark and disabled/enabled color pairs.
        for color in ('Color.rgb(63, 65, 73)', 'Color.rgb(224, 225, 230)',
                      'Color.rgb(25, 26, 30)', 'Color.rgb(202, 204, 212)',
                      'Color.rgb(82, 82, 88)', 'Color.WHITE'):
            self.assertIn(color, s.split('if (primary) {', 1)[1].split('        } else {', 1)[0])
        factory = source('GlassSystem').split('fun localControlBackground(density: Float, radiusDp: Int, colors: ColorStateList)', 1)[1].split('private fun sheetControlColors', 1)[0]
        self.assertIn('LocalOpticalDrawable(density, radiusDp * density, intArrayOf(color, color, color), colors)', factory)
        self.assertIn('createBorder(radiusDp, density, isDarkPage())', factory)
        local = source('LocalGlassLens')
        self.assertIn('override fun isStateful() = stateColors?.isStateful == true', local)
        self.assertIn('list.getColorForState(state, list.defaultColor)', local)
        self.assertIn('setColors(intArrayOf(color, color, color))', local)
        self.assertIn('source = null', local.split('fun setColors(', 1)[1].split('override fun isStateful', 1)[0])
        self.assertIn('invalidateSelf()', local.split('fun setColors(', 1)[1].split('override fun isStateful', 1)[0])
    def test_sheet_surface_and_top_fade_preserved(self):
        s = source('BrowserBottomSheet')
        self.assertIn('setColor(GlassSystem.pageSurfaceColor())', s)
        self.assertIn('GlassSystem.createTopFade(activity, night, GlassSystem.pageSurfaceColor())', s)
        self.assertIn('detents.onInsets(insets)', s)
        self.assertIn('surface.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))', s)
        self.assertIn('clipToOutline = true', source('FloatingSheetFrame'))
        self.assertNotIn('applyEdgeBlur(', s)
if __name__ == '__main__': unittest.main(verbosity=2)
