"""Source wiring checks; not device UI or Android compilation tests."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[2] / 'app/src/main/java/com/example/webedge'
service = (ROOT/'ReaderSpeechService.kt').read_text()
reader = (ROOT/'ReaderModeController.kt').read_text()
card = (ROOT/'LiveActivityCard.kt').read_text()
resume = (ROOT/'ReaderSpeechResume.kt').read_text()
class V3(unittest.TestCase):
    def test_pcm_boundaries(self):
        self.assertIn('sentenceEnds.add(result.getOrThrow())', service)
        self.assertIn('writer.durationMs()', service)
        self.assertIn('ReaderSpeechTimeline.parts(request?.text.orEmpty(), locale)', service)
    def test_highlight(self):
        self.assertIn('state.fingerprint != displayedFingerprint', reader)
        self.assertIn('actual.setSpan(span, start, end', reader)
        self.assertIn('removeSpan(span)', reader)
    def test_follow(self):
        self.assertIn('manualScrollUntil = android.os.SystemClock.elapsedRealtime() + 8000L', reader)
        self.assertIn('body.hasSelection()', reader)
        self.assertIn('scroll.smoothScrollTo(0, destination)', reader)
    def test_resume(self):
        self.assertIn('ReaderSpeechTimeline.restore(sentenceEnds', service)
        self.assertIn('item.resumeEpoch != ReaderSpeechResume.epoch', service)
        self.assertIn('ready = false // Do not persist a completed article again', service)
        self.assertIn('epoch++', resume)
        self.assertIn('ReaderSpeechResume.clear(appContext)', (ROOT/'Store.kt').read_text())
    def test_timer(self):
        self.assertIn('timerDeadline - android.os.SystemClock.elapsedRealtime()', service)
        self.assertIn('timerDeadline = 0L\n        pause()', service)
        self.assertIn('main.removeCallbacks(timerTask)', service)
    def test_seek(self):
        self.assertIn('it.sessionKey == key && !it.preparing', service)
        self.assertIn('if (!seek.isTracking)', card)
        self.assertIn('commandKey != request?.sessionKey || commandKey != status?.sessionKey', service)
        self.assertIn('PlaybackState.ACTION_SEEK_TO', service)
        self.assertIn('override fun onSeekTo(pos: Long) { seek(pos) }', service)
if __name__ == '__main__': unittest.main(verbosity=2)
