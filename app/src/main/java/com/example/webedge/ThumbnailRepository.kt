package com.example.webedge

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import java.io.ByteArrayOutputStream
import java.io.File

/** Owns preview decoding, encoding and cleanup; ThumbnailStorage owns authenticated bytes. */
internal class ThumbnailRepository(private val directory: File) {
    private val thumbnailStorage = ThumbnailStorage(directory)

    fun legacyCandidates(): List<Long> = runCatching { thumbnailStorage.ids() }.getOrDefault(emptyList())
    fun migrateLegacy(id: Long) = thumbnailStorage.migrateLegacy(id)

    fun exists(tabId: Long, version: Long): Boolean = thumbnailStorage.exists(tabId, version)

    /** Đọc thumbnail ở kích thước vừa đủ cho lưới tab để tránh nạp hàng chục ảnh lớn vào RAM. */
    fun load(tabId: Long, version: Long): Bitmap? = runCatching {
        val jpeg = thumbnailStorage.load(tabId, version) ?: return@runCatching null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        browserStartupTrace("Summit thumbnail decode bounds") {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        var sampleSize = 1
        while (bounds.outWidth / sampleSize > MAX_PREVIEW_WIDTH_PX ||
            bounds.outHeight / sampleSize > MAX_PREVIEW_HEIGHT_PX
        ) {
            sampleSize *= 2
        }
        val options = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.RGB_565
            inScaled = false
            inSampleSize = sampleSize
        }
        browserStartupTrace("Summit thumbnail decode pixels") {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        }
    }.getOrNull()

    /** Ghi thumbnail ra file riêng, dùng AtomicFile để tránh ảnh hỏng nếu app bị kill giữa lúc lưu. */
    fun save(tabId: Long, previousVersion: Long, version: Long, thumbnail: Bitmap?): Boolean {
        val bitmap = thumbnail?.takeUnless { it.isRecycled } ?: return false
        return try {
            val jpeg = ByteArrayOutputStream().use { output ->
                check(bitmap.compress(Bitmap.CompressFormat.JPEG, 82, output))
                output.toByteArray()
            }
            thumbnailStorage.prepareVersioned(tabId, previousVersion)
            thumbnailStorage.save(tabId, version, jpeg)
            true
        } catch (error: Exception) {
            Log.w(TAG, "Preview write failed (${error.javaClass.simpleName})")
            false
        }
    }

    fun prune(active: Map<Long, Long>) = thumbnailStorage.prune(active)

    private companion object {
        const val TAG = "ThumbnailRepository"
        const val MAX_PREVIEW_WIDTH_PX = 420
        const val MAX_PREVIEW_HEIGHT_PX = 900
    }
}
