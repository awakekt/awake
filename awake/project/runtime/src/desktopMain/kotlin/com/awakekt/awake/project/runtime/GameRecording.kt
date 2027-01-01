/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.project.runtime

import com.awakekt.awake.core.audio.AudioPlayer
import com.awakekt.awake.engine.platform.GraphicsEngine

/**
 * Entry point for a compiled desktop game recorded by `awake record`. Register one public no-arg
 * implementation with ServiceLoader. The host creates the surface, advances the engine and owns
 * both the engine and audio lifecycle. Keep input scripts and camera decisions in the game.
 */
interface GameRecording {
    /** Return a fresh engine with the normal game HUD and route its sounds through [audio]. */
    fun create(audio: AudioPlayer): GraphicsEngine

    /** Called before each fixed tick, independent of the encoded frame rate. */
    fun beforeTick(tick: Long) {}

    /** True after the final tick to present. A recording may also end at the requested frame limit. */
    fun finished(): Boolean = false
}
