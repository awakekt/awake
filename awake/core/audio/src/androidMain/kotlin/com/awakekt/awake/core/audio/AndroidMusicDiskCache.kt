/*
 * SPDX-FileCopyrightText: 2023-2026 Ron June Valdoz
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package com.awakekt.awake.core.audio

import java.io.File
import java.io.IOException
import java.security.MessageDigest

internal const val AUDIO_STREAMS_CACHE_DIR: String = "audio-streams"
internal const val DEFAULT_MAX_MUSIC_CACHE_BYTES: Long = 64L * 1024L * 1024L
internal const val DEFAULT_MAX_MUSIC_CACHE_FILES: Int = 32

private const val MAX_CACHE_EXTENSION_LENGTH = 8
private const val DEFAULT_CACHE_EXTENSION = "bin"
private const val TEMP_FILE_SUFFIX = ".tmp"
private const val HEX_CHARS = "0123456789abcdef"

private val EXTENSION_BY_MIME_TYPE: Map<String, String> = mapOf(
    "audio/mpeg" to "mp3",
    "audio/mp3" to "mp3",
    "audio/ogg" to "ogg",
    "audio/opus" to "opus",
    "audio/mp4" to "m4a",
    "audio/aac" to "aac",
    "audio/wav" to "wav",
    "audio/x-wav" to "wav",
    "audio/flac" to "flac",
)

/**
 * Materializes [MusicStreamSource.EncodedBytes] into content-addressed files under
 * `<cacheRootDir>/audio-streams/<sha256>.<ext>` with LRU pruning so Android `MediaPlayer` can
 * use `setDataSource(String)` instead of OEM-buggy `MediaDataSource` Binder callbacks.
 */
internal class AndroidMusicDiskCache(
    cacheRootDir: File,
    private val maxCacheBytes: Long = DEFAULT_MAX_MUSIC_CACHE_BYTES,
    private val maxCacheFiles: Int = DEFAULT_MAX_MUSIC_CACHE_FILES,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    init {
        require(maxCacheBytes > 0L) { "maxCacheBytes must be positive, got $maxCacheBytes." }
        require(maxCacheFiles > 0) { "maxCacheFiles must be positive, got $maxCacheFiles." }
    }

    val streamsDir: File = File(cacheRootDir, AUDIO_STREAMS_CACHE_DIR)
    private val ioLock = Any()

    /**
     * Materializes [source] to disk when it is a non-empty [MusicStreamSource.EncodedBytes],
     * returning a [MusicStreamSource.FilePath] pointing at the cached file. Falls back to the
     * original [source] if disk I/O fails.
     */
    fun materialize(source: MusicStreamSource): MusicStreamSource = when {
        source !is MusicStreamSource.EncodedBytes || source.bytes.isEmpty() -> source
        else -> runCatching {
            synchronized(ioLock) {
                materializeEncodedLocked(source)
            }
        }.getOrElse { error ->
            logTrackWarning("Disk music cache materialization failed for '${source.id}': ${error.message}")
            source
        }
    }

    private fun materializeEncodedLocked(source: MusicStreamSource.EncodedBytes): MusicStreamSource.FilePath {
        if (!streamsDir.isDirectory && !streamsDir.mkdirs() && !streamsDir.isDirectory) {
            throw IOException("Could not create audio stream cache directory ${streamsDir.absolutePath}.")
        }
        val hash = sha256Hex(source.bytes)
        val ext = inferMusicCacheExtension(source.id, source.mimeType)
        val targetFile = File(streamsDir, "$hash.$ext")
        val timestamp = nowMs()
        if (targetFile.isFile && targetFile.length() == source.bytes.size.toLong()) {
            targetFile.setLastModified(timestamp)
        } else {
            writeAtomically(targetFile, source.bytes)
            targetFile.setLastModified(timestamp)
            pruneCacheLocked(keepFile = targetFile)
        }
        return MusicStreamSource.FilePath(
            id = source.id,
            path = targetFile.absolutePath,
            mimeType = source.mimeType,
        )
    }

    private fun writeAtomically(targetFile: File, bytes: ByteArray) {
        val tempFile = File(streamsDir, ".${targetFile.name}.${System.nanoTime()}$TEMP_FILE_SUFFIX")
        try {
            tempFile.outputStream().use { out ->
                out.write(bytes)
                out.flush()
            }
            moveTempToTarget(tempFile, targetFile, bytes.size.toLong())
        } catch (error: IOException) {
            tempFile.delete()
            throw error
        }
    }

    private fun moveTempToTarget(tempFile: File, targetFile: File, expectedLength: Long) {
        if (tempFile.renameTo(targetFile)) return
        if (targetFile.isFile && targetFile.length() == expectedLength) {
            tempFile.delete()
            return
        }
        targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
            throw IOException("Failed to commit music cache file ${targetFile.absolutePath}.")
        }
    }

    private fun pruneCacheLocked(keepFile: File) {
        val files = streamsDir.listFiles() ?: return
        val cached = ArrayList<File>(files.size)
        for (file in files) {
            if (!file.isFile) continue
            if (file.name.endsWith(TEMP_FILE_SUFFIX)) {
                file.delete()
            } else {
                cached += file
            }
        }
        var totalBytes = cached.sumOf { it.length() }
        var fileCount = cached.size
        if (totalBytes <= maxCacheBytes && fileCount <= maxCacheFiles) return

        val evictable = cached
            .filter { it.name != keepFile.name }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name })
        for (candidate in evictable) {
            if (totalBytes <= maxCacheBytes && fileCount <= maxCacheFiles) break
            val length = candidate.length()
            if (candidate.delete()) {
                totalBytes -= length
                fileCount--
            }
        }
    }
}

/** Computes a lowercase SHA-256 hex digest of [bytes]. */
internal fun sha256Hex(bytes: ByteArray): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
    val chars = CharArray(digest.size * 2)
    for (index in digest.indices) {
        val value = digest[index].toInt() and 0xFF
        chars[index * 2] = HEX_CHARS[value ushr 4]
        chars[index * 2 + 1] = HEX_CHARS[value and 0x0F]
    }
    return String(chars)
}

/** Infers a safe lowercase file extension from [id] or [mimeType] for cached music files. */
internal fun inferMusicCacheExtension(id: String, mimeType: String?): String {
    val clean = id.substringBefore('?').substringBefore('#')
    val dot = clean.lastIndexOf('.')
    val slash = maxOf(clean.lastIndexOf('/'), clean.lastIndexOf('\\'))
    val fromId = if (dot > slash) clean.substring(dot + 1).lowercase() else ""
    val validFromId = fromId.isNotEmpty() &&
        fromId.length <= MAX_CACHE_EXTENSION_LENGTH &&
        fromId.all { it.isLetterOrDigit() }
    return if (validFromId) {
        fromId
    } else {
        val normalizedMime = mimeType?.substringBefore(';')?.trim()?.lowercase()
        EXTENSION_BY_MIME_TYPE[normalizedMime] ?: DEFAULT_CACHE_EXTENSION
    }
}
