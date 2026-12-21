/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.rendering.animation

import com.awakekt.awake.core.animation.DualQuaternionSkinning
import com.awakekt.awake.core.animation.SkinningMode
import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec3f
import com.awakekt.awake.render.command.NO_PALETTE_REVISION
import com.awakekt.awake.render.command.SkinnedPaletteMetadata
import com.awakekt.awake.scene.rendering.RenderSystem3D
import com.awakekt.awake.scene.rendering.mesh.MeshRenderer
import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * Optional add-on for a [MeshRenderer] entity whose mesh uses a GPU-skinned vertex format.
 * [RenderSystem3D] reads [jointPalette] into that entity's `RenderDrawCommand.extraUniformFloats` every frame.
 *
 * On a host with no renderer, an [AnimationSystem] built with `hasRenderer = false` leaves [jointPalette]
 * as it was, so [getJointPosition] and [getJointMatrix] read a stale pose there unless the model carries
 * [PosedWithoutRenderer] or is a socket's target.
 */
data class SkinnedPose(
    var jointPalette: FloatArray,
) {
    /**
     * Skinning deformation mode used when [AnimationSystem], [ModularSkeletalSystem], or
     * [IkSystem] writes [jointPalette]. Defaults to [SkinningMode.Linear] for backwards
     * compatibility; set to [SkinningMode.DualQuaternion] to preserve shoulder, elbow, wrist, and
     * knee volume without matrix-averaging pinch.
     */
    var skinningMode: SkinningMode = SkinningMode.Linear

    /**
     * Monotonic revision bumped by [markPoseDirty] whenever [AnimationSystem],
     * [ModularSkeletalSystem], [IkSystem], or gameplay rewrites [jointPalette]. Starts at
     * [NO_PALETTE_REVISION] so hand-populated poses that never call [markPoseDirty] fall back to
     * exact float-bit comparison in GPU instance buffers.
     */
    var poseRevision: Long = NO_PALETTE_REVISION
        private set

    private val paletteMetadata = SkinnedPaletteMetadata()

    /** Records that [jointPalette] contents were updated, assigning a fresh unique [poseRevision]. */
    fun markPoseDirty() {
        poseRevision = nextSkinnedPoseRevision()
    }

    /** Returns this pose's reusable draw metadata synced to the current [jointPalette] and [poseRevision]. */
    internal fun syncPaletteMetadata(): SkinnedPaletteMetadata = paletteMetadata.also {
        it.paletteRevision = poseRevision
        it.sourceJointPalette = jointPalette
    }

    /** Whether a renderer drew a mesh with this pose since [AnimationSystem] last ran. */
    internal var drawn = false

    /** Whether a renderer culled a mesh with this pose since [AnimationSystem] last ran. */
    internal var culled = false

    /**
     * Whether [AnimationSystem] or [ModularSkeletalSystem] observed this pose as culled and undrawn
     * on the current tick; consulted by downstream [IkSystem] and [SocketAttachmentSystem] after
     * [culled]/[drawn] have been reset.
     */
    internal var unseen = false

    /** True when this pose was culled out on the previous render frame and not drawn anywhere. */
    internal val isCulledOut: Boolean get() = unseen || (culled && !drawn)

    /**
     * Distance in world units from the camera eye to this model when a renderer last drew it, written
     * alongside [drawn]. [AnimationSystem] reads it through an [AnimationUpdateRate]; it is 0 for a
     * model no renderer has drawn, as in a headless world.
     */
    internal var cameraDistance = 0f

    /**
     * Seconds until [AnimationSystem] next recomputes this pose when an [AnimationUpdateRate] holds it
     * between poses. 0 recomputes on the next update; unused when the rate poses every frame.
     */
    internal var nextPoseIn = 0f

    /**
     * Whether an enabled [SocketAttachmentComponent] follows this pose this frame, so an
     * [AnimationSystem] with no renderer poses it anyway. Set and cleared by that system each frame.
     */
    internal var boneRead = false

    /**
     * Extracts the translation component of the joint at [jointIndex] from the palette.
     * Writes into [out] if provided, or returns a newly allocated [Vec3f].
     */
    fun getJointPosition(jointIndex: Int, out: Vec3f = Vec3f()): Vec3f {
        val offset = jointIndex * 16
        if (offset + 14 < jointPalette.size) {
            out.x = jointPalette[offset + 12]
            out.y = jointPalette[offset + 13]
            out.z = jointPalette[offset + 14]
        }
        return out
    }

    /**
     * Extracts the full 4x4 transform matrix for [jointIndex] into [out].
     */
    fun getJointMatrix(jointIndex: Int, out: Mat4): Mat4 {
        val offset = jointIndex * 16
        if (offset + 16 <= jointPalette.size) {
            if (DualQuaternionSkinning.isDualQuaternionMatrixSlot(jointPalette, offset)) {
                DualQuaternionSkinning.decodeMatrixSlotToMatrix(jointPalette, offset, out.data, 0)
            } else {
                jointPalette.copyInto(out.data, destinationOffset = 0, startIndex = offset, endIndex = offset + 16)
            }
        }
        return out
    }
}

@OptIn(ExperimentalAtomicApi::class)
private val skinnedPoseRevisionClock = AtomicLong(0L)

@OptIn(ExperimentalAtomicApi::class)
private fun nextSkinnedPoseRevision(): Long = skinnedPoseRevisionClock.addAndFetch(1L)
