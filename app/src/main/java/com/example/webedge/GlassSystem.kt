package com.example.webedge

import com.example.webedge.RenderingCounters.Event

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Shader
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.InsetDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.ScaleDrawable
import android.graphics.Rect
import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.Log
import android.view.Choreographer
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.ViewTreeObserver
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.webkit.WebView
import java.lang.ref.WeakReference
import eightbitlab.com.blurview.BlurTarget
import eightbitlab.com.blurview.BlurView
import kotlin.math.roundToInt

/**
 * Summit's real-glass renderer.
 *
 * BlurView needs a View and a BlurTarget, unlike the old Drawable-only helper.
 * Keep creation/configuration here so UI code does not need to know BlurView's API.
 * All glass surfaces share one adaptive material driven by the address pill's backdrop.
 * A BlurView samples the page in the same window. Dialog sheets tint the window backdrop directly.
 */
object GlassSystem {
    /** Optional moving physical bounds, without scaling the drawable or the backdrop. */
    internal interface MorphBoundsTarget {
        fun setMorphBounds(contour: LiquidGeometry.Contour)
        fun clearMorphBounds()
    }

    internal const val GLASS_BLUR_RADIUS_DP = 2f
    // Frosted tint for panels and for controls when refraction is unavailable.
    private const val LIGHT_GLASS_TINT = 0xAAF2F2F4.toInt()
    private const val DARK_GLASS_TINT = 0xA82A2A2C.toInt()

    // Value indicates whether the BlurView's direct parent owns its foreground.
    private val blurSurfaces = java.util.WeakHashMap<BlurView, Boolean>()
    private val orbBackdropTones = java.util.WeakHashMap<BlurView, Boolean>()
    private val extraGlassHosts = java.util.WeakHashMap<View, Unit>()
    private val animatedForegroundViews = java.util.WeakHashMap<View, Unit>()
    private val explicitGlassText = java.util.WeakHashMap<TextView, Boolean>()
    private val fallbackSurfaces = java.util.WeakHashMap<GradientDrawable, Unit>()
    private val rimSurfaces = java.util.WeakHashMap<GlassRimDrawable, Unit>()
    private val sheetControlSurfaces = java.util.WeakHashMap<LocalOpticalDrawable, Int?>()

    // Keep each native view's original palette so switching back to a light page restores it exactly.
    private data class ForegroundColorState(
        var original: ColorStateList?,
        var applied: ColorStateList? = null
    )
    private val textColorStates = java.util.WeakHashMap<TextView, ForegroundColorState>()
    private val hintColorStates = java.util.WeakHashMap<EditText, ForegroundColorState>()
    private val imageTintStates = java.util.WeakHashMap<ImageView, ForegroundColorState>()
    private val foregroundRoots = java.util.WeakHashMap<View, Unit>()
    private val fixedForegroundRoots = java.util.WeakHashMap<View, Unit>()
    private val opaqueToolbarTones = java.util.WeakHashMap<View, Boolean>()

    internal fun setOpaqueToolbarTone(host: View, dark: Boolean?) {
        if (dark == null) opaqueToolbarTones.remove(host) else opaqueToolbarTones[host] = dark
        applyForegroundContrast(host, pageBackgroundColor)
    }
    private val foregroundObservers = java.util.WeakHashMap<View, ViewTreeObserver.OnGlobalLayoutListener>()

    // App-level light/dark preference (Store.webDarkMode) used by MenuTabs and menu bottom sheets.
    var appDarkTheme: Boolean = false
        private set

    private val sheetToneOwners = ArrayList<Any>()
    private var sheetTone: Int? = null

    internal fun setAppDarkTheme(dark: Boolean) {
        appDarkTheme = dark
        if (sheetToneOwners.isNotEmpty()) {
            sheetTone = if (dark) Color.BLACK else Color.WHITE
            updateResolvedTone(animate = true)
        }
    }

    internal fun freezeSheetTone(owner: Any, dark: Boolean) {
        sheetToneOwners.removeAll { it === owner }
        sheetToneOwners.add(owner)
        sheetTone = if (dark) Color.BLACK else Color.WHITE
        updateResolvedTone(animate = false)
    }

    internal fun releaseSheetTone(owner: Any, animate: Boolean = true) {
        if (!sheetToneOwners.removeAll { it === owner }) return
        sheetTone = if (sheetToneOwners.isEmpty()) null else if (appDarkTheme) Color.BLACK else Color.WHITE
        updateResolvedTone(animate)
    }

    /** Smoothly updates a standalone glass pill's blur tint for live per-control backdrop sampling. */
    internal fun applyGlassPillTone(pill: FrameLayout, darkProgress: Float) {
        val p = darkProgress.coerceIn(0f, 1f)
        val overlay = GlassTonePalette.blend(LIGHT_GLASS_TINT, DARK_GLASS_TINT, p)
        (pill.getChildAt(0) as? LiquidGlassBlurView)?.apply {
            setMaterialTint(overlay, Color.TRANSPARENT)
            invalidate()
        }
    }

    // MenuTabs owns the visible native palette until its overlay detaches. Keep receiving
    // the underlying document/pill reports so the latest page tone is restored on exit.
    private var menuTabsToneOwner: Any? = null
    private var menuTabsTone: Int? = null

    internal fun freezeMenuTabsTone(owner: Any, dark: Boolean) {
        menuTabsToneOwner = owner
        menuTabsTone = if (dark) Color.BLACK else Color.WHITE
        updateResolvedTone(animate = false)
    }

    internal fun releaseMenuTabsTone(owner: Any, animate: Boolean = true) {
        if (menuTabsToneOwner !== owner) return
        menuTabsToneOwner = null
        menuTabsTone = null
        updateResolvedTone(animate)
    }

    private var pageBackgroundColor: Int? = null
    private var pillBackdropDark: Boolean? = null
    private var currentOverlayColor: Int = LIGHT_GLASS_TINT
    private var materialProgress = 0f
    private var materialTarget = 0f
    private var toneAnimator: ValueAnimator? = null
    private val pageToneObservers = java.util.WeakHashMap<View, (Int?) -> Unit>()

    /** Effective native palette, including Reader overrides and the latest confirmed pill tone. */
    fun currentPageBackground(): Int? = pageBackgroundColor

    /** Native tone is independent from Android/system dark mode and never modifies webpage CSS. */
    fun isDarkPage(color: Int? = pageBackgroundColor): Boolean =
        color != null && GlassTonePalette.brightness(color) < 0.42f

    internal fun isDarkPageCanvas(): Boolean = isDarkPage(toneOverride ?: requestedPageBackground)

    internal fun pillTraceState(): String {
        val backdrop = pillBackdropDark?.let { if (it) "dark" else "light" } ?: "none"
        val canvas = requestedPageBackground?.let { if (isDarkPage(it)) "dark" else "light" } ?: "none"
        val toneSource = when {
            toneOverride != null -> "override"
            pillBackdropDark != null -> "backdrop"
            requestedPageBackground != null -> "canvas"
            else -> "default"
        }
        return "backdrop=$backdrop canvas=$canvas effectiveDark=${isDarkPage()} " +
            "blendStep=${(materialProgress * 8).roundToInt()} toneSource=$toneSource"
    }

    /** Opaque surface for native sheets/windows. This is intentionally NOT a BlurView surface. */
    fun pageSurfaceColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.rgb(42, 42, 44) else Color.rgb(242, 242, 244)

    /** Palette helpers for opaque sheet chrome; all consumers use the same page-driven theme. */
    fun pageSheetGrabberColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.argb(118, 255, 255, 255) else Color.argb(82, 0, 0, 0)

    fun pageSheetButtonColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.rgb(69, 69, 71) else Color.rgb(229, 229, 232)

    /** Secondary pill button palette on glass dialogs/banners: graphite gray on light glass, crisp white on dark glass. */
    fun dialogSecondaryButtonColor(dark: Boolean): Int =
        if (dark) Color.WHITE else Color.rgb(69, 69, 71)

    fun dialogSecondaryButtonTextColor(dark: Boolean): Int =
        if (dark) Color.rgb(25, 26, 30) else Color.WHITE

    fun pageScrimColor(): Int = Color.BLACK

    fun tabAddButtonFillColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.argb(88, 58, 60, 68) else Color.argb(105, 255, 255, 255)

    fun tabAddButtonStrokeColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.argb(115, 220, 220, 230) else Color.argb(135, 125, 125, 136)

    fun pageCardColor(color: Int? = pageBackgroundColor): Int =
        // Opaque, neutral raised surface: independent of the blurred backdrop.
        if (isDarkPage(color)) Color.rgb(54, 54, 56) else Color.WHITE

    fun pagePrimaryText(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.WHITE else Color.rgb(18, 18, 20)

    fun pageSecondaryText(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.rgb(202, 204, 212) else Color.rgb(82, 82, 88)

    fun pageDividerColor(color: Int? = pageBackgroundColor): Int =
        if (isDarkPage(color)) Color.argb(58, 255, 255, 255) else Color.argb(35, 0, 0, 0)

    /** Observe page-tone changes while a native overlay is open; remove it when the overlay closes. */
    fun observePageTone(owner: View, observer: (Int?) -> Unit) {
        pageToneObservers[owner] = observer
        observer(pageBackgroundColor)
    }

    fun removePageToneObserver(owner: View) {
        pageToneObservers.remove(owner)
    }

    /** The page canvas supplies the initial palette while the pill has no usable sample. */
    fun setPageBackground(
        color: Int?,
        foregroundRoot: View? = null,
        animate: Boolean = true,
        resetPillSample: Boolean = false
    ) {
        requestedPageBackground = color
        if (resetPillSample) pillBackdropDark = null
        if (foregroundRoot != null) {
            foregroundRoots[foregroundRoot] = Unit
            observeForegroundChanges(foregroundRoot)
        }
        updateResolvedTone(animate)
    }

    internal fun setPillBackdropTone(dark: Boolean?, animate: Boolean = true) {
        if (pillBackdropDark == dark && animate) return
        pillBackdropDark = dark
        updateResolvedTone(animate)
    }

    private fun updateResolvedTone(animate: Boolean) {
        val tone = menuTabsTone ?: toneOverride ?: pillBackdropDark?.let { if (it) Color.BLACK else Color.WHITE }
            ?: requestedPageBackground
        val resolved = sheetTone ?: tone
        val pageToneChanged = pageBackgroundColor != resolved
        pageBackgroundColor = resolved
        if (pageToneChanged) {
            pageToneObservers.values.toList().forEach { observer ->
                runCatching { observer(resolved) }
            }
        }
        // Page logic/opaque chrome still receive the target immediately. Glass foreground
        // is discovered here (and on layout), not by walking the decor tree every frame.
        foregroundRoots.keys.toList().forEach { root -> applyForegroundContrast(root, resolved) }
        transitionMaterial(if (isDarkPage(resolved)) 1f else 0f, animate)
    }

    private fun transitionMaterial(target: Float, animate: Boolean) {
        if (animate && target == materialTarget && toneAnimator != null) return
        materialTarget = target
        toneAnimator?.let { old ->
            old.removeAllUpdateListeners()
            old.removeAllListeners()
            old.cancel()
        }
        toneAnimator = null
        if (!animate || !ValueAnimator.areAnimatorsEnabled() || materialProgress == target ||
            foregroundRoots.keys.none { it.isAttachedToWindow }) {
            applyMaterialFrame(target)
            return
        }
        // Reverse from the actual displayed material, never from the previous target.
        val animator = AnimationSystem.glassToneAnimator(materialProgress, target)
        toneAnimator = animator
        animator.addUpdateListener { applyMaterialFrame(it.animatedValue as Float) }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                if (toneAnimator !== animation) return
                toneAnimator = null
                applyMaterialFrame(materialTarget)
            }
        })
        animator.start()
    }

    private fun applyMaterialFrame(progress: Float) {
        val previous = materialProgress
        materialProgress = progress.coerceIn(0f, 1f)
        val overlay = GlassTonePalette.blend(LIGHT_GLASS_TINT, DARK_GLASS_TINT, materialProgress)
        if (currentOverlayColor != overlay) {
            currentOverlayColor = overlay
            blurSurfaces.keys.toList().forEach { surface ->
                applyBlurTint(surface)
                surface.invalidate()
            }
            fallbackSurfaces.keys.toList().forEach { drawable -> drawable.setColor(overlay) }
        }
        if (previous != materialProgress) {
            rimSurfaces.keys.toList().forEach { it.invalidateSelf() }
            sheetControlSurfaces.entries.toList().forEach { (surface, accent) ->
                surface.setColors(sheetControlColors(accent))
            }
            val foreground = GlassTonePalette.foregroundProgress(materialProgress)
            if (foreground != GlassTonePalette.foregroundProgress(previous)) {
                animatedForegroundViews.keys.toList().forEach { view ->
                    if (view.isAttachedToWindow) updateForegroundView(view, foreground)
                }
            }
        }
    }

    /** Suggestions are siblings of their blur layer rather than its children. */
    fun bindGlassForegroundHost(root: View) {
        extraGlassHosts[root] = Unit
    }

    /** Explicit page palette for glass labels that may be created while already on a dark page. */
    fun setGlassTextPalette(view: TextView, secondary: Boolean = false) {
        explicitGlassText[view] = secondary
        val progress = GlassTonePalette.foregroundProgress(materialProgress)
        updateTextColor(view, progress)
        animatedForegroundViews[view] = Unit
    }

    /** Do not leave a material animator or a decor observer behind on Activity destruction. */
    fun unbindForegroundRoot(root: View) {
        foregroundRoots.remove(root)
        foregroundObservers.remove(root)?.let { listener ->
            if (root.viewTreeObserver.isAlive) root.viewTreeObserver.removeOnGlobalLayoutListener(listener)
        }
        if (foregroundRoots.keys.none { it.isAttachedToWindow }) {
            transitionMaterial(materialTarget, animate = false)
        }
    }

    // Màu nền trang web mới nhất mà trang báo lên, giữ lại để khôi phục khi hết ghi đè tông.
    private var requestedPageBackground: Int? = null
    private var toneOverride: Int? = null

    /**
     * Ghi đè tạm tông kính/chữ của cả app bằng một màu nền (Reader dùng màu giấy đọc: sáng, sepia, tối).
     * Truyền null để trả về tông của trang web đang xem.
     */
    fun overrideTone(color: Int?) {
        if (toneOverride == color) return
        toneOverride = color
        updateResolvedTone(animate = true)
    }

    /** Register another native window/root (for example a bottom sheet Dialog) with the same page tone. */
    fun bindForegroundRoot(root: View) {
        foregroundRoots[root] = Unit
        observeForegroundChanges(root)
        applyForegroundContrast(root, pageBackgroundColor)
    }

    /**
     * New sheets and menu rows are often created after the webpage reports its background.
     * A single native layout observer catches those additions before they are drawn, without polling.
     */
    private fun observeForegroundChanges(root: View) {
        if (foregroundObservers.containsKey(root)) return
        val rootRef = WeakReference(root)
        val listener = object : ViewTreeObserver.OnGlobalLayoutListener {
            override fun onGlobalLayout() {
                val currentRoot = rootRef.get() ?: return
                applyForegroundContrast(currentRoot, pageBackgroundColor)
            }
        }
        foregroundObservers[root] = listener
        root.viewTreeObserver.addOnGlobalLayoutListener(listener)
    }

    /** Register a self-contained, fixed-palette surface before attaching it to a decor root. */
    internal fun preserveForegroundPalette(root: View) {
        fixedForegroundRoots[root] = Unit
    }

    /** Recolors neutral app foregrounds. Solid sheets retain their immediate target palette. */
    fun applyForegroundContrast(root: View, pageColor: Int?) {
        val immediate = if (isDarkPage(pageColor)) 1f else 0f
        val animated = GlassTonePalette.foregroundProgress(materialProgress)

        fun visit(view: View, inheritedGlass: Boolean, inheritedOpaqueTone: Boolean?) {
            // Fixed-palette overlays own their contrast, independent of the webpage.
            if (view is WebView || fixedForegroundRoots.containsKey(view)) return
            val fallback = (view.background as? GradientDrawable)?.let { fallbackSurfaces.containsKey(it) } == true
            val inGlass = inheritedGlass || extraGlassHosts.containsKey(view) || fallback || ownsGlassForeground(view)
            val opaqueTone = opaqueToolbarTones[view] ?: inheritedOpaqueTone
            if (view is TextView || view is ImageView) {
                val followsGlass = opaqueTone == null && (inGlass || (view is TextView && explicitGlassText.containsKey(view)))
                if (followsGlass) animatedForegroundViews[view] = Unit
                else animatedForegroundViews.remove(view)
                val progress = when (opaqueTone) {
                    true -> 1f
                    false -> 0f
                    null -> if (followsGlass) animated else immediate
                }
                updateForegroundView(view, progress)
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    val child = view.getChildAt(index) ?: continue
                    visit(child, inGlass, opaqueTone)
                }
            }
        }
        visit(root, false, null)
    }

    private fun ownsGlassForeground(view: View): Boolean {
        if (view !is ViewGroup) return false
        for (index in 0 until view.childCount) {
            val child = view.getChildAt(index)
            if (child is BlurView && blurSurfaces[child] == true) return true
        }
        return false
    }

    private fun adaptiveColor(original: ColorStateList, dark: Int, progress: Float): ColorStateList =
        if (progress <= 0f) original
        else ColorStateList.valueOf(GlassTonePalette.blend(original.defaultColor, dark, progress))

    private fun updateTextColor(view: TextView, progress: Float) {
        val current = view.textColors
        val state = textColorStates[view] ?: ForegroundColorState(current).also { textColorStates[view] = it }
        val role = explicitGlassText[view]
        val desired = if (role != null) {
            val light = if (role) pageSecondaryText(Color.WHITE) else pagePrimaryText(Color.WHITE)
            val dark = if (role) pageSecondaryText(Color.BLACK) else pagePrimaryText(Color.BLACK)
            ColorStateList.valueOf(GlassTonePalette.blend(light, dark, progress))
        } else {
            if (state.applied != null && current != state.applied) {
                state.original = current
                state.applied = null
            }
            val original = state.original ?: current
            if (isNeutralDark(original.defaultColor)) adaptiveColor(original, Color.WHITE, progress) else original
        }
        if (current != desired) view.setTextColor(desired)
        state.applied = desired
    }

    private fun updateHintColor(view: EditText, progress: Float) {
        val current = view.hintTextColors
        val state = hintColorStates[view] ?: ForegroundColorState(current).also { hintColorStates[view] = it }
        if (state.applied != null && current != state.applied) {
            state.original = current
            state.applied = null
        }
        val original = state.original ?: current
        val isMutedNeutral = isNeutralDark(original.defaultColor) ||
            (isNeutral(original.defaultColor) && GlassTonePalette.brightness(original.defaultColor) < 0.72f)
        val desired = if (isMutedNeutral) adaptiveColor(original, Color.rgb(190, 194, 202), progress) else original
        if (current != desired) view.setHintTextColor(desired)
        state.applied = desired
    }

    private fun updateImageTint(view: ImageView, progress: Float) {
        val current = view.imageTintList
        val state = imageTintStates[view] ?: ForegroundColorState(current ?: return).also { imageTintStates[view] = it }
        if (state.applied != null && current != state.applied) {
            state.original = current
            state.applied = null
        }
        val original = state.original ?: return
        val desired = if (isNeutralDark(original.defaultColor)) adaptiveColor(original, Color.WHITE, progress) else original
        if (current != desired) view.imageTintList = desired
        state.applied = desired
    }

    private fun updateForegroundView(view: View, progress: Float) {
        if (view is TextView) {
            updateTextColor(view, progress)
            if (view is EditText) updateHintColor(view, progress)
            view.compoundDrawablesRelative.forEach { applyIconDrawable(it, progress) }
            view.compoundDrawables.forEach { applyIconDrawable(it, progress) }
        }
        if (view is ImageView) {
            applyIconDrawable(view.drawable, progress)
            updateImageTint(view, progress)
        }
    }

    private fun applyIconDrawable(drawable: Drawable?, progress: Float) {
        when (drawable) {
            is AdaptiveForegroundDrawable -> drawable.setAdaptiveForegroundColor(
                if (isNeutralDark(drawable.adaptiveBaseColor)) {
                    GlassTonePalette.blend(drawable.adaptiveBaseColor, Color.WHITE, progress)
                } else drawable.adaptiveBaseColor
            )
            is LayerDrawable -> for (index in 0 until drawable.numberOfLayers) {
                applyIconDrawable(drawable.getDrawable(index), progress)
            }
            is InsetDrawable -> applyIconDrawable(drawable.drawable, progress)
            is ScaleDrawable -> applyIconDrawable(drawable.drawable, progress)
        }
    }

    private fun isNeutral(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return maxOf(r, g, b) - minOf(r, g, b) <= 64
    }

    private fun isNeutralDark(color: Int): Boolean =
        isNeutral(color) && GlassTonePalette.brightness(color) < 0.48f

    private fun registerFallbackSurface(drawable: GradientDrawable): GradientDrawable {
        drawable.setColor(currentOverlayColor)
        fallbackSurfaces[drawable] = Unit
        return drawable
    }

    internal fun setOrbBackdropTone(view: BlurView, dark: Boolean?) {
        if (dark == null) orbBackdropTones.remove(view) else orbBackdropTones[view] = dark
        applyBlurTint(view)
    }

    private fun applyBlurTint(view: BlurView) {
        val orbTone = orbBackdropTones[view]
        val overlay = when (orbTone) {
            true -> DARK_GLASS_TINT
            false -> LIGHT_GLASS_TINT
            null -> currentOverlayColor
        }
        val progress = when (orbTone) {
            true -> 1f
            false -> 0f
            null -> materialProgress
        }
        if (view is LiquidGlassBlurView) view.setMaterialTint(
            overlay, GlassTonePalette.blend(0x00606060, 0x00DCDCDC, progress)
        )
        else view.setOverlayColor(overlay)
    }

    private fun registerBlurSurface(view: BlurView, ownsForeground: Boolean = true): BlurView {
        applyBlurTint(view)
        blurSurfaces[view] = ownsForeground
        return view
    }

    private fun registerRimSurface(drawable: GlassRimDrawable): GlassRimDrawable =
        drawable.also { rimSurfaces[it] = Unit }

    private const val RIM_STROKE_DP = 0.65f

    /**
     * Bán kính từng bề mặt kính. Nút và thanh (địa chỉ, tìm kiếm, nút tròn, nút chữ) dùng [PILL_RADIUS_DP]:
     * bo tròn hết cỡ nên luôn là viên thuốc/tròn dù kích thước đổi. Thẻ (menu, toast, gợi ý) giữ góc bo vừa phải.
     */
    enum class Preset(val radiusDp: Int) {
        ADDRESS_BAR(PILL_RADIUS_DP),
        TOOLBAR_BUTTON(PILL_RADIUS_DP),
        TOAST(22),
        SUGGESTIONS(22),
        FIND_BAR(PILL_RADIUS_DP),
        MENU_CARD(26),
        ORB_BUTTON(PILL_RADIUS_DP),
        ORB_SUB_BUTTON(PILL_RADIUS_DP),
        TABS_BUTTON(PILL_RADIUS_DP)
    }

    /** Rounded clipping shape. The child BlurView supplies the tint once. */
    fun create(preset: Preset, density: Float, isNight: Boolean): GradientDrawable =
        create(preset.radiusDp, density, isNight)

    fun create(radiusDp: Int, density: Float, isNight: Boolean): GradientDrawable =
        roundedDrawable(radiusDp.coerceAtLeast(0) * density, Color.TRANSPARENT)

    /** Local controls use the same AGSL lens without capturing their own sheet content. */
    fun sheetControlBackground(density: Float, radiusDp: Int = PILL_RADIUS_DP, accentFill: Int? = null): Drawable {
        val surface = LocalOpticalDrawable(density, radiusDp * density, sheetControlColors(accentFill))
        sheetControlSurfaces[surface] = accentFill
        return LayerDrawable(arrayOf(surface, createBorder(radiusDp, density, isDarkPage())))
    }

    /** Explicit palette for Reader paper themes and stateful primary actions. */
    fun localControlBackground(density: Float, radiusDp: Int, color: Int): Drawable =
        localControlBackground(density, radiusDp, ColorStateList.valueOf(color))

    fun localControlBackground(density: Float, radiusDp: Int, colors: ColorStateList): Drawable {
        val color = colors.defaultColor
        return LayerDrawable(arrayOf(
            LocalOpticalDrawable(density, radiusDp * density, intArrayOf(color, color, color), colors),
            createBorder(radiusDp, density, isDarkPage())
        ))
    }

    private fun sheetControlColors(accentFill: Int?): IntArray {
        if (accentFill != null) return intArrayOf(
            GlassTonePalette.blend(accentFill, Color.WHITE, .16f), accentFill,
            GlassTonePalette.blend(accentFill, Color.BLACK, .12f)
        )
        // Translucent neutral material keeps the underlying sheet visible.
        val fill = sheetControlFill()
        val translucent = (fill and 0x00ffffff) or 0xB8000000.toInt()
        return intArrayOf(translucent, translucent, translucent)
    }

    internal fun sheetControlFill(): Int = GlassTonePalette.blend(
        Color.rgb(229, 229, 232), Color.rgb(69, 69, 71), materialProgress
    )

    /** Dialog sheets see the Activity through their translucent window. */
    fun createSheetTint(): GradientDrawable = registerFallbackSurface(GradientDrawable())

    /** Real blurred material for compact editable fields. */
    fun createInputBlurView(context: Context, target: BlurTarget, density: Float): BlurView {
        val view = LiquidGlassBlurView(context, density, 12f * density).apply {
            background = roundedDrawable(12f * density, Color.TRANSPARENT)
            foreground = registerRimSurface(GlassRimDrawable(12f * density, density))
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            setupWith(target).setBlurRadius(GLASS_BLUR_RADIUS_DP * density)
        }
        return registerBlurSurface(view)
    }

    /** Viền mảnh vẽ trên bề mặt kính. */
    fun createBorder(radiusDp: Int, density: Float, isNight: Boolean): Drawable =
        registerRimSurface(GlassRimDrawable(radiusDp * density, density))


    /**
     * Shared glass banner surface for transient notices and download confirmation.
     * Keeps the material, blur layer, rounded clipping and rim identical across both UI flows.
     */
    fun createBannerCard(
        context: Context,
        target: BlurTarget,
        density: Float,
        isNight: Boolean
    ): FrameLayout {
        val preset = Preset.TOAST
        return FrameLayout(context).apply {
            background = create(preset, density, isNight)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            clipChildren = true
            clipToPadding = true
            foreground = createBorder(preset.radiusDp, density, isNight)
            elevation = 18f * density

            addView(
                createBlurView(
                    context,
                    target,
                    preset,
                    density,
                    isNight,
                    rim = false
                ).apply {
                    isClickable = false
                    isFocusable = false
                },
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
        }
    }

    /** Viền kính trung tính đi theo góc bo của bề mặt trong lúc chuyển động. */
    internal fun glassRimColor(): Int = GlassTonePalette.blend(0x21000000, 0x16FFFFFF, materialProgress)

    private const val RIM_HIGHLIGHT_ALPHA = 108

    private class GlassRimDrawable(private val radiusPx: Float, density: Float) : Drawable(), MorphBoundsTarget {
        private var morphRadius: Float? = null
        private var drawableAlpha = 255
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = RIM_STROKE_DP * density
        }
        private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = RIM_STROKE_DP * density
        }
        // Reuse the same white gradient through tone and bounds animations.
        private val highlight = LinearGradient(
            -1f, -1f, 1f, 1f,
            intArrayOf(Color.WHITE, 0x00FFFFFF, 0x00FFFFFF, 0xCCFFFFFF.toInt()),
            floatArrayOf(0f, 0.34f, 0.66f, 1f), Shader.TileMode.CLAMP
        ).also { highlightPaint.shader = it }
        private val highlightMatrix = Matrix()
        private val highlightBounds = RectF()

        private fun updateHighlightShader(r: RectF) {
            if (highlightBounds == r) return
            highlightBounds.set(r)
            val k = (r.width() + r.height()) / 4f
            highlightMatrix.setScale(k, k)
            highlightMatrix.postTranslate(r.centerX(), r.centerY())
            highlight.setLocalMatrix(highlightMatrix)
        }

        private val rect = RectF()
        private val movingBounds = RectF()
        private var moving = false
        private var contour: LiquidGeometry.Contour? = null
        private val movingPath = Path()

        override fun setMorphBounds(contour: LiquidGeometry.Contour) {
            this.contour = contour
            movingBounds.set(contour.left, contour.top, contour.right, contour.bottom)
            morphRadius = contour.radius
            moving = true
            invalidateSelf()
        }

        override fun clearMorphBounds() {
            if (!moving) return
            moving = false
            morphRadius = null
            contour = null
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.width() <= 0 || b.height() <= 0) return
            val rim = glassRimColor()
            paint.color = rim
            paint.alpha = (drawableAlpha * Color.alpha(rim) + 127) / 255
            highlightPaint.alpha = (drawableAlpha * RIM_HIGHLIGHT_ALPHA * (1f - .55f * materialProgress) / 255f).roundToInt()
            val inset = paint.strokeWidth / 2f
            val c = contour
            if (moving && c != null && c.isWarped) {
                LiquidContourPath.build(movingPath, c, inset)
                updateHighlightShader(movingBounds)
                canvas.drawPath(movingPath, paint)
                canvas.drawPath(movingPath, highlightPaint)
                return
            }
            if (moving) rect.set(movingBounds) else rect.set(b)
            updateHighlightShader(rect)
            val halfW = rect.width() / 2f
            val halfH = rect.height() / 2f
            rect.inset(inset, inset)
            val rx = ((morphRadius ?: effectiveRadius()).coerceIn(0f, halfW) - inset).coerceAtLeast(0f)
            val ry = ((morphRadius ?: effectiveRadius()).coerceIn(0f, halfH) - inset).coerceAtLeast(0f)
            canvas.drawRoundRect(rect, rx, ry, paint)
            canvas.drawRoundRect(rect, rx, ry, highlightPaint)
        }

        /** Bán kính không vượt quá nửa cạnh ngắn: [PILL_RADIUS_DP] cho ra viên thuốc đúng hình. */
        private fun effectiveRadius(): Float =
            minOf(radiusPx, minOf(bounds.width(), bounds.height()) / 2f)

        override fun getOutline(outline: Outline) {
            outline.setRoundRect(bounds, effectiveRadius())
        }

        override fun setAlpha(alpha: Int) {
            drawableAlpha = alpha
            invalidateSelf()
        }

        override fun getAlpha(): Int = drawableAlpha

        override fun setColorFilter(colorFilter: ColorFilter?) {
            paint.colorFilter = colorFilter
            invalidateSelf()
        }

        @Suppress("OVERRIDE_DEPRECATION")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }

    // ---------------- Mờ dần ở mép (kiểu Safari) ----------------

    private const val EDGE_BLUR_AGSL = """
uniform shader content;
uniform float2 viewSize;
uniform float topH;
uniform float bottomH;
uniform float maxR;
uniform float veil;
uniform float fade;

half4 main(float2 coord) {
    float t = 0.0;
    if (coord.y < topH) {
        t = 1.0 - coord.y / max(topH, 1.0);
    } else if (coord.y > viewSize.y - bottomH) {
        t = (coord.y - (viewSize.y - bottomH)) / max(bottomH, 1.0);
    }
    t = clamp(t, 0.0, 1.0);
    t = t * t * (3.0 - 2.0 * t);
    float4 base = float4(content.eval(coord));
    if (t < 0.01) return half4(base);
    float r = maxR * t;
    float4 sum = base;
    for (int i = 1; i < 16; i++) {
        float fi = float(i);
        float a = fi * 2.39996323;
        float rad = r * sqrt(fi / 16.0);
        sum += float4(content.eval(coord + float2(cos(a), sin(a)) * rad));
    }
    float4 blurred = sum / 16.0;
    float v = veil * t;
    float4 outc = blurred * (1.0 - v) + float4(v, v, v, v);
    outc = outc * (1.0 - fade * t);
    return half4(outc);
}
"""

    /**
     * Làm mờ dần nội dung của [target] ở mép trên ([topPx]) và mép dưới ([bottomPx]): càng sát mép càng mờ.
     * [fade] làm nội dung nhạt dần ở sát mép (0 = không, 1 = biến mất hẳn); [veil] phủ trắng nhẹ.
     * [target] phải đã có kích thước; hiệu ứng lỗi thì bỏ qua, không làm hỏng giao diện.
     */
    fun applyEdgeBlur(
        target: View,
        topPx: Int,
        bottomPx: Int,
        maxRadiusPx: Float,
        veil: Float = 0f,
        fade: Float = 0f
    ) {
        if (target.width <= 0 || target.height <= 0) return
        runCatching {
            val shader = RuntimeShader(EDGE_BLUR_AGSL)
            shader.setFloatUniform("viewSize", target.width.toFloat(), target.height.toFloat())
            shader.setFloatUniform("topH", topPx.toFloat())
            shader.setFloatUniform("bottomH", bottomPx.toFloat())
            shader.setFloatUniform("maxR", maxRadiusPx)
            shader.setFloatUniform("veil", veil)
            shader.setFloatUniform("fade", fade)
            target.setRenderEffect(RenderEffect.createRuntimeShaderEffect(shader, "content"))
        }
    }

    /**
     * Như [applyEdgeBlur] nhưng tự áp lại mỗi khi [target] đổi kích thước, và cắt nội dung đúng trong khung
     * của View để các mục cuộn không tràn ra đè lên tiêu đề hay nút bên ngoài.
     */
    fun installEdgeBlur(
        target: View,
        topPx: Int,
        bottomPx: Int,
        maxRadiusPx: Float,
        veil: Float = 0f,
        fade: Float = 0f
    ) {
        var lastKey = ""
        target.addOnLayoutChangeListener { v, left, top, right, bottom, _, _, _, _ ->
            val w = right - left
            val h = bottom - top
            if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
            v.clipBounds = Rect(0, 0, w, h)
            val key = w.toString() + "x" + h
            if (key == lastKey) return@addOnLayoutChangeListener
            lastKey = key
            applyEdgeBlur(v, topPx, bottomPx, maxRadiusPx, veil, fade)
        }
    }

    // Lightweight Edge-style colour gradient. No RenderEffect on scrolling content.
    const val TOP_FADE_EXTRA_DP = 16

    fun topFadeGradient(night: Boolean, surfaceColor: Int? = null): GradientDrawable {
        val start = Theme.fadeStart(night)
        val end = Theme.fadeEnd(night)
        val rgb = surfaceColor?.and(0x00ffffff)
        return GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            if (rgb == null) intArrayOf(start, end) else intArrayOf(
                rgb or (start and 0xff000000.toInt()), rgb or (end and 0xff000000.toInt())
            )
        )
    }

    /** Decorative overlay only; the header and its buttons are drawn above it. */
    fun createTopFade(context: Context, night: Boolean, surfaceColor: Int? = null): View =
        View(context).apply {
            background = topFadeGradient(night, surfaceColor)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }

    // Legacy compact menu list effect, not used by bottom sheets or MenuTabs.
    fun applyMenuHeaderBlur(target: View, headerPx: Int, bottomPx: Int, density: Float, night: Boolean) {
        applyEdgeBlur(target, headerPx + (24 * density).toInt(), bottomPx,
            14 * density, if (night) 0f else 0.30f, 0f)
    }

    /**
     * Nút chữ nằm trên một viên kính mờ riêng (bo tròn theo [preset]).
     * Người gọi tự gắn sự kiện bấm và hiệu ứng nhấn.
     */
    fun createGlassButton(
        context: Context,
        target: BlurTarget,
        text: String,
        textColor: Int,
        density: Float,
        isNight: Boolean,
        preset: Preset = Preset.TABS_BUTTON,
        liveAffine: Boolean = false
    ): FrameLayout {
        val button = FrameLayout(context).apply {
            background = create(preset, density, isNight)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
        }
        val glass = createBlurView(context, target, preset, density, false, liveAffine = liveAffine).apply {
            isClickable = false
            isFocusable = false
        }
        button.addView(glass, FrameLayout.LayoutParams(-1, -1))
        val label = TextView(context).apply {
            this.text = text
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(textColor)
            gravity = Gravity.CENTER
            val pad = (22 * density).toInt()
            setPadding(pad, 0, pad, 0)
        }
        button.addView(
            label,
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER)
        )
        return button
    }

    // Window and View lifetime remain separate. Values hold only plain owner tokens and rates.
    private val blurRefreshVotes = java.util.WeakHashMap<android.view.Window, BlurRefreshVotes>()

    // Framework class metadata is process-scoped. Cache both success and absence.
    private val blurSyncMinRateField by lazy {
        if (DeveloperTools.ENABLED) RenderingCounters.add(Event.BLUR_FIELD_LOOKUP)
        runCatching {
            android.view.WindowManager.LayoutParams::class.java.getField("preferredMinDisplayRefreshRate")
        }.getOrNull()
    }

    // Only BlurSync participates. Native motion, pre-draw, and the BlurView sampler keep their clocks.
    private object BlurFrames : Choreographer.FrameCallback {
        private val active = ArrayList<BlurSync>()
        private val frameOwners = ArrayList<BlurSync>()
        private var frameGenerations = LongArray(4)
        private val invalidated = java.util.IdentityHashMap<View, Unit>()
        private var posted = false
        private var dispatching = false

        fun add(owner: BlurSync) {
            active.add(owner)
            postIfNeeded()
        }

        fun remove(owner: BlurSync) {
            active.remove(owner)
            if (active.isEmpty() && posted) {
                Choreographer.getInstance().removeFrameCallback(this)
                posted = false
            }
        }

        private fun postIfNeeded() {
            if (!posted && !dispatching && active.isNotEmpty()) {
                posted = true
                Choreographer.getInstance().postFrameCallback(this)
            }
        }

        fun invalidate(view: View) {
            if (invalidated.put(view, Unit) == null) {
                view.invalidate()
                if (DeveloperTools.ENABLED) RenderingCounters.add(Event.BLUR_INVALIDATE)
            }
        }

        override fun doFrame(frameTimeNanos: Long) {
            posted = false
            dispatching = true
            if (DeveloperTools.ENABLED) RenderingCounters.add(Event.BLUR_CALLBACK)
            try {
                // Detach can remove an owner while this frame is being dispatched.
                if (active.size > frameGenerations.size) {
                    frameGenerations = LongArray(maxOf(active.size, frameGenerations.size * 2))
                }
                for (index in active.indices) {
                    val owner = active[index]
                    frameOwners.add(owner)
                    frameGenerations[index] = owner.generation
                }
                for (index in frameOwners.indices) {
                    frameOwners[index].onFrame(frameGenerations[index])
                }
            } finally {
                frameOwners.clear()
                invalidated.clear()
                dispatching = false
                postIfNeeded()
            }
        }
    }

    /**
     * Requests a target and optional sampler refresh on each animation frame of a bounded hold.
     * The last deadline wins for repeated holds on this owner.
     */
    class BlurSync(private val target: View, also: View? = null) {
        private val also = also?.takeUnless { it === target }
        private var until = 0L
        private var running = false
        internal var generation = 0L
            private set
        private val refreshOwner = Any()
        private var refreshWindow: java.lang.ref.WeakReference<android.view.Window>? = null
        private val detach = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) = Unit
            override fun onViewDetachedFromWindow(view: View) = cancel()
        }

        internal fun onFrame(frameGeneration: Long) {
            if (!running || generation != frameGeneration) return
            if (!target.isAttachedToWindow || SystemClock.uptimeMillis() >= until) {
                cancel()
                return
            }
            if (DeveloperTools.ENABLED) RenderingCounters.add(Event.BLUR_OWNER_FRAME)
            BlurFrames.invalidate(target)
            if (running && generation == frameGeneration) also?.let(BlurFrames::invalidate)
        }

        fun hold(durationMs: Long) {
            if (durationMs <= 0L) return
            if (DeveloperTools.ENABLED) RenderingCounters.add(Event.BLUR_HOLD)
            until = maxOf(until, SystemClock.uptimeMillis() + durationMs)
            if (!running) {
                running = true
                val started = ++generation
                target.addOnAttachStateChangeListener(detach)
                also?.addOnAttachStateChangeListener(detach)
                boost(true)
                if (running && generation == started) BlurFrames.add(this)
            }
        }

        fun cancel() {
            if (!running) return
            running = false
            until = 0L
            BlurFrames.remove(this)
            target.removeOnAttachStateChangeListener(detach)
            also?.removeOnAttachStateChangeListener(detach)
            boost(false)
        }

        // Trang có video/media (kể cả đã dừng) giữ một lớp video bỏ phiếu ~60Hz, thắng cả preferredRefreshRate lẫn
        // phân loại HIGH của view (đo thực tế: trung vị 16.6ms khi bung bảng tab). Trong lúc blur được ép vẽ lại, ngoài việc
        // xin HIGH còn đặt sàn tần số quét cho cả cửa sổ (preferredMinDisplayRefreshRate): sàn này giới hạn khoảng tần số
        // mà hệ thống được chọn nên phiếu 60Hz của lớp video không kéo xuống được. Trả về 0 khi xong để không tốn pin.
        // Dùng reflection để không vỡ biên dịch nếu SDK không công khai trường này; thiếu trường thì bỏ qua, không lỗi.
        private fun hostWindow(): android.view.Window? {
            var c: android.content.Context? = target.context
            while (c is android.content.ContextWrapper) {
                if (c is android.app.Activity) return c.window
                c = c.baseContext
            }
            return null
        }

        private fun boost(on: Boolean) {
            if (DeveloperTools.ENABLED) RenderingCounters.add(if (on) Event.BLUR_BOOST_START else Event.BLUR_BOOST_END)
            if (on) {
                AnimationSystem.boostFrameRate(target, refreshOwner)
                also?.let { AnimationSystem.boostFrameRate(it, refreshOwner) }
            } else {
                AnimationSystem.releaseFrameRate(target, refreshOwner)
                also?.let { AnimationSystem.releaseFrameRate(it, refreshOwner) }
            }
            val field = blurSyncMinRateField ?: return
            val window = if (on) hostWindow() else refreshWindow?.get()
            if (!on) refreshWindow = null
            if (window == null) return
            runCatching {
                val rate = if (on) {
                    val supported = target.display?.supportedModes?.maxOfOrNull { it.refreshRate } ?: 120f
                    refreshWindow = java.lang.ref.WeakReference(window)
                    blurRefreshVotes.getOrPut(window, ::BlurRefreshVotes).acquire(refreshOwner, supported)
                } else {
                    val votes = blurRefreshVotes[window] ?: return
                    val remaining = votes.release(refreshOwner) ?: return
                    if (votes.isEmpty) blurRefreshVotes.remove(window)
                    remaining
                }
                val lp = window.attributes
                if (field.getFloat(lp) != rate) {
                    field.setFloat(lp, rate)
                    window.attributes = lp
                }
            }
        }
    }

    /**
     * Nút tròn bằng kính mờ chứa một icon (ví dụ nút quay lại trong menu). Kích thước 40dp (bo tròn hẳn).
     * Người gọi tự gắn sự kiện bấm và hiệu ứng nhấn.
     */
    fun createGlassIconButton(
        context: Context,
        target: BlurTarget,
        icon: Drawable,
        density: Float,
        isNight: Boolean,
        description: String? = null,
        liveAffine: Boolean = false
    ): FrameLayout {
        val preset = Preset.TOOLBAR_BUTTON
        val button = FrameLayout(context).apply {
            background = create(preset, density, isNight)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            isClickable = true
            isFocusable = true
            contentDescription = description
        }
        button.addView(
            createBlurView(context, target, preset, density, isNight, liveAffine = liveAffine).apply {
                isClickable = false
                isFocusable = false
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        val pad = (10 * density).toInt()
        button.addView(
            ImageView(context).apply {
                setImageDrawable(icon)
                setPadding(pad, pad, pad, pad)
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        return button
    }

    /**
     * Viên kính rỗng cùng chất liệu với [createGlassIconButton] nhưng không có icon: dùng làm vỏ cho
     * nút đổi hình (tròn → viên thuốc → thanh tìm kiếm) khi chiều rộng thay đổi. Bo góc luôn là pill
     * nên mọi chiều rộng đều ra hình viên thuốc; icon/ô nhập do người gọi tự thêm vào.
     */
    fun createGlassPill(
        context: Context,
        target: BlurTarget,
        density: Float,
        isNight: Boolean,
        // true: viền kính vẽ ở chính vỏ viên (foreground, nằm trên cả chữ) thay vì ở lớp BlurView bên trong. Dùng cho viên
        // phải đứng yên dưới thẻ morph (viên "Nhóm thẻ") để viền luôn hiện rõ cả khi viên bị phóng to/mờ dần.
        rimOnShell: Boolean = false,
        liveAffine: Boolean = false
    ): FrameLayout {
        val preset = Preset.TOOLBAR_BUTTON
        val pill = FrameLayout(context).apply {
            background = create(preset, density, isNight)
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            isClickable = true
            isFocusable = true
            if (rimOnShell) foreground = createBorder(preset.radiusDp, density, isNight)
        }
        pill.addView(
            createBlurView(context, target, preset, density, isNight, rim = !rimOnShell, liveAffine = liveAffine).apply {
                isClickable = false
                isFocusable = false
            },
            FrameLayout.LayoutParams(-1, -1)
        )
        return pill
    }

    /**
     * Create the backdrop layer for a named glass surface. Controls draw their labels and icons above it.
     * [rim] = false khi bề mặt đã có viền riêng vẽ đè bằng [createBorder] (tránh viền chồng đôi).
     */
    fun createBlurView(
        context: Context,
        target: BlurTarget,
        preset: Preset,
        density: Float,
        isNight: Boolean,
        rim: Boolean = true,
        layeredBackdrop: Boolean = false,
        liveAffine: Boolean = false,
        seabedGlass: Boolean = true
    ): BlurView = createBlurSurface(context, target, preset, density, rim, layeredBackdrop,
        liveAffine = liveAffine, seabedGlass = seabedGlass)

    /** One lens behind the menu contents. Keep the rim on the shell during the morph. */
    internal fun attachSubmenuGlass(panel: FrameLayout, target: BlurTarget, density: Float): BlurView {
        val preset = Preset.MENU_CARD
        val dark = isDarkPage()
        panel.background = create(preset, density, dark)
        panel.foreground = createBorder(preset.radiusDp, density, dark)
        panel.clipToOutline = true
        val glass = createBlurView(panel.context, target, preset, density, dark,
            rim = false, layeredBackdrop = true, liveAffine = true)
        (glass as? LiquidGlassBlurView)?.configureLocalBackdropBlur(8f, .85f, 1f)
        panel.addView(glass, 0, FrameLayout.LayoutParams(-1, -1))
        return glass
    }

    internal fun createMenuBackdrop(
        context: Context, target: BlurTarget, density: Float, seabedGlass: Boolean = true,
        staticSource: () -> android.webkit.WebView?
    ): BlurView = createBlurSurface(context, target, Preset.MENU_CARD, density, rim = false,
        layeredBackdrop = false, menuBackdrop = MenuBackdropMode.resolve(context),
        staticMenuSource = staticSource, seabedGlass = seabedGlass)

    private fun createBlurSurface(
        context: Context, target: BlurTarget, preset: Preset, density: Float, rim: Boolean, layeredBackdrop: Boolean,
        menuBackdrop: MenuBackdropMode = MenuBackdropMode.LEGACY,
        staticMenuSource: (() -> android.webkit.WebView?)? = null,
        liveAffine: Boolean = false,
        seabedGlass: Boolean = true
    ): BlurView {
        val shape = roundedDrawable(preset.radiusDp * density, Color.TRANSPARENT)

        val radius = preset.radiusDp * density
        // Debug A/B selects the old lens with the same sampler, blur and material.
        val baseline = seabedGlass && context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
            Log.isLoggable("SummitGlassBaseline", Log.DEBUG)
        val useSeabed = seabedGlass && !baseline
        val backdrop = when {
            preset == Preset.ADDRESS_BAR || liveAffine ->
                AddressGlassView(context, density, radius, target, if (layeredBackdrop) 1f else 4f,
                    seabedGlass = useSeabed)
            menuBackdrop != MenuBackdropMode.LEGACY ->
                MenuGlassBackdropView(context, density, radius, target, menuBackdrop,
                    checkNotNull(staticMenuSource), seabedGlass = useSeabed)
            else -> LiquidGlassBlurView(context, density, radius, seabedGlass = useSeabed)
        }
        val view = backdrop.apply {
            background = shape
            if (rim && preset.radiusDp > 0) {
                foreground = registerRimSurface(GlassRimDrawable(preset.radiusDp * density, density))
            }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            // BlurView 3.2.0 multiplies the hardware radius by scaleFactor (default 4).
            // A layered menu needs a physical-pixel radius and no second blue-noise pass.
            val sampler = if (layeredBackdrop && this !is AddressGlassView) setupWith(target, 1f, false) else setupWith(target)
            sampler.setBlurRadius(GLASS_BLUR_RADIUS_DP * density)
        }
        return registerBlurSurface(view, ownsForeground = preset != Preset.SUGGESTIONS)
    }

    internal fun createRailFusionBlurView(context: Context, target: BlurTarget, density: Float) =
        LiquidGlassBlurView(context, density, Preset.TOOLBAR_BUTTON.radiusDp * density, railFusion = true).apply {
            setupWith(target).setBlurRadius(GLASS_BLUR_RADIUS_DP * density)
            // Hardware BlurView samples in draw(). The morph already invalidates every active frame.
            setBlurAutoUpdate(false)
            registerBlurSurface(this, ownsForeground = false)
        }

    /**
     * Lớp nền (không viền) của track thanh chọn phân đoạn: lớp phủ xám trung tính trong suốt kiểu systemFill
     * của iOS nên màu phía sau thấu qua. Viền do [SegmentedControl] vẽ bằng viền kính chung của app.
     */
    fun createSegmentedTrack(radiusDp: Int, density: Float, isNight: Boolean): Drawable =
        roundedDrawable(radiusDp * density, if (isNight) Color.argb(72, 120, 120, 128) else Color.argb(30, 118, 118, 128))

    /**
     * Thanh chọn phân đoạn hoàn chỉnh. Xếp lớp từ dưới lên: nền track, [backdrop] tuỳ chọn (ví dụ BlurView),
     * viền kính chung của app, viên kính trượt [SegmentedGlassThumb], rồi nhãn. Dùng chung cho mọi thanh phân
     * đoạn (quyền website, Tab/Riêng tư) nên viền và chuyển động luôn giống nhau.
     * Người gọi thêm [view] vào layout và tự đặt kích thước (cao 48dp là vừa với viên 40dp).
     */
    class SegmentedControl(
        context: Context,
        private val density: Float,
        isNight: Boolean,
        labels: List<String>,
        initialIndex: Int,
        private var selectedColor: Int,
        private var normalColor: Int,
        trackFill: Drawable,
        backdrop: View? = null,
        radiusDp: Int = PILL_RADIUS_DP,
        textSizeSp: Float = 12f,
        opticalTarget: BlurTarget? = null,
        private val onSelect: (Int) -> Unit
    ) {
        val view: FrameLayout = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val mode = View.MeasureSpec.getMode(widthMeasureSpec)
                val available = View.MeasureSpec.getSize(widthMeasureSpec)
                val height = if (View.MeasureSpec.getMode(heightMeasureSpec) == View.MeasureSpec.EXACTLY)
                    View.MeasureSpec.getSize(heightMeasureSpec) else (48f * density).toInt()
                // WRAP_CONTENT callers get a compact, centred track; respect exact widths and parent caps.
                val width = when (mode) {
                    View.MeasureSpec.EXACTLY -> available
                    View.MeasureSpec.AT_MOST -> minOf(available, preferredWidthPx(height))
                    else -> preferredWidthPx(height)
                }
                super.onMeasure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), heightMeasureSpec)
            }
        }
        val options: List<TextView>
        var selectedIndex: Int = initialIndex.coerceIn(0, labels.size - 1)
            private set

        private val count = labels.size
        private val liveThumb = opticalTarget?.let { target ->
            SegmentedBackdropLens(context, density, target)
        }
        private val track = SegmentedGlassThumb(context, density, isNight, count, selectedIndex, liveThumb)
        private var toneProgress: Float = if (isNight) 1f else 0f
        private var currentTrackColor: Int = if (isNight) Color.argb(94, 36, 38, 44) else Color.argb(30, 118, 118, 128)
        private var toneAnimator: ValueAnimator? = null

        init {
            val pad = (4 * density).toInt()
            view.background = trackFill
            view.clipChildren = false
            view.clipToPadding = false
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) {
                    AnimationSystem.discardTimeline(toneAnimator)
                    toneAnimator = null
                }
            })
            backdrop?.let { view.addView(it, FrameLayout.LayoutParams(-1, -1)) }
            view.addView(
                View(context).apply { foreground = registerRimSurface(GlassRimDrawable(radiusDp * density, density)) },
                FrameLayout.LayoutParams(-1, -1)
            )

            // Track có padding để viên kính luôn cách mép, spring không bị cắt; nền và viền nằm ngoài padding.
            liveThumb?.let { view.addView(it, FrameLayout.LayoutParams(-1, -1)) }
            track.setPadding(pad, pad, pad, pad)
            track.clipChildren = false
            track.clipToPadding = false
            view.addView(track, FrameLayout.LayoutParams(-1, -1))
            preserveForegroundPalette(track)

            options = labels.map { title ->
                TextView(context).apply {
                    text = title
                    setTextColor(Color.WHITE)
                    textSize = textSizeSp
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    setPadding((3 * density).toInt(), 0, (3 * density).toInt(), 0)
                    isSingleLine = true
                    includeFontPadding = false
                }
            }
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                clipChildren = false
                clipToPadding = false
                elevation = 3f * density
            }
            options.forEach { row.addView(it, LinearLayout.LayoutParams(0, -1, 1f)) }
            track.addView(row, FrameLayout.LayoutParams(-1, -1))

            track.setPalette(selectedColor, normalColor)
            track.onHover = { hover ->
                options.forEachIndexed { i, label ->
                    AnimationSystem.scaleTo(label, if (i == hover) 1.12f else 1f, spec = AnimationSystem.MENU_POP)
                }
            }
            track.onCommit = { index ->
                if (index != selectedIndex) {
                    // Start settling before calling out. A rejected change can override this synchronously.
                    select(index)
                    onSelect(index)
                } else track.settle(index, true)
            }
        }

        /** Equal cells, compact by default, but reserve enough width for the longest actual label. */
        fun preferredWidthPx(heightPx: Int): Int {
            val ratio = when (count) { 2 -> 3.2f; 3 -> 5f; else -> count * 1.6f }
            val longest = options.maxOf { label ->
                label.paint.measureText(label.text.toString()) + label.paddingLeft + label.paddingRight + 8f * density
            }
            return kotlin.math.ceil(maxOf(heightPx * ratio, longest * count + 8f * density)).toInt()
        }

        /** Đổi ô đang chọn từ bên ngoài (không gọi onSelect). */
        fun select(index: Int, animate: Boolean = true) {
            selectedIndex = index.coerceIn(0, count - 1)
            track.settle(selectedIndex, animate)
        }

        /** Updates the control smoothly (matching addressPill's 600ms glassToneAnimator) when backdrop tone changes. */
        fun applyPageTone(
            dark: Boolean,
            selectedTextColor: Int? = null,
            normalTextColor: Int? = null,
            animate: Boolean = true
        ) {
            val targetSel = selectedTextColor ?: if (dark) Color.WHITE else Color.BLACK
            val targetNorm = normalTextColor ?: if (dark) Color.argb(190, 236, 237, 242) else Color.argb(150, 60, 60, 67)
            val targetTrack = if (dark) Color.argb(94, 36, 38, 44) else Color.argb(30, 118, 118, 128)
            val targetDark = if (dark) 1f else 0f

            fun applyFrame(sel: Int, norm: Int, trackBg: Int, darkFrac: Float) {
                selectedColor = sel
                normalColor = norm
                currentTrackColor = trackBg
                toneProgress = darkFrac
                (view.background as? GradientDrawable)?.setColor(trackBg)
                track.darkProgress = darkFrac
                track.setPalette(sel, norm)
            }

            AnimationSystem.discardTimeline(toneAnimator)
            toneAnimator = null
            if (!animate || !view.isAttachedToWindow || !ValueAnimator.areAnimatorsEnabled()) {
                applyFrame(targetSel, targetNorm, targetTrack, targetDark)
                return
            }
            val startSel = selectedColor
            val startNorm = normalColor
            val startTrack = currentTrackColor
            val startDark = toneProgress
            if (startSel == targetSel && startNorm == targetNorm && startTrack == targetTrack && startDark == targetDark) {
                return
            }
            val animator = AnimationSystem.glassToneAnimator(0f, 1f).apply {
                addUpdateListener { a ->
                    val f = a.animatedValue as Float
                    applyFrame(
                        GlassTonePalette.blend(startSel, targetSel, f),
                        GlassTonePalette.blend(startNorm, targetNorm, f),
                        GlassTonePalette.blend(startTrack, targetTrack, f),
                        startDark + (targetDark - startDark) * f
                    )
                }
            }
            toneAnimator = animator
            animator.start()
        }
    }

    /**
     * Công tắc kiểu iOS 26: track thon dài 64x28dp, viên gạt hình viên thuốc 40x24dp (dài và mảnh hơn công tắc iOS cũ).
     * Chạm giữ thì viên gạt phình ra và chuyển từ đặc sang kính trong; chạm hoặc kéo ngang để đổi trạng thái,
     * thả tay nảy về đúng đầu. Màu track chạy liên tục theo vị trí viên gạt. Thay cho [android.widget.Switch].
     *
     * [onCheckedChange] chỉ gọi khi người dùng đổi trạng thái; [setCheckedSilently] đổi từ code thì không gọi.
     */
    class GlassSwitch(
        context: Context,
        private val density: Float,
        private var isNight: Boolean,
        private val onColor: Int,
        checked: Boolean = false,
        private val onCheckedChange: (Boolean) -> Unit
    ) : FrameLayout(context) {
        var isChecked: Boolean = checked
            private set

        private val trackFill = GradientDrawable()
        private val thumb = FrameLayout(context)
        private val solid = View(context)
        private val trackTarget = BlurTarget(context)
        private val glass = LiquidGlassBlurView(context, density, PILL_RADIUS_DP * density)
        private val travelPx = TRAVEL_DP * density
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop

        /** 0 = tắt (viên gạt bên trái), 1 = bật (bên phải); có thể vượt nhẹ khi spring nảy. */
        private var progress = if (checked) 1f else 0f
        private var progressAnim: AnimationSystem.FloatSpringHandle? = null
        private var downX = 0f
        private var startProgress = 0f
        private var dragging = false
        // Viên gạt nổi lên khi chạm giữ: dùng chung với viên chọn phân đoạn qua [GlassLift].
        private val lifter = GlassLift(
            host = thumb, solid = solid, glass = glass, solidLiftedAlpha = 0.22f,
            liftScaleX = LIFT_SCALE_X, liftScaleY = { LIFT_SCALE_Y }, minLiftMs = MIN_LIFT_MS
        )

        init {
            // Cha mặc định cắt phần con tràn ra ngoài; viên gạt phình lên cần được vẽ tràn nhẹ khỏi track.
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true

            val radius = PILL_RADIUS_DP * density
            trackFill.cornerRadius = radius
            val track = View(context).apply { background = trackFill }
            trackTarget.addView(
                track,
                FrameLayout.LayoutParams((TRACK_W_DP * density).toInt(), (TRACK_H_DP * density).toInt(), Gravity.CENTER)
            )
            addView(trackTarget, FrameLayout.LayoutParams(-1, -1))

            solid.background = GradientDrawable().apply {
                cornerRadius = radius
                setColor(Color.WHITE)
            }
            glass.background = roundedDrawable(radius, Color.TRANSPARENT)
            glass.setupWith(trackTarget, 1f, false)
            glass.configureLocalBackdropBlur(LiquidGlassBlurView.OPTICAL_BLUR_RADIUS_DP)
            glass.setMaterialTint(Color.argb(64, 255, 255, 255), 0x00FFFFFF)
            glass.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            glass.isClickable = false
            glass.isFocusable = false
            glass.foreground = registerRimSurface(GlassRimDrawable(radius, density))
            glass.alpha = 0f
            thumb.addView(solid, FrameLayout.LayoutParams(-1, -1))
            thumb.addView(glass, FrameLayout.LayoutParams(-1, -1))
            thumb.elevation = 2f * density
            thumb.outlineAmbientShadowColor = Color.argb(48, 0, 0, 0)
            thumb.outlineSpotShadowColor = Color.argb(64, 0, 0, 0)
            thumb.outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, view.height / 2f)
                }
            }
            thumb.clipToOutline = true
            addView(
                thumb,
                FrameLayout.LayoutParams(
                    (THUMB_W_DP * density).toInt(),
                    (THUMB_H_DP * density).toInt(),
                    Gravity.CENTER_VERTICAL or Gravity.START
                ).apply { leftMargin = ((SIDE_DP + THUMB_INSET_DP) * density).toInt() }
            )
            render(progress)
        }

        /** Đổi màu track theo tông trang đang mở (trang tối cần track xám đậm hơn). */
        fun setTone(dark: Boolean) {
            if (isNight == dark) return
            isNight = dark
            render(progress)
        }

        /** Đặt trạng thái từ code (không gọi [onCheckedChange]). */
        fun setCheckedSilently(value: Boolean, animate: Boolean = false) {
            isChecked = value
            progressAnim?.cancel()
            if (animate) animateTo(if (value) 1f else 0f) else render(if (value) 1f else 0f)
        }

        private fun offColor(): Int =
            if (isNight) Color.argb(120, 120, 120, 128) else Color.argb(82, 120, 120, 128)

        private fun lerpColor(from: Int, to: Int, t: Float): Int = Color.argb(
            (Color.alpha(from) + (Color.alpha(to) - Color.alpha(from)) * t).toInt(),
            (Color.red(from) + (Color.red(to) - Color.red(from)) * t).toInt(),
            (Color.green(from) + (Color.green(to) - Color.green(from)) * t).toInt(),
            (Color.blue(from) + (Color.blue(to) - Color.blue(from)) * t).toInt()
        )

        private fun render(p: Float) {
            progress = p
            thumb.translationX = p * travelPx
            trackFill.setColor(lerpColor(offColor(), onColor, p.coerceIn(0f, 1f)))
        }

        private fun animateTo(target: Float) {
            progressAnim?.cancel()
            progressAnim = AnimationSystem.springFloat(
                from = progress,
                to = target,
                spec = AnimationSystem.SWITCH,
                minimumVisibleChange = AnimationSystem.NORMALIZED_VALUE_MIN_CHANGE,
                onUpdate = { render(it) }
            )
        }

        private fun commit(value: Boolean) {
            val changed = value != isChecked
            isChecked = value
            animateTo(if (value) 1f else 0f)
            if (changed) {
                performHapticFeedback(
                    if (value) HapticFeedbackConstants.TOGGLE_ON else HapticFeedbackConstants.TOGGLE_OFF
                )
                onCheckedChange(value)
            }
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            // Vùng chạm 68x40dp: lớn hơn track để dễ bấm và chừa chỗ cho viên gạt phình ra.
            super.onMeasure(
                View.MeasureSpec.makeMeasureSpec((VIEW_W_DP * density).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((VIEW_H_DP * density).toInt(), View.MeasureSpec.EXACTLY)
            )
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (!isEnabled) return false
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    AnimationSystem.unclipParents(this)
                    lifter.cancelPendingDrop()
                    downX = e.x
                    startProgress = progress
                    dragging = false
                    lifter.lift(true)
                    performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.x - downX
                    if (!dragging && Math.abs(dx) > touchSlop) {
                        dragging = true
                        progressAnim?.cancel()
                    }
                    if (dragging) render((startProgress + dx / travelPx).coerceIn(0f, 1f))
                    return true
                }
                MotionEvent.ACTION_UP -> {
                    lifter.dropLater()
                    if (dragging) {
                        dragging = false
                        commit(progress > 0.5f)
                    } else {
                        performClick()
                    }
                    return true
                }
                MotionEvent.ACTION_CANCEL -> {
                    lifter.dropLater()
                    dragging = false
                    animateTo(if (isChecked) 1f else 0f)
                    return true
                }
            }
            return super.onTouchEvent(e)
        }

        /** Cũng là đường đi của TalkBack / bàn phím: chạm đơn đảo trạng thái. */
        override fun performClick(): Boolean {
            val handled = super.performClick()
            commit(!isChecked)
            return handled
        }

        override fun getAccessibilityClassName(): CharSequence = "android.widget.Switch"

        override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
            super.onInitializeAccessibilityNodeInfo(info)
            info.isCheckable = true
            info.isChecked = isChecked
        }

        override fun onDetachedFromWindow() {
            progressAnim?.cancel()
            lifter.cancelPendingDrop()
            super.onDetachedFromWindow()
        }

        private companion object {
            // Track 64x28, viên gạt 40x24 cách mép 2dp: quãng chạy = 64 - 2*2 - 40 = 20dp.
            const val TRACK_W_DP = 64f
            const val TRACK_H_DP = 28f
            const val THUMB_W_DP = 40f
            const val THUMB_H_DP = 24f
            const val THUMB_INSET_DP = 2f
            const val TRAVEL_DP = TRACK_W_DP - 2f * THUMB_INSET_DP - THUMB_W_DP
            // Chừa 2dp mỗi bên track để viên gạt phình ra không bị cắt; vùng chạm cao 40dp.
            const val SIDE_DP = 2f
            const val VIEW_W_DP = TRACK_W_DP + 2f * SIDE_DP
            const val VIEW_H_DP = 40f
            // Chạm giữ: viên gạt dài ra ~20% và cao gần bằng track.
            const val LIFT_SCALE_X = 1.2f
            const val LIFT_SCALE_Y = 1.18f
            const val MIN_LIFT_MS = 200L
        }
    }

    /**
     * Hằng số cử chỉ kéo dùng chung cho mọi thứ kéo theo ngón tay trong app (vuốt đổi tab, sheet, pager thẻ).
     * Đổi cảm giác kéo của cả app ở đây, không sửa từng controller.
     */
    object Drag {
        /** Vận tốc vuốt (dp/giây) tính là "vuốt nhanh" và chốt theo hướng vuốt dù chưa kéo đủ xa. */
        const val FLING_DP_PER_SEC = 900f

        /** Thả quá 35% quãng kéo thì chốt sang đích mới. */
        const val COMMIT_PROGRESS = 0.35f

        /** Hệ số níu khi kéo vượt mép (rubber-band): kéo thêm 1 chỉ đi 0,18. */
        const val RUBBER = 0.18f
    }

    /**
     * Hiệu ứng "nổi lên" khi chạm giữ của một viên kéo: viên đặc nhạt đi, lớp kính trong hiện ra, viên phình
     * theo [liftScaleX]/[liftScaleY]. Thả tay thì co lại, nhưng giữ nổi ít nhất [minLiftMs] để cú chạm nhanh
     * vẫn thấy được hiệu ứng. Dùng cho [GlassSwitch].
     * [host] là view được phóng to và cũng là nơi đặt callback hạ xuống.
     */
    class GlassLift(
        private val host: View,
        private val solid: View,
        private val glass: View,
        private val solidLiftedAlpha: Float,
        private val liftScaleX: Float,
        private val liftScaleY: () -> Float,
        private val minLiftMs: Long
    ) {
        private var lifted = false
        private var liftStart = 0L
        private var pendingDrop: Runnable? = null

        fun lift(on: Boolean) {
            if (lifted == on) return
            lifted = on
            if (on) {
                liftStart = SystemClock.uptimeMillis()
                AnimationSystem.fade(solid, solidLiftedAlpha, AnimationSystem.QUICK)
                AnimationSystem.fade(glass, 1f, AnimationSystem.QUICK)
                AnimationSystem.scaleTo(host, liftScaleX, liftScaleY(), AnimationSystem.MENU_POP)
            } else {
                AnimationSystem.fade(glass, 0f, AnimationSystem.SETTLE)
                AnimationSystem.fade(solid, 1f, AnimationSystem.SETTLE)
                AnimationSystem.scaleTo(host, 1f, 1f, AnimationSystem.MENU_POP_BACK)
            }
        }

        /** Hạ xuống sau khi thả tay, nhưng chờ đủ [minLiftMs] tính từ lúc nổi lên. */
        fun dropLater() {
            cancelPendingDrop()
            val wait = (minLiftMs - (SystemClock.uptimeMillis() - liftStart)).coerceAtLeast(0L)
            val r = Runnable { pendingDrop = null; lift(false) }
            pendingDrop = r
            host.postDelayed(r, wait)
        }

        /** Huỷ lần hạ đang chờ (chạm lại trước khi kịp hạ, hoặc view bị gỡ khỏi cửa sổ). */
        fun cancelPendingDrop() {
            pendingDrop?.let { host.removeCallbacks(it) }
            pendingDrop = null
        }
    }

    /** A real live sample for the MenuTabs thumb, separate from its text and input. */
    private class SegmentedBackdropLens(context: Context, density: Float, target: BlurTarget) :
        LiquidGlassBlurView(context, density, PILL_RADIUS_DP * density) {
        private val clip = Path()
        private var hasContour = false
        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setupWith(target, 1f, false)
            configureLocalBackdropBlur(LiquidGlassBlurView.OPTICAL_BLUR_RADIUS_DP)
        }
        fun updateContour(shape: LiquidGeometry.Contour, darkProgress: Float, lift: Float) {
            hasContour = true
            LiquidContourPath.build(clip, shape)
            setMovingContour(shape)
            val selected = GlassTonePalette.blend(0xB0FFFFFF.toInt(), 0x40FFFFFF, darkProgress.coerceIn(0f, 1f))
            setMaterialTint(GlassTonePalette.blend(selected, 0x28FFFFFF, lift.coerceIn(0f, 1f)), 0x00FFFFFF)
            invalidate()
        }
        override fun draw(canvas: Canvas) {
            if (!hasContour) return
            val save = canvas.save()
            canvas.clipPath(clip)
            super.draw(canvas)
            canvas.restoreToCount(save)
        }
    }

    /** One physical path, in track coordinates, drives the material, rim and glyph masks. */
    private class SegmentedGlassThumb(
        context: Context, private val density: Float, dark: Boolean,
        private val count: Int, private var committed: Int,
        private val liveLens: SegmentedBackdropLens?
    ) : FrameLayout(context), ViewTreeObserver.OnPreDrawListener {
        var darkProgress: Float = if (dark) 1f else 0f
            set(value) {
                val clamped = value.coerceIn(0f, 1f)
                if (field != clamped) {
                    field = clamped
                    reshape()
                }
            }
        private val localLens = LocalGlassLens(density)
        private var currentShape: LiquidGeometry.Contour? = null
        private var localSource: Shader? = null
        private var localSourceColor = 0
        private var localSourceTop = Float.NaN
        private var localSourceBottom = Float.NaN
        lateinit var onHover: (Int) -> Unit
        lateinit var onCommit: (Int) -> Unit
        private val contour = Path()
        private val stroke = Path()
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        private val accent = Paint()
        private val neutral = Paint()
        private val cell get() = (width - paddingLeft - paddingRight).toFloat() / count
        private var position = committed.toFloat()
        private var lift = 0f
        private var bend = 0f
        private var travel: AnimationSystem.FloatSpringHandle? = null
        private var swelling: AnimationSystem.FloatSpringHandle? = null
        private var strain: AnimationSystem.FloatSpringHandle? = null
        private var hover = -1
        private var down = 0L
        private var pointer = -1
        private var lastSlot = 0f
        private var lastTime = 0L
        private var travelTarget = committed.toFloat()
        private var liftTarget = 0f
        private var touchStartX = 0f
        private var dragging = false
        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        private val screenLocation = IntArray(2)
        private val drop = Runnable { if (pointer == -1 && travel?.isRunning != true) swell(0f) }
        private val relax = Runnable { stretch(0f) }

        fun setPalette(selected: Int, normal: Int) {
            accent.colorFilter = PorterDuffColorFilter(selected, PorterDuff.Mode.SRC_IN)
            neutral.colorFilter = PorterDuffColorFilter(normal, PorterDuff.Mode.SRC_IN)
            invalidate()
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            reshape()
        }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            super.onSizeChanged(w, h, oldw, oldh)
            reshape()
        }

        private fun reshape() {
            val h = (height - paddingTop - paddingBottom).toFloat()
            if (cell <= 0 || h <= 0) return
            // A stronger, bounded local strain; never change the rest or held-at-rest size.
            val deformation = bend.coerceIn(-1f, 1f)
            val speed = kotlin.math.abs(deformation)
            val halfW = cell * (.5f + .10f * lift + .16f * speed)
            val halfH = (h + (height * 1.2f - h) * lift) * .5f * (1f - .08f * speed)
            val slot = if (layoutDirection == LAYOUT_DIRECTION_RTL) count - 1 - position else position
            // Lead edge extends into the next cell; the trailing edge follows with less extension.
            var cx = paddingLeft + (slot + .5f) * cell + deformation * cell * .065f
            // Very wide two-way selectors can reach the physical window edge in landscape.
            // Shift only the excess into the window, retaining the full lift and stretch.
            if ((cx < halfW || cx + halfW > width) && isAttachedToWindow && rootView.width > halfW * 2f) {
                getLocationInWindow(screenLocation)
                cx = cx.coerceIn(halfW - screenLocation[0], rootView.width - screenLocation[0] - halfW)
            }
            val cy = paddingTop + h * .5f
            val shape = LiquidGeometry.Contour(cx - halfW, cy - halfH, cx + halfW, cy + halfH,
                minOf(halfW, halfH), warpX = deformation * .40f)
            currentShape = shape
            LiquidContourPath.build(contour, shape)
            liveLens?.updateContour(shape, darkProgress, lift)
            edge.strokeWidth = RIM_STROKE_DP * density
            LiquidContourPath.build(stroke, shape, edge.strokeWidth * .5f)
            invalidate()
            val spills = shape.top < 0 || shape.bottom > height || shape.left < 0 || shape.right > width
            if (spills && isAttachedToWindow) {
                showOverflow()
                overflow.invalidateSelf()
            } else hideOverflow()
        }

        private fun material(canvas: Canvas, overflowOnly: Boolean = false) {
            val t = lift.coerceIn(0f, 1f)
            val selected = GlassTonePalette.blend(0x98FFFFFF.toInt(), 0x20FFFFFF, darkProgress)
            val color = GlassTonePalette.blend(selected, 0x18FFFFFF, t)
            val restEdge = GlassTonePalette.blend(0x20000000, 0x16FFFFFF, darkProgress)
            edge.color = GlassTonePalette.blend(restEdge, glassRimColor(), t)
            val shape = currentShape
            // MenuTabs has a safe, separate live target; sheet selectors use their local
            // material. The root overflow is also local (never a recursive root capture).
            if (liveLens == null || overflowOnly || !canvas.isHardwareAccelerated) {
                fill.color = color
                if (shape != null) {
                    if (localSource == null || localSourceColor != color ||
                        localSourceTop != 0f || localSourceBottom != height.toFloat()) {
                        localSourceColor = color
                        localSourceTop = 0f
                        localSourceBottom = height.toFloat()
                        // The source stays in track coordinates while the contour moves.
                        val upper = GlassTonePalette.blend(color, (color and 0xFF000000.toInt()) or 0x00FFFFFF, .10f)
                        val lower = GlassTonePalette.blend(color, (color and 0xFF000000.toInt()) or 0x00A0A0A0, .12f)
                        localSource = LinearGradient(0f, 0f, 0f, height.coerceAtLeast(1).toFloat(),
                            intArrayOf(upper, color, lower), null, Shader.TileMode.CLAMP)
                    }
                    fill.color = Color.WHITE
                    if (!localLens.draw(canvas, contour, shape, checkNotNull(localSource), fill)) {
                        fill.color = color
                        canvas.drawPath(contour, fill)
                    }
                } else canvas.drawPath(contour, fill)
            }
            canvas.drawPath(stroke, edge)
        }

        override fun dispatchDraw(canvas: Canvas) {
            canvas.save()
            canvas.clipRect(0, 0, width, height)
            material(canvas)
            // Tint the same rendered row, including compound drawables, in track space.
            // Child scale, changing tab counts and fractional cell widths need no inverse mapping.
            drawLabels(canvas, false, neutral)
            drawLabels(canvas, true, accent)
            canvas.restore()
        }

        private fun drawLabels(canvas: Canvas, inside: Boolean, tint: Paint) {
            val checkpoint = canvas.save()
            if (if (inside) canvas.clipPath(contour) else canvas.clipOutPath(contour)) {
                canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), tint)
                super.dispatchDraw(canvas)
            }
            canvas.restoreToCount(checkpoint)
        }

        // A scroll viewport, rounded sheet outline or hardware layer can clip a child even
        // with clipChildren=false. Only the protruding pixels go into the window overlay.
        private var host: View? = null
        private val toHost = Matrix()
        private val nextMatrix = Matrix()
        private val damage = RectF()
        private val localVisible = Rect()
        private var ancestorAlpha = 1f
        private val overflow = object : Drawable() {
            override fun draw(canvas: Canvas) {
                if (!isShown || ancestorAlpha <= 0f || !getLocalVisibleRect(localVisible)) return
                val checkpoint = canvas.save()
                canvas.concat(toHost)
                canvas.clipOutRect(0, 0, width, height)
                if (localVisible.top > 0 || localVisible.bottom < height) {
                    canvas.clipRect(-width, if (localVisible.top > 0) localVisible.top else -height,
                        width * 2, if (localVisible.bottom < height) localVisible.bottom else height * 2)
                }
                if (ancestorAlpha < 1f) canvas.saveLayerAlpha(-width.toFloat(), -height.toFloat(),
                    width * 2f, height * 2f, (ancestorAlpha * 255).toInt())
                material(canvas, overflowOnly = true)
                canvas.restoreToCount(checkpoint)
            }
            override fun setAlpha(alpha: Int) = Unit
            override fun setColorFilter(filter: ColorFilter?) = Unit
            @Suppress("OVERRIDE_DEPRECATION")
            override fun getOpacity() = PixelFormat.TRANSLUCENT
        }

        private fun showOverflow() {
            if (host == null) {
                host = rootView
                rootView.overlay.add(overflow)
                viewTreeObserver.addOnPreDrawListener(this)
            }
            onPreDraw()
        }

        override fun onPreDraw(): Boolean {
            val root = host ?: return true
            nextMatrix.reset()
            transformMatrixToGlobal(nextMatrix)
            root.transformMatrixToLocal(nextMatrix)
            var ancestor: View? = this
            var alpha = 1f
            while (ancestor != null && ancestor !== root) {
                alpha *= ancestor.alpha
                ancestor = ancestor.parent as? View
            }
            if (ancestorAlpha != alpha || toHost != nextMatrix || overflow.bounds.isEmpty) {
                ancestorAlpha = alpha
                toHost.set(nextMatrix)
                damage.set(-cell, -height.toFloat(), width + cell, height * 2f)
                toHost.mapRect(damage)
                overflow.setBounds(kotlin.math.floor(damage.left).toInt(), kotlin.math.floor(damage.top).toInt(),
                    kotlin.math.ceil(damage.right).toInt(), kotlin.math.ceil(damage.bottom).toInt())
                overflow.invalidateSelf()
            }
            return true
        }

        private fun hideOverflow() {
            val root = host ?: return
            root.overlay.remove(overflow)
            overflow.setBounds(0, 0, 0, 0)
            if (viewTreeObserver.isAlive) viewTreeObserver.removeOnPreDrawListener(this)
            host = null
        }

        private fun swell(target: Float) {
            if (liftTarget == target) return
            liftTarget = target
            val old = swelling
            old?.cancel()
            swelling = AnimationSystem.springFloat(lift, target,
                if (target == 1f) AnimationSystem.MENU_POP else AnimationSystem.MENU_POP_BACK,
                .001f, old?.velocity ?: 0f, onUpdate = { lift = it; reshape() })
        }

        private fun stretch(target: Float) {
            val spring = strain
            if (spring != null && spring.isRunning) spring.retarget(target)
            else if (target != bend) strain = AnimationSystem.springFloat(bend, target,
                AnimationSystem.QUICK, .001f, onUpdate = { bend = it; reshape() })
        }

        private fun scheduleDrop() {
            removeCallbacks(drop)
            postDelayed(drop, (260L - (SystemClock.uptimeMillis() - down)).coerceAtLeast(0L))
        }

        private fun travelTo(target: Float) {
            removeCallbacks(relax)
            removeCallbacks(drop)
            val running = travel
            if (running != null && running.isRunning) {
                // Retarget the same physical spring (DOWN/UP and rapid taps must not reset its velocity).
                if (travelTarget != target) {
                    travelTarget = target
                    running.retarget(target)
                }
                return
            }
            if (position == target) {
                stretch(0f)
                if (pointer == -1) scheduleDrop()
                return
            }
            swell(1f)
            travelTarget = target
            travel = AnimationSystem.springFloat(position, target, AnimationSystem.MENU_MORPH,
                .0005f, onUpdate = { value ->
                    position = value
                    // Spring velocity is in logical cells/s; the contour is in physical coordinates.
                    val direction = if (layoutDirection == LAYOUT_DIRECTION_RTL) -1f else 1f
                    stretch(((travel?.velocity ?: 0f) * direction / 3.5f).coerceIn(-1f, 1f))
                    reshape()
                }, onEnd = { canceled, _, _ ->
                    if (!canceled) {
                        stretch(0f)
                        if (pointer == -1) scheduleDrop()
                    }
                })
        }

        fun settle(index: Int, animate: Boolean) {
            if (pointer != -1) finishTouch()
            committed = index
            if (animate && isAttachedToWindow) {
                travelTo(index.toFloat())
            } else {
                travel?.cancel()
                travel = null
                travelTarget = index.toFloat()
                position = travelTarget
                stretch(0f)
                if (isAttachedToWindow) scheduleDrop()
                reshape()
            }
        }

        private fun finishTouch() {
            pointer = -1
            dragging = false
            parent?.requestDisallowInterceptTouchEvent(false)
            removeCallbacks(relax)
            if (travel?.isRunning != true) stretch(0f)
            scheduleDrop()
            hover = -1
            onHover(-1)
        }

        @android.annotation.SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (cell <= 0f) return false
            val action = event.actionMasked
            if (action == MotionEvent.ACTION_DOWN) {
                parent?.requestDisallowInterceptTouchEvent(true)
                pointer = event.getPointerId(0)
                down = event.downTime
                removeCallbacks(drop)
                removeCallbacks(relax)
                dragging = false
                touchStartX = event.x
                swell(1f)
                performHapticFeedback(HapticFeedbackConstants.GESTURE_START)
            }
            if (pointer == -1) return false
            val p = event.findPointerIndex(pointer)
            if (action == MotionEvent.ACTION_CANCEL || p < 0 ||
                (action == MotionEvent.ACTION_POINTER_UP && event.actionIndex == p)) {
                finishTouch()
                settle(committed, true)
                return true
            }
            val physical = ((event.getX(p) - paddingLeft) / cell - .5f).coerceIn(0f, count - 1f)
            val target = if (layoutDirection == LAYOUT_DIRECTION_RTL) count - 1 - physical else physical
            val index = (target + .5f).toInt()
            when (action) {
                MotionEvent.ACTION_DOWN -> {
                    lastSlot = physical
                    lastTime = event.eventTime
                    hover = index
                    onHover(index)
                    // A tap on another cell travels to its centre, not to the exact finger pixel.
                    travelTo(index.toFloat())
                }
                MotionEvent.ACTION_MOVE -> {
                    // Touch jitter must not turn a tap into an instantaneous position jump.
                    if (!dragging && kotlin.math.abs(event.getX(p) - touchStartX) < touchSlop) return true
                    dragging = true
                    travel?.cancel()
                    travel = null
                    position = target
                    reshape()
                    // Velocity in cells/s keeps the response consistent at different densities.
                    // The signed spring filters event jitter and preserves momentum on reversal.
                    val elapsed = (event.eventTime - lastTime).coerceAtLeast(1L)
                    val velocity = (physical - lastSlot) * 1000f / elapsed
                    lastSlot = physical
                    lastTime = event.eventTime
                    stretch((velocity / 3.5f).coerceIn(-1f, 1f))
                    removeCallbacks(relax)
                    postDelayed(relax, 55L)
                    if (index != hover) {
                        hover = index
                        performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
                        onHover(index)
                    }
                }
                MotionEvent.ACTION_UP -> {
                    performHapticFeedback(HapticFeedbackConstants.GESTURE_END)
                    finishTouch()
                    onCommit(index)
                }
            }
            return true
        }

        override fun onDetachedFromWindow() {
            if (pointer != -1) finishTouch()
            removeCallbacks(drop)
            removeCallbacks(relax)
            travel?.cancel()
            swelling?.cancel()
            strain?.cancel()
            travel = null
            swelling = null
            strain = null
            position = committed.toFloat()
            bend = 0f
            lift = 0f
            liftTarget = 0f
            travelTarget = committed.toFloat()
            hideOverflow()
            reshape()
            super.onDetachedFromWindow()
        }
    }
}
