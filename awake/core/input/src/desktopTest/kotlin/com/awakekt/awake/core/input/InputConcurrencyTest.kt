/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.input

import com.awakekt.awake.testing.allocation.assertAllocatesNothing
import com.awakekt.awake.testing.allocation.readAllocation
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Concurrency and allocation checks for [Input] when a host's UI/event thread mutates the
 * accumulator concurrently with a dedicated render thread calling [Input.updateSnapshot].
 */
class InputConcurrencyTest {
    @Test
    fun concurrentMultiTouchAndSnapshotChurnNeverThrowsOrCorruptsState() {
        val input = Input()
        val touchPinch = TouchPinch()
        val start = CountDownLatch(1)
        val producerDone = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)

        val producer = Thread(
            {
                start.await()
                runCatching {
                    for (step in 1..CHURN_ITERATIONS) {
                        runChurnStep(input, touchPinch, step)
                    }
                    input.setTouch(0L, 0f, 0f, down = false)
                    input.setTouch(1L, 0f, 0f, down = false)
                    touchPinch.end()
                }.onFailure { failure.compareAndSet(null, it) }
                producerDone.set(true)
            },
            "InputConcurrencyTest-Producer",
        )

        var frames = 0
        producer.start()
        start.countDown()
        runCatching {
            while (!producerDone.get() || frames < MIN_SNAPSHOTS) {
                val snapshot = input.updateSnapshot()
                input.textInputFocused = (frames and 1) == 0
                input.textInputPassword = (frames and 2) != 0
                if (snapshot.clipboardCommands.isNotEmpty()) {
                    input.clipboardWrite = "copied-$frames"
                }
                val pinch = snapshot.pinch
                if (pinch != null) {
                    assertTrue(pinch.scale.isFinite() && pinch.scale > 0f, "corrupt pinch: $pinch")
                }
                frames++
            }
        }.onFailure { failure.compareAndSet(null, it) }

        producer.join()
        assertNull(failure.get(), "concurrent Input mutation failed: ${failure.get()}")

        // Drain the final lifted touch frame and verify clean idle state afterward.
        input.updateSnapshot()
        val idle = input.updateSnapshot()
        assertTrue(idle.touches.isEmpty(), "expected no lingering touches, got ${idle.touches}")
    }

    private fun runChurnStep(input: Input, touchPinch: TouchPinch, step: Int) {
        val x = step.toFloat()
        input.setTouch(0L, x, 100f, down = true)
        input.setTouch(1L, x + 80f + (step % 40), 100f, down = true)
        touchPinch.update(input)
        if (step % 3 == 0) {
            input.setTouch(1L, x + 80f, 100f, down = false)
            touchPinch.update(input)
        }
        if (step % 7 == 0) {
            input.setTouch(0L, x, 100f, down = false)
            input.setTouch(0L, x + 1f, 100f, down = true)
        }
        if (step % 5 == 0) {
            input.setKeyDown(Key.W, step % 10 == 0)
            input.setGamepadButton(GamepadButton.South, step % 10 == 0)
            input.pushTypedText("a")
            input.pushEditAction(TextEditAction.ArrowRight)
            input.pushClipboardCommand(ClipboardCommand.Copy)
            input.setImeComposition(ImeComposition("k", 1, 1))
            input.commitImeText("k")
            input.scrollDeltaY = 1f
            input.scrollSource = ScrollSource.Trackpad
            input.takeClipboardWrite()
        }
        if (step % 11 == 0) {
            input.clearKeys()
            input.releaseGamepadButtons()
        }
    }

    @Test
    fun withLockCommitsMultiFingerBatchAtomicallyAgainstUpdateSnapshot() {
        val input = Input()
        val start = CountDownLatch(1)
        val producerDone = AtomicBoolean(false)
        val failure = AtomicReference<Throwable?>(null)

        val producer = Thread(
            {
                start.await()
                runCatching {
                    for (step in 1..ATOMIC_BATCH_ITERATIONS) {
                        val bothDown = step % 4 != 0
                        val coord = step.toFloat()
                        input.withLock {
                            input.setTouch(0L, coord, coord, down = bothDown)
                            input.setTouch(1L, coord, coord, down = bothDown)
                        }
                    }
                }.onFailure { failure.compareAndSet(null, it) }
                producerDone.set(true)
            },
            "InputConcurrencyTest-BatchProducer",
        )

        var observedPairs = 0
        producer.start()
        start.countDown()
        runCatching {
            while (!producerDone.get()) {
                val touches = input.updateSnapshot().touches
                if (touches.isEmpty()) continue
                assertEquals(2, touches.size, "atomic batch must expose both fingers together: $touches")
                val first = touches[0]
                val second = touches[1]
                assertEquals(first.down, second.down, "torn down state across atomic batch: $touches")
                assertEquals(first.x, second.x, "torn coordinates across atomic batch: $touches")
                observedPairs++
            }
        }.onFailure { failure.compareAndSet(null, it) }

        producer.join()
        assertNull(failure.get(), "atomic batch visibility failed: ${failure.get()}")
        assertTrue(observedPairs > 0, "expected reader to observe at least one live touch pair")
    }

    @Test
    fun lockedInputMutationsAllocateNothingPerCall() {
        val input = Input()
        input.setTouch(0L, 10f, 20f, down = true)
        input.setKeyDown(Key.W, down = true)
        input.updateSnapshot()

        val reading = readAllocation(ALLOC_CALLS_PER_WINDOW) {
            repeat(ALLOC_CALLS_PER_WINDOW) { step ->
                val x = (step and 255).toFloat()
                input.setTouch(0L, x, 20f, down = true)
                input.setPointer(down = true, x = x, y = 20f)
                input.setKeyDown(Key.W, down = true)
                input.addPinch(1.0001f, x, 20f)
            }
        }
        assertAllocatesNothing(reading, "locked Input mutations")
    }

    private companion object {
        const val CHURN_ITERATIONS = 15_000
        const val ATOMIC_BATCH_ITERATIONS = 20_000
        const val MIN_SNAPSHOTS = 100
        const val ALLOC_CALLS_PER_WINDOW = 10_000
    }
}
