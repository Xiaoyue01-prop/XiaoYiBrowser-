"""Source-level integration checks; does not emulate Activity or SystemUI."""
from pathlib import Path
import unittest
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
MAIN = ROOT / 'app/src/main'
JAVA = MAIN / 'java/com/example/webedge'
A = '{http://schemas.android.com/apk/res/android}'

def body(source, start, end):
    return source.split(start, 1)[1].split(end, 1)[0]

class NotifyDirectOpenPolicyTest(unittest.TestCase):
    def setUp(self):
        self.actions = (JAVA / 'NotifyReleaseInbox.kt').read_text()
        self.main = (JAVA / 'MainActivity.kt').read_text()
        self.demo = (JAVA / 'NotifyMeLiveUpdateProbe.kt').read_text()
        self.delivery = (JAVA / 'NotifyReleaseDelivery.kt').read_text()

    def test_direct_activity_pending_intent(self):
        open_ = body(self.actions, '    fun open(context:', '    /** First tap')
        factory = body(self.actions, '    private fun intent(context:', '    fun open(context:')
        self.assertIn('PendingIntent.getActivity(context, 0, intent(context, MainActivity::class.java, OPEN', open_)
        self.assertIn('.putExtra(EXTRA_OPEN_RELEASE, true)', open_)
        self.assertIn('PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT', self.actions)
        self.assertNotIn('NO_ANIMATION', factory + open_)
        self.assertNotIn('overridePendingTransition', factory + open_)
        self.assertIn('appendPath(account).appendPath(item.id)', factory)
        for extra in ('title', 'label', 'url'):
            self.assertIn(f'.putExtra("{extra}", item.{extra})', factory)

    def test_first_tap_is_still_broadcast_and_ready_is_card_only(self):
        prepare = body(self.actions, '    fun prepare(context:', '    fun later(')
        self.assertIn('PendingIntent.getBroadcast', prepare)
        self.assertIn('NotifyReleaseActionReceiver::class.java, PREPARE', prepare)
        ready = body(self.delivery, '    internal fun ready(', '    internal fun restorePhaseOne')
        self.assertIn('"Đã tải xong · Chạm để mở"', ready)
        self.assertIn('"Sẵn sàng mở · Chạm để mở", null)', ready)
        update = body(self.delivery, '    private fun updateReleaseText(', '    internal fun offline(')
        self.assertIn('Notification.Builder.recoverBuilder(context, source)', update)
        self.assertIn('if (openLabel == null)', update)
        self.assertIn('builder.setActions()', update)
        self.assertIn('builder.setContentIntent(NotifyReleaseActions.open(context, account, item))', update)
        self.assertNotIn('actions.size', update)

    def test_release_keeps_dismiss_and_rebuilds_broadcast_actions(self):
        update = body(self.delivery, '    private fun updateReleaseText(', '    internal fun offline(')
        self.assertIn('builder.setDeleteIntent(previous.deleteIntent)', update)
        self.assertIn('NotifyReleaseActions.dismiss(context, account, item)', self.delivery)
        self.assertIn('if (!isPending(context, account, item)) return@synchronized false', update)
        self.assertIn('NotifyReleaseActions.later(context, account, item)', update)
        self.assertIn('NotifyReleaseActions.prepare(context, account, item)', update)
        self.assertIn('Notification.Action.Builder(null, "Xem sau", later)', update)
        self.assertIn('Notification.Action.Builder(null, openLabel, prepare)', update)
        self.assertIn('builder.setContentIntent(prepare)', update)
        self.assertIn('manager.notify(tag, 1, updated)', update)
        restore = body(self.delivery, '    internal fun restorePhaseOne(', '    private val preparing')
        self.assertIn('"${item.label} đã phát hành", "Xem ngay")', restore)
        phase = body(self.delivery, '    internal fun phaseTwo(', '    /** Prepared:')
        self.assertIn('if (failed) "Thử lại" else "Xem ngay"', phase)

    def test_demo_card_only_ready_and_restore(self):
        update = body(self.demo, '    internal fun update(', '    fun restore(')
        self.assertIn('if (openLabel == null)', update)
        self.assertIn('builder.setActions()', update)
        self.assertIn('builder.setContentIntent(openIntent(context, session))', update)
        self.assertIn('builder.setDeleteIntent(previous.deleteIntent)', update)
        self.assertIn('Notification.Action.Builder(null, "Xem sau", later)', update)
        self.assertIn('Notification.Action.Builder(null, openLabel, prepare)', update)
        self.assertIn('builder.setContentIntent(prepare)', update)
        self.assertNotIn('actions.size', update)
        self.assertIn('update(context, session, INITIAL_TEXT)', self.demo)
        self.assertIn('update(context, session, "Đã tải xong · Chạm để mở", openLabel = null)', self.demo)
        self.assertIn('update(context, session, "Kết nối gián đoạn", "Thử lại")', self.demo)
        self.assertIn('NotifyOpenTiming.remainingMillis', self.demo)

    def test_ready_clears_backing_action_array_before_recovery(self):
        for update in (
            body(self.delivery, '    private fun updateReleaseText(', '    internal fun offline('),
            body(self.demo, '    internal fun update(', '    fun restore('),
        ):
            with self.subTest(update=update[:120]):
                clear = 'val source = previous.clone().apply { if (openLabel == null) actions = null }'
                recover = 'Notification.Builder.recoverBuilder(context, source)'
                self.assertIn(clear, update)
                self.assertIn(recover, update)
                self.assertLess(update.index(clear), update.index(recover))
                self.assertNotIn('previous.actions =', update)
                self.assertIn('actions=${updated.actions?.size ?: 0}', update)

    def test_exported_entry_checks_signed_payload_and_pending_state(self):
        proof = body(self.actions, '    private fun openProof(', '    internal fun authorizeDirectOpen(')
        for value in ('account', 'item.id', 'item.title', 'item.label', 'item.url'):
            self.assertIn('.put(' + value + ')', proof)
        self.assertIn('HmacSHA256', proof)
        self.assertIn('context.noBackupFilesDir', self.actions)
        auth = body(self.actions, '    internal fun authorizeDirectOpen(', '    internal fun clearOpenIntent(')
        self.assertIn('MessageDigest.isEqual', auth)
        self.assertIn('pendingOpen(context, request) != null', auth)
        self.assertIn('AuthManager.subjectFor(context, account)', self.delivery)

    def test_both_main_entrypoints_route_through_one_handler(self):
        cold = body(self.main, '    private fun loadStartPage(', '    // ---------------- Insets')
        warm = body(self.main, '    override fun onNewIntent(intent: Intent)', '    override fun unlockVisualWebView()')
        self.assertIn('if (isNotifyReleaseOpen(intent) && handleNotifyReleaseOpen(intent)) return', cold)
        self.assertLess(cold.index('handleNotifyReleaseOpen(intent)'), cold.index('incomingLink(intent)'))
        self.assertLess(warm.index('handleNotifyReleaseOpen(intent)'), warm.index('if (!browserStarted) return'))
        self.assertIn('handleNotifyReleaseOpen(intent)\n            return', warm)

    def test_run_then_clear_then_lock_gate_then_navigation(self):
        handler = body(self.main, '    private fun handleNotifyReleaseOpen(', '    // launchMode=singleTask')
        self.assertLess(handler.index('authorizeDirectOpen(this, request)'), handler.index('NotifyReleaseActions.run(this, request, open = true)'))
        self.assertIn('} ?: return false', handler)
        self.assertLess(handler.index('NotifyReleaseActions.run'), handler.index('NotifyReleaseActions.clearOpenIntent(request)'))
        self.assertLess(handler.index('if (!browserStarted || deferBrowserAction())'), handler.index('openLinkInNewTab(link)'))
        self.assertIn('deferredBrowserOpen.replace(link, account)', handler)
        clear = body(self.actions, '    internal fun clearOpenIntent(', '    fun tag(')
        for field in ('request.action = null', 'request.data = null', 'request.removeExtra(EXTRA_OPEN_RELEASE)', 'request.removeExtra(EXTRA_OPEN_PROOF)'):
            self.assertIn(field, clear)
        unlock = body(self.main, '    override fun onBrowserUnlocked()', '    private var secureRecentsAppearanceApplied')
        self.assertLess(unlock.index('deferredBrowserOpen.take()'), unlock.index('?.let(::openLinkInNewTab)'))
        self.assertIn('request?.urlForAccount { AuthManager.account(this) }', unlock)
        pending = (ROOT / 'app/src/main/java/com/example/webedge/DeferredBrowserOpen.kt').read_text()
        self.assertIn('account == null || currentAccount() == account', pending)
        self.assertIn('pending.also { pending = null }', pending)
        self.assertIn('Outcome.ALREADY_HANDLED -> return null', self.actions)

    def test_demo_main_activity_and_consumption(self):
        target = body(self.demo, '    internal fun openIntent(', '    fun status(')
        self.assertIn('PendingIntent.getActivity', target)
        self.assertIn('MainActivity::class.java', target)
        self.assertIn('putExtra(EXTRA_SESSION, session)', target)
        self.assertNotIn('NO_ANIMATION', target)
        complete = body(self.demo, '    fun handleOpen(', '\n}\n')
        self.assertIn('complete(context, session)', complete)
        self.assertIn('intent.removeExtra(EXTRA_SESSION)', complete)
        self.assertIn('if (completed) Toast.makeText', complete)
        self.assertNotIn('openLinkInNewTab', complete)
        self.assertIn('NotifyMeLiveUpdateProbe.handleOpen(this, intent)', self.main)

    def test_legacy_relay_still_private_and_registered(self):
        manifest = ET.parse(MAIN / 'AndroidManifest.xml')
        relay = next(a for a in manifest.findall('.//activity') if a.get(A+'name') == '.NotifyReleaseOpenActivity')
        self.assertEqual('false', relay.get(A+'exported'))
        main = next(a for a in manifest.findall('.//activity') if a.get(A+'name') == '.MainActivity')
        self.assertEqual('singleTask', main.get(A+'launchMode'))
        legacy = body(self.actions, 'class NotifyReleaseOpenActivity', 'class NotifyReleaseActionReceiver')
        self.assertIn('NotifyReleaseActions.pendingOpen(this, request)', legacy)
        self.assertIn('NotifyReleaseActions.run(this, request, open = true)', legacy)
        self.assertIn('Intent(Intent.ACTION_VIEW, Uri.parse(url), this, MainActivity::class.java)', legacy)

    def test_theme_does_not_force_dark_on_light_or_override_lock(self):
        theme = ET.parse(MAIN / 'res/values/themes.xml')
        style = next(s for s in theme.findall('style') if s.get('name') == 'AppTheme')
        background = next(i for i in style.findall('item') if i.get('name') == 'android:windowBackground')
        self.assertEqual('@android:color/white', background.text)
        create = body(self.main, '    override fun onCreate(savedInstanceState: Bundle?)', '    private fun initializeBrowser(')
        self.assertIn('!BrowserLockPolicy.enabled(this)', create)
        self.assertIn('getBoolean("web_dark_mode", false)', create)
        self.assertIn('if (dark) 0xFF141416.toInt() else Color.WHITE', create)
        self.assertIn('startProtectedBrowser', create)

if __name__ == '__main__':
    unittest.main(verbosity=2)
