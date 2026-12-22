/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.scene.character

/** Visual and locomotion phase of a character swimming in water. */
enum class SwimPhase {
    /** Floating or treading upright at the water surface. */
    Float,

    /** Swimming horizontally along the water surface. */
    SurfaceSwim,

    /** Fully submerged beneath the waterline or actively diving down. */
    Underwater,
}
