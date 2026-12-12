"""Static source wiring checks; real engine connection requires Android."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / 'app/src/main/java/com/example/webedge'
s = (SRC / 'ReaderSpeechService.kt').read_text()
r = (SRC / 'ReaderModeController.kt').read_text()
m = (ROOT / 'app/src/main/AndroidManifest.xml').read_text()
class GoogleTts(unittest.TestCase):
    def test_visibility(self):
        self.assertIn('android.intent.action.TTS_SERVICE', m)
        self.assertIn('"com.google.android.tts"', s)
        self.assertIn('.setPackage(GOOGLE_TTS)', s)
        self.assertIn('it.serviceInfo?.applicationInfo?.enabled == true', s)
    def test_missing_engine_before_start(self):
        method = r.split('private fun startSpeech()',1)[1].split('private fun applyWidth()',1)[0]
        self.assertLess(method.index('googleEngineIssue(activity)'), method.index('ReaderSpeechService.start(activity'))
        self.assertIn('speechFeedback(it)\n            return', method)
    def test_explicit_engine(self):
        self.assertIn('}, GOOGLE_TTS)', s)
        self.assertNotIn('TextToSpeech(applicationContext) {', s)
    def test_default_guard_before_voices(self):
        method = s.split('private fun initVoice(',1)[1].split('private fun play()',1)[0]
        self.assertLess(method.index('defaultEngine != GOOGLE_TTS'), method.index('engine.voices'))
        self.assertIn('Hãy chọn Google làm TTS mặc định (RS11).', method)
        self.assertLess(method.index('result != TextToSpeech.SUCCESS'), method.index('ready = true'))
    def test_offline_only(self):
        self.assertIn('!it.isNetworkConnectionRequired', s)
        self.assertIn('KEY_FEATURE_NOT_INSTALLED', s)
        self.assertIn('(RS05)', s)
    def test_timeout_and_cleanup(self):
        self.assertIn('Google TTS không phản hồi. Kiểm tra cài đặt (RS12).', s)
        self.assertIn('if (!dead && token == generation && request != null) initVoice', s)
        self.assertIn('tts?.shutdown(); tts = null', s)
        self.assertIn('Toast.makeText(applicationContext, message, Toast.LENGTH_LONG).show()', s)
if __name__ == '__main__': unittest.main(verbosity=2)
