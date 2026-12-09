/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.vulkan

import com.awakekt.awake.core.math.Mat4
import com.awakekt.awake.core.math.Vec4
import com.awakekt.awake.vulkan.mesh.SkinnedInstanceBuffer
import kotlin.test.Test
import kotlin.test.assertEquals
import com.awakekt.awake.vulkan.renderer.Renderer as VulkanRenderer

/**
 * Verifies [SkinnedInstanceBuffer] skips redundant palette and tint storage-buffer uploads when
 * the packed bits match what is already resident in that frame slot.
 */
class SkinnedInstanceBufferReuseTest {

    @Test
    fun unchangedPalettesAndTintsSkipStorageBufferUploads() {
        val session = vulkanHeadlessScene(SIZE, SIZE)
        try {
            val device = (session.renderer as VulkanRenderer).graphicsDevice
            val buffer = SkinnedInstanceBuffer(device, maxInstances = 4, framesInFlight = 1)
            try {
                val idleA = identityPalette(joints = 2)
                val idleB = identityPalette(joints = 2)
                val white = listOf(Vec4(1f, 1f, 1f, 1f), Vec4(1f, 1f, 1f, 1f))

                buffer.update(0, listOf(idleA, idleB), white)
                assertEquals(2L, buffer.uploads, "first frame uploads both palettes and tints")

                buffer.update(0, listOf(idleA, idleB), white)
                assertEquals(2L, buffer.uploads, "identical palettes and tints skip both uploads")

                val movedB = identityPalette(joints = 2).also { it[12] = 1.5f }
                buffer.update(0, listOf(idleA, movedB), white)
                assertEquals(3L, buffer.uploads, "changing only a palette uploads palettes without re-uploading tints")

                val tinted = listOf(Vec4(1f, 0.5f, 0.5f, 1f), Vec4(1f, 1f, 1f, 1f))
                buffer.update(0, listOf(idleA, movedB), tinted)
                assertEquals(4L, buffer.uploads, "changing only tints uploads tints without re-uploading palettes")

                buffer.update(0, listOf(idleA, movedB), tinted)
                assertEquals(4L, buffer.uploads, "steady frame after updates skips both uploads again")

                buffer.update(0, listOf(idleA), listOf(Vec4(1f, 0.5f, 0.5f, 1f)))
                assertEquals(5L, buffer.uploads, "shrinking count skips slot 0 palette re-upload while uploading shorter tints")

                buffer.update(0, listOf(idleA), listOf(Vec4(1f, 0.5f, 0.5f, 1f)))
                assertEquals(5L, buffer.uploads, "steady frame at the shrunk count skips uploads")
            } finally {
                buffer.destroy()
            }
        } finally {
            session.close()
        }
    }

    @Test
    fun revisionTrackedPalettesUploadOnlyDirtySlotsAcrossChunks() {
        val session = vulkanHeadlessScene(SIZE, SIZE)
        try {
            val device = (session.renderer as VulkanRenderer).graphicsDevice
            val buffer = SkinnedInstanceBuffer(device, maxInstances = 4, framesInFlight = 1)
            try {
                val poseA = identityPalette(joints = 2)
                val poseB = identityPalette(joints = 2)
                val poseC = identityPalette(joints = 2)
                val white = listOf(Vec4(1f, 1f, 1f, 1f), Vec4(1f, 1f, 1f, 1f))
                val revisions = longArrayOf(99L, 10L, 20L)

                // Slice starting at offset 1 (poses B and C, revisions 10 and 20).
                buffer.update(0, listOf(poseB, poseC), white, revisions, revisionOffset = 1)
                assertEquals(2L, buffer.uploads, "first frame uploads palettes and tints")
                assertEquals(2L, buffer.slotUploads, "first frame writes both active slots")

                // Mutate poseB in place WITHOUT bumping revision -> revision fast path skips both scan and upload.
                poseB[12] = 0.25f
                buffer.update(0, listOf(poseB, poseC), white, revisions, revisionOffset = 1)
                assertEquals(2L, buffer.uploads, "unchanged revisions skip palette upload")
                assertEquals(2L, buffer.slotUploads, "unchanged revisions write zero slots")

                // Bump only slot 1 (poseC) -> writes ONLY that single slot, leaving slot 0 untouched.
                revisions[2] = 21L
                poseC[13] = 0.75f
                buffer.update(0, listOf(poseB, poseC), white, revisions, revisionOffset = 1)
                assertEquals(3L, buffer.uploads, "bumping one revision counts one palette upload batch")
                assertEquals(3L, buffer.slotUploads, "only the single dirty slot is written to GPU memory")

                // Verify slot 0 replacement with poseA carrying a new revision writes only slot 0.
                revisions[1] = 11L
                buffer.update(0, listOf(poseA, poseC), white, revisions, revisionOffset = 1)
                assertEquals(4L, buffer.uploads)
                assertEquals(4L, buffer.slotUploads)
            } finally {
                buffer.destroy()
            }
        } finally {
            session.close()
        }
    }

    private companion object {
        const val SIZE = 32

        fun identityPalette(joints: Int): FloatArray = FloatArray(joints * 16).also { out ->
            val identity = Mat4().data
            for (joint in 0 until joints) identity.copyInto(out, joint * 16)
        }
    }
}
