package io.leafbook.core.sync

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/** What the server said about a file the last time it was read. */
@Serializable
data class CachedRemoteMeta(
    val etag: String? = null,
    val lastModified: Long = -1L,
    val size: Long = -1L,
)

/**
 * What the client remembers about the server between two syncs.
 *
 * The point is the quota: a service like Jianguoyun (坚果云) counts every request, so a file
 * that has not changed must not be read again. The client's own memory of what it has already
 * sent keeps it from sending it again.
 */
@Serializable
data class SyncCache(
    val files: MutableMap<String, CachedRemoteMeta> = mutableMapOf(),
    val uploadedBookHashes: MutableSet<String> = mutableSetOf(),
    /** The folders that have been made on the server, so that they are not made again. */
    val folders: MutableSet<String> = mutableSetOf(),
    var lastSettingsPushedAt: Long = 0L,
    /** When the settings were last taken from the server. */
    var lastSettingsPulledAt: Long = 0L,
    var lastReaderConfigPushedAt: Long = 0L,
    /** The moment the position of each book was last sent, by book hash. */
    val progressPushedAt: MutableMap<String, Long> = mutableMapOf(),
    /** The moment the marks of each book were last sent, by book hash. */
    val marksPushedAt: MutableMap<String, Long> = mutableMapOf(),
    /** The moment the shelf state of each book was last sent, by book hash. */
    val shelfPushedAt: MutableMap<String, Long> = mutableMapOf(),
    /**
     * The hash of the compatibility files this device wrote, by their path.
     *
     * The files are written once and then left alone: a file that says the same thing does not
     * have to be sent again, which matters on the servers that count every request.
     */
    val interopFiles: MutableMap<String, String> = mutableMapOf(),
) {
    /**
     * Whether the file on the server is the one that was read last time.
     *
     * The ETag is the server's own word about it, and the time it says is the next best
     * thing. When the server gives neither, the size is all that is left - and a file can
     * change without changing its length: a reading position that moves from one page to
     * the next is very often the same number of characters. So the file is read again
     * rather than trusted.
     */
    fun isUnchanged(key: String, etag: String?, lastModified: Long?): Boolean {
        val prev = files[key] ?: return false
        val tag = etag?.takeIf { it.isNotBlank() }
        if (tag != null && !prev.etag.isNullOrBlank()) return tag == prev.etag
        val time = lastModified
        if (time != null && prev.lastModified >= 0) return time == prev.lastModified
        return false
    }

    /** Remembers a file as the server described it. */
    fun record(key: String, etag: String?, lastModified: Long, size: Long) {
        val existing = files[key]
        files[key] = CachedRemoteMeta(
            etag = etag ?: existing?.etag,
            lastModified = if (lastModified >= 0) lastModified else (existing?.lastModified ?: -1L),
            size = if (size >= 0) size else (existing?.size ?: -1L),
        )
    }

    /**
     * Remembers a file this device has just written.
     *
     * The size is the one that was written, and the server's own time for the new file is
     * not known here: the time that was remembered describes a file that is no longer
     * there, and it is better to say so than to compare against it.
     */
    fun recordUpload(key: String, etag: String?, size: Long) {
        val existing = files[key]
        files[key] = CachedRemoteMeta(
            etag = etag ?: existing?.etag,
            lastModified = -1L,
            size = if (size >= 0) size else (existing?.size ?: -1L),
        )
    }

    fun save(file: File?, json: Json) {
        if (file == null) return
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(json.encodeToString(serializer(), this))
        }
    }

    companion object {
        fun load(file: File?, json: Json): SyncCache {
            if (file == null || !file.isFile) return SyncCache()
            return runCatching {
                json.decodeFromString(serializer(), file.readText())
            }.getOrDefault(SyncCache())
        }
    }
}
