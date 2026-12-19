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

    def test_livesense_entry_uses_offline_fixtures(self):
        visual_sense = re.search(
            r'^    private fun showVisualSense\(\)\s*\{(.*?)^    \}',
            read('MenuController.kt'),
            re.MULTILINE | re.DOTALL,
        )
        self.assertIsNotNone(visual_sense, 'LiveSense must be reachable from the Visual Sense menu')
        self.assertRegex(
            visual_sense.group(1),
            r'entry\(\s*"LiveSense"[^\n]*?\)\s*\{\s*footballSheet\.show\(\s*\)\s*\}',
        )
        sheet = read('FootballSheetController.kt')
        data = read('LiveSenseData.kt')
        store = read('LiveSenseStore.kt')
        self.assertRegex(sheet, r'=\s*LiveSenseSample\b')
        self.assertRegex(data, r'object\s+LiveSenseSample\s*:\s*LiveSenseData\b')
        self.assertRegex(sheet, r'\bstore\.togglePin\(')
        self.assertRegex(store, r'\bLiveEventHub\.post\(')
        # The public prototype publishes local fixtures. It must not start the legacy polling
        # service or expose its animated notification demo, even in a debug build.
        legacy = r'\b(?:DeveloperTools|FootballDemo|FootballPins|FootballLiveService|FootballApi|FootballLogos)\b'
        for name, source in (
            ('Visual Sense menu', visual_sense.group(1)),
            ('FootballSheetController.kt', sheet),
            ('LiveSenseData.kt', data),
            ('LiveSenseStore.kt', store),
        ):
            with self.subTest(source=name):
                self.assertNotRegex(source, legacy)

    def test_livesense_demo(self):
        # Old debug installs can have a persisted animated demo pin. Release must both reject
        # a new demo pin and filter out any saved demo pin before the service can replay it.
        service = read('FootballLiveService.kt')
        pin_store = service.split('object FootballPins', 1)[1].split('class FootballLiveService', 1)[0]
        self.assertRegex(
            pin_store,
            r'fun pins\([^)]*\)\s*:\s*List<Long>\s*=[\s\S]*?'
            r'\.filter\s*\{\s*DeveloperTools\.ENABLED\s*\|\|\s*!FootballDemo\.isDemo\(it\)\s*\}',
        )
        self.assertRegex(
            pin_store,
            r'fun add\([^)]*\)\s*:\s*Boolean\s*\{\s*'
            r'if\s*\(!DeveloperTools\.ENABLED\s*&&\s*FootballDemo\.isDemo\(id\)\)\s*return false\b',
        )
        self.assertRegex(
            service,
            r'fun pollLoop\(\)\s*\{[\s\S]*?\bval pins\s*=\s*FootballPins\.pins\(this\)'
            r'[\s\S]*?\bval demoOn\s*=\s*pins\.any\s*\{\s*FootballDemo\.isDemo\(it\)\s*\}'
            r'[\s\S]*?if\s*\(demoOn\)\s*listOf\(FootballDemo\.match\(\)\)',
        )

    def test_deleted_code(self):
        for file in ('NotifyMeAuth.kt','TabGridMotion.kt','TabThumbnailFlight.kt'):
            self.assertFalse((SRC / 'main' / JAVA / file).exists())
        self.assertFalse(list((SRC / 'main/res/drawable').glob('ic_stat_intelligent*.xml')))

if __name__ == '__main__': unittest.main(verbosity=2)
