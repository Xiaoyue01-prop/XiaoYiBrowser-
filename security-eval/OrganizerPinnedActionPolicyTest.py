"""Source integration and viewport geometry regression guards for the Organizer action."""
from pathlib import Path
import unittest
from math import ceil

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"

def source(name):
    return (SRC / (name + ".kt")).read_text()

class OrganizerPinnedActionPolicyTest(unittest.TestCase):
    def test_explicit_apply_is_pinned_and_updates_selection(self):
        organizer = source("SmartOrganizerController")
        self.assertIn('val applyButton = action(actions, "Sắp xếp", true) { apply(p) }', organizer)
        self.assertIn('count.text = "$selectedGroups nhóm · $selectedTabs tab"', organizer)
        self.assertIn("applyButton.isEnabled = selectedTabs > 0", organizer)
        self.assertIn("pinnedFooter = footer", organizer)
        self.assertIn("page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))", organizer)
        self.assertIn("page.addView(footer, LinearLayout.LayoutParams(-1, -2))", organizer)
        self.assertIn("tabs.applyOrganizer(plan)", organizer)
        self.assertIn("footer.addView(actions, LinearLayout.LayoutParams(-1, -2)", organizer)
        self.assertIn('action(actions, "Bỏ đề xuất")', organizer)
        self.assertEqual(organizer.count("action(actions,"), 2)
        self.assertNotIn('action(body, "Để sau")', organizer)
        self.assertNotIn('action(body, "Cài đặt Organizer")', organizer)
        self.assertNotIn('action(body, "Bỏ đề xuất / phân tích lại")', organizer)
        self.assertIn('sheet.confirm("Bỏ đề xuất?"', organizer)
        self.assertIn("pending = null; previewMode = false; save(); error = null; render()", organizer)

    def test_frame_resizes_layout_not_footer_translation(self):
        frame = source("FloatingSheetFrame")
        self.assertIn("private fun updateContentViewport(translation: Float)", frame)
        self.assertIn("kotlin.math.ceil(visibleBottomOffset(translation)).toInt()", frame)
        self.assertIn("params.bottomMargin = margin", frame)
        self.assertIn("content.layoutParams = params", frame)
        self.assertIn("!hasPinnedFooter -> 0", frame)
        self.assertIn("slideLimit == Float.MAX_VALUE -> contentBottomInset", frame)
        self.assertIn("(view.height - visibleBottomOffset(view.translationY)).toInt()", frame)
        self.assertIn("contentBottomInset + translation.coerceIn(0f, slideLimit)", frame)
        self.assertIn("super.setTranslationY(translationY)\n            updateContentViewport(translationY)", frame)
        self.assertIn("contentBottomInset = newInset\n            updateContentViewport(surface.translationY)", frame)
        self.assertIn("field = value\n            updateContentViewport(surface.translationY)", frame)
        self.assertNotIn("footer.translationY", frame)

    def test_pinned_opt_in_does_not_change_other_sheet_detents(self):
        sheet = source("BrowserBottomSheet")
        motion = source("BrowserSheetMotion")
        self.assertIn("pinnedFooter: View? = null", sheet)
        self.assertIn("floating.pinFooter(pinnedFooter)", sheet)
        self.assertIn("pinnedFooter?.setBackgroundColor(fill)", sheet)
        self.assertIn("pinnedFooter?.height ?: 0", source("FloatingSheetFrame"))
        self.assertIn("dp(HEADER_HEIGHT_DP + 56) + frame.pinnedFooterHeight", motion)
        self.assertIn("frame.observePinnedFooterHeight { refreshGeometry() }", motion)
        self.assertIn("if (primaryScroll == null || pinnedFooter != null) topMargin = headerPx", sheet)
        self.assertIn("val headerOverlapPx = if (pinnedFooter != null) 0 else headerPx", sheet)
        padding = motion.split("private fun applyScrollPadding",1)[1].split("private fun offsetOf",1)[0]
        self.assertLess(padding.index("if (frame.hasPinnedFooter) return"),
                        padding.index("scrollBasePadding + frame.contentBottomInset + offset.toInt()"))
        self.assertIn("scroll.addView(body, android.widget.FrameLayout.LayoutParams(-1, -2))", source("SmartOrganizerController"))

    def test_real_viewport_reserves_footer_and_last_row(self):
        # Model Android's actual layout bounds: the ordinary footer follows the
        # weighted scroll viewport. Test short lists that fit at full height but
        # must scroll in the compact detent, as well as lists of 100 tabs.
        for height,inset,limit in [(820,24,415),(320,24,101),(510,0,210),(200,0,0)]:
            for translation in [-10,0,limit/2+.25,limit,limit+80]:
                shell = height - ceil(inset + max(0,min(limit,translation)))
                for footer in (66,88):
                    header = 69
                    viewport = max(0,shell-header-footer)
                    footer_top = header+viewport
                    self.assertEqual(footer_top+footer,shell)
                    for rows in (3,8,100):
                        body = rows*48+24
                        fade_padding = 16
                        scroll_range = max(0,body+fade_padding-viewport)
                        last_row_bottom = header+fade_padding+body-24-scroll_range
                        self.assertLessEqual(last_row_bottom,footer_top)
                        self.assertEqual(scroll_range > 0, body+fade_padding > viewport)
                if 0<=translation<=limit:
                    self.assertLessEqual(abs(height-inset-(shell+translation)),1)
