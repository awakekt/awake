/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase

import com.awakekt.awake.asset.shaders.RenderPlan
import com.awakekt.awake.core.animation.SplineStretchMode
import com.awakekt.awake.engine.platform.HeadlessSurface
import com.awakekt.awake.engine.platform.lifecycle.AwakeAppLifecycle
import com.awakekt.awake.render.capture.PixelMap
import com.awakekt.awake.render.passes.uniforms.RenderDebugView
import com.awakekt.awake.render.renderer.Renderer
import com.awakekt.awake.render.testing.comparePixels
import com.awakekt.awake.render.testing.writePng
import com.awakekt.awake.showcase.app.EngineShowcaseRenderPlan
import com.awakekt.awake.showcase.app.engineShowcaseApp
import com.awakekt.awake.showcase.examples.FkVsIkExampleDriver
import com.awakekt.awake.showcase.examples.FkVsIkLayoutMode
import com.awakekt.awake.showcase.examples.FkVsIkMeshPreset
import com.awakekt.awake.showcase.examples.FkVsIkMotionPreset
import com.awakekt.awake.showcase.examples.FkVsIkRigAuditPreset
import com.awakekt.awake.showcase.examples.FkVsIkSolverMode
import com.awakekt.awake.vulkan.application.VulkanEngine
import kotlinx.coroutines.runBlocking
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Headless Vulkan verification and pixel-diff harness for the `fk-vs-ik` showcase.
 *
 * Boots the real [EngineShowcaseRenderPlan] on a [HeadlessSurface], verifies Segmented FK vs.
 * Spline/Ribbon, Two-Bone, FABRIK, and constrained CCD IK plus live `Skeleton.validate` +
 * `Skeleton.detectProfile` rig diagnostics, and exports comparison stills/GIF frames when
 * `-Dawake.capture.fkVsIkDir=<path>` (or `AWAKE_CAPTURE_FK_VS_IK_DIR`) is set.
 */
@Suppress("TooManyFunctions")
class FkVsIkSceneFrameTest {
    /**
     * Renders both Tube and Flat Ribbon side-by-side scenes through the full showcase pipeline and
     * verifies Spline/Ribbon, Two-Bone, FABRIK, and CCD IK tracking alongside live rig fault markers.
     */
    @Test
    fun sideBySideSolversAndRigAuditRenderAndTrackTargets(): Unit = runBlocking {
        configureSideBySide()
        val captureDir = captureDirectory()
        val app = engineShowcaseApp(initialShowcaseId = SHOWCASE_ID)
        val engine = HeadlessPlanEngine(app, EngineShowcaseRenderPlan)
        val renderer = engine.boot(HeadlessSurface(WIDTH, HEIGHT))
        try {
            app.ready(renderer)
            verifySplineAndRibbonSideBySide(app, renderer, captureDir)
            verifyLimbSolversAndRigFaults(app, renderer, captureDir)
            verifyAimFootLodAndQuad(app, renderer, captureDir)
        } finally {
            FkVsIkExampleDriver.resetDefaults()
            app.dispose()
            renderer.destroy()
        }
    }

    /**
     * Renders Segmented FK alone and Spline/Ribbon IK alone at the exact same center origin (`x = 0`)
     * with guides off, then runs [comparePixels] to quantify their deformation difference.
     *
     * Negative control: rendering FK twice at identical state yields `diffPixelCount == 0`.
     */
    @Test
    fun overlaidFkVsIkProducesMeasuredPixelDiff(): Unit = runBlocking {
        configureOverlaidDiff()
        val captureDir = captureDirectory()
        val app = engineShowcaseApp(initialShowcaseId = SHOWCASE_ID)
        val engine = HeadlessPlanEngine(app, EngineShowcaseRenderPlan)
        val renderer = engine.boot(HeadlessSurface(WIDTH, HEIGHT))
        try {
            app.ready(renderer)
            assertOverlaidDiff(app, renderer, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, "tube-sbend", captureDir, checkNegativeControl = true)
            assertOverlaidDiff(app, renderer, FkVsIkMeshPreset.Ribbon, FkVsIkMotionPreset.SBendTwist, "ribbon-sbend", captureDir, checkNegativeControl = false)
            assertOverlaidDiff(app, renderer, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.StretchSquash, "tube-stretch", captureDir, checkNegativeControl = false)
        } finally {
            FkVsIkExampleDriver.resetDefaults()
            app.dispose()
            renderer.destroy()
        }
    }

    /**
     * Captures animated side-by-side PNG sequences for GIF encoding when `-Dawake.capture.fkVsIkDir=<path>`
     * or `AWAKE_CAPTURE_FK_VS_IK_DIR` is set; otherwise exits immediately.
     */
    @Test
    fun capturesAnimatedMotionFramesWhenPropertyIsSet(): Unit = runBlocking {
        val captureDir = captureDirectory() ?: return@runBlocking
        configureSideBySide()
        val app = engineShowcaseApp(initialShowcaseId = SHOWCASE_ID)
        val engine = HeadlessPlanEngine(app, EngineShowcaseRenderPlan)
        val renderer = engine.boot(HeadlessSurface(GIF_WIDTH, GIF_HEIGHT))
        try {
            app.ready(renderer)
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-tube-sbend"))
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.StretchSquash, File(captureDir, "frames-tube-stretch"))
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.Ribbon, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-ribbon-sbend"))
            captureClip(app, renderer, FkVsIkSolverMode.TwoBone, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-two-bone"))
            captureClip(app, renderer, FkVsIkSolverMode.Fabrik, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-fabrik"))
            captureClip(app, renderer, FkVsIkSolverMode.Ccd, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-ccd"))
            captureClip(app, renderer, FkVsIkSolverMode.LookAt, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-look-at"))
            captureClip(app, renderer, FkVsIkSolverMode.FootPlacement, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-foot-placement"))
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.TubeLod, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-skinned-lod"))
            FkVsIkExampleDriver.showWireframeOverlay = false
            FkVsIkExampleDriver.showQuadWireframe = true
            FkVsIkExampleDriver.shadingView = RenderDebugView.Clay
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-quad-wire"))
            captureClip(app, renderer, FkVsIkSolverMode.SplineRibbon, FkVsIkMeshPreset.TubeQuadLod, FkVsIkMotionPreset.SBendTwist, File(captureDir, "frames-quad-lod"))
            FkVsIkExampleDriver.showQuadWireframe = false
            FkVsIkExampleDriver.showWireframeOverlay = true
            FkVsIkExampleDriver.shadingView = RenderDebugView.Off
        } finally {
            FkVsIkExampleDriver.resetDefaults()
            app.dispose()
            renderer.destroy()
        }
    }

    private suspend fun verifySplineAndRibbonSideBySide(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        captureDir: File?,
    ) {
        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.SplineRibbon
        FkVsIkExampleDriver.rigAuditPreset = FkVsIkRigAuditPreset.ActiveRig
        val tubeSBend = captureVariant(app, renderer, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, RenderDebugView.Off, captureDir, "side-by-side-tube-sbend.png")
        assertTipErrors("S-Bend", MIN_FK_TIP_ERROR)
        assertBothHalvesVisible(tubeSBend, "Spline S-Bend")
        assertEquals(0, FkVsIkExampleDriver.rigAuditReport.errorCount)
        assertEquals("SplineChain", FkVsIkExampleDriver.rigAuditReport.profileName)

        captureVariant(app, renderer, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.StretchSquash, RenderDebugView.Off, captureDir, "side-by-side-tube-stretch.png")
        assertTipErrors("Stretch", 1.2f)

        captureVariant(app, renderer, FkVsIkMeshPreset.Ribbon, FkVsIkMotionPreset.SBendTwist, RenderDebugView.Off, captureDir, "side-by-side-ribbon-sbend.png")
        captureVariant(app, renderer, FkVsIkMeshPreset.Ribbon, FkVsIkMotionPreset.SBendTwist, RenderDebugView.Clay, captureDir, "side-by-side-ribbon-clay.png")
        captureVariant(app, renderer, FkVsIkMeshPreset.Tube, FkVsIkMotionPreset.SBendTwist, RenderDebugView.JointWeights, captureDir, "side-by-side-tube-weights.png")
    }

    private suspend fun verifyLimbSolversAndRigFaults(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        captureDir: File?,
    ) {
        FkVsIkExampleDriver.meshPreset = FkVsIkMeshPreset.Tube
        FkVsIkExampleDriver.motionPreset = FkVsIkMotionPreset.SBendTwist
        FkVsIkExampleDriver.shadingView = RenderDebugView.Off

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.TwoBone
        val twoBoneFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(twoBoneFrame, File(it, "side-by-side-two-bone.png")) }
        assertTipErrors("Two-Bone", MIN_FK_TIP_ERROR)
        assertBothHalvesVisible(twoBoneFrame, "Two-Bone")

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.Fabrik
        val fabrikFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(fabrikFrame, File(it, "side-by-side-fabrik.png")) }
        assertTipErrors("FABRIK", MIN_FK_TIP_ERROR)
        assertBothHalvesVisible(fabrikFrame, "FABRIK")

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.Ccd
        val ccdFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(ccdFrame, File(it, "side-by-side-ccd.png")) }
        assertTipErrors("CCD", MIN_FK_TIP_ERROR)
        assertBothHalvesVisible(ccdFrame, "CCD")

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.Fabrik
        FkVsIkExampleDriver.rigAuditPreset = FkVsIkRigAuditPreset.InjectFaults
        val faultFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(faultFrame, File(it, "side-by-side-rig-faults.png")) }
        assertTrue(FkVsIkExampleDriver.rigAuditReport.errorCount > 0, "Expected injected rig faults to report errors.")
        assertTrue(FkVsIkExampleDriver.rigAuditReport.flaggedBoneIndices.isNotEmpty(), "Expected injected faults to highlight bones.")
    }

    private suspend fun verifyAimFootLodAndQuad(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        captureDir: File?,
    ) {
        FkVsIkExampleDriver.rigAuditPreset = FkVsIkRigAuditPreset.ActiveRig
        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.LookAt
        val lookAtFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(lookAtFrame, File(it, "side-by-side-look-at.png")) }
        assertTrue(FkVsIkExampleDriver.ikTipErrorMeters < 0.10f, "LookAt aim error too high: ${FkVsIkExampleDriver.ikTipErrorMeters} rad")
        assertBothHalvesVisible(lookAtFrame, "LookAt")

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.FootPlacement
        val footFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(footFrame, File(it, "side-by-side-foot-placement.png")) }
        assertTrue(FkVsIkExampleDriver.ikTipErrorMeters < 0.05f, "FootPlacement error too high: ${FkVsIkExampleDriver.ikTipErrorMeters}m")
        assertTrue(FkVsIkExampleDriver.fkTipErrorMeters > 0.15f, "Expected FK feet to drift off sloped ground, got ${FkVsIkExampleDriver.fkTipErrorMeters}m")
        assertBothHalvesVisible(footFrame, "FootPlacement")

        FkVsIkExampleDriver.solverMode = FkVsIkSolverMode.SplineRibbon
        FkVsIkExampleDriver.meshPreset = FkVsIkMeshPreset.TubeLod
        val lodFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(lodFrame, File(it, "side-by-side-skinned-lod.png")) }
        assertBothHalvesVisible(lodFrame, "Skinned LOD")

        FkVsIkExampleDriver.meshPreset = FkVsIkMeshPreset.Tube
        FkVsIkExampleDriver.showWireframeOverlay = false
        FkVsIkExampleDriver.showQuadWireframe = true
        FkVsIkExampleDriver.shadingView = RenderDebugView.Clay
        val quadFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(quadFrame, File(it, "side-by-side-quad-wire.png")) }
        assertBothHalvesVisible(quadFrame, "Quad Wireframe")

        FkVsIkExampleDriver.meshPreset = FkVsIkMeshPreset.TubeQuadLod
        val quadLodFrame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(quadLodFrame, File(it, "side-by-side-quad-lod.png")) }
        assertBothHalvesVisible(quadLodFrame, "Quad-Chord LOD")
        FkVsIkExampleDriver.showQuadWireframe = false
        FkVsIkExampleDriver.showWireframeOverlay = true
        FkVsIkExampleDriver.shadingView = RenderDebugView.Off
    }

    private fun configureSideBySide() {
        FkVsIkExampleDriver.resetDefaults()
        FkVsIkExampleDriver.playing = false
        FkVsIkExampleDriver.layoutMode = FkVsIkLayoutMode.SideBySide
        FkVsIkExampleDriver.stretchMode = SplineStretchMode.StretchVolumePreserving
        FkVsIkExampleDriver.showWireframeOverlay = true
        FkVsIkExampleDriver.showGuides = true
        FkVsIkExampleDriver.showRigSkeletons = true
        FkVsIkExampleDriver.phase = 0.25f
    }

    private fun configureOverlaidDiff() {
        FkVsIkExampleDriver.resetDefaults()
        FkVsIkExampleDriver.playing = false
        FkVsIkExampleDriver.showWireframeOverlay = false
        FkVsIkExampleDriver.showGuides = false
        FkVsIkExampleDriver.showRigSkeletons = false
        FkVsIkExampleDriver.shadingView = RenderDebugView.Off
        FkVsIkExampleDriver.stretchMode = SplineStretchMode.StretchVolumePreserving
        FkVsIkExampleDriver.phase = 0.25f
    }

    @Suppress("LongParameterList")
    private suspend fun captureVariant(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        mesh: FkVsIkMeshPreset,
        motion: FkVsIkMotionPreset,
        view: RenderDebugView,
        captureDir: File?,
        fileName: String,
    ): ByteArray {
        FkVsIkExampleDriver.meshPreset = mesh
        FkVsIkExampleDriver.motionPreset = motion
        FkVsIkExampleDriver.shadingView = view
        val frame = renderSettledFrame(app, renderer)
        captureDir?.let { writeViewportPng(frame, File(it, fileName)) }
        return frame
    }

    private fun assertBothHalvesVisible(frame: ByteArray, label: String) {
        assertTrue(countNonBackgroundPixels(frame, 0, WIDTH / 2) > MIN_SIDE_PIXELS, "Left (FK) half missing pixels on $label.")
        assertTrue(countNonBackgroundPixels(frame, WIDTH / 2, WIDTH) > MIN_SIDE_PIXELS, "Right (IK) half missing pixels on $label.")
    }

    private fun assertTipErrors(label: String, minFkError: Float) {
        assertTrue(
            FkVsIkExampleDriver.ikTipErrorMeters < MAX_IK_TIP_ERROR,
            "IK tip error too high on $label: ${FkVsIkExampleDriver.ikTipErrorMeters}m",
        )
        assertTrue(
            FkVsIkExampleDriver.fkTipErrorMeters > minFkError,
            "Expected rigid FK tip drift > ${minFkError}m on $label, got ${FkVsIkExampleDriver.fkTipErrorMeters}m",
        )
    }

    @Suppress("LongParameterList")
    private suspend fun assertOverlaidDiff(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        mesh: FkVsIkMeshPreset,
        motion: FkVsIkMotionPreset,
        key: String,
        captureDir: File?,
        checkNegativeControl: Boolean,
    ) {
        FkVsIkExampleDriver.meshPreset = mesh
        FkVsIkExampleDriver.motionPreset = motion
        FkVsIkExampleDriver.layoutMode = FkVsIkLayoutMode.FkOnly
        val fkPixels = viewportSlice(renderSettledFrame(app, renderer))
        if (checkNegativeControl) {
            val fkControl = viewportSlice(renderSettledFrame(app, renderer))
            val controlDiff = comparePixels(fkPixels, fkControl, toleranceParChannel = 0)
            assertEquals(0, controlDiff.diffPixelCount, "Negative control failed: identical FK frames differed by ${controlDiff.diffPixelCount} pixels.")
        }
        FkVsIkExampleDriver.layoutMode = FkVsIkLayoutMode.IkOnly
        val ikPixels = viewportSlice(renderSettledFrame(app, renderer))
        val diff = comparePixels(fkPixels, ikPixels, toleranceParChannel = 2)
        println("FK_VS_IK_DIFF $key diffPixels=${diff.diffPixelCount}/${WIDTH * VIEWPORT_HEIGHT} maxChannel=${diff.maxChannelDiff}")
        assertTrue(
            diff.diffPixelCount > MIN_DIFF_PIXELS,
            "Expected substantial pixel diff for $key between overlaid FK and Spline/Ribbon IK, got ${diff.diffPixelCount}",
        )
        if (captureDir != null) {
            val beforeDir = File(captureDir, "before").apply { mkdirs() }
            val afterDir = File(captureDir, "after").apply { mkdirs() }
            PixelMap(WIDTH, VIEWPORT_HEIGHT, fkPixels.copyOf()).writePng(File(beforeDir, "$key.png"))
            PixelMap(WIDTH, VIEWPORT_HEIGHT, ikPixels.copyOf()).writePng(File(afterDir, "$key.png"))
        }
    }

    @Suppress("LongParameterList")
    private suspend fun captureClip(
        app: AwakeAppLifecycle,
        renderer: Renderer,
        solver: FkVsIkSolverMode,
        mesh: FkVsIkMeshPreset,
        motion: FkVsIkMotionPreset,
        outDir: File,
    ) {
        outDir.mkdirs()
        FkVsIkExampleDriver.solverMode = solver
        FkVsIkExampleDriver.meshPreset = mesh
        FkVsIkExampleDriver.motionPreset = motion
        FkVsIkExampleDriver.rigAuditPreset = FkVsIkRigAuditPreset.ActiveRig
        for (i in 0 until GIF_FRAME_COUNT) {
            FkVsIkExampleDriver.phase = i.toFloat() / GIF_FRAME_COUNT
            // Two zero-delta steps ensure debug lines uploaded after draw() land in the presented frame.
            app.update(0f, GIF_WIDTH.toFloat(), GIF_HEIGHT.toFloat())
            app.update(0f, GIF_WIDTH.toFloat(), GIF_HEIGHT.toFloat())
            val pixels = renderer.readPresentedPixels().data
            val cropped = pixels.copyOfRange(TOOLBAR_CROP_Y * GIF_WIDTH * 4, GIF_HEIGHT * GIF_WIDTH * 4)
            val name = "frame-${i.toString().padStart(4, '0')}.png"
            PixelMap(GIF_WIDTH, GIF_HEIGHT - TOOLBAR_CROP_Y, cropped).writePng(File(outDir, name))
        }
    }

    private suspend fun renderSettledFrame(app: AwakeAppLifecycle, renderer: Renderer): ByteArray {
        app.update(0f, WIDTH.toFloat(), HEIGHT.toFloat())
        app.update(0f, WIDTH.toFloat(), HEIGHT.toFloat())
        return renderer.readPresentedPixels().data.copyOf()
    }

    private fun viewportSlice(pixels: ByteArray): ByteArray =
        pixels.copyOfRange(TOOLBAR_CROP_Y * WIDTH * 4, HEIGHT * WIDTH * 4)

    private fun writeViewportPng(pixels: ByteArray, file: File) {
        PixelMap(WIDTH, VIEWPORT_HEIGHT, viewportSlice(pixels)).writePng(file)
    }

    private fun countNonBackgroundPixels(pixels: ByteArray, startX: Int, endX: Int): Int {
        // Sample just below the top toolbar as clear-color reference.
        val refOff = (TOOLBAR_CROP_Y * WIDTH + 4) * 4
        val bgR = pixels[refOff].toInt() and 0xFF
        val bgG = pixels[refOff + 1].toInt() and 0xFF
        val bgB = pixels[refOff + 2].toInt() and 0xFF
        var count = 0
        for (y in TOOLBAR_CROP_Y until HEIGHT - 20) {
            for (x in startX until endX) {
                val off = (y * WIDTH + x) * 4
                val dr = kotlin.math.abs((pixels[off].toInt() and 0xFF) - bgR)
                val dg = kotlin.math.abs((pixels[off + 1].toInt() and 0xFF) - bgG)
                val db = kotlin.math.abs((pixels[off + 2].toInt() and 0xFF) - bgB)
                if (dr + dg + db > 35) count++
            }
        }
        return count
    }

    private fun captureDirectory(): File? =
        (System.getProperty(CAPTURE_DIR_PROPERTY) ?: System.getenv(CAPTURE_DIR_ENV))
            ?.takeIf { it.isNotBlank() }
            ?.let { File(it).apply { mkdirs() } }

    private class HeadlessPlanEngine(
        lifecycle: AwakeAppLifecycle,
        plan: RenderPlan,
    ) : VulkanEngine(lifecycle, plan) {
        suspend fun boot(surface: HeadlessSurface): Renderer = createBackendResources(surface).renderer
    }

    private companion object {
        const val SHOWCASE_ID = "fk-vs-ik"
        const val CAPTURE_DIR_PROPERTY = "awake.capture.fkVsIkDir"
        const val CAPTURE_DIR_ENV = "AWAKE_CAPTURE_FK_VS_IK_DIR"

        // Compact width (< 768dp) keeps the showcase sidebar collapsed so the 3D scene stays unobstructed.
        const val WIDTH = 720
        const val HEIGHT = 480
        const val TOOLBAR_CROP_Y = 56
        const val VIEWPORT_HEIGHT = HEIGHT - TOOLBAR_CROP_Y
        const val GIF_WIDTH = 640
        const val GIF_HEIGHT = 400
        const val GIF_FRAME_COUNT = 36
        const val MAX_IK_TIP_ERROR = 0.05f
        const val MIN_FK_TIP_ERROR = 0.35f
        const val MIN_SIDE_PIXELS = 2_500
        const val MIN_DIFF_PIXELS = 4_000
    }
}
