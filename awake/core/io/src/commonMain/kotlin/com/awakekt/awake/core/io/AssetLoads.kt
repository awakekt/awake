/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.io

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext

/** Where one of an [AssetLoads]' assets is: still loading, loaded, or failed. */
sealed interface AssetLoad<out T> {
    /** Its load has started and not finished. */
    data object Loading : AssetLoad<Nothing>

    /** It is loaded: [value] is the decoded asset. */
    data class Loaded<T>(val value: T) : AssetLoad<T>

    /** It could not be loaded, for [cause]; it is not tried again until it is [AssetLoads.forget]ten. */
    data class Failed(val cause: Throwable) : AssetLoad<Nothing>
}

/**
 * Assets read and decoded by path, off the frame, each once however many ask for it: a sound's clip or
 * an image that a system and a prewarm both want share the one load.
 *
 * [request] starts a path's load the first time it is asked for, in the scope given or, when it names
 * none, under a job of this one's own that is a child of its owner's scope,
 * and answers [AssetLoad.Loading] until a later ask finds it finished. A load hands its result back
 * through a channel, so [request] and [loaded] only change on the thread that asks: the frame
 * thread. A load cancelled before it finished, by its scope ending or by [release], is forgotten, so the
 * next ask starts it again.
 *
 * An asset is kept once loaded. One that is [hold]ed, such as by a prewarm, is dropped again when its last
 * hold is [release]d, unless it was [put] in, which keeps it until [forget] or [close]. A hold released
 * while the asset still loads cancels the load.
 *
 * Made, asked and closed on the frame thread.
 *
 * @param T What a load decodes to.
 * @param scope The owner's scope, such as the scene session's: a load [request] starts without naming a
 *   scope runs in it, under a job of this one's own, so ending [scope] stops it and [close] stops only
 *   this one's.
 * @param context Added to a load's context when [request] names no scope, such as the dispatcher it
 *   runs on; [scope]'s own unless given. It holds no [Job].
 * @param read Reads and decodes the asset at a path, throwing when it can't.
 */
class AssetLoads<T : Any>(
    private val scope: CoroutineScope,
    context: CoroutineContext = EmptyCoroutineContext,
    read: suspend (path: String) -> T,
) : AutoCloseable {
    private val reader = read

    // The parent of the loads started with no scope named: a child of [scope]'s job, which [close] cancels.
    private val ownJob = SupervisorJob(scope.coroutineContext[Job])
    private val ownContext: CoroutineContext = run {
        require(context[Job] == null) { "AssetLoads' context holds no Job: its loads run under its owner's scope" }
        context + ownJob
    }
    private val finished = Channel<Finished<T>>(Channel.UNLIMITED)
    private val entries = HashMap<String, Entry<T>>()
    private val values = HashMap<String, T>()
    private val jobs = HashMap<String, Job>()
    private val holds = HashMap<String, Int>()
    private val kept = HashSet<String>()
    private var accessSeq = 0L
    private var closed = false

    /**
     * Maximum number of unheld, unkept settled assets retained before least-recently-used entries
     * are evicted. Defaults to [Int.MAX_VALUE] (unbounded); lowering evicts excess entries at once.
     */
    var maxCachedEntries: Int = Int.MAX_VALUE
        set(value) {
            field = value.coerceAtLeast(1)
            evictOverLimitEntries(field, entries, values, holds, kept, jobs, onEvict)
        }

    /** Optional hook invoked whenever a loaded value is dropped by eviction, [trimMemory], [forget], or [close]. */
    var onEvict: ((path: String, value: T) -> Unit)? = null

    /** The assets loaded so far, by path: a live view, for a system that looks them up each frame. */
    val loaded: Map<String, T>
        get() {
            receiveFinished()
            return values
        }

    /** Adds an asset already decoded, such as one read when the scene loaded; it is kept until [forget]. */
    fun put(path: String, value: T) {
        jobs.remove(path)?.cancel()
        entries[path] = Entry(AssetLoad.Loaded(value), ++accessSeq)
        values[path] = value
        kept += path
    }

    /**
     * Where [path]'s asset is, starting its load the first time it is asked for: in [scope], or with
     * none, in the owner's scope under this one's job. After [close] an unknown path answers
     * [AssetLoad.Loading] and starts nothing.
     */
    fun request(path: String, scope: CoroutineScope? = null): AssetLoad<T> {
        receiveFinished()
        val existing = entries[path]
        if (existing != null) {
            existing.lastUsedSeq = ++accessSeq
            return existing.state
        }
        if (!closed) start(path, scope)
        return entries[path]?.state ?: AssetLoad.Loading
    }

    private fun start(path: String, scope: CoroutineScope?) {
        entries[path] = Entry(AssetLoad.Loading, ++accessSeq)
        // With no scope named, the load runs in the owner's scope under this one's job.
        val job = (scope ?: this.scope).launch(if (scope == null) ownContext else EmptyCoroutineContext) {
            finished.trySend(Finished(path, coroutineContext[Job], attempt(path)))
        }
        jobs[path] = job
        // A load cancelled before it finished, such as when its scope ends, is forgotten for the next ask.
        job.invokeOnCompletion { cause -> if (cause != null) finished.trySend(Finished(path, job, null)) }
        // A dispatcher that runs the load at once, as a test's may, has finished it already.
        receiveFinished()
    }

    /** Keeps [path]'s asset until a matching [release]; [request] it to start its load. */
    fun hold(path: String) {
        holds[path] = (holds[path] ?: 0) + 1
    }

    /**
     * Lets go of one [hold] on [path]. The last one drops the asset, or cancels its load, unless it was
     * [put] in. Releasing a path that isn't held is harmless.
     */
    fun release(path: String) {
        val count = holds[path] ?: return
        if (count > 1) {
            holds[path] = count - 1
            return
        }
        holds -= path
        if (path !in kept) forget(path)
    }

    /** How many [hold]s [path] has. */
    fun holdCount(path: String): Int = holds[path] ?: 0

    /** Drops [path]'s asset, or cancels its load, so the next [request] reads it again. */
    fun forget(path: String) {
        jobs.remove(path)?.cancel()
        entries -= path
        val removed = values.remove(path)
        kept -= path
        if (removed != null) onEvict?.invoke(path, removed)
    }

    /**
     * Drops all settled entries that are neither [hold]ed, [put] (kept), nor actively loading, so
     * memory pressure reclaims unreferenced assets without disturbing held prewarms or active loads.
     */
    fun trimMemory() {
        receiveFinished()
        val iterator = entries.entries.iterator()
        while (iterator.hasNext()) {
            val (path, _) = iterator.next()
            if (path in holds || path in kept || path in jobs) continue
            iterator.remove()
            val removed = values.remove(path)
            if (removed != null) onEvict?.invoke(path, removed)
        }
    }

    /** Cancels every load and drops every asset. Closing twice is harmless. */
    override fun close() {
        closed = true
        ownJob.cancel()
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        entries.clear()
        val evictHook = onEvict
        if (evictHook != null && values.isNotEmpty()) {
            val snapshot = values.entries.map { it.key to it.value }
            values.clear()
            for ((path, value) in snapshot) evictHook(path, value)
        } else {
            values.clear()
        }
        holds.clear()
        kept.clear()
    }

    // TooGenericExceptionCaught: a reader reports an asset it can't decode in its own exception type.
    @Suppress("TooGenericExceptionCaught")
    private suspend fun attempt(path: String): AssetLoad<T> = try {
        AssetLoad.Loaded(reader(path))
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        AssetLoad.Failed(failure)
    }

    private fun receiveFinished() {
        while (true) {
            val done = finished.tryReceive().getOrNull() ?: return
            // A result from a load that was cancelled, forgotten or replaced since is dropped.
            if (jobs[done.path] !== done.job) continue
            jobs -= done.path
            when (val result = done.result) {
                null -> entries -= done.path
                is AssetLoad.Loaded -> {
                    val slot = entries[done.path]
                    if (slot != null) {
                        slot.state = result
                        slot.lastUsedSeq = ++accessSeq
                    } else {
                        entries[done.path] = Entry(result, ++accessSeq)
                    }
                    values[done.path] = result.value
                    evictOverLimitEntries(
                        maxCachedEntries,
                        entries,
                        values,
                        holds,
                        kept,
                        jobs,
                        onEvict,
                        protectedPath = done.path,
                    )
                }
                else -> {
                    val slot = entries[done.path]
                    if (slot != null) {
                        slot.state = result
                        slot.lastUsedSeq = ++accessSeq
                    } else {
                        entries[done.path] = Entry(result, ++accessSeq)
                    }
                    evictOverLimitEntries(
                        maxCachedEntries,
                        entries,
                        values,
                        holds,
                        kept,
                        jobs,
                        onEvict,
                        protectedPath = done.path,
                    )
                }
            }
        }
    }

    internal class Entry<T>(var state: AssetLoad<T>, var lastUsedSeq: Long)

    private class Finished<T>(val path: String, val job: Job?, val result: AssetLoad<T>?)
}

private fun isEntryProtected(
    path: String,
    protectedPath: String?,
    holds: Map<String, Int>,
    kept: Set<String>,
    jobs: Map<String, Job>,
): Boolean = path == protectedPath || path in holds || path in kept || path in jobs

@Suppress("LongParameterList")
private fun <T : Any> findOldestEvictablePath(
    entries: Map<String, AssetLoads.Entry<T>>,
    holds: Map<String, Int>,
    kept: Set<String>,
    jobs: Map<String, Job>,
    protectedPath: String?,
): String? {
    var victimPath: String? = null
    var oldestSeq = Long.MAX_VALUE
    for ((path, entry) in entries) {
        if (!isEntryProtected(path, protectedPath, holds, kept, jobs) && entry.lastUsedSeq < oldestSeq) {
            oldestSeq = entry.lastUsedSeq
            victimPath = path
        }
    }
    return victimPath
}

@Suppress("LongParameterList")
private fun <T : Any> evictOverLimitEntries(
    maxCachedEntries: Int,
    entries: MutableMap<String, AssetLoads.Entry<T>>,
    values: MutableMap<String, T>,
    holds: Map<String, Int>,
    kept: Set<String>,
    jobs: Map<String, Job>,
    onEvict: ((path: String, value: T) -> Unit)?,
    protectedPath: String? = null,
) {
    if (maxCachedEntries == Int.MAX_VALUE) return
    var evictableCount = entries.keys.count { !isEntryProtected(it, null, holds, kept, jobs) }
    while (evictableCount > maxCachedEntries) {
        val victim = findOldestEvictablePath(entries, holds, kept, jobs, protectedPath) ?: break
        entries.remove(victim)
        val removed = values.remove(victim)
        if (removed != null) onEvict?.invoke(victim, removed)
        evictableCount--
    }
}
