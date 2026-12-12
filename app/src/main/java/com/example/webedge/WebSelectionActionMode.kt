package com.example.webedge

import android.view.ActionMode
import android.view.View

/**
 * Observe the provider's public ActionMode calls. Android still owns the underlying mode,
 * its callbacks and the native menu items.
 */
internal class WebSelectionActionMode(
    private val native: ActionMode,
    private val onHide: (Long) -> Unit
) : ActionMode() {
    override fun hide(duration: Long) = onHide(duration)
    override fun setTitle(title: CharSequence?) = native.setTitle(title)
    override fun setTitle(resId: Int) = native.setTitle(resId)
    override fun setSubtitle(subtitle: CharSequence?) = native.setSubtitle(subtitle)
    override fun setSubtitle(resId: Int) = native.setSubtitle(resId)
    override fun setCustomView(view: View?) = native.setCustomView(view)
    override fun invalidate() = native.invalidate()
    override fun invalidateContentRect() = native.invalidateContentRect()
    override fun finish() = native.finish()
    override fun getMenu() = native.menu
    override fun getTitle() = native.title
    override fun getSubtitle() = native.subtitle
    override fun getCustomView() = native.customView
    override fun getMenuInflater() = native.menuInflater
    override fun setTag(tag: Any?) = native.setTag(tag)
    override fun getTag() = native.tag
    override fun setTitleOptionalHint(titleOptional: Boolean) = native.setTitleOptionalHint(titleOptional)
    override fun getTitleOptionalHint() = native.titleOptionalHint
    override fun isTitleOptional() = native.isTitleOptional
    override fun setType(type: Int) = native.setType(type)
    override fun getType() = native.type
    override fun onWindowFocusChanged(hasWindowFocus: Boolean) = native.onWindowFocusChanged(hasWindowFocus)
}
