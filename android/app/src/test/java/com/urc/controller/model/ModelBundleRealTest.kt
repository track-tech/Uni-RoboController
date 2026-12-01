package com.urc.controller.model

import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelBundleRealTest {
    @Test
    fun realM20BundleMatchesManifestAndCapability() {
        val root = File(System.getProperty("urc.repoRoot") ?: "../../..").canonicalFile
        val dir = File(root, "android/app/src/bundled/assets/m20_piper")
        val manifest = File(dir, "bundle.json").readText(Charsets.UTF_8)
        val sha = Regex("\"sha256\"\\s*:\\s*\"([0-9a-f]{64})\"").find(manifest)
            ?.groupValues?.get(1) ?: error("bundle.json 缺少 sha256")
        val filesBlock = Regex("\"files\"\\s*:\\s*\\[(.*?)]", RegexOption.DOT_MATCHES_ALL)
            .find(manifest)?.groupValues?.get(1) ?: error("bundle.json 缺少 files")
        val files = Regex("\"([^\"]+)\"").findAll(filesBlock).map { it.groupValues[1] }.toList()
        assertEquals(28, files.size)
        val actual = ModelBundle.hash(files) { rel -> File(dir, rel).inputStream() }
        assertEquals(sha, actual)

        val cap = File(root, "protocol/examples/capability.m20_piper.json").readText(Charsets.UTF_8)
        assertTrue(cap.contains("sha256:$sha"), "capability bundle_hash 未同步")
        assertTrue(cap.contains("\"urdf+stl/v1\""), "capability format 未同步")
    }
}
