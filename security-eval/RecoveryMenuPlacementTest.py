"""The account menu must never launch legacy archive recovery."""
from pathlib import Path
import unittest
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src/main/java/com/example/webedge'

def source(name):
    return (SRC / (name + '.kt')).read_text()

class RecoveryMenuPlacementTest(unittest.TestCase):
    def test_entry_removed(self):
        self.assertNotIn('R.string.recovery_export_button', source('BrowserToolsController'))
        self.assertNotIn('R.string.recovery_export_button', source('MenuController'))

    def test_both_account_states(self):
        menu = source('MenuController')
        account = menu.split('private fun showGoogleAccount(',1)[1].split('private fun showGoogleSyncConfirmation(',1)[0]
        signed_out, signed_in = account.split('panel.body.addView(buildGoogleAccountRow(account))',1)
        self.assertIn('if (account == null)', signed_out)
        self.assertNotIn('addRecoveryEntry(panel)', signed_out)
        self.assertNotIn('addRecoveryEntry(panel)', signed_in)
        self.assertIn('googleAccount.signIn', signed_out)
        self.assertIn('showGoogleAccount(account)', menu.split('private fun buildGoogleAccountRow',1)[0])

    def test_only_first_run_launch(self):
        self.assertNotIn('RecoveryArchiveActivity', source('MenuController'))
        self.assertIn('RecoveryArchiveActivity.shouldOffer(this)', source('MainActivity'))

if __name__ == '__main__': unittest.main(verbosity=2)
