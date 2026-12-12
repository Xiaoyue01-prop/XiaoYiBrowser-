package com.example.webedge

internal object OpticalRenderConfig {
    /** Independent of backdrop optics. The content pass only runs while the contour is moving. */
    const val REFRACT_CONTENT = true
    /** A single switch to isolate outline/shader compatibility on a device. */
    const val SOFT_MORPH = true
}
