"""Source integration checks, not Android runtime tests."""
from pathlib import Path
import unittest
ROOT=Path(__file__).resolve().parents[2]
D=ROOT/'app/src/main/java/com/example/webedge'
def src(n): return (D/n).read_text()
class ListeningSpace(unittest.TestCase):
    def test_menu(self):
        s=src('MenuController.kt'); self.assertLess(s.index('item("Chế độ đọc"'),s.index('item("Listening Space"')); self.assertLess(s.index('item("Listening Space"'),s.index('item("Dấu trang"'))
    def test_privacy(self):
        a=src('MainActivity.kt'); self.assertIn('!isActiveTabPrivate() && !BrowserLockPolicy.enabled(this)',a); self.assertIn('speechAllowed() && ListeningSpaceStore.addLater',src('ReaderModeController.kt'))
    def test_encryption(self):
        s=src('ListeningSpaceStore.kt'); self.assertIn('RecordCipher.seal(',s); self.assertIn('RecordCipher.open(',s); self.assertIn('putString(RECORD, encrypted)',s); self.assertIn('AndroidKeyStore',s)
        self.assertEqual((ROOT/'app/src/main/res/xml/summit_data_extraction_rules.xml').read_text().count('path="summit_listening_space.xml"'),2)
    def test_lifecycle(self):
        s=src('ReaderSpeechService.kt'); self.assertIn('ListeningSpaceStore.save(this, item.url, item.title',s); self.assertIn('ListeningSpaceStore.completed(this, it.resumeKey)',s); self.assertIn('ListeningSpaceStore.clear(context, url)',src('ReaderSpeechResume.kt'))
    def test_navigation(self):
        a=src('MainActivity.kt'); self.assertIn('pending.owner !== view',a); self.assertIn('pending.deadline',a); self.assertIn('ListeningSpaceStore.validUrl(item.url)',a); self.assertIn('isErrorPage(view, url) || !host.onListeningPageReady',src('BrowserWebViewClient.kt'))
    def test_fingerprint(self):
        self.assertIn('fingerprint != expectedFingerprint',src('ReaderModeController.kt')); self.assertIn('reader.playFromListeningSpace(listeningItem.fingerprint)',src('MainActivity.kt'))
    def test_sheet(self):
        s=src('ListeningSpaceSheet.kt'); self.assertIn('BrowserBottomSheet(',s); self.assertIn('ScrollView(activity)',s); self.assertIn('labels = listOf("Nghe tiếp", "Nghe sau")',s); self.assertIn('sheet.confirm(',s)
    def test_shared_segmented_control(self):
        s=src('ListeningSpaceSheet.kt')
        self.assertIn('GlassSystem.SegmentedControl(',s)
        self.assertIn('GlassSystem.createSegmentedTrack(28, density, dark)',s)
        self.assertIn('control.applyPageTone(',s)
        self.assertIn('list.addView(control.view',s)
        render=s.split('private fun render()',1)[1].split('private fun remove(',1)[0]
        self.assertIn('body.removeAllViews()',render)
        self.assertNotIn('SegmentedControl(',render)
        self.assertNotIn('list.removeAllViews()',render)
    def test_shared_toolbar_motion(self):
        s=src('ReaderModeController.kt')
        motion=s.split('private fun setBarCompact(',1)[1].split('private fun glassCircle(',1)[0]
        self.assertEqual(motion.count('AnimationSystem.springFloat('),1)
        self.assertIn('from = barCompactProgress, to = target',motion)
        self.assertIn('for (button in listOf(back, more))',motion)
        self.assertIn('button.alpha = 1f - p',motion)
        self.assertIn('pill.scaleX = 1f - .42f * p',motion)
        self.assertIn('barCompactMotion?.cancel()',motion)
        self.assertNotIn('getLocationInWindow(',motion)
        self.assertNotIn('compactMoreButton(',s)
    def test_compact_input_and_cleanup(self):
        s=src('ReaderModeController.kt')
        motion=s.split('private fun setBarCompact(',1)[1].split('private fun glassCircle(',1)[0]
        self.assertIn('it.isEnabled = false',motion)
        self.assertIn('it.isClickable = false',motion)
        self.assertIn('if (!canceled)',motion)
        self.assertIn('if (compact) View.INVISIBLE else View.VISIBLE',motion)
        self.assertIn('it.isEnabled = !compact',motion)
        cleanup=s.split('private fun clearViews()',1)[1].split('private fun buildToolbar(',1)[0]
        self.assertIn('barCompactMotion?.cancel()',cleanup)
        self.assertIn('barCompactProgress = 0f',cleanup)

    def test_library_morph(self):
        sheet=src('ListeningSpaceSheet.kt'); reader=src('ReaderModeController.kt'); main=src('MainActivity.kt')
        self.assertIn('pendingPlay = item to LiquidMotionEngine.boundsOnScreen(row)',sheet)
        self.assertIn('onDismiss = {',sheet)
        self.assertNotIn('180L',sheet)
        self.assertIn('openReader(null, pending.item, pending.originRect)',main)
        self.assertIn('originRect = originRect',reader)
        self.assertIn('onEnd = { opened() }',reader)
        self.assertIn('openedFrom = morphOrigin?.let',reader)
    def test_unified_reader_audio_capsule(self):
        card=src('LiveActivityCard.kt'); orb=src('OrbMenuController.kt')
        self.assertIn('MEDIA(104), DOWNLOAD(96), STATUS(88)',card)
        self.assertIn('LiveKind.MUSIC, LiveKind.VIDEO, LiveKind.READER_AUDIO -> MEDIA',card)
        self.assertIn('row.addView(play, LinearLayout.LayoutParams(dp(48), dp(48))',card)
        self.assertIn('val height = card.preferredHeightPx',orb)
        self.assertNotIn('Icons.MEDIA_STOP',card)
        self.assertNotIn('showReaderSpeechSpeedPicker',card)

if __name__=='__main__': unittest.main(verbosity=2)
