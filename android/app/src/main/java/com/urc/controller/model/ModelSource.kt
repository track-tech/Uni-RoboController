package com.urc.controller.model

import android.content.Context
import java.io.File
import java.io.InputStream

/** 模型文件来源：APK assets 或下载缓存目录。 */
interface ModelFileSource {
    fun open(path: String): InputStream
}

class AssetModelSource(
    private val context: Context,
    private val root: String,
) : ModelFileSource {
    override fun open(path: String): InputStream =
        context.assets.open(if (root.isEmpty()) path else "$root/${ModelBundle.normalize(path)}")
}

class DirModelSource(private val root: File) : ModelFileSource {
    override fun open(path: String): InputStream {
        val base = root.canonicalFile
        val file = File(base, ModelBundle.normalize(path)).canonicalFile
        require(file.path == base.path || file.path.startsWith(base.path + File.separator)) {
            "模型路径越界：$path"
        }
        return file.inputStream()
    }
}
