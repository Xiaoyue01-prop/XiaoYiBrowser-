"""Regression guards for MenuTabs foreground, glass, status-bar and toast routing."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"

def source(name):
    return (SRC / (name + ".kt")).read_text()

class MenuTabsFrozenPalettePolicyTest(unittest.TestCase):
    def test_shared_palette_is_frozen_but_document_updates_are_retained(self):
        glass = source("GlassSystem")
        self.assertIn("val tone = menuTabsTone ?: toneOverride ?: pillBackdropDark", glass)
        self.assertIn("requestedPageBackground = color", glass)
        self.assertIn("pillBackdropDark = dark", glass)
        self.assertIn("updateResolvedTone(animate = false)", glass.split("internal fun freezeMenuTabsTone")[1].split("internal fun releaseMenuTabsTone")[0])
        release = glass.split("internal fun releaseMenuTabsTone")[1].split("private var pageBackgroundColor")[0]
        self.assertIn("if (menuTabsToneOwner !== owner) return", release)
        self.assertLess(release.index("menuTabsTone = null"), release.index("updateResolvedTone(animate)"))

    def test_capture_and_release_follow_overlay_lifetime(self):
        tabs = source("TabSwitcherController")
        self.assertLess(tabs.index("GlassSystem.freezeMenuTabsTone(this, menuDark)"), tabs.index("onOverlayOpened()", tabs.index("fun show(animate")))
        self.assertIn("GlassSystem.releaseMenuTabsTone(this, animate = false)", tabs)
        restore = tabs.split("fun restoreOverlayState()")[1].split("// Chụp lại tab")[0]
        self.assertIn("GlassSystem.releaseMenuTabsTone(this)", restore)
        detach = tabs.split("override fun onViewDetachedFromWindow")[1].split("val cardsTarget")[0]
        self.assertIn("restoreOverlayState()", detach)
        self.assertNotIn("observePageTone(container)", tabs)

    def test_status_bar_uses_same_palette(self):
        tabs = source("TabSwitcherController")
        fade = source("TopFadeController")
        main = source("MainActivity")
        self.assertIn("if (isShowing) !menuDark else null", tabs)
        self.assertIn("statusBarLightOverride() ?: light", fade)
        self.assertEqual(fade.count(".isAppearanceLightStatusBars ="), 1)
        self.assertIn("applyStatusBarLight(lightBar)", fade)
        self.assertIn("applyStatusBarLight(light)", fade)
        self.assertIn("tabSwitcherController.frozenStatusBarLight", main)

    def test_only_undo_banner_survives_and_samples_menu(self):
        main = source("MainActivity")
        toast = source("ToastController")
        toaster = main.split("private val toaster: ToastController")[1].split("private fun menuTabsVisible")[0]
        self.assertIn("tabSwitcherController.samplingTarget", toaster)
        self.assertIn("menuTarget?.takeIf { it.isAttachedToWindow } ?: blurTarget", toaster)
        self.assertIn("if (menuTabsVisible()) return", main)
        self.assertEqual(main.count('actionLabel = "Hoàn tác"'), 2)
        self.assertIn("toaster.rebindBackdrop()", main)
        rebind = toast.split("fun rebindBackdrop()")[1].split("fun clear()")[0]
        self.assertIn("banner.addView(glass, 0", rebind)
        self.assertNotIn("show(", rebind)
        self.assertNotIn("postDelayed", rebind)

if __name__ == "__main__":
    unittest.main(verbosity=2)
