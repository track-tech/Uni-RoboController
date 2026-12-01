package com.urc.controller.model

import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

/** 受限 zip 解压：防 zip-slip、条目爆炸与解压炸弹。 */
object ModelZip {
    const val MAX_ENTRIES = 512
    const val MAX_TOTAL_BYTES = 256L * 1024 * 1024

    fun extract(
        zip: File,
        dest: File,
        maxEntries: Int = MAX_ENTRIES,
        maxTotalBytes: Long = MAX_TOTAL_BYTES,
    ) {
        dest.mkdirs()
        val base = dest.canonicalFile
        var entries = 0
        var total = 0L
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                entries += 1
                require(entries <= maxEntries) { "zip 条目过多（>$maxEntries）" }
                if (entry.isDirectory) continue
                val rel = ModelBundle.normalize(entry.name)
                val out = File(base, rel).canonicalFile
                require(out.path == base.path || out.path.startsWith(base.path + File.separator)) {
                    "zip 路径越界：${entry.name}"
                }
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val read = zis.read(buffer)
                        if (read <= 0) break
                        total += read
                        require(total <= maxTotalBytes) { "zip 解压超过 $maxTotalBytes B" }
                        output.write(buffer, 0, read)
                    }
                }
            }
        }
    }
}
