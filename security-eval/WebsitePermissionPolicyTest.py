"""Integration boundaries. Exercise decisions and encryption in SitePermissionsTest."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"

def source(name):
    return (SRC / (name + ".kt")).read_text()

class WebsitePermissionPolicyTest(unittest.TestCase):
    def test_no_shared_media_or_plaintext_writer(self):
        store = source("Store")
        vault = source("SitePermissions")
        self.assertNotIn("permKey(", store)
        self.assertIn("AdaptiveSecurity.siteWrappingKey", store)
        self.assertIn("RecordCipher.seal(dataKey, NAME, plain)", vault)
        self.assertIn("SecurityEnvelope.open", vault)
        self.assertIn('prefs.edit().putString(NAME, "$envelope|$cipher")', vault)
        self.assertNotIn("putString(origin", vault)
        self.assertIn("WebOrigin.accepts(value)", vault)

    def test_private_and_runtime_boundaries(self):
        chrome = source("BrowserChromeClient")
        flow = source("WebPermissionController")
        self.assertIn("requestMedia(request, isPrivateSource())", chrome)
        self.assertIn("requestGeolocation(origin, callback, isPrivateSource()", chrome)
        self.assertIn("if (d.privateSession) return true", flow)
        self.assertIn("CaptureDevice.granted(request.resources, pending.approved, ::hasRuntimePermission)", flow)
        self.assertNotIn("grant(request.resources)", flow)
        self.assertIn("d.revision == vault.revision", flow)
        self.assertIn("valid(pending.decision) && hasLocation(), false", flow)
        self.assertIn("if (media?.request === request) media = null", flow)

    def test_dashboard_uses_existing_surfaces(self):
        ui = source("BrowserToolsController").split("fun showPrivacy()", 1)[1]
        self.assertIn('listOf("Bảo mật", "Quyền website", "Ghi công")', ui)
        self.assertIn('listOf("Cho phép", "Hỏi lại", "Chặn")', ui)
        self.assertIn("sheet.showForm(anchor, origin, form)", ui)
        self.assertIn("SiteCapability.entries.forEach", ui)
        self.assertIn("if (privateSession) emptyMap() else vault.entries()", ui)
        self.assertIn("geo.clearAll()", ui)
        self.assertIn("geo.clear(origin)", ui)
        self.assertIn("ElasticScrollView(context)", source("AnchoredChoiceMenu"))
        for old in ("MAX_PERMISSION_ORIGINS", "getMediaPermission(", "API-Football", "Gemini"):
            self.assertNotIn(old, ui)
        rows = source("DeviceSecurityInfo").split("fun rows()", 1)[1]
        self.assertEqual(rows.count('" to '), 3)
        self.assertIn("WebView.getCurrentWebViewPackage()", rows)

if __name__ == "__main__":
    unittest.main()
