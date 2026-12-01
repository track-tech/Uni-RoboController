package com.urc.controller.model

import android.content.Context
import java.io.File

/** Android 适配：把 cacheDir 与 HELLO_ACK 的 web_port + capability model.url 交给 ModelInstaller。 */
object ModelCache {
    @Synchronized
    fun ensure(
        context: Context,
        baseUrl: String,
        url: String,
        expectedHash: String,
        token: String = "",
        onProgress: ((Long, Long) -> Unit)? = null,
        shouldCancel: (() -> Boolean)? = null,
    ): CachedModel? {
        val fullUrl = if (url.startsWith("http://") || url.startsWith("https://")) {
            url
        } else {
            baseUrl.trimEnd('/') + "/" + url.trimStart('/')
        }
        return ModelInstaller.ensure(
            File(context.cacheDir, "models"), fullUrl, expectedHash, token, onProgress, shouldCancel,
        )
    }
}
