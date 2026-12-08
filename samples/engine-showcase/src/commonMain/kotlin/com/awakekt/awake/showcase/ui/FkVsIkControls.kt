/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
@file:Suppress("FunctionNaming", "ktlint:standard:function-naming")

package com.awakekt.awake.showcase.ui

import com.awakekt.awake.compose.foundation.layout.padding
import com.awakekt.awake.compose.foundation.layout.width
import com.awakekt.awake.compose.runtime.Composer
import com.awakekt.awake.compose.ui.Modifier
import com.awakekt.awake.compose.ui.unit.dp
import com.awakekt.awake.core.animation.RigProblemSeverity
import com.awakekt.awake.core.animation.SplineStretchMode
import com.awakekt.awake.render.passes.uniforms.RenderDebugView
import com.awakekt.awake.showcase.examples.FkVsIkExampleDriver
import com.awakekt.awake.showcase.examples.FkVsIkMeshPreset
import com.awakekt.awake.showcase.examples.FkVsIkMotionPreset
import com.awakekt.awake.showcase.examples.FkVsIkRigAuditPreset
import com.awakekt.awake.showcase.examples.FkVsIkSolverMode
import com.awakekt.awake.ui.shadcn.components.ShadcnTabs
import com.awakekt.awake.ui.shadcn.components.ShadcnText
import com.awakekt.awake.ui.shadcn.components.ShadcnTextVariant
import kotlin.math.roundToInt

private val GAP = 6.dp
private val TABS_WIDTH = 236.dp
private const val MAX_VISIBLE_PROBLEMS = 3

/** Interactive controls for the Segmented FK (left) vs. selectable IK solver (right) showcase. */
context(_: Composer)
internal fun FkVsIkControls() {
    ShadcnText(
        "Left: Segmented FK  ·  Right: ${FkVsIkExampleDriver.solverMode.label} IK",
        modifier = Modifier.padding(top = GAP),
        variant = ShadcnTextVariant.Muted,
    )
    MetricsReadout()
    SolverModeTabs()
    MeshPresetTabs()
    MotionPresetTabs()
    if (FkVsIkExampleDriver.solverMode == FkVsIkSolverMode.SplineRibbon) {
        StretchModeTabs()
    }
    ShadingViewTabs()
    RigAuditSection()
    Toggle(
        label = "Play motion",
        tag = ShowcaseDebugTags.FK_IK_PLAY,
        checked = FkVsIkExampleDriver.playing,
        onChange = { FkVsIkExampleDriver.playing = it },
    )
    FloatSliderField(
        label = "Phase",
        value = FkVsIkExampleDriver.phase,
        min = 0f,
        max = 1f,
        steps = 100,
        tag = ShowcaseDebugTags.FK_IK_PHASE,
        format = { "${(it * 100f).roundToInt()}%" },
        onValueChange = {
            FkVsIkExampleDriver.playing = false
            FkVsIkExampleDriver.phase = it
        },
    )
    Toggle(
        label = "Edge wireframe overlay",
        tag = ShowcaseDebugTags.FK_IK_EDGES,
        checked = FkVsIkExampleDriver.showWireframeOverlay,
        onChange = { FkVsIkExampleDriver.showWireframeOverlay = it },
    )
    Toggle(
        label = "Quad wireframe (MeshQuadrangulator)",
        tag = ShowcaseDebugTags.FK_IK_QUAD_WIRE,
        checked = FkVsIkExampleDriver.showQuadWireframe,
        onChange = { FkVsIkExampleDriver.showQuadWireframe = it },
    )
    Toggle(
        label = "IK targets & guides",
        tag = ShowcaseDebugTags.FK_IK_GUIDES,
        checked = FkVsIkExampleDriver.showGuides,
        onChange = { FkVsIkExampleDriver.showGuides = it },
    )
    Toggle(
        label = "Rig skeletons",
        tag = ShowcaseDebugTags.FK_IK_SKELETONS,
        checked = FkVsIkExampleDriver.showRigSkeletons,
        onChange = { FkVsIkExampleDriver.showRigSkeletons = it },
    )
}

context(_: Composer)
private fun MetricsReadout() {
    val fkErr = ((FkVsIkExampleDriver.fkTipErrorMeters * 100f).roundToInt() / 100f).toString()
    val ikErr = ((FkVsIkExampleDriver.ikTipErrorMeters * 100f).roundToInt() / 100f).toString()
    val stretch = ((FkVsIkExampleDriver.splineStretchRatio * 100f).roundToInt() / 100f).toString()
    ShadcnText(
        "Tip error  FK: ${fkErr}m  ·  IK: ${ikErr}m  ·  Length: ${stretch}x",
        modifier = Modifier.padding(top = GAP),
        variant = ShadcnTextVariant.Small,
    )
}

context(_: Composer)
private fun SolverModeTabs() {
    ShadcnText("Right IK Solver", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.solverMode.name,
        onSelectedChange = { name ->
            FkVsIkSolverMode.entries.find { it.name == name }?.let { FkVsIkExampleDriver.solverMode = it }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        FkVsIkSolverMode.entries.forEach { mode ->
            tab(value = mode.name, label = mode.label, tag = "${ShowcaseDebugTags.FK_IK_SOLVER}-${mode.name.lowercase()}")
        }
    }
}

context(_: Composer)
private fun MeshPresetTabs() {
    ShadcnText("Mesh", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.meshPreset.name,
        onSelectedChange = { name ->
            FkVsIkMeshPreset.entries.find { it.name == name }?.let { FkVsIkExampleDriver.meshPreset = it }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        FkVsIkMeshPreset.entries.forEach { preset ->
            tab(value = preset.name, label = preset.label, tag = "${ShowcaseDebugTags.FK_IK_MESH}-${preset.name.lowercase()}")
        }
    }
}

context(_: Composer)
private fun MotionPresetTabs() {
    ShadcnText("Motion", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.motionPreset.name,
        onSelectedChange = { name ->
            FkVsIkMotionPreset.entries.find { it.name == name }?.let { FkVsIkExampleDriver.motionPreset = it }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        FkVsIkMotionPreset.entries.forEach { preset ->
            tab(value = preset.name, label = preset.label, tag = "${ShowcaseDebugTags.FK_IK_MOTION}-${preset.name.lowercase()}")
        }
    }
}

context(_: Composer)
private fun StretchModeTabs() {
    ShadcnText("IK Stretch", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.stretchMode.name,
        onSelectedChange = { name ->
            SplineStretchMode.entries.find { it.name == name }?.let { FkVsIkExampleDriver.stretchMode = it }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        tab(value = SplineStretchMode.PreserveLength.name, label = "Preserve", tag = "${ShowcaseDebugTags.FK_IK_STRETCH}-preserve")
        tab(value = SplineStretchMode.StretchToFit.name, label = "Stretch", tag = "${ShowcaseDebugTags.FK_IK_STRETCH}-stretch")
        tab(value = SplineStretchMode.StretchVolumePreserving.name, label = "Volume", tag = "${ShowcaseDebugTags.FK_IK_STRETCH}-volume")
    }
}

context(_: Composer)
private fun ShadingViewTabs() {
    ShadcnText("Shading", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.shadingView.name,
        onSelectedChange = { name ->
            SHADING_VIEWS.find { it.first.name == name }?.let { FkVsIkExampleDriver.shadingView = it.first }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        SHADING_VIEWS.forEach { (view, label) ->
            tab(value = view.name, label = label, tag = "${ShowcaseDebugTags.FK_IK_SHADING}-${view.name.lowercase()}")
        }
    }
}

context(_: Composer)
private fun RigAuditSection() {
    val report = FkVsIkExampleDriver.refreshRigAudit()
    ShadcnText("Rig Audit (validate + detectProfile)", modifier = Modifier.padding(top = GAP), variant = ShadcnTextVariant.Small)
    ShadcnTabs(
        selectedValue = FkVsIkExampleDriver.rigAuditPreset.name,
        onSelectedChange = { name ->
            FkVsIkRigAuditPreset.entries.find { it.name == name }?.let { FkVsIkExampleDriver.rigAuditPreset = it }
        },
        modifier = Modifier.width(TABS_WIDTH).padding(top = GAP),
    ) {
        FkVsIkRigAuditPreset.entries.forEach { preset ->
            tab(value = preset.name, label = preset.label, tag = "${ShowcaseDebugTags.FK_IK_AUDIT}-${preset.name.lowercase()}")
        }
    }
    ShadcnText(
        "Profile: ${report.profileName} (${report.coveragePercent}%)  ·  ${report.errorCount} err · ${report.warningCount} warn",
        modifier = Modifier.padding(top = GAP),
        variant = ShadcnTextVariant.Muted,
    )
    val topo = FkVsIkExampleDriver.activeTopologyReport
    val quadPct = (topo.quadCoverage * 100f).roundToInt()
    ShadcnText(
        "Topology: ${topo.triangleCount} tris · $quadPct% quads · ${topo.sliverTriangleCount} slivers",
        variant = ShadcnTextVariant.Muted,
    )
    if (report.problems.isEmpty()) {
        ShadcnText("All rig & skin-weight checks passed.", variant = ShadcnTextVariant.Muted)
    } else {
        report.problems.take(MAX_VISIBLE_PROBLEMS).forEach { problem ->
            val sev = if (problem.severity == RigProblemSeverity.Error) "ERR" else "WARN"
            val boneTag = problem.boneName ?: problem.boneIndex?.let { "bone $it" } ?: "rig"
            ShadcnText("[$sev] ${problem.kind} ($boneTag)", variant = ShadcnTextVariant.Muted)
        }
        val extra = report.problems.size - MAX_VISIBLE_PROBLEMS
        if (extra > 0) {
            ShadcnText("+$extra more findings", variant = ShadcnTextVariant.Muted)
        }
    }
}

private val SHADING_VIEWS = listOf(
    RenderDebugView.Off to "Lit",
    RenderDebugView.Clay to "Clay",
    RenderDebugView.JointWeights to "Weights",
    RenderDebugView.WorldNormals to "Normals",
)
