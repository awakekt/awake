/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.ui.canvas

import com.awakekt.awake.compose.foundation.gestures.onWheel
import com.awakekt.awake.compose.foundation.hoverable
import com.awakekt.awake.compose.foundation.layout.fillMaxSize
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.ProvidedLocals
import com.awakekt.awake.compose.runtime.RememberObserver
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.draw.alpha
import com.awakekt.awake.compose.ui.draw.graphicsLayer
import com.awakekt.awake.compose.ui.draw.scale
import com.awakekt.awake.compose.ui.graphics.GraphicsLayerScope
import com.awakekt.awake.compose.ui.graphics.ImageBitmap
import com.awakekt.awake.compose.ui.graphics.ImageFill
import com.awakekt.awake.compose.ui.layout.OnPlacedListener
import com.awakekt.awake.compose.ui.layout.onPlaced
import com.awakekt.awake.compose.ui.layout.onSizeChanged
import com.awakekt.awake.compose.ui.platform.FrameClock
import com.awakekt.awake.compose.ui.platform.LocalDensity
import com.awakekt.awake.compose.ui.platform.LocalTextStyle
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.math2d.Rectangle
import com.awakekt.awake.core.text.font.FontNumerals
import com.awakekt.awake.core.text.font.UiFont
import com.awakekt.awake.core.text.theme.TextStyle

/**
 * Retained per-overlay state for [CanvasOverlay]: reuses its tree, box metrics, placement listeners,
 * locals table, and root modifiers across frames so moving or recomposing overlays allocate nothing
 * for host scaffolding, and releases all retained references when the overlay leaves composition (#1512).
 */
internal class CanvasOverlayState : RememberObserver {
    val tree = CanvasTree()
    val origin: CanvasOrigin get() = tree.origin
    val tooltips: CanvasTooltips get() = tree.tooltips
    val followers: FollowerPlans get() = tree.followers
    val premultiplied: PremultipliedImages get() = tree.premultiplied
    val structure: CanvasStructure get() = tree.structure
    val size = CanvasBoxSize()
    val particleClock = CanvasParticlesClock()
    val box = CanvasBoxMetrics()
    val followerViewport = FollowerViewport()

    private val onSizeChanged: (Int, Int) -> Unit = { placedWidth, placedHeight ->
        size.place(placedWidth, placedHeight)
    }

    // Object, not a SAM lambda: Kotlin/Wasm's SAM wrapper boxes all four Ints on every call (#1512).
    private val atOrigin: OnPlacedListener = object : OnPlacedListener {
        override fun onPlaced(x: Int, y: Int, width: Int, height: Int) = origin.place(x, y)
    }

    val canvasLocals: ProvidedLocals = ProvidedLocals().apply {
        set(LocalDensity, 1f)
        set(LocalCanvasDensity, 1f)
        set(LocalCanvasParticlesClock, particleClock)
        set(LocalTextStyle, TextStyle.Default)
    }
    private var lastCanvasDensity = 1f

    private var lastOuterInput: Modifier? = null
    private var cachedOuterModifier: Modifier = Modifier

    private var lastFrameClock: FrameClock? = null
    private var cachedScaledModifier: Modifier = Modifier

    fun outerModifier(modifier: Modifier): Modifier {
        if (modifier !== lastOuterInput) {
            lastOuterInput = modifier
            cachedOuterModifier = modifier.fillMaxSize().onSizeChanged(onSizeChanged)
        }
        return cachedOuterModifier
    }

    fun updateCanvasDensity(canvasDensity: Float) {
        if (canvasDensity != lastCanvasDensity) {
            lastCanvasDensity = canvasDensity
            canvasLocals.set(LocalDensity, canvasDensity)
            canvasLocals.set(LocalCanvasDensity, canvasDensity)
        }
    }

    fun scaledModifier(
        frameClock: FrameClock,
        scaledWidth: Float,
        scaledHeight: Float,
        canvasDensity: Float,
        limits: List<CanvasFollowLimit>,
    ): Modifier {
        if (!followerViewport.matches(scaledWidth, scaledHeight, canvasDensity, limits)) {
            followerViewport.update(scaledWidth, scaledHeight, canvasDensity, limits)
        }
        if (frameClock !== lastFrameClock) {
            lastFrameClock = frameClock
            cachedScaledModifier = Modifier
                .fillMaxSize()
                .onPlaced(atOrigin)
                .planningFollowers(tree, frameClock, followerViewport, particleClock)
        }
        return cachedScaledModifier
    }

    override fun onForgotten() = clear()

    private fun clear() {
        followers.clear()
        premultiplied.clear()
        tooltips.clear()
        followerViewport.clear()
        tree.clear()
        particleClock.frameClock = null
        lastOuterInput = null
        cachedOuterModifier = Modifier
        lastFrameClock = null
        cachedScaledModifier = Modifier
    }
}

/**
 * Retained per-element view state for [CanvasElementView]: reuses its [OnPlacedListener], resolved
 * [TextStyle], and three cohesive modifier sub-chains (placement/transform, surface/visual, and
 * pointer/input) across frames while inputs match so recomposing a moving or unchanged canvas
 * element allocates zero styles, listeners, or modifier links, and hits `LayoutNode`'s same-instance
 * modifier fast path (#1512).
 */
internal class CanvasElementViewState : RememberObserver {
    private val textStyles = ElementTextStyleCache()
    private val placementTransform = ElementPlacementTransformCache()
    private val surfaceModifiers = ElementSurfaceModifierCache()
    private val inputModifiers = ElementInputModifierCache()

    private var lastJoystickWheeled: Modifier? = null
    private var lastJoystickAlpha = Float.NaN
    private var cachedJoystickModifier: Modifier = Modifier

    var styledModifier: Modifier = Modifier
        private set
    var unstyledModifier: Modifier = Modifier
        private set

    fun textStyleFor(element: CanvasElement, color: Color, font: UiFont?): TextStyle =
        textStyles.styleFor(element, color, font)

    context(_: Composer)
    fun updateModifiers(
        element: CanvasElement,
        baseModifier: Modifier,
        tree: CanvasTree,
        resolved: ResolvedCanvasState,
    ) {
        // Tree-space pixels back to canvas units: from the canvas box's corner, which its own onPlaced
        // has already reported this pass, and by the density every size and offset dp was resolved
        // against, with the canvas's own scale already folded in by its CompositionLocalProvider.
        val density = LocalDensity.current
        // A follower scaled by distance lays out at a denser dp, but its box is still reported in the
        // canvas's own units.
        val canvasDensity = LocalCanvasDensity.current
        val units = if (canvasDensity > 0f) canvasDensity else density
        val transformed = placementTransform.update(baseModifier, element, tree.origin, units, resolved.scale)
        val surface = surfaceModifiers.update(transformed, element, tree, resolved)
        styledModifier = inputModifiers.update(surface, element, tree, density, units)
        unstyledModifier = resolveUnstyledModifier(element)
    }

    private fun resolveUnstyledModifier(element: CanvasElement): Modifier = when {
        element.widget !is CanvasJoystickWidget -> Modifier
        element.particles?.placement == CanvasParticlePlacement.BehindContent -> surfaceModifiers.beforeSurface
        else -> {
            val wheeled = placementTransform.wheeled
            val elementAlpha = element.alpha
            if (wheeled !== lastJoystickWheeled || elementAlpha != lastJoystickAlpha) {
                lastJoystickWheeled = wheeled
                lastJoystickAlpha = elementAlpha
                cachedJoystickModifier = wheeled.alpha(elementAlpha)
            }
            cachedJoystickModifier
        }
    }

    override fun onForgotten() = clear()

    private fun clear() {
        textStyles.clear()
        placementTransform.clear()
        surfaceModifiers.clear()
        inputModifiers.clear()
        lastJoystickWheeled = null
        lastJoystickAlpha = Float.NaN
        cachedJoystickModifier = Modifier
        styledModifier = Modifier
        unstyledModifier = Modifier
    }
}

/** Memoized [TextStyle] for one canvas element across unchanged frames. */
private class ElementTextStyleCache {
    private var cachedTextColor: Color? = null
    private var cachedFont: UiFont? = null
    private var cachedFontSize = Float.NaN
    private var cachedTextShadow: CanvasTextShadow? = null
    private var cachedTextOutline: CanvasTextOutline? = null
    private var cachedNumerals: FontNumerals? = null
    private var cachedTextStyle: TextStyle = TextStyle.Default

    fun styleFor(element: CanvasElement, color: Color, font: UiFont?): TextStyle {
        val fontSize = element.fontSize
        val textShadow = element.style.textShadow
        val textOutline = element.style.textOutline
        val numerals = element.numerals
        val sameBase = cachedTextColor == color && cachedFont === font && cachedFontSize == fontSize
        val sameDecor = cachedTextShadow == textShadow && cachedTextOutline == textOutline && cachedNumerals == numerals
        if (sameBase && sameDecor) return cachedTextStyle
        cachedTextColor = color
        cachedFont = font
        cachedFontSize = fontSize
        cachedTextShadow = textShadow
        cachedTextOutline = textOutline
        cachedNumerals = numerals
        return element.textStyle(color, font).also { cachedTextStyle = it }
    }

    fun clear() {
        cachedTextColor = null
        cachedFont = null
        cachedFontSize = Float.NaN
        cachedTextShadow = null
        cachedTextOutline = null
        cachedNumerals = null
        cachedTextStyle = TextStyle.Default
    }
}

/** Stage 1 modifier cache: placement reporting, wheel handling, rotation, and scale. */
private class ElementPlacementTransformCache {
    private val placedListener = CanvasElementPlacedListener()
    private var boundElement: CanvasElement? = null

    private val wheelCallback: (Float) -> Unit = { delta -> boundElement?.addWheel(delta) }
    private val pinArrowRotationBlock: GraphicsLayerScope.() -> Unit = {
        val current = boundElement
        rotationDegrees = if (current != null) (current.style.rotation ?: 0f) + current.arrowAngle else 0f
    }

    private var built = false
    private var lastBase: Modifier? = null
    private var lastElement: CanvasElement? = null
    private var lastWheel = false
    private var lastIsFollowArrow = false
    private var lastRotation = Float.NaN
    private var lastScale = Float.NaN

    var wheeled: Modifier = Modifier
        private set
    var transformed: Modifier = Modifier
        private set

    fun update(
        base: Modifier,
        element: CanvasElement,
        origin: CanvasOrigin,
        units: Float,
        scale: Float,
    ): Modifier {
        boundElement = element
        placedListener.update(element, origin, units)
        val isFollowArrow = element.followArrow
        val rotation = if (isFollowArrow) 0f else (element.style.rotation ?: 0f)
        if (matches(base, element, rotation, scale)) return transformed
        val placed = base.onPlaced(placedListener)
        val withWheel = if (element.wheel) placed.onWheel(wheelCallback) else placed
        val rotated = when {
            isFollowArrow -> withWheel.graphicsLayer(pinArrowRotationBlock)
            rotation != 0f -> withWheel.graphicsLayer(rotationDegrees = rotation)
            else -> withWheel
        }
        built = true
        lastBase = base
        lastElement = element
        lastWheel = element.wheel
        lastIsFollowArrow = isFollowArrow
        lastRotation = rotation
        lastScale = scale
        wheeled = withWheel
        transformed = if (scale == 1f) rotated else rotated.scale(scale)
        return transformed
    }

    private fun matches(
        base: Modifier,
        element: CanvasElement,
        rotation: Float,
        scale: Float,
    ): Boolean {
        val sameIdentity = built && base === lastBase && element === lastElement
        val sameBehavior = element.wheel == lastWheel && element.followArrow == lastIsFollowArrow
        val sameTransform = rotation == lastRotation && scale == lastScale
        return sameIdentity && sameBehavior && sameTransform
    }

    fun clear() {
        built = false
        boundElement = null
        placedListener.clear()
        lastBase = null
        lastElement = null
        lastWheel = false
        lastIsFollowArrow = false
        lastRotation = Float.NaN
        lastScale = Float.NaN
        wheeled = Modifier
        transformed = Modifier
    }
}

/** Stage 2 modifier cache: leading alpha, backdrop glass, behind-content particles, and surface layers. */
private class ElementSurfaceModifierCache {
    private var built = false
    private var lastTransformed: Modifier? = null
    private var lastElement: CanvasElement? = null
    private var lastResolved: ResolvedCanvasState? = null
    private var lastElementAlpha = Float.NaN
    private var lastCornerRadius = Float.NaN
    private var lastBorderWidth = Float.NaN
    private var lastBackdrop: CanvasBackdrop? = null
    private var lastBlurOn = false
    private var lastBehindParticles = false
    private var lastImageFill: ImageFill? = null
    private var lastParticleImages: Map<String, ImageBitmap>? = null
    private var lastPremultiplied: PremultipliedImages? = null
    private var lastParticleClock: CanvasParticlesClock? = null
    private var lastParticleDensity = Float.NaN

    var beforeSurface: Modifier = Modifier
        private set
    var surface: Modifier = Modifier
        private set

    context(_: Composer)
    fun update(
        transformed: Modifier,
        element: CanvasElement,
        tree: CanvasTree,
        resolved: ResolvedCanvasState,
    ): Modifier {
        val backdrop = element.style.backdrop
        val blurOn = backdrop != null && LocalCanvasBackdropBlur.current
        val behindParticles = element.particles?.placement == CanvasParticlePlacement.BehindContent
        val imageFill = resolved.resolveImageFill(tree.images)
        val particleClock = if (behindParticles) LocalCanvasParticlesClock.current else null
        val particleDensity = if (behindParticles) LocalCanvasDensity.current else 0f
        val matched = matchesCore(transformed, element, resolved) &&
            matchesStyle(element, blurOn, imageFill) &&
            matchesParticles(behindParticles, tree, particleClock, particleDensity)
        if (matched) return surface
        return rebuild(transformed, element, tree, resolved, imageFill)
    }

    private fun matchesCore(
        transformed: Modifier,
        element: CanvasElement,
        resolved: ResolvedCanvasState,
    ): Boolean {
        val sameNode = built && transformed === lastTransformed && element === lastElement
        val sameState = (resolved === lastResolved || resolved == lastResolved) && element.alpha == lastElementAlpha
        return sameNode && sameState
    }

    private fun matchesStyle(
        element: CanvasElement,
        blurOn: Boolean,
        imageFill: ImageFill?,
    ): Boolean {
        val cornerRadius = element.style.cornerRadius ?: 0f
        val borderWidth = element.style.borderWidth ?: 0f
        val sameBox = cornerRadius == lastCornerRadius && borderWidth == lastBorderWidth
        val sameLook = element.style.backdrop == lastBackdrop && blurOn == lastBlurOn && imageFill == lastImageFill
        return sameBox && sameLook
    }

    private fun matchesParticles(
        behindParticles: Boolean,
        tree: CanvasTree,
        clock: CanvasParticlesClock?,
        density: Float,
    ): Boolean {
        val sameMode = behindParticles == lastBehindParticles
        val sameAssets = tree.images === lastParticleImages && tree.premultiplied === lastPremultiplied
        val sameEnv = sameAssets && clock === lastParticleClock && density == lastParticleDensity
        return sameMode && (!behindParticles || sameEnv)
    }

    context(_: Composer)
    private fun rebuild(
        transformed: Modifier,
        element: CanvasElement,
        tree: CanvasTree,
        resolved: ResolvedCanvasState,
        imageFill: ImageFill?,
    ): Modifier {
        val elementAlpha = element.alpha
        val cornerRadius = element.style.cornerRadius ?: 0f
        val borderWidth = element.style.borderWidth ?: 0f
        val backdrop = element.style.backdrop
        val blurOn = backdrop != null && LocalCanvasBackdropBlur.current
        val behindParticles = element.particles?.placement == CanvasParticlePlacement.BehindContent
        val alphaAhead = behindParticles || backdrop != null
        val effectiveAlpha = (resolved.alpha * elementAlpha).coerceIn(0f, 1f)
        val faded = if (alphaAhead && effectiveAlpha < 1f) transformed.alpha(effectiveAlpha) else transformed
        val glass = faded.canvasBackdrop(backdrop, element.style.cornerRadius, blurOn)
        val base = if (behindParticles) glass.canvasParticlesBehind(element, tree) else glass
        beforeSurface = base
        surface = resolved.applySurface(
            base = base,
            cornerRadius = cornerRadius,
            borderWidth = borderWidth,
            imageFill = imageFill,
            applyAlpha = !alphaAhead,
            extraAlpha = elementAlpha,
        )
        built = true
        lastTransformed = transformed
        lastElement = element
        lastResolved = resolved
        lastElementAlpha = elementAlpha
        lastCornerRadius = cornerRadius
        lastBorderWidth = borderWidth
        lastBackdrop = backdrop
        lastBlurOn = blurOn
        lastBehindParticles = behindParticles
        lastImageFill = imageFill
        if (behindParticles) {
            lastParticleImages = tree.images
            lastPremultiplied = tree.premultiplied
            lastParticleClock = LocalCanvasParticlesClock.current
            lastParticleDensity = LocalCanvasDensity.current
        } else {
            lastParticleImages = null
            lastPremultiplied = null
            lastParticleClock = null
            lastParticleDensity = Float.NaN
        }
        return surface
    }

    fun clear() {
        built = false
        lastTransformed = null
        lastElement = null
        lastResolved = null
        lastElementAlpha = Float.NaN
        lastCornerRadius = Float.NaN
        lastBorderWidth = Float.NaN
        lastBackdrop = null
        lastBlurOn = false
        lastBehindParticles = false
        lastImageFill = null
        lastParticleImages = null
        lastPremultiplied = null
        lastParticleClock = null
        lastParticleDensity = Float.NaN
        beforeSurface = Modifier
        surface = Modifier
    }
}

/** Stage 3 modifier cache: hover, press point, tooltip pointer, drag, and window move/raise hooks. */
private class ElementInputModifierCache {
    private var built = false
    private var lastSurface: Modifier? = null
    private var lastElement: CanvasElement? = null
    private var lastInteractions: Any? = null
    private var lastDensity = Float.NaN
    private var lastUnits = Float.NaN
    private var lastFlags = 0
    private var lastTooltips: CanvasTooltips? = null
    private var lastTree: CanvasTree? = null
    private var styled: Modifier = Modifier

    fun update(
        surface: Modifier,
        element: CanvasElement,
        tree: CanvasTree,
        density: Float,
        units: Float,
    ): Modifier {
        val flags = inputFlags(element, tree)
        if (matchesSurface(surface, element, density, units) && matchesTreeInputs(tree, flags)) {
            return styled
        }
        val takesTaps = (flags and FLAG_TAKES_TAPS) != 0
        val hovered = surface
            .hoverable(element.interactions, blocksHitTest = takesTaps)
            .pressPoint(element, density, units)
            .tooltipPointer(element, tree.tooltips, units)
        styled = element.movedModifier(element.draggedModifier(hovered, tree, units), tree, units)
        built = true
        lastSurface = surface
        lastElement = element
        lastInteractions = element.interactions
        lastDensity = density
        lastUnits = units
        lastFlags = flags
        lastTooltips = if ((flags and FLAG_HAS_TOOLTIP) != 0) tree.tooltips else null
        lastTree = if ((flags and (FLAG_DRAGGABLE or FLAG_IS_MOVE_HANDLE)) != 0) tree else null
        return styled
    }

    private fun matchesSurface(
        surface: Modifier,
        element: CanvasElement,
        density: Float,
        units: Float,
    ): Boolean {
        val sameNode = built && surface === lastSurface && element === lastElement
        val sameMetrics = element.interactions === lastInteractions && density == lastDensity && units == lastUnits
        return sameNode && sameMetrics
    }

    private fun matchesTreeInputs(tree: CanvasTree, flags: Int): Boolean {
        val sameTooltip = (flags and FLAG_HAS_TOOLTIP) == 0 || tree.tooltips === lastTooltips
        val sameTree = (flags and (FLAG_DRAGGABLE or FLAG_IS_MOVE_HANDLE)) == 0 || tree === lastTree
        return flags == lastFlags && sameTooltip && sameTree
    }

    private fun inputFlags(element: CanvasElement, tree: CanvasTree): Int {
        var flags = 0
        if (element.takesTaps) flags = flags or FLAG_TAKES_TAPS
        if (element.tooltip.isNotEmpty()) flags = flags or FLAG_HAS_TOOLTIP
        if (element.draggable) flags = flags or FLAG_DRAGGABLE
        if (tree.windows.handleOf(element) != null) flags = flags or FLAG_IS_WINDOW
        if (tree.windows.windowOf(element) != null) flags = flags or FLAG_IS_MOVE_HANDLE
        return flags
    }

    fun clear() {
        built = false
        lastSurface = null
        lastElement = null
        lastInteractions = null
        lastDensity = Float.NaN
        lastUnits = Float.NaN
        lastFlags = 0
        lastTooltips = null
        lastTree = null
        styled = Modifier
    }
}

private const val FLAG_TAKES_TAPS = 1
private const val FLAG_HAS_TOOLTIP = 2
private const val FLAG_DRAGGABLE = 4
private const val FLAG_IS_WINDOW = 8
private const val FLAG_IS_MOVE_HANDLE = 16

/** Reused unboxed placement listener for one canvas element; cleared when the element leaves composition. */
private class CanvasElementPlacedListener : OnPlacedListener {
    private var element: CanvasElement? = null
    private var origin: CanvasOrigin? = null
    private var units: Float = 1f

    fun update(element: CanvasElement, origin: CanvasOrigin, units: Float) {
        this.element = element
        this.origin = origin
        this.units = units
    }

    fun clear() {
        element = null
        origin = null
    }

    override fun onPlaced(x: Int, y: Int, width: Int, height: Int) {
        val currentElement = element ?: return
        val currentOrigin = origin ?: return
        val u = units
        val bx = (x - currentOrigin.x) / u
        val by = (y - currentOrigin.y) / u
        val bw = width / u
        val bh = height / u
        val existing = currentElement.placedBounds
        val sameOrigin = existing != null && existing.x == bx && existing.y == by
        val sameSize = existing != null && existing.width == bw && existing.height == bh
        val bounds = if (sameOrigin && sameSize) existing else Rectangle(bx, by, bw, bh)
        currentElement.screenBounds = bounds
        currentElement.placedBounds = bounds
    }
}
