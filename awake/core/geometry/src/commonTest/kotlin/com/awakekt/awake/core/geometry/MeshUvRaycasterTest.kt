/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.geometry

import com.awakekt.awake.core.math.Ray
import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MeshUvRaycasterTest {

    private val quadPositions = floatArrayOf(
        -1f, -1f, 0f,
        1f, -1f, 0f,
        1f, 1f, 0f,
        -1f, 1f, 0f,
    )
    private val quadUvs = floatArrayOf(
        0f,
        0f,
        1f,
        0f,
        1f,
        1f,
        0f,
        1f,
    )
    private val quadIndices = intArrayOf(0, 1, 2, 0, 2, 3)

    @Test
    fun raycastInterpolatesExactUvAndNormalOnQuadHit() {
        val ray = Ray(Vec3f(0.5f, -0.5f, 3f), Vec3f(0f, 0f, -1f))
        val hit = MeshUvRaycaster.raycast(ray, quadPositions, quadUvs, quadIndices)

        assertNotNull(hit)
        assertEquals(0, hit.triangleIndex)
        assertTrue(abs(hit.distance - 3f) < 1e-4f)
        assertTrue(abs(hit.u - 0.75f) < 1e-4f)
        assertTrue(abs(hit.v - 0.25f) < 1e-4f)
        assertTrue(abs(hit.normal.z - 1f) < 1e-4f)
    }

    @Test
    fun backfaceCullingRejectsRearHitWhileDoubleSidedAcceptsIt() {
        val rearRay = Ray(Vec3f(0f, 0f, -2f), Vec3f(0f, 0f, 1f))
        assertNull(MeshUvRaycaster.raycast(rearRay, quadPositions, quadUvs, quadIndices, backfaceCulling = true))
        assertNotNull(MeshUvRaycaster.raycast(rearRay, quadPositions, quadUvs, quadIndices, backfaceCulling = false))
    }

    @Test
    fun picksClosestTriangleAndHonorsMaxDistance() {
        val twoQuadsPos = floatArrayOf(
            -1f, -1f, 0f, 1f, -1f, 0f, 1f, 1f, 0f,
            -1f, -1f, 2f, 1f, -1f, 2f, 1f, 1f, 2f,
        )
        val twoQuadsUvs = floatArrayOf(
            0f, 0f, 1f, 0f, 1f, 1f,
            0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f,
        )
        val indices = intArrayOf(0, 1, 2, 3, 4, 5)
        val ray = Ray(Vec3f(0.2f, -0.2f, 5f), Vec3f(0f, 0f, -1f))

        val hit = MeshUvRaycaster.raycast(ray, twoQuadsPos, twoQuadsUvs, indices)
        assertNotNull(hit)
        assertEquals(1, hit.triangleIndex)
        assertTrue(abs(hit.distance - 3f) < 1e-4f)
        assertNull(MeshUvRaycaster.raycast(ray, twoQuadsPos, twoQuadsUvs, indices, maxDistance = 2.5f))
    }

    @Test
    fun raycastMeshGeometryReadsInterleavedPositionAndUvSemantics() {
        // PositionColorUv: px, py, pz, r, g, b, u, v (8 floats per vertex)
        val verts = floatArrayOf(
            0f, 0f, 0f, 1f, 1f, 1f, 0f, 0f,
            2f, 0f, 0f, 1f, 1f, 1f, 1f, 0f,
            0f, 2f, 0f, 1f, 1f, 1f, 0f, 1f,
        )
        val geometry = MeshGeometry(verts, intArrayOf(0, 1, 2), VertexFormat.PositionColorUv)
        val ray = Ray(Vec3f(0.5f, 0.5f, 4f), Vec3f(0f, 0f, -1f))

        val hit = MeshUvRaycaster.raycast(ray, geometry)
        assertNotNull(hit)
        assertTrue(abs(hit.u - 0.25f) < 1e-4f)
        assertTrue(abs(hit.v - 0.25f) < 1e-4f)
    }
}
