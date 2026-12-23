package com.example.webedge

import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.os.Looper
import androidx.activity.ComponentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], manifest = Config.NONE, qualifiers = "w420dp-h880dp-port-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OrganizerPresentationTest {
    @Test fun customSelectionKeepsCheckedAccessibilityState() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val mark = OrganizerSelectionMark(controller.get(), true)
            mark.setOnClickListener { mark.toggle() }
            assertTrue(mark.isChecked())
            assertTrue(mark.createAccessibilityNodeInfo().isCheckable)
            assertTrue(mark.createAccessibilityNodeInfo().isChecked)
            assertTrue(mark.performClick())
            assertFalse(mark.isChecked())
            assertFalse(mark.createAccessibilityNodeInfo().isChecked)
            mark.setTone(Color.BLACK)
            assertTrue(mark.performClick())
            assertTrue(mark.isChecked())
        }
    }

    @Test fun cardExpansionRestoresWrapContentAndSupportsRapidReversal() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val card = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val chevron = ImageView(activity)
            val members = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                repeat(5) { addView(TextView(activity).apply { text = "Tab $it"; minHeight = 48 }) }
            }
            card.addView(chevron, LinearLayout.LayoutParams(-1, 48))
            card.addView(members, LinearLayout.LayoutParams(-1, -2))
            activity.setContentView(card)
            fun layout() {
                card.measure(View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(700, View.MeasureSpec.AT_MOST))
                card.layout(0, 0, card.measuredWidth, card.measuredHeight)
            }
            val states = mutableListOf<Boolean>()
            val expansion = OrganizerGroupExpansion(members, chevron, false) { states.add(it) }
            chevron.setOnClickListener { expansion.toggle() }
            layout()
            assertEquals(View.GONE, members.visibility)
            chevron.performClick()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            layout()
            assertTrue(expansion.expanded)
            assertEquals(View.VISIBLE, members.visibility)
            assertTrue(members.height >= 240)
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, members.layoutParams.height)
            assertNull(members.clipBounds)
            chevron.performClick()
            chevron.performClick()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            layout()
            assertTrue(expansion.expanded)
            assertEquals(180f, chevron.rotation, .01f)
            chevron.performClick()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(300))
            layout()
            assertFalse(expansion.expanded)
            assertEquals(View.GONE, members.visibility)
            assertEquals(ViewGroup.LayoutParams.WRAP_CONTENT, members.layoutParams.height)
            assertEquals(0f, chevron.rotation, .01f)
            assertNull(members.clipBounds)
            assertEquals(listOf(true, false, true, false), states)
        }
    }

    @Test fun faviconIsLocalBoundedAndNeverReusedForADifferentUrlOrPrivateTab() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { controller ->
            val activity = controller.get()
            val sourceUrl = "https://example.org/article"
            val icon = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
            val view = object : WebView(activity) {
                override fun getUrl(): String = sourceUrl
                override fun getFavicon(): Bitmap = icon
                override fun getProgress(): Int = 100
            }
            try {
                val tab = TabManager.Tab(url = sourceUrl, webView = view)
                assertSame(icon, tab.organizerFavicon())
                tab.captureOrganizerFavicon(view)
                tab.webView = null
                val cached = checkNotNull(tab.organizerFavicon())
                assertTrue(cached !== icon)
                assertEquals(48, cached.width)
                assertEquals(48, cached.height)
                tab.url = "https://elsewhere.example/"
                assertNull(tab.organizerFavicon())
                val privateTab = TabManager.Tab(url = sourceUrl, webView = view, isPrivate = true)
                privateTab.captureOrganizerFavicon(view)
                assertNull(privateTab.organizerFavicon())
                privateTab.webView = null
                assertNull(privateTab.organizerFavicon())
            } finally {
                view.destroy()
            }
        }
    }
}
