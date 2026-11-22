package com.wenking.samoyedmusic.feature.localmusic.artwork

import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Small app-private thumbnail cache. Positive and negative entries share the same hard bounds. */
internal class EmbeddedArtworkCache(
    private val directory: File,
    private val maxBytes: Long = 32L * 1024 * 1024,
    private val maxEntries: Int = 256,
) {
    init {
        // Only this private cache's abandoned temporary outputs, never the user's media.
        directory.listFiles().orEmpty().filter { it.name.startsWith("thumbnail-") && it.extension == "tmp" }
            .forEach { it.delete() }
    }

    /** Open before releasing the cache lock so eviction cannot race the file open. */
    @Synchronized
    fun open(sourceKey: String, fileVersion: String, extract: () -> ByteArray?): InputStream? =
        load(sourceKey, fileVersion, extract)?.inputStream()

    @Synchronized
    fun load(sourceKey: String, fileVersion: String, extract: () -> ByteArray?): File? {
        directory.mkdirs()
        val prefix = digest(sourceKey) + "-"
        val base = prefix + digest(fileVersion)
        val image = File(directory, "$base.jpg")
        val absent = File(directory, "$base.none")
        if (image.isFile && image.length() > 0) {
            image.setLastModified(System.currentTimeMillis())
            return image
        }
        if (absent.isFile) {
            absent.setLastModified(System.currentTimeMillis())
            return null
        }
        // A replacement at the same exact MediaStore key must not reuse the old thumbnail.
        directory.listFiles().orEmpty().filter { it.name.startsWith(prefix) }.forEach { it.delete() }
        val bytes = extract()
        if (bytes != null && (bytes.isEmpty() || bytes.size > 2 * 1024 * 1024 || bytes.size > maxBytes)) return null
        val target = if (bytes == null) absent else image
        val temp = File.createTempFile("thumbnail-", ".tmp", directory)
        try {
            temp.writeBytes(bytes ?: byteArrayOf())
            if (!temp.renameTo(target)) return null
        } finally {
            temp.delete()
        }
        prune()
        return image.takeIf { bytes != null && it.isFile }
    }

    private fun prune() {
        val entries = directory.listFiles().orEmpty().filter { it.extension in setOf("jpg", "none") }
            .sortedBy(File::lastModified)
        var remainingBytes = entries.sumOf(File::length)
        var remainingCount = entries.size
        for (file in entries) {
            if (remainingBytes <= maxBytes && remainingCount <= maxEntries) break
            val length = file.length()
            if (file.delete()) { remainingBytes -= length; remainingCount-- }
        }
    }

    private fun digest(raw: String): String = MessageDigest.getInstance("SHA-256")
        .digest(raw.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
