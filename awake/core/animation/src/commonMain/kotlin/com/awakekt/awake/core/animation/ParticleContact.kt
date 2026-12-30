/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

import com.awakekt.awake.core.math.Vec3f
import kotlin.math.abs
import kotlin.math.sqrt

/** Push a point outside a capsule, including its spherical caps. Coincident endpoints give a sphere. */
internal fun projectCapsule(point: Vec3f, start: Vec3f, end: Vec3f, radius: Float) {
    val x = end.x - start.x
    val y = end.y - start.y
    val z = end.z - start.z
    val lengthSquared = x * x + y * y + z * z
    val dot = (point.x - start.x) * x + (point.y - start.y) * y + (point.z - start.z) * z
    val t = if (lengthSquared > 0f) (dot / lengthSquared).coerceIn(0f, 1f) else 0f
    val cx = start.x + t * x
    val cy = start.y + t * y
    val cz = start.z + t * z
    val dx = point.x - cx
    val dy = point.y - cy
    val dz = point.z - cz
    val d2 = dx * dx + dy * dy + dz * dz
    if (d2 >= radius * radius) return
    if (d2 > 1e-12f) {
        val scale = radius / sqrt(d2)
        point.set(cx + dx * scale, cy + dy * scale, cz + dz * scale)
        return
    }
    // A point on the segment needs a perpendicular normal, even for a vertical capsule.
    when {
        lengthSquared == 0f -> point.set(0f, 1f, 0f)
        abs(x) > abs(z) -> point.set(-y, x, 0f).normalize()
        else -> point.set(0f, -z, y).normalize()
    }
    point.set(cx + point.x * radius, cy + point.y * radius, cz + point.z * radius)
}
