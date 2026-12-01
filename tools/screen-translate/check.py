"""Source policy checks only; not an Android runtime or compiler test."""
from pathlib import Path
import unittest
BASE = Path(__file__).resolve().parents[2]
SRC = BASE / 'app/src/main/java/com/example/webedge'
C = (SRC / 'ScreenTranslateController.kt').read_text()
A = (SRC / 'MainActivity.kt').read_text()
M = (SRC / 'MenuController.kt').read_text()
class ScreenTranslatePolicy(unittest.TestCase):
    def test_menu_wired(self):
        self.assertIn('entry("Dịch màn hình"', M)
        self.assertIn('onScreenTranslate = ::requestScreenTranslate', A)
    def test_secure_gate(self):
        self.assertIn('FLAG_SECURE', C)
        self.assertIn('!secure() && allowed()', C)
        self.assertIn('if (secure()) throw', C)
        self.assertNotIn('clearFlags', C)
        self.assertIn('!tabManager.isPrivateMode && tabManager.getForWebView(web)?.isPrivate == false', A)
    def test_local_only(self):
        for prohibited in ['MediaProjection', 'FileOutputStream', 'HttpURLConnection', 'addJavascriptInterface', 'SharedPreferences']:
            self.assertNotIn(prohibited, C)
        self.assertIn('PixelCopy.request(activity.window', C)
        self.assertIn('Translation.getClient', C)
        self.assertIn('requireWifi()', C)
    def test_invalidation(self):
        for hook in ['private fun activateTab(tab: TabManager.Tab)', 'override fun onPause()', 'override fun onBrowserLockPolicyChanged(enabled: Boolean)']:
            self.assertIn(hook + ' {\n        screenTranslate?.stop()', A)
        self.assertIn('screenTranslate?.onTouch(ev)', A)
        self.assertIn('screenTranslate?.destroy()', A)
        self.assertIn('current(frame.web) == frame', C)
        self.assertIn('if (!valid(token, frame)) stop()', C)
    def test_rendering(self):
        self.assertIn('isClickable = false; isFocusable = false', C)
        self.assertIn('bitmap?.recycle()', C)
        self.assertIn('NonCancellable', C)
        self.assertIn('canvas.clipRect(patch.rect)', C)
        self.assertIn('if (layout.height <= height)', C)
        self.assertIn('Google Translate', C)
if __name__ == '__main__': unittest.main(verbosity=2)
