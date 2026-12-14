/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

/**
 * Returns the cached value for [key], or computes, inserts, and returns [factory]'s result on miss
 * without allocating a closure when [key] is already present.
 *
 * @param K Cache key type.
 * @param V Cache value type.
 * @param key Key to look up or insert.
 * @param factory Producer invoked only when [key] is absent from the cache.
 * @return The existing or newly inserted value.
 */
inline fun <K : Any, V : Any> ManagedLruCache<K, V>.getOrPut(key: K, factory: () -> V): V {
    val existing = get(key)
    if (existing != null) return existing
    val created = factory()
    put(key, created)
    return created
}
