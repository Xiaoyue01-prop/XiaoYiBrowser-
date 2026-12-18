"""Source integration checks, not Android UI or build tests."""
from pathlib import Path
import unittest
root=Path(__file__).resolve().parents[2]/'app/src/main/java/com/example/webedge'
m=(root/'MenuController.kt').read_text()
a=(root/'MainActivity.kt').read_text()
p=(root/'PageTranslateController.kt').read_text()
class TranslationMenu(unittest.TestCase):
    def test_quick_position(self):
        q=m.split('val quick = LinearLayout(activity)',1)[1].split('box.addView(quick',1)[0]
        self.assertIn('cell(quick, "Dịch", Icons.TRANSLATE) { showTranslationBanner() }',q)
        self.assertLess(q.index('"Chia sẻ"'),q.index('"Dịch"'))
        self.assertLess(q.index('"Dịch"'),q.index('"Lưu trang"'))
        self.assertNotIn('Icons.PRINT',q)
    def test_print_large(self):
        self.assertIn('item("In / PDF", Icons.PRINT, true)',m)
        self.assertEqual(m.count('root.postDelayed({ printPage() }, 360L)'),1)
    def test_visual_sense_entries(self):
        sense=m.split('private fun showVisualSense()',1)[1].split('private fun showGoogleAccount(',1)[0]
        self.assertIn('entry("LiveSense"',sense); self.assertIn('entry("LinguaSense"',sense)
        self.assertNotIn('onPageTranslate()',sense); self.assertNotIn('onScreenTranslate()',sense)
        self.assertIn('makeSenseNebula(animated = true)',sense)
    def test_banner_choices(self):
        self.assertIn('GlassSystem.createBannerCard(activity, blurTarget, d, GlassSystem.isDarkPage())',m)
        self.assertIn('choice(if (isPageTranslated()) "Xem bản gốc" else "Dịch trang web") { onPageTranslate() }',m)
        self.assertIn('choice("Dịch màn hình", onScreenTranslate)',m)
        self.assertIn('host.web === target && target.url == url',m)
        self.assertIn('BrowserLockPolicy.allowBrowserWindow(activity)) action(source)',m)
        click = m.split('fun choice(label:', 1)[1].split('val webChoice', 1)[0]
        self.assertLess(click.index('boundsOnScreen(it)'), click.index('dismissTranslationBanner()'))
        self.assertIn('showFromBanner(source, heading, labels, onChoice)', a)
    def test_cancel_and_cleanup(self):
        self.assertIn('if (::menu.isInitialized && menu.dismissTranslationBanner()) return',a)
        for hook in ['activateTab(tab: TabManager.Tab)','onPause()','onBrowserLockPolicyChanged(enabled: Boolean)','onBrowserStartedWhileLocked()']:
            self.assertIn(hook+' {\n        screenTranslate?.stop()\n        pageTranslate?.stop()\n        if (::menu.isInitialized) menu.dismissTranslationBanner()',a)
        self.assertIn('fun destroy() {\n        dismissTranslationBanner()',m)
        self.assertIn('GlassSystem.removePageToneObserver(card)',m)
        self.assertIn('root.removeView(layer)\n        return true',m)
        self.assertIn('menu.isOpen || menu.isTranslationBannerShowing',a)
    def test_hints(self):
        self.assertNotIn('Visual Sense',p)
        self.assertIn('Menu trang → Dịch để xem bản gốc',p)
if __name__=='__main__': unittest.main(verbosity=2)
