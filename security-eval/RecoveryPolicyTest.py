"""Static contracts; not a substitute for Android runtime or provider tests."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/webedge'
def source(name):
    return (SRC / (name + '.kt')).read_text()

class RecoveryPolicyTest(unittest.TestCase):
    def test_private_activity_uses_existing_lock(self):
        ns = '{http://schemas.android.com/apk/res/android}'
        manifest = ET.parse(ROOT / 'app/src/main/AndroidManifest.xml')
        activity = next(a for a in manifest.findall('.//activity') if a.get(ns+'name') == '.WelcomeActivity')
        self.assertEqual(activity.get(ns+'exported'), 'false')
        ui = source('WelcomeActivity')
        self.assertIn(': BiometricBrowserActivity()', ui)
        self.assertIn('FLAG_SECURE', ui)
        self.assertIn('setRecentsScreenshotEnabled(false)', ui)
        self.assertIn('deferBrowserAction()', ui)

    def test_fresh_offer_before_store_start(self):
        main = source('MainActivity').split('override fun onCreate',1)[1].split('private fun initializeBrowser',1)[0]
        self.assertLess(main.index('WelcomeActivity.shouldOffer'), main.index('startProtectedBrowser'))
        self.assertIn('!BrowserLockPolicy.enabled(this)',main)
        self.assertIn('Store.isUninitialized() && ProtectedRecords.isFreshInstall(context)', source('WelcomeActivity'))

    def test_welcome_choices(self):
        ui = source('WelcomeActivity')
        self.assertEqual(ui.count('= pillButton('), 2)
        self.assertIn('R.string.welcome_google',ui)
        self.assertIn('R.string.welcome_skip',ui)
        self.assertIn('AuthManager.signIn(this@WelcomeActivity)',ui)
        self.assertIn('recovery_setup_seen_v1',ui)
        self.assertIn('putBoolean(SEEN, true)',ui)
        for token in ['OpenDocument', 'CreateDocument', 'keyInput', 'restoreToggle', 'openInputStream']:
            self.assertNotIn(token,ui)

    def test_no_archive_import_or_export(self):
        main = ROOT / 'app/src/main'
        self.assertNotIn('RecoveryArchiveActivity',(main / 'AndroidManifest.xml').read_text())
        for name in ['RecoveryArchive', 'RecoveryArchiveActivity', 'RecoverySnapshotValidation']:
            self.assertFalse((SRC / (name + '.kt')).exists())
        for api in ['restoreArchive(', 'snapshotForRecovery(']:
            self.assertNotIn(api,source('ProtectedRecords'))
        self.assertNotIn('restoreBeforeStore(',source('Store'))
        for path in (main / 'res').glob('values*/*.xml'):
            for token in ['welcome_restore_key', 'recovery_select_file', 'recovery_export_button']:
                self.assertNotIn(token,path.read_text())

    def test_opt_in_and_private_exclusion(self):
        self.assertNotIn('ProtectedRecords.enable(',source('MainActivity'))
        menu = source('MenuController')
        self.assertNotIn('WelcomeActivity',menu)
        main = source('MainActivity')
        self.assertIn('override val isPrivateMode: Boolean get() = tabManager.isPrivateMode',main)
        self.assertIn('override val activeWebViewPrivate: Boolean? get() = tabManager.getForWebView(web)?.isPrivate',main)
        self.assertIn('normalTabs.map',source('TabManager'))
        self.assertIn('const val PREFIX = "s2:"',source('RecordCipher'))

if __name__ == '__main__': unittest.main(verbosity=2)
