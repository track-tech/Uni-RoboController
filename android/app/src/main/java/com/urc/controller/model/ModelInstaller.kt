package com.urc.controller.model

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CancellationException

data class CachedModel(val dir: File, val urdf: String)

/** 纯 JVM 模型包下载/校验/缓存；Android 侧只负责提供 cacheDir。 */
object ModelInstaller {
    const val MAX_DOWNLOAD_BYTES = 64L * 1024 * 1024
    const val MAX_CACHED_BUNDLES = 2

    @Synchronized
    fun ensure(
        cacheRoot: File,
        url: String,
        expectedHash: String,
        token: String = "",
        onProgress: ((Long, Long) -> Unit)? = null,
        shouldCancel: (() -> Boolean)? = null,
    ): CachedModel? {
        if (expectedHash.length != 64) return null
        val target = File(cacheRoot, expectedHash)
        loadValid(target, expectedHash)?.let { return it }

        val tempParent = cacheRoot.parentFile ?: cacheRoot
        tempParent.mkdirs()
        val zip = File.createTempFile("urc-model-", ".zip", tempParent)
        val staging = File(cacheRoot, "tmp-${System.nanoTime()}")
        try {
            download(url, zip, token, onProgress, shouldCancel)
            ModelZip.extract(zip, staging)
            val loaded = loadValid(staging, expectedHash) ?: return null
            cacheRoot.mkdirs()
            target.deleteRecursively()
            if (!staging.renameTo(target)) return null
            evict(cacheRoot, keep = expectedHash, max = MAX_CACHED_BUNDLES)
            return CachedModel(target, loaded.urdf)
        } catch (t: Throwable) {
            if (t is CancellationException) throw t
            return null
        } finally {
            zip.delete()
            if (staging.exists()) staging.deleteRecursively()
        }
    }

    /** 只保留最近 max 个完整 bundle；顺手清理崩溃遗留的 tmp-* 目录。 */
    internal fun evict(cacheRoot: File, keep: String, max: Int = MAX_CACHED_BUNDLES) {
        val entries = cacheRoot.listFiles()?.toList() ?: return
        for (entry in entries) {
            if (entry.isDirectory && entry.name.startsWith("tmp-")) entry.deleteRecursively()
        }
        val bundles = entries
            .filter { it.isDirectory && it.name.length == 64 }
            .sortedByDescending { it.lastModified() }
        var kept = 0
        for (bundle in bundles) {
            if (bundle.name == keep) {
                kept += 1
                continue
            }
            if (kept < max) {
                kept += 1
            } else {
                bundle.deleteRecursively()
            }
        }
    }

    fun loadValid(dir: File, expectedHash: String): CachedModel? {
        val manifest = File(dir, "bundle.json")
        if (!manifest.isFile()) return null
        return try {
            val json = MiniJson.parse(manifest.readText(Charsets.UTF_8)) as? Map<*, *> ?: return null
            if (json["format"] != ModelBundle.FORMAT) return null
            if (!(json["sha256"] as? String).equals(expectedHash, ignoreCase = true)) return null
            val array = json["files"] as? List<*> ?: return null
            val files = array.map { it as String }
            val urdf = json["urdf"] as? String ?: return null
            if (files.isEmpty() || !files.contains(urdf)) return null
            val actual = ModelBundle.hash(files) { rel -> File(dir, rel).inputStream() }
            if (!actual.equals(expectedHash, ignoreCase = true)) return null
            CachedModel(dir, urdf)
        } catch (_: Throwable) {
            null
        }
    }

    private fun download(
        url: String,
        target: File,
        token: String,
        onProgress: ((Long, Long) -> Unit)?,
        shouldCancel: (() -> Boolean)?,
    ) {
        var last: Throwable? = null
        repeat(2) { attempt ->
            try {
                downloadOnce(url, target, token, onProgress, shouldCancel)
                return
            } catch (t: Throwable) {
                if (t is CancellationException) throw t
                last = t
                target.delete()
                if (attempt == 0) Thread.sleep(150)
            }
        }
        throw last ?: IllegalStateException("model download failed")
    }

    private fun downloadOnce(
        url: String,
        target: File,
        token: String,
        onProgress: ((Long, Long) -> Unit)?,
        shouldCancel: (() -> Boolean)?,
    ) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 2000
            readTimeout = 20000
            instanceFollowRedirects = false
            if (token.isNotEmpty()) {
                setRequestProperty("Authorization", "Bearer $token")
            }
        }
        try {
            if (connection.responseCode != HttpURLConnection.HTTP_OK) {
                error("HTTP ${connection.responseCode}")
            }
            require(connection.contentLengthLong <= MAX_DOWNLOAD_BYTES) {
                "模型 zip 过大：${connection.contentLengthLong} B"
            }
            connection.inputStream.use { input ->
                FileOutputStream(target).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    val contentLength = connection.contentLengthLong
                    while (true) {
                        if (shouldCancel?.invoke() == true) {
                            throw CancellationException("model download cancelled")
                        }
                        val read = input.read(buffer)
                        if (read <= 0) break
                        total += read
                        require(total <= MAX_DOWNLOAD_BYTES) { "模型 zip 超过 $MAX_DOWNLOAD_BYTES B" }
                        output.write(buffer, 0, read)
                        onProgress?.invoke(total, contentLength)
                    }
                }
            }
        } finally {
            connection.disconnect()
        }
    }
}
