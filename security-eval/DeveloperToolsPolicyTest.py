"""Source checks for release isolation (not a substitute for Android build/instrumentation)."""
from pathlib import Path
import re
import unittest
import xml.etree.ElementTree as ET
ROOT = Path(__file__).resolve().parents[1]
SRC = ROOT / 'app/src'
JAVA = 'java/com/example/webedge'
A = '{http://schemas.android.com/apk/res/android}'

def read(name):
    return (SRC / 'main' / JAVA / name).read_text()

class DeveloperToolsPolicyTest(unittest.TestCase):
    def test_variant_switch(self):
        for variant, flag in [('debug', 'true'), ('release', 'false')]:
            self.assertIn(f'const val ENABLED = {flag}', (SRC / variant / JAVA / 'DeveloperTools.kt').read_text())
        self.assertFalse((SRC / 'main' / JAVA / 'DeveloperTools.kt').exists())

    def test_debug_manifest_only(self):
        def names(variant):
            return {node.get(A+'name') for node in ET.parse(SRC / variant / 'AndroidManifest.xml').iter()}
        for component in ('.NotifyMeProbeReceiver', '.NativeSelectionLabActivity'):
            self.assertIn(component, names('debug'))
            self.assertNotIn(component, names('main'))

    def test_settings_and_page_menu(self):
        menu = read('MenuController.kt')
        match = re.search(
            r'^        if \(DeveloperTools\.ENABLED\) \{\n.*?^        \}\s*\n        val autofillLabel\b',
            menu,
            re.MULTILINE | re.DOTALL,
        )
        self.assertIsNotNone(match, 'Settings debug rows must be gated by DeveloperTools.ENABLED')
        rows = match.group(0)
        self.assertIn('if (DeveloperTools.ENABLED)', rows)
        for label in ('Rotation Lab','Smart Grip Lab','Selection Lab','Test Live Update'):
            self.assertIn(label, rows)
        self.assertIn('DeveloperTools.ENABLED', read('DebugDump.kt'))
        self.assertIn('if (!DeveloperTools.ENABLED) return false', read('SmartGripController.kt'))
        self.assertIn('if (!DeveloperTools.ENABLED) return false', read('RotationDiagnostics.kt'))

    def test_notify_demo_controls(self):
        sheet = read('NotifyMeSheetController.kt')
        self.assertIn('if (DeveloperTools.ENABLED) {\n                            add(this, button("Kiểm tra nền ngay")', sheet)
        self.assertIn('button("Thử sau 1 phút")', sheet)
        self.assertIn('if (DeveloperTools.ENABLED) {\n                        add(body, button("Test Live Update (DEMO)")', sheet)
        self.assertIn('if (DeveloperTools.ENABLED) NotifyMePreviewLater.list() else emptyList()', sheet)
        self.assertIn('button(if (busy) "Đang tải…" else "Đồng bộ danh sách")', sheet)
        probe = read('NotifyMeLiveUpdateProbe.kt')
        self.assertEqual(probe.count('if (!DeveloperTools.ENABLED) return'), 3)
        self.assertIn('!DeveloperTools.ENABLED || testSession != session.orEmpty()', read('NotifyBackground.kt'))

    def test_livesense_demo(self):
        self.assertIn('if (DeveloperTools.ENABLED) {\n            page.addView(demoCard(page)', read('FootballSheetController.kt'))
        service = read('FootballLiveService.kt')
        self.assertIn('.filter { DeveloperTools.ENABLED || !FootballDemo.isDemo(it) }', service)
        self.assertIn('if (!DeveloperTools.ENABLED && FootballDemo.isDemo(id)) return false', service)

    def test_deleted_code(self):
        for file in ('NotifyMeAuth.kt','TabGridMotion.kt','TabThumbnailFlight.kt'):
            self.assertFalse((SRC / 'main' / JAVA / file).exists())
        self.assertFalse(list((SRC / 'main/res/drawable').glob('ic_stat_intelligent*.xml')))

if __name__ == '__main__': unittest.main(verbosity=2)
