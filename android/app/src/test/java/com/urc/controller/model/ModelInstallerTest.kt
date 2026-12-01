package com.urc.controller.model

import java.io.Closeable
import java.io.File
import java.net.ServerSocket
import java.util.zip.ZipEntry
import java.util.concurrent.CancellationException
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelInstallerTest {
    private class OneShotServer(
        private val payload: ByteArray,
        private val requiredToken: String? = null,
        private val redirectTo: String? = null,
        private var transientFailures: Int = 0,
    ) : Closeable {
        private val socket = ServerSocket(0)
        private val worker = thread(isDaemon = true) {
            try {
                while (!socket.isClosed) {
                    socket.accept().use { client ->
                        val input = client.getInputStream()
                        val buffer = ByteArray(2048)
                        val n = input.read(buffer)
                        val request = String(buffer, 0, n)
                        val authorized = requiredToken == null ||
                            request.contains("Authorization: Bearer $requiredToken")
                        val status = when {
                            redirectTo != null -> "302 Found"
                            transientFailures > 0 -> {
                                transientFailures -= 1
                                "500 Internal Server Error"
                            }
                            authorized -> "200 OK"
                            else -> "401 Unauthorized"
                        }
                        val body = if (authorized && redirectTo == null) payload else "".toByteArray()
                        val location = if (redirectTo != null) "Location: $redirectTo\r\n" else ""
                        val header = "HTTP/1.1 $status\r\n${location}Content-Type: application/zip\r\n" +
                            "Content-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                        client.getOutputStream().use { output ->
                            output.write(header.toByteArray())
                            output.write(body)
                        }
                    }
                }
            } catch (_: Throwable) {
            }
        }

        val port: Int get() = socket.localPort
        override fun close() {
            socket.close()
            worker.join(1000)
        }
    }

    private fun bundle(): Triple<File, String, ByteArray> {
        val dir = File.createTempFile("bundle", "").let { it.delete(); it.mkdirs(); it }
        File(dir, "robot.urdf").writeText("<robot/>")
        File(dir, "meshes").mkdirs()
        File(dir, "meshes/a.STL").writeBytes(byteArrayOf(1, 2, 3))
        val files = listOf("robot.urdf", "meshes/a.STL")
        val hash = ModelBundle.hash(files) { File(dir, it).inputStream() }
        File(dir, "bundle.json").writeText(
            """{"format":"urdf+stl/v1","urdf":"robot.urdf","files":["robot.urdf","meshes/a.STL"],"sha256":"$hash"}""",
        )
        val zip = File.createTempFile("bundle", ".zip")
        ZipOutputStream(zip.outputStream()).use { out ->
            for (name in files + "bundle.json") {
                out.putNextEntry(ZipEntry(name))
                out.write(File(dir, name).readBytes())
                out.closeEntry()
            }
        }
        dir.deleteRecursively()
        return Triple(zip, hash, zip.readBytes())
    }

    @Test
    fun downloadsVerifiesAndCaches() {
        val (zip, hash, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes)
        try {
            val progress = mutableListOf<Pair<Long, Long>>()
            val first = ModelInstaller.ensure(
                cache, "http://127.0.0.1:${server.port}/m.zip", hash,
                onProgress = { read, total -> progress += read to total },
            )
            assertNotNull(first)
            assertTrue(progress.isNotEmpty())
            assertEquals(bytes.size.toLong(), progress.last().first)
            assertEquals("robot.urdf", first.urdf)
            assertTrue(File(first.dir, "bundle.json").isFile)
        } finally {
            server.close()
        }
        try {
            // server 已关闭：缓存命中不应再访问网络
            val second = ModelInstaller.ensure(cache, "http://127.0.0.1:1/m.zip", hash)
            assertNotNull(second)
            assertEquals(hash, second.dir.name)
        } finally {
            zip.delete()
            cache.deleteRecursively()
        }
    }

    @Test
    fun evictsOldBundlesAndTmpDirs() {
        val cache = File.createTempFile("cache", "").let { it.delete(); it.mkdirs(); it }
        try {
            val names = listOf("a".repeat(64), "b".repeat(64), "c".repeat(64))
            names.forEachIndexed { index, name ->
                File(cache, name).mkdirs()
                File(cache, name).setLastModified(1_000L + index)
            }
            File(cache, "tmp-stale").mkdirs()
            ModelInstaller.evict(cache, keep = names[2], max = 2)
            assertTrue(!File(cache, "tmp-stale").exists())
            assertTrue(File(cache, names[2]).isDirectory)
            assertEquals(2, cache.listFiles()!!.count { it.isDirectory })
        } finally {
            cache.deleteRecursively()
        }
    }

    @Test
    fun requiresBearerToken() {
        val (zip, hash, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes, requiredToken = "s3cret")
        try {
            assertNull(ModelInstaller.ensure(cache, "http://127.0.0.1:${server.port}/m.zip", hash))
            val ok = ModelInstaller.ensure(
                cache, "http://127.0.0.1:${server.port}/m.zip", hash, token = "s3cret",
            )
            assertNotNull(ok)
        } finally {
            server.close()
            zip.delete()
            cache.deleteRecursively()
        }
    }

    @Test
    fun retriesTransientServerError() {
        val (zip, hash, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes, transientFailures = 1)
        try {
            val loaded = ModelInstaller.ensure(cache, "http://127.0.0.1:${server.port}/m.zip", hash)
            assertNotNull(loaded)
            assertEquals("robot.urdf", loaded.urdf)
        } finally {
            server.close()
            zip.delete()
            cache.deleteRecursively()
        }
    }

    @Test
    fun cancellationStopsDownloadAndLeavesNoCache() {
        val (zip, hash, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes)
        try {
            assertFailsWith<CancellationException> {
                ModelInstaller.ensure(
                    cache, "http://127.0.0.1:${server.port}/m.zip", hash,
                    shouldCancel = { true },
                )
            }
            assertTrue(cache.listFiles().isNullOrEmpty())
        } finally {
            server.close()
            zip.delete()
            cache.deleteRecursively()
        }
    }

    @Test
    fun rejectsRedirectToAvoidTokenForwarding() {
        val (zip, hash, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes, redirectTo = "http://evil.invalid/model.zip")
        try {
            assertNull(ModelInstaller.ensure(cache, "http://127.0.0.1:${server.port}/m.zip", hash))
        } finally {
            server.close()
            zip.delete()
            cache.deleteRecursively()
        }
    }

    @Test
    fun rejectsWrongHashWithoutCaching() {
        val (zip, _, bytes) = bundle()
        val cache = File.createTempFile("cache", "").let { it.delete(); it }
        val server = OneShotServer(bytes)
        try {
            val bad = ModelInstaller.ensure(cache, "http://127.0.0.1:${server.port}/m.zip", "0".repeat(64))
            assertNull(bad)
            assertTrue(cache.listFiles().isNullOrEmpty())
        } finally {
            server.close()
            zip.delete()
            cache.deleteRecursively()
        }
    }
}
