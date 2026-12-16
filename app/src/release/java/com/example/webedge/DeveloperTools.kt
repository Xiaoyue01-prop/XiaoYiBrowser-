package com.example.webedge

import eightbitlab.com.blurview.BlurTarget

internal typealias AlignedBlurView = eightbitlab.com.blurview.BlurView

/** Developer-only UI and entry points; selected by the Gradle build variant. */
internal object DeveloperTools {
    const val ENABLED = false
    fun browserTarget(activity: MainActivity) = BlurTarget(activity)
    fun resetBlur(target: BlurTarget) = Unit
    fun showBlurLab(target: BlurTarget, close: () -> Unit) = Unit
}
