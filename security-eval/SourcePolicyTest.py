"""Static integration checks for policies with Android-only entry points."""
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / "app/src/main/java/com/example/webedge"

class PolicyTest(unittest.TestCase):
    def test_elastic_menu_viewports(self):
        menu = (SRC / "MenuController.kt").read_text()
        tabs = (SRC / "TabSwitcherController.kt").read_text()
        for source, declarations in [
            (menu, ["val scroll = object : ", "val page = if (kind == Kind.PAGE) ", "val scroll = "]),
            (tabs, ["val scroll = ", "val groupScroll = object : ", "val page = if (scrollAll) "]),
        ]:
            for declaration in declarations:
                self.assertIn(declaration + "ElasticScrollView(activity)", source)
        self.assertIn("applyHeaderFade(p)", menu)
        self.assertIn("scroll.addView(columns)", tabs)
        self.assertIn("cardsTarget.addView(scroll,", tabs)

    def test_elastic_scroll_uses_native_motion_and_content_only(self):
        view = (SRC / "ElasticScrollView.kt").read_text()
        for hook in ["super.fling(velocityY)", "super.overScrollBy(", "OVER_SCROLL_NEVER",
                     "scrollRangeY > 0", "AnimationSystem.springFloat(", "child.translationY",
                     "super.onInterceptTouchEvent(ev)", "MotionEvent.ACTION_CANCEL"]:
            self.assertIn(hook, view)
        for forbidden in ["requestLayout(", "Bitmap", "BlurView", "OverScroller(",
                          "SpringAnimation(", "setAnimationMatrix(", "canvas.translate("]:
            self.assertNotIn(forbidden, view)

    def test_ssl_fails_closed(self):
        client = (SRC / "BrowserWebViewClient.kt").read_text()
        body = client.split("override fun onReceivedSslError", 1)[1].split("override fun", 1)[0]
        self.assertIn("handler.cancel()", body)
        self.assertNotIn("proceed(", body)
        self.assertNotIn("confirmSsl", body)

    def test_local_resource_access(self):
        settings = (SRC / "WebViewPolicy.kt").read_text()
        for setting in ["allowContentAccess", "allowFileAccess"]:
            assignment = setting + " = false"
            self.assertIn(assignment, settings)
            self.assertLess(settings.index(assignment), settings.index("if (!profile.interactive)"))
        for source, profile in [
            ("TabWebViewConfigurator", "MAIN_BROWSER"),
            ("OverlayBrowserActivity", "OVERLAY_BROWSER"),
            ("PopupWindowController", "POPUP"),
            ("NotifyLocalCheck", "BACKGROUND_CHECKER"),
        ]:
            self.assertIn(f"applySummitProfile(WebViewProfile.{profile})", (SRC / f"{source}.kt").read_text())

    def test_profile_lifecycle(self):
        profile = (SRC / "PrivateProfileManager.kt").read_text()
        for guard in ["it !in liveProfiles", "liveProfiles.add(it)", "liveProfiles.remove(name)"]:
            self.assertIn(guard, profile)

    def test_array_parse_failure_blocks_writes(self):
        store = (SRC / "Store.kt").read_text()
        self.assertEqual(store.count("ProtectedRecords.readArray(sp,"), 3)
        records = (SRC / "ProtectedRecords.kt").read_text()
        body = records.split("fun readArray(", 1)[1].split("fun readable", 1)[0]
        self.assertIn("markFailure(e)", body)

if __name__ == "__main__":
    unittest.main()
