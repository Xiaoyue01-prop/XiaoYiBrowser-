package com.example.webedge

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat

class WebPermissionController(
    private val activity: ComponentActivity,
    private val store: Store,
    private val dialog: () -> GlassDialogController,
    private val isActivityDestroyed: () -> Boolean,
    private val isPopupShowing: () -> Boolean
) {
    private var pendingRequest: PermissionRequest? = null
    private var pendingResources: Array<String> = emptyArray()
    private var pendingMediaIsPrivate: Boolean = false
    private var pendingGeoOrigin: String? = null
    private var pendingGeoCallback: GeolocationPermissions.Callback? = null

    private var mediaRuntimePending = false
    private var geoRuntimePending = false
    private var geoOwner: Any? = null

    private val gate = activity as? BiometricBrowserActivity
    private val mediaLauncher = gate?.mediaPermissionLauncher
        ?: activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onMediaRuntimeResult() }
    private val geoLauncher = gate?.geoPermissionLauncher
        ?: activity.registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { onGeoRuntimeResult() }
    init {
        gate?.mediaPermissionResult = ::onMediaRuntimeResult
        gate?.geoPermissionResult = ::onGeoRuntimeResult
    }

    private fun hasRuntimePermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(activity, permission) == PackageManager.PERMISSION_GRANTED

    private fun originKey(origin: Uri): String =
        "${origin.scheme}://${origin.host}${if (origin.port != -1) ":${origin.port}" else ""}"

    fun requestMedia(request: PermissionRequest, isPrivate: Boolean = false) {
        if (isActivityDestroyed() || !WebOrigin.accepts(request.origin.toString())) { request.deny(); return }
        val supported = request.resources.filter {
            it == PermissionRequest.RESOURCE_VIDEO_CAPTURE || it == PermissionRequest.RESOURCE_AUDIO_CAPTURE
        }.toTypedArray()
        if (supported.isEmpty()) { request.deny(); return }

        if (pendingRequest != null || mediaRuntimePending) { request.deny(); return }
        pendingRequest = request
        pendingResources = supported
        pendingMediaIsPrivate = isPrivate
        if (isPopupShowing()) { denyPending(); return }

        val origin = originKey(request.origin)
        val savedPermission = if (pendingMediaIsPrivate) PermissionState.ASK else store.getMediaPermission(origin)
        when (savedPermission) {
            PermissionState.ALLOW -> ensureRuntimeAndGrantMedia()
            PermissionState.DENY  -> denyPending()
            PermissionState.ASK   -> askMedia(origin, request)
        }
    }

    private fun askMedia(origin: String, request: PermissionRequest) {
        val requestedLabels = buildList {
            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in pendingResources) add("camera")
            if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in pendingResources) add("micro")
        }.joinToString(" và ")

        dialog().show(
            title = "Quyền trang web",
            permissionPrompt = true,
            message = "$origin muốn sử dụng $requestedLabels. Chỉ cho phép nếu bạn tin tưởng trang này.",
            positive = "Cho phép", negative = "Từ chối",
            // Chỉ lần này: cấp cho yêu cầu hiện tại, không ghi vào Store nên trang vẫn ở trạng thái "Hỏi" trong Privacy Dashboard.
            neutral = "Chỉ lần này",
            onNeutral = { if (pendingRequest === request) ensureRuntimeAndGrantMedia() }
        ) { allowed, _ ->
            if (pendingRequest !== request) return@show
            if (!allowed) {
                if (!pendingMediaIsPrivate) store.setMediaPermission(origin, PermissionState.DENY)
                denyPending()
            } else {
                if (!pendingMediaIsPrivate) store.setMediaPermission(origin, PermissionState.ALLOW)
                ensureRuntimeAndGrantMedia()
            }
        }
    }

    private fun ensureRuntimeAndGrantMedia() {
        val missing = mutableListOf<String>()
        if (PermissionRequest.RESOURCE_VIDEO_CAPTURE in pendingResources && !hasRuntimePermission(Manifest.permission.CAMERA)) missing.add(Manifest.permission.CAMERA)
        if (PermissionRequest.RESOURCE_AUDIO_CAPTURE in pendingResources && !hasRuntimePermission(Manifest.permission.RECORD_AUDIO)) missing.add(Manifest.permission.RECORD_AUDIO)
        if (missing.isEmpty()) finishMediaRequest() else {
            mediaRuntimePending = true
            mediaLauncher.launch(missing.toTypedArray())
        }
    }

    private fun finishMediaRequest() {
        if (gate?.isLockUiActive() == true) { denyPending(); return }
        val request = pendingRequest ?: return
        val resources = pendingResources
        pendingRequest = null; pendingResources = emptyArray(); pendingMediaIsPrivate = false
        val allowed = resources.filter {
            when (it) {
                PermissionRequest.RESOURCE_VIDEO_CAPTURE -> hasRuntimePermission(Manifest.permission.CAMERA)
                PermissionRequest.RESOURCE_AUDIO_CAPTURE -> hasRuntimePermission(Manifest.permission.RECORD_AUDIO)
                else -> false
            }
        }.toTypedArray()
        runCatching { if (allowed.isEmpty()) request.deny() else request.grant(allowed) }
    }

    private fun denyPending() {
        val request = pendingRequest ?: return
        pendingRequest = null; pendingResources = emptyArray(); pendingMediaIsPrivate = false
        runCatching { request.deny() }
    }

    fun requestGeolocation(origin: String, callback: GeolocationPermissions.Callback, isPrivate: Boolean = false, owner: Any = callback) {
        if (isActivityDestroyed() || isPopupShowing() || !WebOrigin.accepts(origin)) { callback.invoke(origin, false, false); return }
        if (pendingGeoCallback != null || geoRuntimePending) { callback.invoke(origin, false, false); return }
        geoOwner = owner
        pendingGeoOrigin = origin; pendingGeoCallback = callback
        val savedPermission = if (isPrivate) PermissionState.ASK else store.getGeoPermission(origin)
        when (savedPermission) {
            PermissionState.ALLOW -> ensureRuntimeAndGrantGeo()
            PermissionState.DENY -> {
                pendingGeoOrigin = null; pendingGeoCallback = null; geoOwner = null
                callback.invoke(origin, false, false)
            }
            PermissionState.ASK -> {
                dialog().show(
                    title = "Vị trí của bạn",
                    permissionPrompt = true,
                    message = "$origin muốn truy cập vị trí của bạn.",
                    positive = "Cho phép", negative = "Từ chối",
                    neutral = "Chỉ lần này",
                    onNeutral = { if (pendingGeoCallback === callback) ensureRuntimeAndGrantGeo() }
                ) { allowed, _ ->
                    if (pendingGeoCallback !== callback) return@show
                    if (!isPrivate) {
                        store.setGeoPermission(origin, if (allowed) PermissionState.ALLOW else PermissionState.DENY)
                    }
                    if (allowed) {
                        ensureRuntimeAndGrantGeo()
                    } else {
                        pendingGeoOrigin = null; pendingGeoCallback = null; geoOwner = null
                        callback.invoke(origin, false, false)
                    }
                }
            }
        }
    }

    private fun ensureRuntimeAndGrantGeo() {
        val origin = pendingGeoOrigin ?: return
        val missing = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION).filterNot(::hasRuntimePermission)
        if (missing.isEmpty()) finishGeoRequest() else {
            geoRuntimePending = true
            geoLauncher.launch(missing.toTypedArray())
        }
    }

    private fun finishGeoRequest() {
        val origin = pendingGeoOrigin ?: return
        val callback = pendingGeoCallback
        pendingGeoOrigin = null; pendingGeoCallback = null; geoOwner = null
        val allowed = gate?.isLockUiActive() != true && (hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION) || hasRuntimePermission(Manifest.permission.ACCESS_COARSE_LOCATION))
        callback?.invoke(origin, allowed, false)
    }

    private fun onMediaRuntimeResult() {
        if (!mediaRuntimePending) return
        mediaRuntimePending = false
        finishMediaRequest()
    }

    private fun onGeoRuntimeResult() {
        if (!geoRuntimePending) return
        geoRuntimePending = false
        finishGeoRequest()
    }

    fun cancelMedia(request: PermissionRequest) {
        if (pendingRequest === request) {
            pendingRequest = null
            pendingResources = emptyArray()
            pendingMediaIsPrivate = false
        }
    }

    fun hideGeoPrompt(owner: Any) {
        if (geoOwner === owner) {
            // WebView withdrew the prompt. Ignore late dialog and platform results.
            pendingGeoOrigin = null
            pendingGeoCallback = null
            geoOwner = null
        }
    }

    fun cancelAll() {
        denyPending()
        pendingGeoCallback?.invoke(pendingGeoOrigin.orEmpty(), false, false)
        pendingGeoCallback = null; pendingGeoOrigin = null; geoOwner = null
    }
}
