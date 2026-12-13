package com.example.webedge

import android.Manifest
import android.content.pm.PackageManager
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.example.webedge.SiteCapability.*

internal enum class CaptureDevice(val resource: String, val permission: String, val kind: SiteCapability) {
    VIDEO(PermissionRequest.RESOURCE_VIDEO_CAPTURE, Manifest.permission.CAMERA, CAMERA),
    AUDIO(PermissionRequest.RESOURCE_AUDIO_CAPTURE, Manifest.permission.RECORD_AUDIO, MICROPHONE);

    companion object {
        fun requested(resources: Array<String>) = entries.filter { it.resource in resources }

        fun granted(resources: Array<String>, approved: Set<CaptureDevice>, runtime: (String) -> Boolean) =
            requested(resources).filter { it in approved && runtime(it.permission) }.map { it.resource }.toTypedArray()
    }
}

class WebPermissionController(
    private val activity: ComponentActivity,
    store: Store,
    private val dialog: () -> GlassDialogController,
    private val isActivityDestroyed: () -> Boolean,
    private val isPopupShowing: () -> Boolean
) {
    private val vault = store.sitePermissions
    private class Decision(val origin: String, val privateSession: Boolean, var revision: Long)
    private class Media(val request: PermissionRequest, val decision: Decision) {
        val approved = mutableSetOf<CaptureDevice>()
    }
    private class Geo(val raw: String, val callback: GeolocationPermissions.Callback, val owner: Any, val decision: Decision)
    private var media: Media? = null
    private var geo: Geo? = null
    private var mediaRuntimePending = false
    private var geoRuntimePending = false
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

    private fun available() = !isActivityDestroyed() && gate?.isLockUiActive() != true && !isPopupShowing()

    // A reset or edit while the Android dialog is open invalidates outstanding normal decisions.
    private fun valid(d: Decision) = available() && (d.privateSession || d.revision == vault.revision)

    private fun remember(d: Decision, kind: SiteCapability, allowed: Boolean): Boolean {
        if (d.privateSession) return true
        if (!vault.update(d.origin, kind, if (allowed) PermissionState.ALLOW else PermissionState.DENY)) return false
        d.revision = vault.revision
        return true
    }

    fun requestMedia(request: PermissionRequest, isPrivate: Boolean = false) {
        val origin = SiteOrigin.parse(request.origin.toString())
        val devices = CaptureDevice.requested(request.resources)
        if (origin == null || devices.isEmpty() || media != null || mediaRuntimePending || !available()) {
            request.deny()
            return
        }
        val saved = vault.lookup(origin, isPrivate) ?: return request.deny()
        val pending = Media(request, Decision(origin, isPrivate, vault.revision))
        media = pending
        val ask = devices.filter {
            if (saved[it.kind] == PermissionState.ALLOW) pending.approved.add(it)
            saved[it.kind] == PermissionState.ASK
        }
        fun next(index: Int) {
            if (media !== pending) return
            if (!valid(pending.decision)) return denyMedia()
            val device = ask.getOrNull(index)
            if (device == null) {
                val missing = pending.approved.map { it.permission }.filterNot(::hasRuntimePermission)
                if (missing.isEmpty()) finishMedia() else {
                    mediaRuntimePending = true
                    try { mediaLauncher.launch(missing.toTypedArray()) }
                    catch (_: Exception) { mediaRuntimePending = false; denyMedia() }
                }
                return
            }
            fun answer(allow: Boolean, save: Boolean) {
                if (media !== pending) return
                if (!valid(pending.decision) || (save && !remember(pending.decision, device.kind, allow))) {
                    denyMedia()
                    return
                }
                if (allow) pending.approved.add(device)
                next(index + 1)
            }
            dialog().show(
                title = device.kind.label, permissionPrompt = true,
                message = "$origin muốn sử dụng ${device.kind.label.lowercase()}.",
                positive = if (isPrivate) "Cho phép lần này" else "Cho phép", negative = "Từ chối",
                neutral = if (isPrivate) null else "Chỉ lần này", onNeutral = { answer(true, false) }
            ) { allowed, _ -> answer(allowed, true) }
        }
        next(0)
    }

    private fun finishMedia() {
        val pending = media ?: return
        media = null
        val request = pending.request
        runCatching {
            val allowed = CaptureDevice.granted(request.resources, pending.approved, ::hasRuntimePermission)
            if (allowed.isEmpty() || !valid(pending.decision)) request.deny() else request.grant(allowed)
        }
    }

    private fun denyMedia() {
        val pending = media ?: return
        media = null
        runCatching { pending.request.deny() }
    }

    fun requestGeolocation(origin: String, callback: GeolocationPermissions.Callback, isPrivate: Boolean = false, owner: Any = callback) {
        val key = SiteOrigin.parse(origin)
        if (key == null || !available() || geo != null || geoRuntimePending) {
            callback.invoke(origin, false, false)
            return
        }
        val saved = vault.lookup(key, isPrivate)
        val pending = Geo(origin, callback, owner, Decision(key, isPrivate, vault.revision))
        geo = pending
        fun answer(allow: Boolean, save: Boolean) {
            if (geo !== pending) return
            if (!valid(pending.decision) || (save && !remember(pending.decision, LOCATION, allow)) || !allow) {
                finishGeo(false)
            } else if (hasLocation()) finishGeo(true)
            else {
                geoRuntimePending = true
                try {
                    geoLauncher.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
                } catch (_: Exception) { geoRuntimePending = false; finishGeo(false) }
            }
        }
        when (saved?.location) {
            PermissionState.ALLOW -> answer(true, false)
            PermissionState.ASK -> dialog().show(
                title = "Vị trí của bạn", permissionPrompt = true, message = "$key muốn truy cập vị trí của bạn.",
                positive = if (isPrivate) "Cho phép lần này" else "Cho phép", negative = "Từ chối",
                neutral = if (isPrivate) null else "Chỉ lần này", onNeutral = { answer(true, false) }
            ) { allowed, _ -> answer(allowed, true) }
            else -> finishGeo(false)
        }
    }

    private fun hasLocation() = hasRuntimePermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
        hasRuntimePermission(Manifest.permission.ACCESS_FINE_LOCATION)

    private fun finishGeo(allow: Boolean) {
        val pending = geo ?: return
        geo = null
        pending.callback.invoke(pending.raw, allow && valid(pending.decision) && hasLocation(), false)
    }

    private fun onMediaRuntimeResult() {
        if (!mediaRuntimePending) return
        mediaRuntimePending = false
        finishMedia()
    }

    private fun onGeoRuntimeResult() {
        if (!geoRuntimePending) return
        geoRuntimePending = false
        finishGeo(true)
    }

    fun cancelMedia(request: PermissionRequest) {
        if (media?.request === request) media = null
    }

    fun hideGeoPrompt(owner: Any) {
        if (geo?.owner === owner) geo = null
    }

    fun cancelAll() {
        denyMedia()
        finishGeo(false)
    }
}
