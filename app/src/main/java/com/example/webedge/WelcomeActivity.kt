package com.example.webedge

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.lifecycle.lifecycleScope
import eightbitlab.com.blurview.BlurTarget
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class WelcomeActivity : BiometricBrowserActivity() {
    private var busy = false
    private lateinit var status: TextView
    private lateinit var exit: FrameLayout
    private lateinit var google: FrameLayout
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
        val muted = 0xFFA6A29E.toInt()
        val density = resources.displayMetrics.density
        fun dp(value: Int) = (value * density).toInt()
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

        val blurTarget = BlurTarget(this).apply {
            setBackgroundColor(bg)
        }
        fun glassPillButton(
            value: String,
            size: Float,
            font: Typeface,
            primary: Boolean,
            iconRes: Int? = null,
            click: () -> Unit,
        ): FrameLayout {
            val pill = GlassSystem.createGlassPill(
                context = this,
                target = blurTarget,
                density = density,
                isNight = true,
                rimOnShell = true,
                liveAffine = true,
            ).apply {
                isSaveEnabled = false
                contentDescription = value
                setOnClickListener { if (!deferBrowserAction() && !busy) click() }
            }
            if (primary) {
                pill.addView(
                    View(this).apply {
                        setBackgroundColor(0x1EFFFFFF)
                        isClickable = false
                        isFocusable = false
                    },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                )
            }
            val label = TextView(this).apply {
                text = value
                textSize = size
                isAllCaps = false
                isSaveEnabled = false
                setTextColor(ink)
                typeface = font
                letterSpacing = 0f
                maxLines = 2
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(16), 0)
                iconRes?.let { resId ->
                    this@WelcomeActivity.getDrawable(resId)?.let {
                        it.setBounds(0, 0, dp(20), dp(20))
                        setCompoundDrawablesRelative(it, null, null, null)
                        compoundDrawablePadding = dp(10)
                    }
                }
            }
            pill.addView(label, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            AnimationSystem.press(pill, Constants.PRESS_SCALE_BTN)
            return pill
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
        google = glassPillButton(
            value = getString(R.string.welcome_google),
            size = 16f,
            font = primaryFont,
            primary = true,
            iconRes = R.drawable.google_sign_in_icon,
        ) { signInWithGoogle() }
        exit = glassPillButton(
            value = getString(R.string.welcome_skip),
            size = 14f,
            font = buttonFont,
            primary = false,
        ) { continueToBrowser() }

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(24), dp(8), dp(24), dp(24))
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            addView(welcome, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(status, params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12))
            addView(google, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), 8))
            addView(exit, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12))
        }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            clipChildren = false
            clipToPadding = false
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
            addView(column)
        }
        val root = FrameLayout(this).apply {
            addView(blurTarget, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(scroll, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(root)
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
        google.alpha = 0.55f; exit.alpha = 0.55f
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
                google.alpha = 1f; exit.alpha = 1f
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
