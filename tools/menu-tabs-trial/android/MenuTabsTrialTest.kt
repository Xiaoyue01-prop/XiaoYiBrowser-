package com.example.webedge

import android.app.Activity
import android.content.ClipboardManager
import android.content.DialogInterface
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import androidx.activity.ComponentActivity
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLog
import java.io.ByteArrayOutputStream
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE)
class MenuTabsTrialTest {
    private val main = shadowOf(Looper.getMainLooper())
    private val controller = Robolectric.buildActivity(ComponentActivity::class.java)
    private val activity = controller.get()
    private var allowed = true
    private val panel = MenuTabsPanel(activity) { allowed }
    private val shadow = shadowOf(activity)

    @Before fun setup() {
        MenuTabsTrace.reset()
        controller.setup()
        ShadowLog.clear()
    }

    @After fun close() {
        MenuTabsTrace.reset()
        controller.pause().stop().destroy()
        assertTrue(ShadowLog.getLogsForTag("SummitTabTrace").isEmpty())
    }

    private fun click(label: String) {
        fun find(v: View): Button? {
            if (v is Button && v.text.toString() == label) return v
            if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
            return null
        }
        val root = ShadowAlertDialog.getLatestAlertDialog().window!!.decorView
        checkNotNull(find(root)) { "Missing button $label" }.performClick()
        main.idle()
    }

    private fun start() {
        assertNull(MenuTabsTrace.begin())
        panel.show()
        assertFalse(MenuTabsTrace.recording)
        click("Bắt đầu đo")
        assertTrue(MenuTabsTrace.recording)
    }

    private fun export(): Intent {
        panel.show()
        click("Dừng và xuất log")
        assertFalse(MenuTabsTrace.recording)
        val intent = shadow.nextStartedActivityForResult.intent
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, intent.action)
        assertEquals("text/plain", intent.type)
        assertEquals("Summit-MenuTabs.txt", intent.getStringExtra(Intent.EXTRA_TITLE))
        return intent
    }

    @Test fun startStopSaveShare() {
        start()
        MenuTabsTrace.begin()!!.mark("morph_end")
        val intent = export()
        val expected = MenuTabsTrace.report()!!
        val uri = Uri.parse("content://documents.example/document/1")
        val stream = ByteArrayOutputStream()
        shadowOf(activity.contentResolver).registerOutputStreamSupplier(uri) { stream }
        shadow.receiveResult(intent, Activity.RESULT_OK, Intent().setData(uri))
        for (i in 0..100) {
            main.idle()
            if (ShadowAlertDialog.getLatestAlertDialog().isShowing) break
            Thread.sleep(10)
        }
        assertEquals(expected, stream.toString("UTF-8"))
        val result = ShadowAlertDialog.getLatestAlertDialog()
        assertTrue(result.isShowing)
        result.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
        main.idle()
        val chooser = shadow.nextStartedActivity
        assertEquals(Intent.ACTION_CHOOSER, chooser.action)
        val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
        assertEquals(Intent.ACTION_SEND, send.action)
        assertEquals(uri, send.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, send.flags)
    }

    @Test fun cancellationKeepsReportAndCopyWorks() {
        start()
        MenuTabsTrace.begin()
        shadow.receiveResult(export(), Activity.RESULT_CANCELED, Intent())
        main.idle()
        panel.show()
        click("Sao chép")
        val clipboard = activity.getSystemService(ClipboardManager::class.java)
        assertEquals(MenuTabsTrace.report(), clipboard.primaryClip!!.getItemAt(0).text.toString())
        panel.show()
        click("Xóa log trong RAM")
        assertNull(MenuTabsTrace.report())
        assertFalse(MenuTabsTrace.recording)
    }

    @Test fun privacyRecheckedAtActionAndOldSessionCannotAppend() {
        panel.show()
        allowed = false
        click("Bắt đầu đo")
        assertFalse(MenuTabsTrace.recording)
        allowed = true
        start()
        val old = MenuTabsTrace.begin()!!
        MenuTabsTrace.stop()
        old.mark("visual_callback stale=true")
        assertEquals(1, MenuTabsTrace.count)
        MenuTabsTrace.start()
        old.mark("visual_callback stale=true")
        assertEquals(0, MenuTabsTrace.count)
    }

    @Test fun autoStopBoundedBufferAndExportAfterExpiry() {
        start()
        repeat(520) { MenuTabsTrace.begin() }
        assertEquals(512, MenuTabsTrace.count)
        main.idleFor(Duration.ofSeconds(60))
        assertFalse(MenuTabsTrace.recording)
        assertNull(MenuTabsTrace.begin())
        val report = MenuTabsTrace.report()!!
        assertTrue(report.contains("dropped=8"))
        assertTrue(report.contains("run=520 "))
        panel.show()
        click("Xuất log (.txt)")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, shadow.nextStartedActivityForResult.intent.action)
    }

    @Test fun noFileWhenEmpty() {
        start()
        panel.show()
        click("Dừng và xuất log")
        assertFalse(MenuTabsTrace.recording)
        assertNull(shadow.nextStartedActivityForResult)
        assertNull(MenuTabsTrace.report())
    }
}
