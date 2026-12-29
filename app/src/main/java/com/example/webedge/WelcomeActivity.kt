package com.example.webedge

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class WelcomeActivity : BiometricBrowserActivity() {
    private var busy = false
    private lateinit var status: TextView
    private lateinit var exit: Button
    private lateinit var google: Button
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Independently owned secure window; the existing app lock must not clear this flag.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        startProtectedBrowser { renderWelcome() }
    }

    override fun onPostResume() {
        super.onPostResume()
        setRecentsScreenshotEnabled(false)
    }

    private fun renderWelcome() {
        val ink = 0xFFF4F1EE.toInt()
        val bg = GlassSystem.pageSurfaceColor(android.graphics.Color.BLACK)
        val soft = GlassSystem.pageCardColor(android.graphics.Color.BLACK)
        val muted = 0xFFA6A29E.toInt()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
        fun pill(color: Int, radius: Int = 32) = GradientDrawable().apply { cornerRadius = dp(radius).toFloat(); setColor(color) }
        window.setBackgroundDrawable(ColorDrawable(bg))

        // The clock.ttf asset is intentionally digits-only; use the full variable Nunito.
        fun nunito(weight: Int): Typeface = runCatching {
            Typeface.Builder(assets, "home/fonts/welcome-nunito.ttf")
                .setFontVariationSettings("'wght' $weight")
                .setWeight(weight)
                .build()
        }.getOrNull() ?: Typeface.create(Typeface.create("sans-serif", Typeface.NORMAL), weight, false)
        val buttonFont = nunito(800)
        val primaryFont = nunito(1000)
        val captionFont = nunito(400)

        fun pillButton(value: String, fill: Int, textColor: Int, size: Float, click: () -> Unit) = Button(this).apply {
            text = value; textSize = size; isAllCaps = false; isSaveEnabled = false
            setTextColor(textColor); typeface = buttonFont
            letterSpacing = 0f
            maxLines = 2
            stateListAnimator = null; minHeight = 0; minimumHeight = 0
            setPadding(dp(12), 0, dp(12), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), pill(fill), null)
            setOnClickListener { if (!deferBrowserAction() && !busy) click() }
        }
        fun params(width: Int, height: Int, top: Int = 0) =
            LinearLayout.LayoutParams(width, height).apply { topMargin = dp(top) }

        val welcome = SakuraWelcomeView(this).apply {
            contentDescription = "Xin chào"
            minimumHeight = dp(280)
        }
        status = TextView(this).apply {
            textSize = 13f; setTextColor(muted); gravity = Gravity.CENTER; isSaveEnabled = false
            typeface = captionFont
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        google = pillButton(getString(R.string.welcome_google), ink, bg, 16f) { signInWithGoogle() }.apply {
            typeface = primaryFont
            this@WelcomeActivity.getDrawable(R.drawable.google_sign_in_icon)?.let {
                it.setBounds(0, 0, dp(20), dp(20))
                setCompoundDrawablesRelative(it, null, null, null)
                compoundDrawablePadding = dp(10)
            }
        }
        exit = pillButton(getString(R.string.welcome_skip), soft, ink, 14f) { continueToBrowser() }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            addView(welcome, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(status, params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12))
            addView(google, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), 8))
            addView(exit, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bg)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(column)
        }
        setContentView(scroll)
        // The view must be attached before querying the insets controller (MagicOS).
        scroll.post {
            if (scroll.isAttachedToWindow && !isFinishing && !isDestroyed) {
                scroll.windowInsetsController?.setSystemBarsAppearance(0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS)
            }
        }
        scroll.requestApplyInsets()
    }

    private fun signInWithGoogle() {
        busy = true
        google.isEnabled = false; exit.isEnabled = false
        status.text = ""
        lifecycleScope.launch {
            try {
                AuthManager.signIn(this@WelcomeActivity)
                continueToBrowser()
            } catch (e: CancellationException) { throw e }
            catch (e: SummitCloud.Failure) { status.text = SummitCloud.message(e) }
            catch (_: Exception) { status.text = getString(R.string.welcome_google_error) }
            finally {
                busy = false
                google.isEnabled = true; exit.isEnabled = true
            }
        }
    }

    private fun continueToBrowser() {
        if (!getSharedPreferences("edge", MODE_PRIVATE).edit().putBoolean(SEEN, true).commit()) {
            status.text = getString(R.string.welcome_setup_error)
            return
        }
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        finish()
    }

    companion object {
        // edge.xml is excluded from Android cloud backup and device transfer.
        // Keep the original preference so upgrades do not repeat onboarding.
        private const val SEEN = "recovery_setup_seen_v1"
        internal fun shouldOffer(context: Context): Boolean =
            !context.getSharedPreferences("edge", Context.MODE_PRIVATE).getBoolean(SEEN, false) &&
                Store.isUninitialized() && ProtectedRecords.isFreshInstall(context)
    }
}
