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
        self.assertIn('fingerprint != expectedFingerprint',src('ReaderModeController.kt')); self.assertIn('playFromListeningSpace(listeningItem.fingerprint)',src('MainActivity.kt'))
    def test_sheet(self):
        s=src('ListeningSpaceSheet.kt'); self.assertIn('BrowserBottomSheet(',s); self.assertIn('ScrollView(activity)',s); self.assertIn('"Nghe sau" else "Nghe tiếp"',s); self.assertIn('sheet.confirm(',s)
if __name__=='__main__': unittest.main(verbosity=2)
