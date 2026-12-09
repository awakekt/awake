/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.host

import kotlinx.coroutines.Dispatchers
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.URL

private object ResourceClassLoaderAnchor

/**
 * Reads a bundled resource from JVM desktop classpath resources at [path] as raw bytes, offloading
 * onto [Dispatchers.IO] when called from a confined dispatcher.
 *
 * When the resource connection reports a known length (the common case for JAR entries and files),
 * bytes are read straight into one exact-sized [ByteArray] rather than growing and copying through
 * a `ByteArrayOutputStream` (#2011).
 *
 * @param path The relative resource path to read.
 * @return The raw byte contents of the resource.
 */
actual suspend fun readResourceBytes(path: String): ByteArray {
    val callerLoader = Thread.currentThread().contextClassLoader ?: ClassLoader.getSystemClassLoader()
    return withHostIoIfConfined(Dispatchers.IO) {
        val url = callerLoader.getResource(path)
            ?: Thread.currentThread().contextClassLoader?.getResource(path)
            ?: ClassLoader.getSystemClassLoader()?.getResource(path)
            ?: ResourceClassLoaderAnchor::class.java.classLoader?.getResource(path)
            ?: error("Resource not found: $path")
        readUrlBytesExact(url)
    }
}

private fun readUrlBytesExact(url: URL): ByteArray {
    val connection = url.openConnection()
    val length = connection.contentLengthLong
    return connection.getInputStream().use { stream ->
        if (length in 0L..Int.MAX_VALUE.toLong()) {
            readStreamExact(stream, length.toInt())
        } else {
            stream.readAllBytes()
        }
    }
}

internal fun readStreamExact(stream: InputStream, expectedLength: Int): ByteArray {
    if (expectedLength == 0) {
        val first = stream.read()
        return if (first == -1) ByteArray(0) else readRemainder(stream, ByteArray(0), 0, first.toByte())
    }
    val buffer = ByteArray(expectedLength)
    var offset = 0
    var eofEarly = false
    while (offset < expectedLength && !eofEarly) {
        val read = stream.read(buffer, offset, expectedLength - offset)
        if (read == -1) eofEarly = true else offset += read
    }
    return when {
        eofEarly -> buffer.copyOf(offset)
        else -> {
            val extra = stream.read()
            if (extra == -1) buffer else readRemainder(stream, buffer, offset, extra.toByte())
        }
    }
}

private fun readRemainder(stream: InputStream, prefix: ByteArray, prefixLength: Int, extraByte: Byte): ByteArray {
    val out = ByteArrayOutputStream(maxOf(prefixLength + 1 + REMAINDER_SLACK_BYTES, REMAINDER_SLACK_BYTES))
    out.write(prefix, 0, prefixLength)
    out.write(extraByte.toInt() and 0xFF)
    val chunk = ByteArray(COPY_BUFFER_BYTES)
    while (true) {
        val read = stream.read(chunk)
        if (read == -1) break
        out.write(chunk, 0, read)
    }
    return out.toByteArray()
}

private const val REMAINDER_SLACK_BYTES = 256
private const val COPY_BUFFER_BYTES = 8 * 1024
