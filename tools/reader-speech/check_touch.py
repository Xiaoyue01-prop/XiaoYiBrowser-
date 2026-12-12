"""Static wiring checks only; actual Android touch dispatch needs a device."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'
reader = (ROOT / 'ReaderModeController.kt').read_text()
activity = (ROOT / 'MainActivity.kt').read_text()
service = (ROOT / 'ReaderSpeechService.kt').read_text()
class ReaderTouch(unittest.TestCase):
    def test_standard_menu_row(self):
        self.assertIn('body.addView(menuRow(Icons.HEADPHONES, label, null', reader)
        self.assertNotIn('private fun speechActionRow(', reader)
        row = reader.split('private fun menuRow(', 1)[1].split('private fun addDivider(', 1)[0]
        self.assertIn('isClickable = true', row)
        self.assertIn('isFocusable = true', row)
        self.assertIn('setOnClickListener { _ -> onClick() }', row)
        self.assertIn('AnimationSystem.press(this, Constants.PRESS_SCALE_ROW)', row)
    def test_dispatch_reader_first(self):
        dispatch = activity.split('override fun dispatchTouchEvent(', 1)[1].split('private var lastPipExitUptime', 1)[0]
        self.assertLess(dispatch.index('if (readerModeController?.isActive == true) return super.dispatchTouchEvent(ev)'), dispatch.index('toolbar.observeAddressPull(ev)'))
    def test_protection_remains(self):
        action = reader.split('body.addView(menuRow(Icons.HEADPHONES, label, null', 1)[1].split('if (sameArticle && speech != null)', 1)[0]
        self.assertIn('if (!speechAllowed())', action)
        self.assertIn('startSpeech()', action)
        self.assertIn('finally {\n                        closeSurface()', action)
    def test_diagnostics(self):
        self.assertIn('RS_TOUCH: listen row clicked', reader)
        self.assertIn('RS_SERVICE: start received', service)
        self.assertIn('Toast.makeText(activity.applicationContext, message, Toast.LENGTH_LONG).show()', reader)
if __name__ == '__main__':
    unittest.main(verbosity=2)
