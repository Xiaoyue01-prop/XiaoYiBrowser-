package com.example.webedge

import android.content.Context
import android.content.ContentResolver
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Private, explicit SAF workflow. No key or plaintext is saved in an Intent, Bundle or file. */
class RecoveryArchiveActivity : BiometricBrowserActivity() {
    private var pendingUri: Uri? = null
    private var busy = false
    private var pickerOpen = false
    private var restored = false
    private lateinit var status: TextView
    private lateinit var action: Button
    private lateinit var exit: Button
    private lateinit var keyInput: EditText
    private lateinit var google: Button
    private lateinit var restoreToggle: Button
    private val openDocument = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        acceptPickerResult(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Independently owned secure window; the existing app lock must not clear this flag.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        startProtectedBrowser { renderWelcome() }
    }

    override fun onPostResume() {
        super.onPostResume()
        setRecentsScreenshotEnabled(false)
        window.decorView.post { drainResult() }
    }

    override fun onBrowserUnlocked() = drainResult()

    private fun acceptPickerResult(uri: Uri?) {
        // Activity Result Registry can redeliver after process death. Ignore results outside a live import.
        if (!pickerOpen) return
        pickerOpen = false
        // SAF documents only; never read file:// or an arbitrary non-document URI.
        if (uri != null && (uri.scheme != ContentResolver.SCHEME_CONTENT ||
                !DocumentsContract.isDocumentUri(this, uri))) {
            if (::status.isInitialized) status.text = getString(R.string.recovery_picker_error)
            return
        }
        pendingUri = uri
        drainResult()
    }


    private fun setWelcomeButtons(enabled: Boolean) {
        if (!::google.isInitialized) return
        google.isEnabled = enabled
        restoreToggle.isEnabled = enabled
    }

    /** Màn hình đầu tiên: animation anh đào + 3 nút (Đăng nhập Google; Khôi phục bằng key, Bỏ qua). */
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
        val inputFont = nunito(500)
        val captionFont = nunito(400)

        fun pillButton(value: String, fill: Int, textColor: Int, size: Float, click: () -> Unit) = Button(this).apply {
            text = value; textSize = size; isAllCaps = false; isSaveEnabled = false
            setTextColor(textColor); typeface = buttonFont
            letterSpacing = 0f
            maxLines = 2
            stateListAnimator = null; minHeight = 0; minimumHeight = 0
            setPadding(dp(12), 0, dp(12), 0)
            background = RippleDrawable(ColorStateList.valueOf(0x33808080), pill(fill), null)
            setOnClickListener { if (!deferBrowserAction() && !busy && !pickerOpen && pendingUri == null) click() }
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
        keyInput = EditText(this).apply {
            hint = getString(R.string.recovery_key_hint)
            setHintTextColor(0xFF77736F.toInt()); setTextColor(ink); textSize = 15f
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true; isSaveEnabled = false
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            typeface = inputFont
            background = pill(GlassSystem.pageSheetButtonColor(android.graphics.Color.BLACK), 16)
            setPadding(dp(16), dp(12), dp(16), dp(12))
        }
        action = pillButton(getString(R.string.recovery_select_file), soft, ink, 14f) {
            if (keyInput.text.toString().trim().length != 43) { status.text = getString(R.string.recovery_invalid_key); return@pillButton }
            pickerOpen = true
            try { openDocument.launch(arrayOf("*/*")) }
            catch (_: Exception) { pickerOpen = false; status.text = getString(R.string.recovery_picker_error) }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            addView(TextView(context).apply {
                text = getString(R.string.recovery_restore_intro); textSize = 12.5f; setTextColor(muted)
                typeface = captionFont
            })
            addView(keyInput, params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12))
            addView(action, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(48), 12))
        }

        google = pillButton(getString(R.string.welcome_google), ink, bg, 16f) { signInWithGoogle() }.apply {
            typeface = primaryFont
            this@RecoveryArchiveActivity.getDrawable(R.drawable.google_sign_in_icon)?.let {
                it.setBounds(0, 0, dp(20), dp(20))
                setCompoundDrawablesRelative(it, null, null, null)
                compoundDrawablePadding = dp(10)
            }
        }
        var restoring = false
        var welcomeFocusRoot: View? = null
        fun hideRecoveryIme() {
            // Use the attached input's controller; do not query PhoneWindow before decor exists.
            keyInput.windowInsetsController?.hide(WindowInsets.Type.ime())
            welcomeFocusRoot?.requestFocus()
            keyInput.clearFocus()
        }
        val restoreBack = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                // Never bypass the biometric gate or an in-flight restore.
                if (deferBrowserAction() || busy || pickerOpen || pendingUri != null) return
                if (keyInput.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true) {
                    hideRecoveryIme()
                } else {
                    restoreToggle.performClick()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, restoreBack)
        restoreToggle = pillButton(getString(R.string.welcome_restore_key), soft, ink, 14f) {
            restoring = !restoring
            restoreBack.isEnabled = restoring
            if (!restoring) hideRecoveryIme()
            panel.visibility = if (restoring) View.VISIBLE else View.GONE
            welcome.visibility = if (restoring) View.GONE else View.VISIBLE
            restoreToggle.text = getString(if (restoring) R.string.welcome_back else R.string.welcome_restore_key)
            status.text = ""
            if (restoring) {
                keyInput.requestFocus()
                keyInput.post {
                    if (restoring && keyInput.isAttachedToWindow && keyInput.hasFocus() &&
                        !isFinishing && !isDestroyed && !deferBrowserAction()) {
                        keyInput.windowInsetsController?.show(WindowInsets.Type.ime())
                    }
                }
            }
        }
        exit = pillButton(getString(R.string.welcome_skip), soft, ink, 14f) { continueToBrowser() }

        // Hai nút nhỏ + khoảng trống giữa dài đúng bằng nút Google ở trên (cùng chiều ngang cột).
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(restoreToggle, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f))
            addView(exit, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply { marginStart = dp(12) })
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(24))
            isFocusableInTouchMode = true
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            addView(welcome, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(panel, params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(status, params(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, 12))
            addView(google, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(56), 8))
            addView(row, params(ViewGroup.LayoutParams.MATCH_PARENT, dp(52), 12))
        }
        welcomeFocusRoot = column
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(bg)
            setOnApplyWindowInsetsListener { view, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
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
        setWelcomeButtons(false); exit.isEnabled = false
        status.text = ""
        lifecycleScope.launch {
            try {
                AuthManager.signIn(this@RecoveryArchiveActivity)
                continueToBrowser()
            } catch (e: CancellationException) { throw e }
            catch (e: SummitCloud.Failure) { status.text = SummitCloud.message(e) }
            catch (_: Exception) { status.text = getString(R.string.welcome_google_error) }
            finally {
                busy = false
                setWelcomeButtons(true); exit.isEnabled = true
            }
        }
    }

    private fun drainResult() {
        if (!::status.isInitialized || busy || deferBrowserAction() || isFinishing || isDestroyed ||
            !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) return
        val uri = pendingUri ?: return
        pendingUri = null
        val key = keyInput.text.toString().trim()
        if (key.isBlank()) { status.text = getString(R.string.recovery_session_expired); return }
        busy = true
        action.isEnabled = false; exit.isEnabled = false; setWelcomeButtons(false)
        status.text = getString(R.string.recovery_restoring)
        lifecycleScope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val archive = checkNotNull(contentResolver.openInputStream(uri)).use(RecoveryArchive::readBounded)
                    val entries = RecoveryArchive.open(archive, key)
                    RecoverySnapshotValidation.validate(entries)
                    // No cache, sync or WebView restore may have started on the destination.
                    Store.restoreBeforeStore(applicationContext, entries)
                }
                restored = true
                keyInput.text.clear()
                status.text = getString(R.string.recovery_restore_success)
                exit.text = getString(R.string.recovery_open_browser)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                status.text = getString(R.string.recovery_restore_error)
            } finally {
                busy = false
                action.isEnabled = !restored
                exit.isEnabled = true
                setWelcomeButtons(true)
            }
        }
    }

    private fun continueToBrowser() {
        // Only an explicit skip or successful import dismisses the fresh-install offer.
        if (!getSharedPreferences("edge", MODE_PRIVATE).edit().putBoolean(SEEN, true).commit()) {
            status.text = getString(R.string.recovery_setup_error)
            return
        }
        startActivity(Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN))
        finish()
    }

    override fun onDestroy() {
        pendingUri = null
        if (::keyInput.isInitialized) keyInput.text.clear()
        super.onDestroy()
    }

    companion object {
        // edge.xml is excluded from Android cloud backup and device transfer.
        private const val SEEN = "recovery_setup_seen_v1"
        internal fun shouldOffer(context: Context): Boolean =
            !context.getSharedPreferences("edge", Context.MODE_PRIVATE).getBoolean(SEEN, false) &&
                Store.unusedForRecovery() && ProtectedRecords.canRestoreArchive(context)
    }
}
