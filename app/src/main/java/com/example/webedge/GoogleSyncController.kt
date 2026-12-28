package com.example.webedge

import android.accounts.Account
import android.app.Activity
import androidx.activity.ComponentActivity
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Register before Activity STARTED; only interactive actions may open OAuth consent. */
internal class GoogleSyncController(
    private val activity: ComponentActivity,
    private val store: Store,
    private val account: GoogleAccountController,
    private val isPrivate: () -> Boolean,
    private val toast: (String) -> Unit
) {
    // Main-thread guard shared by the browser and overlay activities.
    private companion object {
        val registering = mutableSetOf<String>()
    }
    private val auth by lazy { Identity.getAuthorizationClient(activity) }
    var busy = false
        private set
    private var pending: GoogleAccountProfile? = null
    // Keep the downgrade guard across sign-out and journal removal.
    private val modes = activity.getSharedPreferences("drive_protection", Activity.MODE_PRIVATE)
    private fun modeKey(subject: String) = SyncData.hash(subject)
    fun protectedMode() = account.profile?.subject?.let { modes.contains(modeKey(it)) } == true
    fun passkeyState(): DrivePasskeyState {
        val binding = account.profile?.subject?.let(::modeKey) ?: return DrivePasskeyState.OFF
        return DrivePasskeyState.from(modes.getString(binding, null), modes.getString("enroll_$binding", null))
    }
    private var manual = false
    private var allowCreate = false
    private var usePicker = false
    private var onDone: (() -> Unit)? = null
    private fun onConsent(result: ActivityResult) {
        val profile = pending
        if (profile == null || result.resultCode != Activity.RESULT_OK) {
            finish("Đã hủy cấp quyền đồng bộ")
        } else {
            try { handle(profile, auth.getAuthorizationResultFromIntent(result.data)) }
            catch (_: Exception) { finish("Không lấy được quyền truy cập Google Drive") }
        }
    }
    private val gate = activity as? BiometricBrowserActivity
    private val consent = gate?.syncConsentLauncher
        ?: activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { onConsent(it) }
    init {
        gate?.syncConsentResult = ::onConsent
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                while (isActive) {
                    if (enabled() && !protectedMode() && !isPrivate()) start(false)
                    delay(90_000)
                }
            }
        }
    }
    fun enabled(): Boolean = account.profile?.subject?.let { store.syncAccount == it } == true
    fun start(interactive: Boolean, done: (() -> Unit)? = null, protect: Boolean = false, picker: Boolean = false) {
        if (picker && (!interactive || !protectedMode())) return
        if (busy || isPrivate() || activity.isDestroyed || activity.isFinishing) return
        val profile = account.profile ?: return
        val email = profile.email
        if (email.isNullOrBlank() || profile.subject.isNullOrBlank()) {
            if (interactive) toast("Vui lòng đăng xuất rồi đăng nhập lại để cấp quyền đồng bộ")
            return
        }
        if (!interactive && (!enabled() || protectedMode() || protect)) return
        if (store.syncAccount != null && !enabled()) {
            if (interactive) toast("Hãy tắt đồng bộ tài khoản cũ trước")
            return
        }
        if (protect && !protectedMode()) {
            // The user explicitly requested encrypted-only sync, even if OAuth is cancelled.
            modes.edit().putString(modeKey(profile.subject), "pending").apply()
        }
        if (!store.syncHealthy()) {
            if (!interactive) return
            if (ProtectedRecords.failed || !enabled()) {
                toast("Chưa xác minh được kho dữ liệu. Kiểm tra Bảo mật và giữ nguyên dữ liệu ứng dụng.")
                return
            }
            busy = true
            manual = true
            onDone = done
            activity.lifecycleScope.launch {
                val issue = try {
                    store.recheckSync(profile.subject) {
                        !activity.isFinishing && !activity.isDestroyed && !isPrivate() &&
                            account.profile == profile && BrowserLockPolicy.allowBrowserWindow(activity)
                    }
                } catch (e: CancellationException) {
                    finish(null)
                    throw e
                } catch (_: Exception) { JournalIssue.READ }
                if (issue != null) {
                    finish("${issue.label} [${issue.name}]. Chưa tải lên Drive.")
                    return@launch
                }
                // Re-enter all account, protection and OAuth checks with the original action.
                busy = false
                manual = false
                onDone = null
                start(true, done, protect, picker)
            }
            return
        }
        // Only the setup confirmation may register a key. Sync and recovery never do.
        allowCreate = interactive && protect && !picker
        usePicker = picker
        busy = true; manual = interactive; pending = profile; onDone = done
        try {
            val request = AuthorizationRequest.builder()
                .setAccount(Account(email, "com.google"))
                .setRequestedScopes(listOf(Scope("https://www.googleapis.com/auth/drive.appdata"), Scope("openid"),
                    Scope("https://www.googleapis.com/auth/userinfo.email")))
                .build()
            auth.authorize(request).addOnSuccessListener { result ->
                if (activity.isDestroyed || !busy || pending != profile) return@addOnSuccessListener
                try { handle(profile, result) }
                catch (_: Exception) { finish("Không mở được quyền truy cập Drive") }
            }.addOnFailureListener { finish("Không thể cấp quyền Google Drive") }
                .addOnCanceledListener { finish("Đã hủy cấp quyền đồng bộ") }
        } catch (_: Exception) { finish("Google Play services không khả dụng") }
    }
    private fun handle(profile: GoogleAccountProfile, result: AuthorizationResult) {
        if (!busy || account.profile != profile || isPrivate()) { finish(null); return }
        if (result.hasResolution()) {
            val intent = result.pendingIntent
            if (!manual || intent == null) { finish("Cần cấp lại quyền Drive trong Tài khoản Google"); return }
            consent.launch(IntentSenderRequest.Builder(intent.intentSender).build())
            return
        }
        val token = result.accessToken
        if (token.isNullOrBlank()) { finish("Google không trả access token"); return }
        val subject = checkNotNull(profile.subject)
        activity.lifecycleScope.launch {
            try {
                val client = DriveSyncClient(token)
                withContext(Dispatchers.IO) { client.verifyAccount(subject) }
                fun checkSession() {
                    check(account.profile == profile && !isPrivate() && store.syncHealthy())
                    check(!activity.isFinishing && !activity.isDestroyed)
                    if (manual) check(BrowserLockPolicy.allowBrowserWindow(activity))
                }
                checkSession()
                val binding = modeKey(subject)
                val mode = modes.getString(binding, null)
                val encrypted = mode != null
                check(!encrypted || manual)
                val pin = mode?.takeUnless { it == "pending" }?.let(DriveVault::parseHeader)
                val draftKey = "enroll_$binding"
                val draft = if (mode == "pending") modes.getString(draftKey, null)?.let(DriveVault::parseHeader) else null
                val snapshot = store.enableSync(subject)
                val passkey by lazy { DrivePasskey(activity) }
                val merged = withContext(Dispatchers.IO) {
                    var verified: DriveVault? = null
                    val resultData = DriveTransfer(client).synchronize(snapshot, subject, encrypted, pin,
                        register = { withContext(Dispatchers.Main) {
                            checkSession()
                            check(modes.getString(binding, null) == "pending")
                            val selected = enrollDriveKey(draft, usePicker, allowCreate,
                                choose = { passkey.chooseExisting(subject) },
                                create = {
                                    check(registering.add(binding))
                                    try {
                                        // Another window may have finished registration during the Drive read.
                                        modes.getString(draftKey, null)?.let(DriveVault::parseHeader)
                                            ?: passkey.register().also { created ->
                                                check(modes.getString(binding, null) == "pending")
                                                modes.edit().putString(draftKey, created.header).apply()
                                            }
                                    } finally {
                                        registering.remove(binding)
                                    }
                                })
                            checkSession()
                            selected
                        } },
                        unlock = { vault -> withContext(Dispatchers.Main) {
                            checkSession()
                            passkey.unlock(vault, subject, usePicker)
                        } },
                        beforeWrite = { vault ->
                            withContext(Dispatchers.Main) {
                                checkSession()
                                check(store.syncAccount == subject && modes.getString(binding, null) == mode)
                            }
                            verified = vault
                        })
                    if (encrypted && pin == null) {
                        check(modes.edit().putString(binding, checkNotNull(verified).header).remove(draftKey).commit())
                    }
                    resultData
                }
                checkSession()
                store.applySync(subject, merged)
                finish(if (encrypted) "Đã đồng bộ bằng Passkey" else "Đã đồng bộ lịch sử và dấu trang")
            } catch (e: CancellationException) { finish(null); throw e }
            catch (_: DriveSetupRequired) {
                finish("Chưa có bản mã hóa. Vào Quản lý Passkey để chọn khóa hoặc thiết lập lần đầu.")
            }
            catch (_: MissingDrivePrf) {
                finish("Trình quản lý Passkey chưa trả khóa PRF. Không tải dữ liệu lên.")
            }
            catch (_: PasskeyRequired) {
                if (!modes.contains(modeKey(subject))) modes.edit().putString(modeKey(subject), "pending").apply()
                finish("Drive có bản mã hóa. Hãy đồng bộ lại bằng Passkey.")
            }
            catch (_: WrongDrivePasskey) {
                finish("Chọn sai Passkey [WRONG_KEY]. Chưa tải lên Drive.")
            }
            catch (e: androidx.credentials.exceptions.CreateCredentialException) {
                finish("Chưa tạo được Passkey [CREATE/${DriveAssertion.error(e)}].")
            }
            catch (e: androidx.credentials.exceptions.GetCredentialException) {
                val stage = if (usePicker) "PICK" else "OPEN"
                finish("Chưa mở được Passkey [$stage/${DriveAssertion.error(e)}].")
            }
            catch (e: Exception) {
                // Only show a bounded status; never expose tokens, URLs or response bodies.
                val http = e.message?.takeIf { it.matches(Regex("Google API HTTP [0-9]{3}")) }
                finish(http ?: "Đồng bộ chưa hoàn tất. Dữ liệu cục bộ vẫn được giữ")
            }
        }
    }
    private fun finish(message: String?) {
        val notify = manual
        val done = onDone
        busy = false; pending = null; manual = false; usePicker = false; allowCreate = false; onDone = null
        if (!activity.isDestroyed && !activity.isFinishing) {
            if (notify && message != null) toast(message)
            done?.invoke()
        }
    }
}
