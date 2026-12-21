/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.math

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.tan

/**
 * A 4x4 single-precision floating-point transformation matrix stored in column-major order.
 *
 * Matrix operations follow standard linear algebra conventions. Member transformation functions
 * such as [scale], [translate], and rotation functions return new [Mat4] instances without mutating
 * the receiver (following Awake Core Math Rule 3). For mutating operations on pre-allocated instances,
 * see [setUniformScaleAndTranslation], [identity], or [set].
 */
class Mat4 {
    /** The underlying 16-element float array in column-major order. */
    val data: FloatArray = FloatArray(16)

    /** Element at row 0, column 0. */
    var m00: Float
        get() = data[0]
        set(value) {
            data[0] = value
        }

    /** Element at row 1, column 0. */
    var m10: Float
        get() = data[1]
        set(value) {
            data[1] = value
        }

    /** Element at row 2, column 0. */
    var m20: Float
        get() = data[2]
        set(value) {
            data[2] = value
        }

    /** Element at row 3, column 0. */
    var m30: Float
        get() = data[3]
        set(value) {
            data[3] = value
        }

    /** Element at row 0, column 1. */
    var m01: Float
        get() = data[4]
        set(value) {
            data[4] = value
        }

    /** Element at row 1, column 1. */
    var m11: Float
        get() = data[5]
        set(value) {
            data[5] = value
        }

    /** Element at row 2, column 1. */
    var m21: Float
        get() = data[6]
        set(value) {
            data[6] = value
        }

    /** Element at row 3, column 1. */
    var m31: Float
        get() = data[7]
        set(value) {
            data[7] = value
        }

    /** Element at row 0, column 2. */
    var m02: Float
        get() = data[8]
        set(value) {
            data[8] = value
        }

    /** Element at row 1, column 2. */
    var m12: Float
        get() = data[9]
        set(value) {
            data[9] = value
        }

    /** Element at row 2, column 2. */
    var m22: Float
        get() = data[10]
        set(value) {
            data[10] = value
        }

    /** Element at row 3, column 2. */
    var m32: Float
        get() = data[11]
        set(value) {
            data[11] = value
        }

    /** Element at row 0, column 3. */
    var m03: Float
        get() = data[12]
        set(value) {
            data[12] = value
        }

    /** Element at row 1, column 3. */
    var m13: Float
        get() = data[13]
        set(value) {
            data[13] = value
        }

    /** Element at row 2, column 3. */
    var m23: Float
        get() = data[14]
        set(value) {
            data[14] = value
        }

    /** Element at row 3, column 3. */
    var m33: Float
        get() = data[15]
        set(value) {
            data[15] = value
        }

    init {
        identity()
    }

    /**
     * Overwrites this matrix with the same T * R * S composition [fromTrs] builds.
     *
     * The in-place form, for a caller rebuilding a matrix every frame: a set of instanced
     * transforms recomputed per frame through [fromTrs] allocates one matrix per instance per
     * frame, which is garbage produced at exactly the rate the game is drawn.
     *
     * The rotation terms are written straight from the quaternion rather than through
     * [Quat.toMat4], which would itself allocate the matrix this exists to avoid.
     */
    fun setTrs(
        translation: com.awakekt.awake.core.math.Vec3f,
        rotation: Quat,
        scale: com.awakekt.awake.core.math.Vec3f,
    ): Mat4 {
        val xx = rotation.x * rotation.x
        val yy = rotation.y * rotation.y
        val zz = rotation.z * rotation.z
        val xy = rotation.x * rotation.y
        val xz = rotation.x * rotation.z
        val yz = rotation.y * rotation.z
        val wx = rotation.w * rotation.x
        val wy = rotation.w * rotation.y
        val wz = rotation.w * rotation.z
        m00 = (1f - 2f * (yy + zz)) * scale.x
        m10 = (2f * (xy + wz)) * scale.x
        m20 = (2f * (xz - wy)) * scale.x
        m30 = 0f
        m01 = (2f * (xy - wz)) * scale.y
        m11 = (1f - 2f * (xx + zz)) * scale.y
        m21 = (2f * (yz + wx)) * scale.y
        m31 = 0f
        m02 = (2f * (xz + wy)) * scale.z
        m12 = (2f * (yz - wx)) * scale.z
        m22 = (1f - 2f * (xx + yy)) * scale.z
        m32 = 0f
        m03 = translation.x
        m13 = translation.y
        m23 = translation.z
        m33 = 1f
        return this
    }

    /** Resets this matrix to the 4x4 identity matrix in place. */
    fun identity() {
        m00 = 1f
        m11 = 1f
        m22 = 1f
        m33 = 1f
        m01 = 0f
        m02 = 0f
        m03 = 0f
        m10 = 0f
        m12 = 0f
        m13 = 0f
        m20 = 0f
        m21 = 0f
        m23 = 0f
        m30 = 0f
        m31 = 0f
        m32 = 0f
    }

    /**
     * Copies all 16 elements from [other] into this matrix in place.
     *
     * @param other The source matrix to copy from.
     * @return This matrix for chaining.
     */
    fun set(other: Mat4): Mat4 {
        m00 = other.m00
        m01 = other.m01
        m02 = other.m02
        m03 = other.m03
        m10 = other.m10
        m11 = other.m11
        m12 = other.m12
        m13 = other.m13
        m20 = other.m20
        m21 = other.m21
        m22 = other.m22
        m23 = other.m23
        m30 = other.m30
        m31 = other.m31
        m32 = other.m32
        m33 = other.m33
        return this
    }

    /**
     * Returns a new matrix representing this matrix scaled uniformly along X, Y, and Z by [value].
     *
     * @param value The uniform scale factor applied to X, Y, and Z axes.
     * @return A new [Mat4] scaled uniformly.
     */
    fun scale(value: Float): Mat4 = scale(value, value, value)

    /**
     * Returns a new matrix representing this matrix scaled along each axis by [x], [y], and [z].
     *
     * @param x Scale factor along the X axis.
     * @param y Scale factor along the Y axis.
     * @param z Scale factor along the Z axis.
     * @return A new [Mat4] scaled by the specified factors.
     */
    fun scale(x: Float, y: Float, z: Float): Mat4 {
        val scale = Mat4()
        scale.m00 = x
        scale.m11 = y
        scale.m22 = z
        return scale * this
    }

    /**
     * Returns a new matrix representing this matrix translated by ([x], [y], [z]).
     *
     * @param x Translation along the X axis.
     * @param y Translation along the Y axis.
     * @param z Translation along the Z axis.
     * @return A new [Mat4] translated by the specified offsets.
     */
    fun translate(x: Float, y: Float, z: Float): Mat4 {
        val translation = Mat4()
        translation.m03 = x
        translation.m13 = y
        translation.m23 = z
        return translation * this
    }

    /** Overwrites this matrix with a uniform [scale] followed by a translation to ([x], [y],
     * [z]) -- the same result as `Mat4().translate(x, y, z).scale(scale, scale, scale)`, without
     * that expression's five intermediate `Mat4` allocations.
     *
     * For per-frame callers that own a reusable matrix (see `RenderSystem3D`'s particle path,
     * where the allocating form cost five matrices per particle per frame). */
    fun setTranslationScale(x: Float, y: Float, z: Float, scale: Float): Mat4 {
        identity()
        m00 = scale
        m11 = scale
        m22 = scale
        m03 = x
        m13 = y
        m23 = z
        return this
    }

    /**
     * Right-handed rotation of [angle] radians about [axis] -- counter-clockwise looking down
     * the axis toward the origin, which is what [rotateZ] and [Quat.fromAxisAngle] have always
     * done.
     *
     * This, [rotateX] and [rotateY] used to store the TRANSPOSE of that, i.e. they rotated the
     * opposite way, while [rotateZ] did not. Nothing caught it because the CPU never transformed
     * a point on the render path and a cube spinning backwards still looks like a spinning cube;
     * it surfaced when quaternions and matrices had to agree. Objects with an authored X or Y
     * rotation now turn the other way -- that is this fix, not a regression.
     */
    fun rotate(angle: Float, axis: com.awakekt.awake.core.math.Vec3f): Mat4 {
        val rotationMatrix = Mat4()
        val normalizedAxis = axis.normalized()

        val cosTheta = cos(angle)
        val sinTheta = sin(angle)
        val oneMinusCosTheta = 1.0f - cosTheta

        val x = normalizedAxis.x
        val y = normalizedAxis.y
        val z = normalizedAxis.z

        // Calculate elements of the rotation matrix
        rotationMatrix.m00 = cosTheta + x * x * oneMinusCosTheta
        rotationMatrix.m01 = x * y * oneMinusCosTheta - z * sinTheta
        rotationMatrix.m02 = x * z * oneMinusCosTheta + y * sinTheta

        rotationMatrix.m10 = x * y * oneMinusCosTheta + z * sinTheta
        rotationMatrix.m11 = cosTheta + y * y * oneMinusCosTheta
        rotationMatrix.m12 = y * z * oneMinusCosTheta - x * sinTheta

        rotationMatrix.m20 = x * z * oneMinusCosTheta - y * sinTheta
        rotationMatrix.m21 = y * z * oneMinusCosTheta + x * sinTheta
        rotationMatrix.m22 = cosTheta + z * z * oneMinusCosTheta

        return rotationMatrix * this
    }

    /**
     * Returns a new matrix representing this matrix rotated around the X axis by [angleRad] radians.
     *
     * @param angleRad The rotation angle in radians.
     * @return A new [Mat4] rotated around the X axis.
     */
    fun rotateX(angleRad: Float): Mat4 {
        val rotationMatrix = Mat4()
        val sin = sin(angleRad)
        val cos = cos(angleRad)

        rotationMatrix.m11 = cos
        rotationMatrix.m12 = -sin
        rotationMatrix.m21 = sin
        rotationMatrix.m22 = cos

        return rotationMatrix * this
    }

    /**
     * Returns a new matrix representing this matrix rotated around the Y axis by [angleRad] radians.
     *
     * @param angleRad The rotation angle in radians.
     * @return A new [Mat4] rotated around the Y axis.
     */
    fun rotateY(angleRad: Float): Mat4 {
        val rotationMatrix = Mat4()
        val sin = sin(angleRad)
        val cos = cos(angleRad)

        rotationMatrix.m00 = cos
        rotationMatrix.m02 = sin
        rotationMatrix.m20 = -sin
        rotationMatrix.m22 = cos

        return rotationMatrix * this
    }

    /**
     * Returns a new matrix representing this matrix rotated around the Z axis by [angleRad] radians.
     *
     * @param angleRad The rotation angle in radians.
     * @return A new [Mat4] rotated around the Z axis.
     */
    fun rotateZ(angleRad: Float): Mat4 {
        val rotationMatrix = Mat4()
        val sin = sin(angleRad)
        val cos = cos(angleRad)

        rotationMatrix.m00 = cos
        rotationMatrix.m01 = -sin
        rotationMatrix.m10 = sin
        rotationMatrix.m11 = cos

        return rotationMatrix * this
    }

    /**
     * Sets this matrix directly from translation, Euler angle rotations, and scale components with zero allocations.
     *
     * Computes the combined transform equivalent to applying translation, Z-rotation, Y-rotation,
     * X-rotation, and scale.
     *
     * @param tx The X translation component.
     * @param ty The Y translation component.
     * @param tz The Z translation component.
     * @param rx The X rotation angle in radians.
     * @param ry The Y rotation angle in radians.
     * @param rz The Z rotation angle in radians.
     * @param sx The X scale factor.
     * @param sy The Y scale factor.
     * @param sz The Z scale factor.
     * @return This [Mat4] instance for method chaining.
     */
    @Suppress("LongParameterList")
    fun setEulerTRS(
        tx: Float,
        ty: Float,
        tz: Float,
        rx: Float,
        ry: Float,
        rz: Float,
        sx: Float,
        sy: Float,
        sz: Float,
    ): Mat4 {
        val cosX = cos(rx)
        val sinX = sin(rx)
        val cosY = cos(ry)
        val sinY = sin(ry)
        val cosZ = cos(rz)
        val sinZ = sin(rz)

        m00 = sx * (cosZ * cosY)
        m10 = sx * (sinZ * cosY)
        m20 = sx * (-sinY)
        m30 = 0f

        m01 = sy * (cosZ * sinY * sinX - sinZ * cosX)
        m11 = sy * (sinZ * sinY * sinX + cosZ * cosX)
        m21 = sy * (cosY * sinX)
        m31 = 0f

        m02 = sz * (cosZ * sinY * cosX + sinZ * sinX)
        m12 = sz * (sinZ * sinY * cosX - cosZ * sinX)
        m22 = sz * (cosY * cosX)
        m32 = 0f

        m03 = tx
        m13 = ty
        m23 = tz
        m33 = 1f

        return this
    }

    /** Factory methods and static utilities for [Mat4] construction and transforms. */
    companion object {

        /**
         * Multiplies two matrices and writes the result into a target matrix with zero allocations.
         *
         * @param a The left matrix operand.
         * @param b The right matrix operand.
         * @param target The target matrix to store the multiplication result into.
         * @return The [target] matrix containing the computed product.
         */
        fun multiplyInPlace(a: Mat4, b: Mat4, target: Mat4): Mat4 {
            val a0 = a.data[0]
            val a1 = a.data[1]
            val a2 = a.data[2]
            val a3 = a.data[3]
            val a4 = a.data[4]
            val a5 = a.data[5]
            val a6 = a.data[6]
            val a7 = a.data[7]
            val a8 = a.data[8]
            val a9 = a.data[9]
            val a10 = a.data[10]
            val a11 = a.data[11]
            val a12 = a.data[12]
            val a13 = a.data[13]
            val a14 = a.data[14]
            val a15 = a.data[15]

            val b0 = b.data[0]
            val b1 = b.data[1]
            val b2 = b.data[2]
            val b3 = b.data[3]
            val b4 = b.data[4]
            val b5 = b.data[5]
            val b6 = b.data[6]
            val b7 = b.data[7]
            val b8 = b.data[8]
            val b9 = b.data[9]
            val b10 = b.data[10]
            val b11 = b.data[11]
            val b12 = b.data[12]
            val b13 = b.data[13]
            val b14 = b.data[14]
            val b15 = b.data[15]

            target.data[0] = a0 * b0 + a1 * b4 + a2 * b8 + a3 * b12
            target.data[1] = a0 * b1 + a1 * b5 + a2 * b9 + a3 * b13
            target.data[2] = a0 * b2 + a1 * b6 + a2 * b10 + a3 * b14
            target.data[3] = a0 * b3 + a1 * b7 + a2 * b11 + a3 * b15

            target.data[4] = a4 * b0 + a5 * b4 + a6 * b8 + a7 * b12
            target.data[5] = a4 * b1 + a5 * b5 + a6 * b9 + a7 * b13
            target.data[6] = a4 * b2 + a5 * b6 + a6 * b10 + a7 * b14
            target.data[7] = a4 * b3 + a5 * b7 + a6 * b11 + a7 * b15

            target.data[8] = a8 * b0 + a9 * b4 + a10 * b8 + a11 * b12
            target.data[9] = a8 * b1 + a9 * b5 + a10 * b9 + a11 * b13
            target.data[10] = a8 * b2 + a9 * b6 + a10 * b10 + a11 * b14
            target.data[11] = a8 * b3 + a9 * b7 + a10 * b11 + a11 * b15

            target.data[12] = a12 * b0 + a13 * b4 + a14 * b8 + a15 * b12
            target.data[13] = a12 * b1 + a13 * b5 + a14 * b9 + a15 * b13
            target.data[14] = a12 * b2 + a13 * b6 + a14 * b10 + a15 * b14
            target.data[15] = a12 * b3 + a13 * b7 + a14 * b11 + a15 * b15

            return target
        }

        /**
         * Creates an orthographic projection matrix.
         *
         * This projection is best suited for 2D rendering, UI elements, and when a uniform depth range is desired.
         *
         * @param left   The leftmost coordinate of the projection volume.
         * @param right  The rightmost coordinate of the projection volume.
         * @param bottom The bottom coordinate of the projection volume.
         * @param top    The top coordinate of the projection volume.
         * @param near   The distance to the near plane of the projection volume.
         * @param far    The distance to the far plane of the projection volume.
         * @param clipSpace The target API's NDC convention -- supplies the depth range.
         * @return The orthographic projection matrix.
         */
        // Mirrors the canonical GL entry point of the same name; collapsing the
        // parameters into an object would break that correspondence.
        @Suppress("LongParameterList")
        fun orthographic(
            left: Float,
            right: Float,
            bottom: Float,
            top: Float,
            near: Float,
            far: Float,
            clipSpace: ClipSpace,
        ): Mat4 {
            val width = right - left
            val height = top - bottom
            val depth = far - near

            val tx = -(right + left) / width
            val ty = -(top + bottom) / height

            return Mat4().apply {
                m00 = 2f / width
                m11 = 2f / height
                m22 = if (clipSpace.depthZeroToOne) -1f / depth else -2f / depth
                m03 = tx
                m13 = ty
                m23 = if (clipSpace.depthZeroToOne) -near / depth else -(far + near) / depth
            }
        }

        /**
         * Creates a frustum projection matrix.
         *
         * This projection is suitable for 3D rendering, where the view volume is a truncated pyramid (frustum).
         * Commonly used in frustum culling
         * val ratio = width / height
         * val projection = Mat4f.frustum(-ratio, ratio, -1f, 1f, 0.1f, 100.0f)
         *
         * @param left   The leftmost coordinate of the frustum.
         * @param right  The rightmost coordinate of the frustum.
         * @param bottom The bottom coordinate of the frustum.
         * @param top    The top coordinate of the frustum.
         * @param near   The distance to the near plane of the frustum.
         * @param far    The distance to the far plane of the frustum.
         * @param clipSpace The target API's NDC convention -- supplies the depth range.
         * @return The frustum projection matrix.
         */
        // Mirrors the canonical GL entry point of the same name; collapsing the
        // parameters into an object would break that correspondence.
        @Suppress("LongParameterList")
        fun frustum(
            left: Float,
            right: Float,
            bottom: Float,
            top: Float,
            near: Float,
            far: Float,
            clipSpace: ClipSpace,
        ): Mat4 {
            val width = right - left
            val height = top - bottom
            val depth = far - near
            return Mat4().apply {
                m00 = 2.0f * near / width
                m11 = 2.0f * near / height
                m02 = (right + left) / width
                m12 = (top + bottom) / height
                m22 = if (clipSpace.depthZeroToOne) -far / depth else -(far + near) / depth
                m32 = -1.0f
                m23 =
                    if (clipSpace.depthZeroToOne) -far * near / depth else -2.0f * far * near / depth
                m33 = 0f
            }
        }

        /**
         * Creates a perspective projection matrix.
         *
         * This projection is commonly used for 3D rendering, where a perspective effect is desired.
         *
         * @param fovY   The vertical field of view angle in radians.
         * @param aspect The aspect ratio of the projection volume (width / height).
         * @param near   The distance to the near plane of the projection volume.
         * @param far    The distance to the far plane of the projection volume.
         * @param clipSpace The target API's NDC convention -- supplies the depth range.
         * @return The perspective projection matrix.
         */
        fun perspective(
            fovY: Float,
            aspect: Float,
            near: Float,
            far: Float,
            clipSpace: ClipSpace,
        ): Mat4 {
            val tanHalfFovY = tan(fovY / 2f)
            val scaleY = 1f / tanHalfFovY
            val rangeInv = near - far
            return Mat4().apply {
                m00 = scaleY / aspect
                m11 = scaleY
                m22 = if (clipSpace.depthZeroToOne) far / rangeInv else (near + far) / rangeInv
                m32 = -1f
                m23 =
                    if (clipSpace.depthZeroToOne) near * far / rangeInv else 2f * near * far / rangeInv
                m33 = 0f
            }
        }

        // Mirrors the canonical GL entry point of the same name; collapsing the
        // parameters into an object would break that correspondence.

        /**
         * Creates a look-at view matrix from separate coordinate components.
         *
         * @param eyeX Camera eye X position.
         * @param eyeY Camera eye Y position.
         * @param eyeZ Camera eye Z position.
         * @param centerX Target look-at X position.
         * @param centerY Target look-at Y position.
         * @param centerZ Target look-at Z position.
         * @param upX Up vector X component.
         * @param upY Up vector Y component.
         * @param upZ Up vector Z component.
         * @return A view matrix transforming world space into camera view space.
         */
        @Suppress("LongParameterList")
        fun setLookAt(
            eyeX: Float,
            eyeY: Float,
            eyeZ: Float,
            centerX: Float,
            centerY: Float,
            centerZ: Float,
            upX: Float,
            upY: Float,
            upZ: Float,
        ): Mat4 = setLookAt(
            Vec3f(eyeX, eyeY, eyeZ),
            Vec3f(centerX, centerY, centerZ),
            Vec3f(upX, upY, upZ),
        )

        /**
         * Creates a look-at view matrix from eye, center, and up vectors.
         *
         * @param eye Camera eye position in world space.
         * @param center Target look-at position in world space.
         * @param up Camera up direction vector.
         * @return A view matrix transforming world space into camera view space.
         */
        fun setLookAt(
            eye: com.awakekt.awake.core.math.Vec3f,
            center: com.awakekt.awake.core.math.Vec3f,
            up: com.awakekt.awake.core.math.Vec3f,
        ): Mat4 = Mat4().apply {
            val f = (center - eye).normalized() // forward
            val s = f.cross(lookAtUp(f, up)).normalized() // side, from an up that is not parallel to f
            val u = s.cross(f) // up

            // Rotation goes in ROWS, matching the row-form translation below. Writing it
            // into columns instead transposes (and for an orthonormal basis, inverts) the
            // rotation, which is invisible whenever the basis happens to be the identity
            // -- eye on +Z looking down -Z -- and mirrors the view everywhere else.
            m00 = s.x
            m01 = s.y
            m02 = s.z
            m10 = u.x
            m11 = u.y
            m12 = u.z
            m20 = -f.x
            m21 = -f.y
            m22 = -f.z
            m03 = -s.dot(eye)
            m13 = -u.dot(eye)
            m23 = f.dot(eye)
        }

        /** Standard T * R * S composition -- glTF node transforms (and any other TRS-driven
         * transform, e.g. joint local transforms during animation playback) all reduce to this;
         * factored out so nothing outside [core.math] hand-rolls quaternion-to-matrix math
         * inline (see [Quat.toMat4]). */
        fun fromTrs(
            translation: com.awakekt.awake.core.math.Vec3f,
            rotation: Quat,
            scale: com.awakekt.awake.core.math.Vec3f,
        ): Mat4 = Mat4().setTrs(translation, rotation, scale)

        /** `a * b` in the standard column-major row/col sense (applies [b] first, then [a]) --
         * unlike the [Mat4.times] operator above, whose chained-matrix convention doesn't match
         * the row/col semantics the `mRC` accessors use (see that operator's callers for the
         * difference). Node-hierarchy world-transform composition (glTF scene graph, joint
         * palettes) needs this exact convention. */
        fun multiplyColumnMajor(a: Mat4, b: Mat4): Mat4 {
            val result = Mat4()
            multiplyColumnMajor(a, b, result)
            return result
        }

        /** Writes the column-major product into [target] without allocating. */
        fun multiplyColumnMajor(a: Mat4, b: Mat4, target: Mat4): Mat4 {
            for (col in 0 until 4) {
                for (row in 0 until 4) {
                    var sum = 0f
                    for (k in 0 until 4) {
                        sum += a.data[k * 4 + row] * b.data[col * 4 + k]
                    }
                    target.data[col * 4 + row] = sum
                }
            }
            return target
        }
    }

    override fun toString(): String = buildString {
        append("| $m00 $m01 $m02 $m03 |\n")
        append("| $m10 $m11 $m12 $m13 |\n")
        append("| $m20 $m21 $m22 $m23 |\n")
        append("| $m30 $m31 $m32 $m33 |")
    }
}

/**
 * Elementwise sum -- `result[i] = this[i] + other[i]`.
 *
 * Matrix addition has no inner product, unlike [times]. This previously ran [times]'s triple
 * loop with `*` swapped for `+`, which summed `a[i,k] + b[k,j]` over k and made every entry of
 * `identity + identity` equal 2.
 */
operator fun Mat4.plus(other: Mat4): Mat4 {
    val result = Mat4()
    for (i in result.data.indices) {
        result.data[i] = data[i] + other.data[i]
    }
    return result
}

/**
 * Multiplies two matrices and returns the product as a new matrix.
 *
 * @param other The right matrix operand.
 * @return A new [Mat4] containing the matrix product.
 */
operator fun Mat4.times(other: Mat4): Mat4 {
    val result = Mat4()
    for (i in 0 until 4) {
        for (j in 0 until 4) {
            var sum = 0.0f
            for (k in 0 until 4) {
                sum += data[i * 4 + k] * other.data[k * 4 + j]
            }
            result.data[i * 4 + j] = sum
        }
    }
    return result
}

/**
 * In-place [transformPosition] -- see it for the convention this follows and why it changed.
 */
fun Mat4.transformToPosition(posDest: Vec4) {
    val x = posDest.x
    val y = posDest.y
    val z = posDest.z
    val w = posDest.w
    val mat = this
    val resultX = mat.m00 * x + mat.m01 * y + mat.m02 * z + mat.m03 * w
    val resultY = mat.m10 * x + mat.m11 * y + mat.m12 * z + mat.m13 * w
    val resultZ = mat.m20 * x + mat.m21 * y + mat.m22 * z + mat.m23 * w
    val resultW = mat.m30 * x + mat.m31 * y + mat.m32 * z + mat.m33 * w
    posDest[resultX, resultY, resultZ] = resultW
}

/**
 * `matrix * position`, the same order every shader in this repo uses
 * (`uniforms.mvp * vec4f(inPosition, 1.0)`) and the one [Mat4.translate]/[Mat4.fromTrs] store
 * for: translation lives in `m03/m13/m23`, and it has to be read across a row.
 *
 * This used to read down the columns instead, i.e. it transformed by the TRANSPOSE. Nothing in
 * the engine noticed, because the CPU never transforms a point on the render path -- matrices go
 * to the GPU as raw column-major floats and the multiply happens there. It surfaced the moment
 * something needed a point transformed on the CPU (a bounding box, a gizmo handle): a translated
 * box did not move.
 */
fun Mat4.transformPosition(position: Vec4): Vec4 {
    val x = position.x
    val y = position.y
    val z = position.z
    val w = position.w

    val resultX = m00 * x + m01 * y + m02 * z + m03 * w
    val resultY = m10 * x + m11 * y + m12 * z + m13 * w
    val resultZ = m20 * x + m21 * y + m22 * z + m23 * w
    val resultW = m30 * x + m31 * y + m32 * z + m33 * w
    return Vec4(resultX, resultY, resultZ, resultW)
}

/**
 * The determinant, via cofactor expansion on the first row.
 *
 * Shares its 2x2 sub-determinants with [inverse] -- the same numbers appear there, so a caller
 * that needs both pays for them twice. Fine at the rate a matrix is actually inverted (a picking
 * ray per click, not per draw call); if that changes, fuse them.
 */
fun Mat4.determinant(): Float {
    val s0 = m00 * m11 - m01 * m10
    val s1 = m00 * m12 - m02 * m10
    val s2 = m00 * m13 - m03 * m10
    val s3 = m01 * m12 - m02 * m11
    val s4 = m01 * m13 - m03 * m11
    val s5 = m02 * m13 - m03 * m12

    val c5 = m22 * m33 - m23 * m32
    val c4 = m21 * m33 - m23 * m31
    val c3 = m21 * m32 - m22 * m31
    val c2 = m20 * m33 - m23 * m30
    val c1 = m20 * m32 - m22 * m30
    val c0 = m20 * m31 - m21 * m30

    return s0 * c5 - s1 * c4 + s2 * c3 + s3 * c2 - s4 * c1 + s5 * c0
}

/**
 * Writes the inverse of this matrix into [out] without allocating, returning `true` when invertible
 * and `false` (leaving [out] unchanged) when this matrix is singular. Supports aliasing (`out === this`).
 */
fun Mat4.invertInto(out: Mat4): Boolean {
    val a00 = m00
    val a01 = m01
    val a02 = m02
    val a03 = m03
    val a10 = m10
    val a11 = m11
    val a12 = m12
    val a13 = m13
    val a20 = m20
    val a21 = m21
    val a22 = m22
    val a23 = m23
    val a30 = m30
    val a31 = m31
    val a32 = m32
    val a33 = m33

    val s0 = a00 * a11 - a01 * a10
    val s1 = a00 * a12 - a02 * a10
    val s2 = a00 * a13 - a03 * a10
    val s3 = a01 * a12 - a02 * a11
    val s4 = a01 * a13 - a03 * a11
    val s5 = a02 * a13 - a03 * a12

    val c5 = a22 * a33 - a23 * a32
    val c4 = a21 * a33 - a23 * a31
    val c3 = a21 * a32 - a22 * a31
    val c2 = a20 * a33 - a23 * a30
    val c1 = a20 * a32 - a22 * a30
    val c0 = a20 * a31 - a21 * a30

    val determinant = s0 * c5 - s1 * c4 + s2 * c3 + s3 * c2 - s4 * c1 + s5 * c0
    if (determinant == 0f || !determinant.isFinite()) return false
    val invDet = 1f / determinant

    out.m00 = (a11 * c5 - a12 * c4 + a13 * c3) * invDet
    out.m01 = (-a01 * c5 + a02 * c4 - a03 * c3) * invDet
    out.m02 = (a31 * s5 - a32 * s4 + a33 * s3) * invDet
    out.m03 = (-a21 * s5 + a22 * s4 - a23 * s3) * invDet

    out.m10 = (-a10 * c5 + a12 * c2 - a13 * c1) * invDet
    out.m11 = (a00 * c5 - a02 * c2 + a03 * c1) * invDet
    out.m12 = (-a30 * s5 + a32 * s2 - a33 * s1) * invDet
    out.m13 = (a20 * s5 - a22 * s2 + a23 * s1) * invDet

    out.m20 = (a10 * c4 - a11 * c2 + a13 * c0) * invDet
    out.m21 = (-a00 * c4 + a01 * c2 - a03 * c0) * invDet
    out.m22 = (a30 * s4 - a31 * s2 + a33 * s0) * invDet
    out.m23 = (-a20 * s4 + a21 * s2 - a23 * s0) * invDet

    out.m30 = (-a10 * c3 + a11 * c1 - a12 * c0) * invDet
    out.m31 = (a00 * c3 - a01 * c1 + a02 * c0) * invDet
    out.m32 = (-a30 * s3 + a31 * s1 - a32 * s0) * invDet
    out.m33 = (a20 * s3 - a21 * s1 + a22 * s0) * invDet
    return true
}

/**
 * The inverse, or `null` when this matrix is singular (a zero scale collapses an axis, and no
 * inverse exists -- returning identity or garbage there would silently produce wrong positions
 * far from the call that caused it).
 *
 * Unprojection is what this exists for: turning a screen pixel back into a world-space ray needs
 * the inverse view-projection, and without it a picking implementation has to approximate by
 * projecting every candidate forward instead (see the studio gizmo's own doc comment).
 *
 * Convention-free by construction: it inverts the matrix, so it composes with whichever
 * multiplication order the caller already uses. [Mat4Test] pins that down by round-tripping
 * through this codebase's own [transformPosition] rather than asserting a layout.
 */
fun Mat4.inverse(): Mat4? {
    val out = Mat4()
    return if (invertInto(out)) out else null
}

/** Rows and columns swapped. */
fun Mat4.transpose(): Mat4 = Mat4().also { out ->
    out.m00 = m00
    out.m01 = m10
    out.m02 = m20
    out.m03 = m30
    out.m10 = m01
    out.m11 = m11
    out.m12 = m21
    out.m13 = m31
    out.m20 = m02
    out.m21 = m12
    out.m22 = m22
    out.m23 = m32
    out.m30 = m03
    out.m31 = m13
    out.m32 = m23
    out.m33 = m33
}

/**
 * The inverse-transpose of this model matrix -- what normals must be transformed by, and `null`
 * when the model matrix is singular.
 *
 * Transforming a normal by the model matrix itself is only correct under uniform scale. Under
 * non-uniform scale it skews the normal off the surface, and the lighting goes subtly wrong with
 * nothing crashing: squash an object on one axis and it lights as though it were still round.
 * The shaders in this repo are handed `model` today, so this is the fix for that, not a
 * speculative helper.
 */
fun Mat4.normalMatrix(): Mat4? = inverse()?.transpose()
