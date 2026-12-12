"""Static regression checks; no actual Android TTS connection is simulated."""
from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]/'app/src/main/java/com/example/webedge'
s=(ROOT/'ReaderSpeechService.kt').read_text()
r=(ROOT/'ReaderModeController.kt').read_text()
class EngineAdvisory(unittest.TestCase):
    def test_default_constructor_restored(self):
        self.assertIn('tts = TextToSpeech(applicationContext) { result -> main.post {',s)
        self.assertNotIn('}, GOOGLE_TTS)',s)
    def test_no_preflight_gate(self):
        self.assertNotIn('googleEngineIssue',s+r)
        self.assertNotIn('queryIntentServices',s)
    def test_diagnostic_cannot_block_voice_selection(self):
        block=s.split('// Advisory only:',1)[1].split('val voices =',1)[0]
        self.assertIn('defaultEngine != GOOGLE_TTS',block)
        self.assertIn('Toast.makeText',block)
        self.assertIn('runCatching',block)
        self.assertNotIn('return',block)
        self.assertNotIn('fail(',block)
    def test_actual_init_error(self):
        self.assertIn('if (result != TextToSpeech.SUCCESS)',s)
        self.assertIn('TTS không khởi tạo được (RS04)',s)
    def test_offline_voice_and_privacy(self):
        self.assertIn('!it.isNetworkConnectionRequired',s)
        self.assertIn('KEY_FEATURE_NOT_INSTALLED',s)
        self.assertIn('if (!speechAllowed())',r)
    def test_playback_errors_have_help(self):
        self.assertIn('Giọng đọc không phản hồi (RS07). Kiểm tra Google TTS.',s)
        self.assertIn('Không phát được giọng đọc (RS07). Kiểm tra Google TTS.',s)
if __name__=='__main__': unittest.main(verbosity=2)
