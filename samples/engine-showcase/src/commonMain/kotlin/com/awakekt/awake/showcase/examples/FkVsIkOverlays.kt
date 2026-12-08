/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.showcase.examples

import com.awakekt.awake.core.color.Color
import com.awakekt.awake.core.geometry.MeshGeometry
import com.awakekt.awake.core.math.Quat
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.passes.uniforms.debugLayerColor
import com.awakekt.awake.render.renderer.LineSegment
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * Builds world-space debug [LineSegment] overlays for the FK-vs-IK showcase: spline curves,
 * control handles, pole vectors, hinge axes, aim sightlines, sloped ground patches, foot normal
 * pins, deformed [com.awakekt.awake.core.geometry.MeshQuadrangulator] quad wireframes, and rig
 * fault crosshairs.
 */
internal object FkVsIkOverlays {
    private const val CURVE_SEGMENTS = 36
    private const val HANDLE_RADIUS = 0.13f
    private const val FAULT_MARKER_RADIUS = 0.24f
    private const val TWIST_TICK_LENGTH = 0.36f
    private const val JOINT_COUNT = FkVsIkRigBuilder.JOINT_COUNT
    private const val MID_JOINT_INDEX = JOINT_COUNT / 2

    private val SPLINE_COLOR = Color(0.14f, 0.90f, 1.0f, 1f)
    private val POLE_COLOR = Color(0.16f, 0.92f, 0.88f, 1f)
    private val QUAD_WIRE_COLOR = Color(0.18f, 0.94f, 0.78f, 1f)
    private val HANDLE_COLOR = Color(1.0f, 0.80f, 0.16f, 1f)
    private val TWIST_TICK_COLOR = Color(1.0f, 0.26f, 0.78f, 1f)
    private val ERROR_LINE_COLOR = Color(1.0f, 0.24f, 0.24f, 1f)
    private val FAULT_MARKER_COLOR = Color(1.0f, 0.22f, 0.12f, 1f)

    private val BIPED_LINKS = arrayOf(0 to 1, 1 to 2, 2 to 3, 0 to 4, 4 to 5, 5 to 6)

    private val scratchA = Vec3f(0f, 0f, 0f)
    private val scratchB = Vec3f(0f, 0f, 0f)
    private val scratchPt = Vec3f(0f, 0f, 0f)
    private val scratchRot = Quat()

    fun rebuildChainOverlays(driver: FkVsIkExampleDriver, out: MutableList<LineSegment>) {
        out.clear()
        val drawFk = driver.layoutMode != FkVsIkLayoutMode.IkOnly
        val drawIk = driver.layoutMode != FkVsIkLayoutMode.FkOnly

        if (driver.showGuides) {
            appendChainModeGuides(driver, drawFk, drawIk, out)
        }
        if (driver.showRigSkeletons) {
            val chains = listOfNotNull(
                driver.fkWorldJoints.takeIf { drawFk },
                driver.ikWorldJoints.takeIf { drawIk },
            )
            for (joints in chains) {
                for (i in 1 until joints.size) {
                    val from = joints[i - 1]
                    val to = joints[i]
                    out += LineSegment(Vec3f(from.x, from.y, from.z), Vec3f(to.x, to.y, to.z), debugLayerColor(i))
                }
            }
        }
        if (driver.showQuadWireframe && driver.meshPreset != FkVsIkMeshPreset.Ribbon) {
            appendQuadWireframes(driver, drawFk, drawIk, out)
        }
        if (drawIk && driver.rigAuditReport.flaggedBoneIndices.isNotEmpty()) {
            val jointOffset = if (driver.solverMode == FkVsIkSolverMode.SplineRibbon) 1 else 0
            for (boneIdx in driver.rigAuditReport.flaggedBoneIndices) {
                val jointIdx = (boneIdx - jointOffset).coerceIn(0, JOINT_COUNT - 1)
                appendCrosshair(driver.ikWorldJoints[jointIdx], 0f, FAULT_MARKER_RADIUS, FAULT_MARKER_COLOR, out)
            }
        }
    }

    fun rebuildBipedOverlays(driver: FkVsIkExampleDriver, out: MutableList<LineSegment>) {
        out.clear()
        val drawFk = driver.layoutMode != FkVsIkLayoutMode.IkOnly
        val drawIk = driver.layoutMode != FkVsIkLayoutMode.FkOnly

        if (driver.showGuides) {
            if (drawFk) appendSlopedGroundPatch(driver.fkOriginX, driver.slopeAngleRad, out)
            if (drawIk) {
                appendSlopedGroundPatch(driver.ikOriginX, driver.slopeAngleRad, out)
                val ox = driver.ikOriginX
                val ly = driver.leftFootTarget.groundY
                val ry = driver.rightFootTarget.groundY
                scratchPt.set(-0.48f, ly, 0f)
                appendCrosshair(scratchPt, ox, HANDLE_RADIUS, HANDLE_COLOR, out)
                scratchPt.set(0.48f, ry, 0f)
                appendCrosshair(scratchPt, ox, HANDLE_RADIUS, HANDLE_COLOR, out)
                val n = driver.leftFootTarget.groundNormal
                out += LineSegment(
                    Vec3f(ox - 0.48f, ly, 0f),
                    Vec3f(ox - 0.48f + n.x * 0.55f, ly + n.y * 0.55f, 0f),
                    TWIST_TICK_COLOR,
                )
                out += LineSegment(
                    Vec3f(ox + 0.48f, ry, 0f),
                    Vec3f(ox + 0.48f + n.x * 0.55f, ry + n.y * 0.55f, 0f),
                    TWIST_TICK_COLOR,
                )
            }
        }
        if (driver.showRigSkeletons) {
            val rigs = listOfNotNull(
                driver.bipedFkWorld.takeIf { drawFk },
                driver.bipedIkWorld.takeIf { drawIk },
            )
            for (joints in rigs) {
                for ((idx, link) in BIPED_LINKS.withIndex()) {
                    val from = joints[link.first]
                    val to = joints[link.second]
                    out += LineSegment(
                        Vec3f(from.x, from.y, from.z),
                        Vec3f(to.x, to.y, to.z),
                        debugLayerColor(idx + 1),
                    )
                }
            }
        }
    }

    private fun appendChainModeGuides(
        driver: FkVsIkExampleDriver,
        drawFk: Boolean,
        drawIk: Boolean,
        out: MutableList<LineSegment>,
    ) {
        when (driver.solverMode) {
            FkVsIkSolverMode.SplineRibbon -> {
                if (drawFk) {
                    appendSplineAndHandles(driver, driver.fkOriginX, includeTwistTicks = false, out)
                    val tip = driver.fkWorldJoints[JOINT_COUNT - 1]
                    val goal = driver.controlPoints[3]
                    out += LineSegment(
                        Vec3f(tip.x, tip.y, tip.z),
                        Vec3f(goal.x + driver.fkOriginX, goal.y, goal.z),
                        ERROR_LINE_COLOR,
                    )
                }
                if (drawIk) appendSplineAndHandles(driver, driver.ikOriginX, includeTwistTicks = true, out)
            }
            FkVsIkSolverMode.LookAt -> {
                val goal = driver.lookAtTarget
                if (drawFk) {
                    appendCrosshair(goal, driver.fkOriginX, HANDLE_RADIUS, HANDLE_COLOR, out)
                    val tip = driver.fkWorldJoints[JOINT_COUNT - 1]
                    out += LineSegment(
                        Vec3f(tip.x, tip.y, tip.z),
                        Vec3f(goal.x + driver.fkOriginX, goal.y, goal.z),
                        ERROR_LINE_COLOR,
                    )
                }
                if (drawIk) {
                    appendCrosshair(goal, driver.ikOriginX, HANDLE_RADIUS, HANDLE_COLOR, out)
                    val tip = driver.ikWorldJoints[JOINT_COUNT - 1]
                    out += LineSegment(
                        Vec3f(tip.x, tip.y, tip.z),
                        Vec3f(goal.x + driver.ikOriginX, goal.y, goal.z),
                        SPLINE_COLOR,
                    )
                }
            }
            else -> {
                val goal = driver.limbTarget
                if (drawFk) {
                    appendCrosshair(goal, driver.fkOriginX, HANDLE_RADIUS, HANDLE_COLOR, out)
                    val tip = driver.fkWorldJoints[JOINT_COUNT - 1]
                    out += LineSegment(
                        Vec3f(tip.x, tip.y, tip.z),
                        Vec3f(goal.x + driver.fkOriginX, goal.y, goal.z),
                        ERROR_LINE_COLOR,
                    )
                }
                if (drawIk) appendLimbSolverGuides(driver, out)
            }
        }
    }

    private fun appendLimbSolverGuides(driver: FkVsIkExampleDriver, out: MutableList<LineSegment>) {
        val ox = driver.ikOriginX
        appendCrosshair(driver.limbTarget, ox, HANDLE_RADIUS, HANDLE_COLOR, out)
        if (driver.solverMode == FkVsIkSolverMode.TwoBone || driver.solverMode == FkVsIkSolverMode.Fabrik) {
            val pole = driver.limbPole
            appendCrosshair(pole, ox, HANDLE_RADIUS, POLE_COLOR, out)
            val midJoint = driver.ikWorldJoints[MID_JOINT_INDEX]
            out += LineSegment(
                Vec3f(midJoint.x, midJoint.y, midJoint.z),
                Vec3f(pole.x + ox, pole.y, pole.z),
                POLE_COLOR,
            )
        } else if (driver.solverMode == FkVsIkSolverMode.Ccd) {
            for (i in 1 until JOINT_COUNT - 1) {
                val j = driver.ikWorldJoints[i]
                out += LineSegment(
                    Vec3f(j.x, j.y, j.z - TWIST_TICK_LENGTH * 0.6f),
                    Vec3f(j.x, j.y, j.z + TWIST_TICK_LENGTH * 0.6f),
                    TWIST_TICK_COLOR,
                )
            }
        }
    }

    private fun appendSplineAndHandles(
        driver: FkVsIkExampleDriver,
        offsetX: Float,
        includeTwistTicks: Boolean,
        out: MutableList<LineSegment>,
    ) {
        val solver = driver.activeSplineSolver
        solver.sampleCurve(0f, scratchA)
        for (step in 1..CURVE_SEGMENTS) {
            solver.sampleCurve(step.toFloat() / CURVE_SEGMENTS, scratchB)
            out += LineSegment(
                Vec3f(scratchA.x + offsetX, scratchA.y, scratchA.z),
                Vec3f(scratchB.x + offsetX, scratchB.y, scratchB.z),
                SPLINE_COLOR,
            )
            scratchA.set(scratchB)
        }
        for (i in driver.controlPoints.indices) {
            appendCrosshair(driver.controlPoints[i], offsetX, HANDLE_RADIUS, HANDLE_COLOR, out)
        }
        if (includeTwistTicks) {
            for (i in 0 until JOINT_COUNT) {
                solver.boneWorldPosition(i, scratchA)
                solver.boneWorldRotation(i, scratchRot)
                val upVec = scratchRot.rotate(driver.rootUp)
                val sx = scratchA.x + offsetX
                val sy = scratchA.y
                val sz = scratchA.z
                out += LineSegment(
                    Vec3f(sx, sy, sz),
                    Vec3f(
                        sx + upVec.x * TWIST_TICK_LENGTH,
                        sy + upVec.y * TWIST_TICK_LENGTH,
                        sz + upVec.z * TWIST_TICK_LENGTH,
                    ),
                    TWIST_TICK_COLOR,
                )
            }
        }
    }

    private fun appendSlopedGroundPatch(offsetX: Float, slopeAngleRad: Float, out: MutableList<LineSegment>) {
        val baseY = 0.38f
        val slope = tan(slopeAngleRad.toDouble()).toFloat()
        val halfW = 1.05f
        val halfD = 0.65f
        val yLeft = baseY - halfW * slope
        val yRight = baseY + halfW * slope
        val xL = offsetX - halfW
        val xR = offsetX + halfW
        out += LineSegment(Vec3f(xL, yLeft, -halfD), Vec3f(xR, yRight, -halfD), SPLINE_COLOR)
        out += LineSegment(Vec3f(xL, yLeft, halfD), Vec3f(xR, yRight, halfD), SPLINE_COLOR)
        out += LineSegment(Vec3f(xL, yLeft, -halfD), Vec3f(xL, yLeft, halfD), SPLINE_COLOR)
        out += LineSegment(Vec3f(xR, yRight, -halfD), Vec3f(xR, yRight, halfD), SPLINE_COLOR)
        out += LineSegment(Vec3f(xL, yLeft, 0f), Vec3f(xR, yRight, 0f), SPLINE_COLOR)
    }

    private fun appendQuadWireframes(
        driver: FkVsIkExampleDriver,
        drawFk: Boolean,
        drawIk: Boolean,
        out: MutableList<LineSegment>,
    ) {
        val pairs = ArrayList<Triple<MeshGeometry, IntArray, Pair<FloatArray, Float>>>(2)
        if (drawFk && driver.meshPreset == FkVsIkMeshPreset.TubeQuadLod) {
            pairs.add(Triple(FkVsIkRigBuilder.tubeGeometry, FkVsIkBipedAndQuadRig.tubeQuadEdges, driver.fkPalette to driver.fkOriginX))
        }
        if (drawIk) {
            val isQuadLod = driver.meshPreset == FkVsIkMeshPreset.TubeQuadLod
            val geom = if (isQuadLod) FkVsIkBipedAndQuadRig.tubeQuadLodGeometry else FkVsIkRigBuilder.tubeGeometry
            val edges = if (isQuadLod) FkVsIkBipedAndQuadRig.tubeQuadLodEdges else FkVsIkBipedAndQuadRig.tubeQuadEdges
            pairs.add(Triple(geom, edges, driver.ikPalette to driver.ikOriginX))
        }
        for ((geom, edges, rig) in pairs) {
            val (palette, offsetX) = rig
            var i = 0
            while (i + 1 < edges.size) {
                FkVsIkBipedAndQuadRig.skinVertexPosition(geom, edges[i], palette, offsetX, scratchA)
                FkVsIkBipedAndQuadRig.skinVertexPosition(geom, edges[i + 1], palette, offsetX, scratchB)
                out += LineSegment(
                    Vec3f(scratchA.x, scratchA.y, scratchA.z),
                    Vec3f(scratchB.x, scratchB.y, scratchB.z),
                    QUAD_WIRE_COLOR,
                )
                i += 2
            }
        }
    }

    private fun appendCrosshair(
        pt: Vec3f,
        offsetX: Float,
        radius: Float,
        color: Color,
        out: MutableList<LineSegment>,
    ) {
        val cx = pt.x + offsetX
        val cy = pt.y
        val cz = pt.z
        out += LineSegment(Vec3f(cx - radius, cy, cz), Vec3f(cx + radius, cy, cz), color)
        out += LineSegment(Vec3f(cx, cy - radius, cz), Vec3f(cx, cy + radius, cz), color)
        out += LineSegment(Vec3f(cx, cy, cz - radius), Vec3f(cx, cy, cz + radius), color)
    }
}

internal fun multiplyQuatInto(a: Quat, b: Quat, out: Quat) {
    val rx = b.w * a.x + b.x * a.w + b.y * a.z - b.z * a.y
    val ry = b.w * a.y - b.x * a.z + b.y * a.w + b.z * a.x
    val rz = b.w * a.z + b.x * a.y - b.y * a.x + b.z * a.w
    val rw = b.w * a.w - b.x * a.x - b.y * a.y - b.z * a.z
    out.x = rx
    out.y = ry
    out.z = rz
    out.w = rw
}

internal fun quatFromColumnsInto(colX: Vec3f, colY: Vec3f, colZ: Vec3f, out: Quat) {
    val m00 = colX.x
    val m10 = colX.y
    val m20 = colX.z
    val m01 = colY.x
    val m11 = colY.y
    val m21 = colY.z
    val m02 = colZ.x
    val m12 = colZ.y
    val m22 = colZ.z
    val trace = m00 + m11 + m22
    val x: Float
    val y: Float
    val z: Float
    val w: Float
    if (trace > 0f) {
        val s = 2f * sqrt(trace + 1f)
        w = 0.25f * s
        x = (m21 - m12) / s
        y = (m02 - m20) / s
        z = (m10 - m01) / s
    } else if (m00 > m11 && m00 > m22) {
        val s = 2f * sqrt(1f + m00 - m11 - m22)
        w = (m21 - m12) / s
        x = 0.25f * s
        y = (m01 + m10) / s
        z = (m02 + m20) / s
    } else if (m11 > m22) {
        val s = 2f * sqrt(1f + m11 - m00 - m22)
        w = (m02 - m20) / s
        x = (m01 + m10) / s
        y = 0.25f * s
        z = (m12 + m21) / s
    } else {
        val s = 2f * sqrt(1f + m22 - m00 - m11)
        w = (m10 - m01) / s
        x = (m02 + m20) / s
        y = (m12 + m21) / s
        z = 0.25f * s
    }
    val len = sqrt(x * x + y * y + z * z + w * w).coerceAtLeast(1e-6f)
    out.x = x / len
    out.y = y / len
    out.z = z / len
    out.w = w / len
}
