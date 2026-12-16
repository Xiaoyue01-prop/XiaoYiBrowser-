package com.example.webedge

import eightbitlab.com.blurview.BlurTarget

internal typealias AlignedBlurView = eightbitlab.com.blurview.LabSampler

/** Developer-only UI and entry points; selected by the Gradle build variant. */
internal object DeveloperTools {
    const val ENABLED = true
    fun browserTarget(activity: MainActivity): BlurTarget = LabTarget(activity, activity::renderingTabId)
    fun resetBlur(target: BlurTarget) { (target as? LabTarget)?.resetSession() }
    fun showBlurLab(target: BlurTarget, close: () -> Unit) { (target as? LabTarget)?.lab?.show(close) }
}
