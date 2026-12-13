package com.example.webedge

import android.os.Build
import android.webkit.WebView
import java.util.Locale

/** Never use the editable Bluetooth/device nickname as a product name. */
internal object DeviceSecurityInfo {
    private fun clean(value: String?) = value?.trim()?.takeIf { it.isNotEmpty() && !it.equals("unknown", true) } ?: "Không rõ"
    fun osLabel(manufacturer: String, brand: String, display: String, android: String): String {
        val maker = "$manufacturer $brand".lowercase(Locale.ROOT)
        val candidates = when {
            "honor" in maker -> listOf("MagicOS")
            "samsung" in maker -> listOf("One UI")
            listOf("xiaomi", "redmi", "poco").any { it in maker } -> listOf("HyperOS", "MIUI")
            "oppo" in maker -> listOf("ColorOS")
            "vivo" in maker || "iqoo" in maker -> listOf("OriginOS", "Funtouch OS")
            else -> emptyList()
        }
        for (name in candidates) {
            val match = Regex("${Regex.escape(name)}\\s*[- ]?\\s*(\\d+(?:\\.\\d+){0,3})", RegexOption.IGNORE_CASE).find(display)
            if (match != null) return "$name ${match.groupValues[1]} (firmware)"
        }
        return "Android $android"
    }

    // Only fixed, read-only OEM properties. A vendor may omit these or restrict access.
    val marketingName: String by lazy {
        val names = listOf("ro.product.marketname", "ro.config.marketing_name", "ro.vendor.oplus.market.name")
        names.firstNotNullOfOrNull { name ->
            runCatching {
                val process = ProcessBuilder("/system/bin/getprop", name).start()
                try {
                    if (!process.waitFor(300, java.util.concurrent.TimeUnit.MILLISECONDS) || process.exitValue() != 0) null
                    else process.inputStream.bufferedReader().use { it.readLine() }?.trim()
                        ?.takeIf { it.isNotBlank() && !it.equals("unknown", true) && it.length <= 120 }
                } finally { process.destroy() }
            }.getOrNull()
        } ?: clean(Build.MODEL)
    }

    fun rows(): List<Pair<String, String>> {
        val android = clean(Build.VERSION.RELEASE)
        val webView = runCatching { WebView.getCurrentWebViewPackage() }.getOrNull()
        return listOf(
            "Thiết bị" to clean(Build.MODEL),
            "Phần mềm" to osLabel(Build.MANUFACTURER, Build.BRAND, Build.DISPLAY, android),
            "WebView" to clean(webView?.versionName)
        )
    }
}
