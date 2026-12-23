"""Source integration checks; Android input/animation coverage is in the SDK test suite."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"
def source(name):
    return (SRC / (name + ".kt")).read_text()

class OrganizerModernPresentationPolicyTest(unittest.TestCase):
    def test_native_form_controls_replaced_without_losing_selection(self):
        s = source("SmartOrganizerController")
        self.assertNotIn("CheckBox(activity)", s)
        self.assertNotIn("EditText(activity)", s)
        self.assertIn("OrganizerSelectionMark(activity, g.selected)", s)
        self.assertIn("OrganizerSelectionMark(activity, id !in p.excluded, compact = true)", s)
        self.assertIn("if (tick.isChecked()) p.excluded.remove(id) else p.excluded.add(id)", s)
        self.assertIn("g.selected = check.isChecked()", s)
        self.assertIn('applyButton.isEnabled = selectedTabs > 0', s)
        self.assertIn('LinearLayout.LayoutParams(dp(48), dp(48))', s)
        visual = source("OrganizerPresentation")
        for part in ("View(context), Checkable", 'info.isCheckable = true', 'info.isChecked = marked',
                     "PathIcon(Icons.CHECK", "GlassSystem.pagePrimaryText(tone)", "SenseSheetStyle.cardColor(color)"):
            self.assertIn(part, visual)

    def test_rename_and_move_keep_preview_only_semantics(self):
        s = source("SmartOrganizerController")
        self.assertIn('sheet.prompt("Đổi tên nhóm"', s)
        self.assertIn('sheet.choosePage("Nhóm hiện có"', s)
        self.assertIn('sheet.chooseMenu(row, "Chuyển tab sang nhóm"', s)
        self.assertIn('if (g.ids.remove(id))', s)
        self.assertIn('target.ids.add(id)', s)
        self.assertIn('normalized.length > 24', s)
        self.assertIn('pending === p', s)
        self.assertEqual(s.count("tabs.applyOrganizer(plan)"), 1)
        sheet = source("BrowserBottomSheet")
        self.assertIn("defaultInput = initial", sheet)
        self.assertIn("inputWindow = { dlg.window ?: activity.window }", sheet)
        self.assertIn("WindowCompat.getInsetsController(inputWindow(), input)", source("GlassDialogController"))

    def test_topic_icons_and_real_favicons_are_local_and_bound_to_tab(self):
        s = source("SmartOrganizerController")
        self.assertIn("OrganizerPresentation.topicIcon(g.name)", s)
        self.assertIn("it.organizerFavicon()", s)
        self.assertIn("icon.setImageBitmap(favicon)", s)
        self.assertIn("Icons.ORGANIZER_GLOBE", s)
        symbols = source("SummitSymbols")
        registry = symbols.split("private val strokes = setOf(", 1)[1].split(")", 1)[0]
        for glyph in ("ORGANIZER_CODE", "ORGANIZER_GAME", "ORGANIZER_COOKING", "ORGANIZER_FOLDER", "ORGANIZER_GLOBE"):
            self.assertIn(f"const val {glyph} =", symbols)
            self.assertIn(glyph, registry)
        t = source("TabManager")
        self.assertIn("if (isPrivate) return null", t.split("internal fun organizerFavicon()",1)[1])
        self.assertIn("view.url == url", t)
        self.assertIn("organizerIconUrl == currentUrl", t)
        self.assertIn("48f / maxOf(icon.width, icon.height)", t)
        lifecycle = source("TabWebViewLifecycleController").split("fun evict(", 1)[1]
        self.assertLess(lifecycle.index("tab.captureOrganizerFavicon(view)"), lifecycle.index("tab.webView = null"))
        self.assertNotIn("organizerIcon", source("SmartOrganizerController").split("private fun payload(", 1)[1].split("private fun requestConsent", 1)[0])

    def test_expansion_only_changes_card_and_retains_scroll(self):
        s = source("SmartOrganizerController")
        self.assertIn("IdentityHashMap<Suggested, Boolean>()", s)
        self.assertIn("expandedGroups[g] ?: (index == 0)", s)
        self.assertIn("OrganizerGroupExpansion(members, chevron", s)
        self.assertIn("scroll.doOnLayout", s)
        self.assertIn("renderEpoch == epoch", s)
        self.assertIn("scroll.scrollTo(0, scrollPosition)", s)
        visual = source("OrganizerPresentation")
        self.assertIn("AnimationSystem.floatTimeline(0f, 1f, 220L", visual)
        self.assertIn("panel.clipBounds = Rect(0, 0, width, height)", visual)
        self.assertIn("panel.clipBounds = null", visual)
        self.assertIn("old?.cancel()", visual)
        self.assertIn("setHeight(ViewGroup.LayoutParams.WRAP_CONTENT)", visual)
        self.assertIn("!ValueAnimator.areAnimatorsEnabled()", visual)
        self.assertIn("pinnedFooter = footer", s)

if __name__ == "__main__": unittest.main(verbosity=2)
