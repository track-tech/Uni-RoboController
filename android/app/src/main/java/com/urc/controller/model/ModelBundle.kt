package com.urc.controller.model

import java.io.InputStream
import java.security.MessageDigest

/**
 * urdf+stl/v1 模型包 hash。
 *
 * sha256( "urdf+stl/v1\n" + sorted("<sha256(file)> <relative_path>\n") )
 * 只覆盖运行时模型文件：URDF + 其引用到的 mesh。
 */
object ModelBundle {
    const val FORMAT = "urdf+stl/v1"

    fun hash(paths: Iterable<String>, open: (String) -> InputStream): String {
        val normalized = paths.map(::normalize).distinct().sorted()
        val bundle = MessageDigest.getInstance("SHA-256")
        bundle.update((FORMAT + "\n").toByteArray(Charsets.UTF_8))
        for (path in normalized) {
            val file = MessageDigest.getInstance("SHA-256")
            open(path).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    file.update(buffer, 0, read)
                }
            }
            bundle.update("${hex(file.digest())} $path\n".toByteArray(Charsets.UTF_8))
        }
        return hex(bundle.digest())
    }

    fun normalize(raw: String): String {
        var clean = raw.replace('\\', '/')
        while (clean.startsWith("./")) clean = clean.removePrefix("./")
        require(!clean.startsWith("/") && clean.split('/').none { it == ".." }) {
            "非法模型文件路径：$raw"
        }
        return clean
    }

    fun normalizeHash(value: String): String = value.trim().removePrefix("sha256:").lowercase()

    private fun hex(bytes: ByteArray): String = buildString(bytes.size * 2) {
        for (byte in bytes) append("%02x".format(byte))
    }
}
