/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.animation

/**
 * Selects how skeletal joint palettes deform mesh vertices.
 */
enum class SkinningMode {
    /** Standard Linear Blend Skinning (LBS) using 4x4 bone matrices. */
    Linear,

    /**
     * Dual-Quaternion Skinning (DQS / Kavan et al. DLB): blends rigid rotations and translations
     * without matrix-averaging shrinkage, preventing shoulder volume pinch and forearm/wrist
     * candy-wrapper collapse.
     */
    DualQuaternion,
}
