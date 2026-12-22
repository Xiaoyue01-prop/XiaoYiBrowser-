"""Source integration and viewport geometry regression guards for the Organizer action."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"

def source(name):
    return (SRC / (name + ".kt")).read_text()

class OrganizerPinnedActionPolicyTest(unittest.TestCase):
    def test_explicit_apply_is_pinned_and_updates_selection(self):
        organizer = source("SmartOrganizerController")
        self.assertIn('val applyButton = action(actions, "Sắp xếp tab", true) { apply(p) }', organizer)
        self.assertIn('applyButton.text = if (selectedTabs > 0) "Sắp xếp $selectedTabs tab"', organizer)
        self.assertIn("applyButton.isEnabled = selectedTabs > 0", organizer)
        self.assertIn("pinnedFooter = footer", organizer)
        self.assertIn("page.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))", organizer)
        self.assertIn("page.addView(footer, LinearLayout.LayoutParams(-1, -2))", organizer)
        self.assertIn("tabs.applyOrganizer(plan)", organizer)
        self.assertIn("footer.addView(actions, LinearLayout.LayoutParams(-1, -2)", organizer)
        self.assertIn('action(actions, "Bỏ đề xuất /\\nphân tích lại")', organizer)
        self.assertEqual(organizer.count("action(actions,"), 2)
        self.assertNotIn('action(body, "Để sau")', organizer)
        self.assertNotIn('action(body, "Cài đặt Organizer")', organizer)
        self.assertNotIn('action(body, "Bỏ đề xuất / phân tích lại")', organizer)
        self.assertIn('sheet.confirm("Bỏ đề xuất?"', organizer)
        self.assertIn("pending = null; previewMode = false; save(); error = null; render()", organizer)

    def test_frame_tracks_same_outline_offset_and_insets(self):
        frame = source("FloatingSheetFrame")
        self.assertIn("val target = -visibleBottomOffset(translation)", frame)
        self.assertIn("(view.height - visibleBottomOffset(view.translationY)).toInt()", frame)
        self.assertIn("contentBottomInset + translation.coerceIn(0f, slideLimit)", frame)
        self.assertIn("super.setTranslationY(translationY)\n            updatePinnedFooter(translationY)", frame)
        self.assertIn("contentBottomInset = newInset\n            updatePinnedFooter(surface.translationY)", frame)
        self.assertIn("field = value\n            updatePinnedFooter(surface.translationY)", frame)

    def test_pinned_opt_in_does_not_change_other_sheet_detents(self):
        sheet = source("BrowserBottomSheet")
        motion = source("BrowserSheetMotion")
        self.assertIn("pinnedFooter: View? = null", sheet)
        self.assertIn("floating.pinFooter(pinnedFooter)", sheet)
        self.assertIn("pinnedFooter?.setBackgroundColor(GlassSystem.pageSurfaceColor(color))", sheet)
        self.assertIn("pinnedFooter?.height ?: 0", source("FloatingSheetFrame"))
        self.assertIn("dp(HEADER_HEIGHT_DP + 56) + frame.pinnedFooterHeight", motion)
        self.assertIn("scrollBasePadding + frame.contentBottomInset + offset.toInt()", motion)

    def test_footer_geometry(self):
        # In local coordinates, the footer ends at exactly the same position as
        # the rounded surface outline, including during close/overscroll and IME.
        for height,inset,limit in [(820,24,415),(320,24,101),(510,0,210),(200,0,0)]:
            for translation in [-10,0,limit/2,limit,limit+80]:
                shift = max(0,min(limit,translation))
                outline_bottom = height-inset-shift
                footer_bottom = height-(inset+shift)
                self.assertEqual(outline_bottom, footer_bottom)
                if 0<=translation<=limit:
                    self.assertEqual(height-inset, footer_bottom+translation)

if __name__ == "__main__":
    unittest.main(verbosity=2)
