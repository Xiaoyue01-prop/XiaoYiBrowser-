"""Source-level checks for one-shot foreground offers, UI and shared symbols.
Not a substitute for Android lifecycle and rendering tests."""
from pathlib import Path
import unittest

SRC = Path(__file__).resolve().parents[1] / "app/src/main/java/com/example/webedge"
def source(name):
    return (SRC / (name + ".kt")).read_text()

class OrganizerAutoPreviewPolicyTest(unittest.TestCase):
    def test_auto_offer_is_persisted_and_opt_in(self):
        s = source("SmartOrganizerController")
        self.assertIn('var autoOfferPending: Boolean = false', s)
        self.assertIn('.put("autoOfferPending", p.autoOfferPending)', s)
        self.assertIn('o.optBoolean("autoOfferPending", false)', s)
        self.assertIn('p.autoOfferPending = automatic', s)
        self.assertIn('if (pending != null) { scheduleOffer(); return }', s)
        self.assertIn('if (!auto) return', s)
        self.assertIn('OrganizerPolicy.due(now, first, success, attempt, changed)', s)
        self.assertIn('const val INTERVAL = 8L * 60 * 60 * 1000', source("OrganizerPolicy"))
        self.assertIn('fun pause() { foreground = false; handler.removeCallbacks(tick); handler.removeCallbacks(offerTick) }', s)
        self.assertIn('if (automaticRequest) analysisJob?.cancel()', s)

    def test_offer_consumption_and_stale_guard(self):
        s = source("SmartOrganizerController")
        tick = s.split('private val offerTick = ', 1)[1].split('private fun scheduleOffer()', 1)[0]
        self.assertIn('if (!foreground || destroyed || !auto || !p.autoOfferPending) return', tick)
        self.assertIn('p.owner != AuthManager.account(activity)', tick)
        self.assertIn('!busy && !sheet.isShowing && allowed() && canAutoShow()', tick)
        self.assertLess(tick.index('p.fingerprints.any'), tick.index('show(onAutoApplied, automatic = true)'))
        self.assertIn('scheduleOffer()', tick)
        consume = s.split('private fun consumeOffer(p: Preview)',1)[1].split('private var observedOwner',1)[0]
        self.assertIn('p.autoOfferPending = false', consume)
        self.assertIn('save()', consume)
        self.assertIn('handler.removeCallbacks(offerTick)', consume)
        self.assertIn('if (sheet.isShowing && previewMode) pending?.let(::consumeOffer)', s)
        self.assertIn('onCloseRequest = { if (!automatic && previewMode)', s)
        self.assertEqual(s.count('tabs.applyOrganizer(plan)'), 1)
        self.assertEqual(s.count('{ apply(p) }'), 1)
        self.assertIn('val applyButton = action(actions, "Sắp xếp", true) { apply(p) }', s)

    def test_ui_idle_gates(self):
        main = source("MainActivity")
        gate = main.split('private fun canAutoShowOrganizer(): Boolean =',1)[1].split('private fun overlaysIdle',1)[0]
        for condition in ('gripResumed', '!tabManager.isPrivateMode', '!organizerTouchDown',
                          'SystemClock.uptimeMillis() - organizerLastInteractionAt >= 2_000L',
                          '!hasOpenBrowserWindows()', 'gripUiBlock() == null',
                          '!holdsMenuTabsChrome(web)', 'webNavigationFade?.holds(web) != true'):
            self.assertIn(condition, gate)
        grip = main.split('private fun gripUiBlock()',1)[1].split('private fun moveGripDock',1)[0]
        for guard in ('imeBottom > 0', 'menu.hasClosingMenu', 'tabSwitcherController.isShowing',
                      'selectionPill.hasActiveSession', 'tabSwipe.isRunning', 'pageTransition.isRunning',
                      '!hasWindowFocus()', 'isLockUiActive()'):
            self.assertIn(guard, grip)
        self.assertIn('organizerTouchDown = true', main)
        self.assertIn('owner === web) organizerLastInteractionAt = SystemClock.uptimeMillis()', main)
        self.assertIn('::canAutoShowOrganizer, tabManager::syncGroupToActive', main)
        self.assertIn('browserWindows.keys.any { it.isShowing }', source('BiometricBrowserActivity'))

    def test_visual_polish(self):
        s = source("SmartOrganizerController")
        self.assertNotIn('ic_visual_sense_nebula', s)
        self.assertNotIn('Nebula đang phân tích', s)
        self.assertNotIn('Chưa thay đổi nhóm nào. Chọn các tab', s)
        self.assertIn('GlassSystem.localControlBackground(density, PILL_RADIUS_DP, fill)', s)
        self.assertIn('GlassSystem.sheetControlBackground(density)', s)
        self.assertIn('GlassSystem.preserveForegroundPalette(this)', s)
        self.assertIn('intArrayOf(-android.R.attr.state_enabled)', s)
        self.assertIn('onPageToneChanged = { color -> tones.toList().forEach { it(color) } }', s)
        self.assertIn('Icons.ORGANIZER, organizer.menuStatus()', source('MenuController'))
        symbols = source('SummitSymbols')
        self.assertIn('const val ORGANIZER = "M7.5 5.6Q12', symbols)
        self.assertIn('const val TABS = "M11.4 6.4L', symbols)
        self.assertIn('HOME, TABS, ORGANIZER, ARROW_UP', symbols)
        self.assertIn('PathIcon(Icons.TABS, host.foreground)', source('ToolbarController'))

if __name__ == '__main__': unittest.main(verbosity=2)
