/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.scene.runtime

import com.awakekt.awake.compose.di.LocalContainer
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.runtime.DisposableEffect
import com.awakekt.awake.compose.runtime.current
import com.awakekt.awake.compose.runtime.remember
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.ModifierNodeElement
import com.awakekt.awake.compose.ui.graphics.drawscope.DrawScope
import com.awakekt.awake.compose.ui.layout.Layout
import com.awakekt.awake.compose.ui.layout.Measurable
import com.awakekt.awake.compose.ui.layout.MeasurePolicy
import com.awakekt.awake.compose.ui.layout.MeasureResult
import com.awakekt.awake.compose.ui.layout.MeasureScope
import com.awakekt.awake.compose.ui.layout.PlacementScope
import com.awakekt.awake.compose.ui.node.DrawModifierNode
import com.awakekt.awake.compose.ui.platform.FrameClock
import com.awakekt.awake.compose.ui.platform.LocalFrameClock
import com.awakekt.awake.compose.ui.unit.Constraints
import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.di.getOrNull
import com.awakekt.awake.ecs.Entity
import com.awakekt.awake.scene.canvas.CanvasViews
import com.awakekt.awake.ui.canvas.CanvasElement
import com.awakekt.awake.ui.canvas.CanvasElementKind
import com.awakekt.awake.ui.canvas.CanvasView
import com.awakekt.awake.ui.canvas.CanvasViewRefresh

/**
 * Renders the offscreen 3D camera output of [camera] from [views] directly into a Compose layout
 * box at its exact measured pixel dimensions.
 *
 * Requests the render-target texture during the Draw phase rather than composing during Measure,
 * preserving `ComposeHost.skipUnchangedComposition` and `ComposeHost.skipUnchangedMeasure` while
 * keeping the underlying [CanvasViews] target cached and alive across frames. Supports both opaque
 * (black-backed) and [transparent] alpha-composited rendering as well as [CanvasViewRefresh.Always]
 * and [CanvasViewRefresh.OnRequest] refresh modes.
 *
 * @param views Offscreen view provider for the world containing [camera].
 * @param camera Entity carrying a [com.awakekt.awake.scene.rendering.Camera] component.
 * @param transparent When `true`, clears the offscreen target to transparent without sky so the UI
 *   behind this viewport shows through uncovered pixels.
 * @param refresh Controls whether the offscreen target redraws every frame or only when shown,
 *   resized, or explicitly invalidated.
 * @param modifier Layout, sizing, clipping, and pointer modifiers applied to the viewport box.
 */
context(_: Composer)
fun SceneViewport(
    views: CanvasViews,
    camera: Entity,
    transparent: Boolean = false,
    refresh: CanvasViewRefresh = CanvasViewRefresh.Always,
    modifier: Modifier = Modifier,
) {
    val state = remember { SceneViewportState() }
    val drawModifier = state.modifierFor(views, camera, transparent, refresh, LocalFrameClock.current)
    Layout(
        nodeType = SceneViewportNodeType,
        modifier = modifier.then(drawModifier),
        measurePolicy = SceneViewportMeasurePolicy,
    )
}

/**
 * Renders [camera] from an [EmbeddedScene] directly into a Compose layout box.
 *
 * Defaults to [EmbeddedScene.camera] and throws [IllegalStateException] if [camera] is omitted on
 * an [EmbeddedScene] configured without a default camera.
 *
 * @param scene Embedded scene whose [EmbeddedScene.views] provide the offscreen camera texture.
 * @param camera Camera entity in [EmbeddedScene.world] to render.
 * @param transparent When `true`, clears the offscreen target to transparent without sky.
 * @param refresh Controls whether the offscreen target redraws every frame or only on request.
 * @param modifier Layout, sizing, clipping, and pointer modifiers applied to the viewport box.
 */
context(_: Composer)
fun SceneViewport(
    scene: EmbeddedScene,
    camera: Entity = checkNotNull(scene.camera) {
        "EmbeddedScene has no default camera; configure camera(...) in EmbeddedSceneSpec or pass an explicit camera entity."
    },
    transparent: Boolean = false,
    refresh: CanvasViewRefresh = CanvasViewRefresh.Always,
    modifier: Modifier = Modifier,
) {
    SceneViewport(
        views = scene.views,
        camera = camera,
        transparent = transparent,
        refresh = refresh,
        modifier = modifier,
    )
}

/**
 * Creates and remembers an [EmbeddedScene] scoped to the current composition slot, closing it
 * automatically via [DisposableEffect] whenever [key] or the resolved [EmbeddedSceneHost] changes
 * or when this composable leaves composition.
 *
 * When [host] is `null`, resolves [EmbeddedSceneHost] from the ambient [LocalContainer]; returns
 * `null` safely if no host is bound (such as in standalone UI previews or unit tests without a
 * scene runtime).
 *
 * @param key Cache key identifying the scene instance; changing it closes the previous scene and
 *   creates a new one.
 * @param host Explicit [EmbeddedSceneHost], or `null` to resolve from [LocalContainer].
 * @param configure Declarative configuration applied when creating the [EmbeddedScene].
 * @return The remembered [EmbeddedScene], or `null` if no [EmbeddedSceneHost] is available.
 */
context(_: Composer)
fun rememberEmbeddedScene(
    key: Any? = Unit,
    host: EmbeddedSceneHost? = null,
    configure: EmbeddedSceneSpec.() -> Unit = {},
): EmbeddedScene? {
    val resolvedHost = host ?: LocalContainer.current?.getOrNull()
    val scene = remember(resolvedHost, key) { resolvedHost?.create(configure) }
    DisposableEffect(resolvedHost, key, scene) {
        onDispose { scene?.close() }
    }
    return scene
}

private object SceneViewportNodeType

private val PlaceNothing: PlacementScope.() -> Unit = {}

private object SceneViewportMeasurePolicy : MeasurePolicy {
    override fun MeasureScope.measure(
        measurables: List<Measurable>,
        constraints: Constraints,
    ): MeasureResult = layout(constraints.minWidth, constraints.minHeight, place = PlaceNothing)
}

/**
 * Retains the stable [CanvasElement] handle (used as the [CanvasViews] cache key) and caches the
 * [ModifierNodeElement] across recompositions so unchanged passes allocate nothing while parameter
 * changes still invalidate retained draw nodes.
 */
private class SceneViewportState {
    private val element: CanvasElement = CanvasElement().apply {
        kind = CanvasElementKind.View
        view = CanvasView.Default
    }
    private var lastViews: CanvasViews? = null
    private var lastCameraPacked: Long = 0L
    private var hasCamera = false
    private var lastTransparent = false
    private var lastRefresh: CanvasViewRefresh = CanvasViewRefresh.Always
    private var lastClock: FrameClock? = null
    private var cachedModifier: Modifier = Modifier

    fun modifierFor(
        views: CanvasViews,
        camera: Entity,
        transparent: Boolean,
        refresh: CanvasViewRefresh,
        clock: FrameClock,
    ): Modifier {
        if (matchesCached(views, camera, transparent, refresh, clock)) {
            return cachedModifier
        }
        val currentView = element.view
        if (currentView == null || currentView.transparent != transparent || currentView.refresh != refresh) {
            element.view = CanvasView(transparent = transparent, refresh = refresh)
        }
        lastViews = views
        lastCameraPacked = camera.packed
        hasCamera = true
        lastTransparent = transparent
        lastRefresh = refresh
        lastClock = clock
        val next = SceneViewportDrawElement(element, views, camera, transparent, refresh, clock)
        cachedModifier = next
        return next
    }

    private fun matchesCached(
        views: CanvasViews,
        camera: Entity,
        transparent: Boolean,
        refresh: CanvasViewRefresh,
        clock: FrameClock,
    ): Boolean = hasCamera &&
        matchesTarget(views, camera, clock) &&
        matchesOptions(transparent, refresh)

    private fun matchesTarget(views: CanvasViews, camera: Entity, clock: FrameClock): Boolean =
        lastViews === views && lastCameraPacked == camera.packed && lastClock === clock

    private fun matchesOptions(transparent: Boolean, refresh: CanvasViewRefresh): Boolean =
        lastTransparent == transparent && lastRefresh == refresh
}

private class SceneViewportDrawElement(
    private val element: CanvasElement,
    private val views: CanvasViews,
    private val camera: Entity,
    private val transparent: Boolean,
    private val refresh: CanvasViewRefresh,
    private val clock: FrameClock,
) : ModifierNodeElement<SceneViewportDrawNode>() {
    override fun create(): SceneViewportDrawNode = SceneViewportDrawNode()

    override fun update(node: SceneViewportDrawNode) {
        node.element = element
        node.views = views
        node.camera = camera
        node.transparent = transparent
        node.clock = clock
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is SceneViewportDrawElement) return false
        return sameTarget(other) && sameOptions(other)
    }

    private fun sameTarget(other: SceneViewportDrawElement): Boolean =
        element === other.element && views === other.views && camera == other.camera

    private fun sameOptions(other: SceneViewportDrawElement): Boolean =
        transparent == other.transparent && refresh == other.refresh && clock === other.clock

    override fun hashCode(): Int {
        var result = element.hashCode()
        result = 31 * result + views.hashCode()
        result = 31 * result + camera.hashCode()
        result = 31 * result + transparent.hashCode()
        result = 31 * result + refresh.hashCode()
        result = 31 * result + clock.hashCode()
        return result
    }

    override fun toString(): String = "SceneViewport(camera=$camera, transparent=$transparent, refresh=$refresh)"
}

private class SceneViewportDrawNode :
    Modifier.Node(),
    DrawModifierNode {
    lateinit var element: CanvasElement
    lateinit var views: CanvasViews
    var camera: Entity = Entity(0L)
    var transparent: Boolean = false
    lateinit var clock: FrameClock

    override fun DrawScope.draw(drawContent: () -> Unit) {
        // Read frame time inside Draw (never Compose or Measure) so skipUnchangedComposition and
        // skipUnchangedMeasure still skip unchanged frames while retainUnchangedDraw keeps calling
        // CanvasViews each frame so the host does not evict an active RenderTarget.
        clock.totalSeconds
        if (width >= 1 && height >= 1) {
            val picture = views.texture(element, camera, width, height)
            if (picture != null) {
                clipped {
                    if (!transparent) drawRect(0f, 0f, width.toFloat(), height.toFloat(), Color.Black)
                    drawTexture(picture, premultiplied = true)
                }
            }
        }
        drawContent()
    }

    override fun toString(): String = "SceneViewportDrawNode()"
}
