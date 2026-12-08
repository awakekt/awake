/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.sample.netdemo

import com.awakekt.awake.net.PacketReader
import com.awakekt.awake.net.PacketWriter
import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * The Phase 1 exit criterion from docs/plans/network.md: decoding a snapshot allocates nothing.
 * Snapshot decode runs every tick on every client, so an allocation here is GC pressure inside
 * the frame loop, not a library detail.
 *
 * Same measurement idiom as `ConstraintsAllocationProbe`: JVM-only, because
 * `currentThreadAllocatedBytes` has no wasm or Native equivalent.
 */
class TickCodecAllocationProbe {
    private val writer = PacketWriter()
    private val reader = PacketReader()
    private val decoded = SnapshotBuffer(initialCapacity = PLAYERS)
    private val packet = buildPacket()

    @Test
    fun snapshotDecodeAllocatesNothing() {
        assertEscapeAnalysisOff()
        warmUp()
        val medianBytes = measureMedian {
            repeat(OPS) {
                reader.reset(packet)
                sink += if (TickCodec.decodeSnapshot(reader, decoded)) decoded.count else 0
            }
        }
        println("decode: $medianBytes bytes median / $OPS snapshots of $PLAYERS players")
        assertEquals(0L, medianBytes / OPS, "snapshot decode must allocate 0 B/op; median window allocated $medianBytes B")
    }

    /** Encode allocates nothing into a reused writer. */
    @Test
    fun snapshotEncodeAllocatesOnlyThePacket() {
        assertEscapeAnalysisOff()
        warmUp()
        val source = sourceBuffer()
        val medianBytes = measureMedian {
            repeat(OPS) {
                TickCodec.encodeSnapshot(writer, tick = it.toLong(), players = source)
                sink += writer.size
            }
        }
        val perOp = medianBytes.toDouble() / OPS
        println("encode: $medianBytes bytes median / $OPS snapshots = $perOp B/op")
        assertEquals(0L, medianBytes / OPS, "encoding into a reused writer must allocate 0 B/op; median window allocated $medianBytes B")
    }

    @Test
    fun decodingAForgedCountAllocatesNothing() {
        assertEscapeAnalysisOff()
        warmUp()
        val hostile = forgedCountPacket()
        val into = SnapshotBuffer()
        val medianBytes = measureMedian {
            repeat(OPS) {
                reader.reset(hostile)
                sink += if (TickCodec.decodeSnapshot(reader, into)) 1 else 0
            }
        }
        println("reject: $medianBytes bytes median / $OPS hostile packets")
        assertTrue(medianBytes / OPS == 0L, "rejecting a malformed packet allocated $medianBytes B median over $OPS ops")
    }

    private fun sourceBuffer() = SnapshotBuffer(initialCapacity = PLAYERS).apply {
        repeat(PLAYERS) { add(netId = it.toLong(), x = it * STRIDE, y = -it * STRIDE) }
    }

    private fun buildPacket(): ByteArray {
        val scratch = PacketWriter()
        TickCodec.encodeSnapshot(scratch, tick = 1, players = sourceBuffer())
        return scratch.toPacket()
    }

    private fun forgedCountPacket(): ByteArray {
        val scratch = PacketWriter()
        scratch.writeByte(TickCodec.Opcode.SNAPSHOT)
        scratch.writeVarLong(1)
        scratch.writeVarInt(Int.MAX_VALUE)
        return scratch.toPacket()
    }

    /** Escapes so the JIT cannot delete the work being measured. */
    private var sink: Int = 0

    private fun warmUp() {
        val source = sourceBuffer()
        val hostile = forgedCountPacket()
        val into = SnapshotBuffer()
        repeat(WARM_UP_ROUNDS) {
            TickCodec.encodeSnapshot(writer, tick = it.toLong(), players = source)
            reader.reset(packet)
            sink += if (TickCodec.decodeSnapshot(reader, decoded)) decoded.count else 0
            reader.reset(hostile)
            sink += if (TickCodec.decodeSnapshot(reader, into)) 1 else 0
        }
    }

    private fun assertEscapeAnalysisOff() {
        val diagnostics = ManagementFactory.getPlatformMXBean(com.sun.management.HotSpotDiagnosticMXBean::class.java)
        assertEquals("false", diagnostics.getVMOption("DoEscapeAnalysis").value, "this probe needs -XX:-DoEscapeAnalysis")
    }

    private inline fun measureMedian(block: () -> Unit): Long {
        val windows = LongArray(WINDOWS)
        for (i in 0 until WINDOWS) {
            val before = allocatedBytes()
            block()
            windows[i] = allocatedBytes() - before
        }
        windows.sort()
        return windows[WINDOWS / 2]
    }

    private companion object {
        const val OPS = 100_000
        const val WARM_UP_ROUNDS = 10_000
        const val WINDOWS = 5
        const val PLAYERS = 16
        const val STRIDE = 3.75f

        private val threads = ManagementFactory.getThreadMXBean() as ThreadMXBean

        fun allocatedBytes(): Long = threads.currentThreadAllocatedBytes
    }
}
