"""Static wiring checks; no claims of Android runtime validation."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'
reader = (ROOT/'ReaderModeController.kt').read_text()
service = (ROOT/'ReaderSpeechService.kt').read_text()
class V2(unittest.TestCase):
    def test_default_engine(self):
        self.assertIn('TextToSpeech(applicationContext) { result -> main.post',service)
        self.assertNotIn('com.google.android.tts',service)
        self.assertIn('!it.isNetworkConnectionRequired',service)
    def test_synthesis(self):
        self.assertIn('engine.synthesizeToFile(text, Bundle()', service)
        self.assertNotIn('engine.speak(',service)
        self.assertIn('writer.append(chunk)',service)
        self.assertIn('engine.setSpeechRate(1f)',service)
    def test_duration_seek(self):
        self.assertIn('duration = p.duration.toLong()',service)
        self.assertIn('putLong(MediaMetadata.METADATA_KEY_DURATION, duration)',service)
        self.assertIn('PlaybackState.ACTION_SEEK_TO',service)
        self.assertIn('p.seekTo(value.coerceIn(0L, duration)',service)
    def test_cancel(self):
        self.assertIn('old.deleteRecursively()',service)
        self.assertIn('token != generation',service)
        self.assertIn('ReaderSpeechService.stop(activity); removeSpeechBanner()',reader)
    def test_banner(self):
        self.assertIn('GlassSystem.createBannerCard',reader)
        self.assertIn('updateSpeechBanner(state.progress)',reader)
        self.assertIn('completed * 100 / chunks.size',service)
        self.assertNotIn('Chẩn đoán giọng đọc',reader)
        self.assertNotIn('showSpeechDiagnostics',reader)
    def test_protection(self):
        self.assertIn('if (!speechAllowed())',reader)
        self.assertIn('if (!ready || seeking) return',service)
        self.assertIn('setVisibility(Notification.VISIBILITY_PRIVATE)',service)
if __name__ == '__main__': unittest.main(verbosity=2)
