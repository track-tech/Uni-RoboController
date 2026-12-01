package com.urc.controller.model

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ModelZipTest {
    private fun zip(entries: Map<String, ByteArray>): File {
        val file = File.createTempFile("model", ".zip")
        ZipOutputStream(file.outputStream()).use { out ->
            for ((name, data) in entries) {
                out.putNextEntry(ZipEntry(name))
                out.write(data)
                out.closeEntry()
            }
        }
        return file
    }

    @Test
    fun extractsNormalEntries() {
        val zip = zip(mapOf("bundle.json" to "{}".toByteArray(), "meshes/a.STL" to byteArrayOf(1, 2, 3)))
        val dir = File.createTempFile("model-out", "").let { it.delete(); it }
        try {
            ModelZip.extract(zip, dir)
            assertTrue(File(dir, "bundle.json").isFile)
            assertEquals(3, File(dir, "meshes/a.STL").length())
        } finally {
            zip.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsZipSlip() {
        val zip = zip(mapOf("../evil.txt" to byteArrayOf(1)))
        val dir = File.createTempFile("model-out", "").let { it.delete(); it }
        try {
            assertFailsWith<IllegalArgumentException> { ModelZip.extract(zip, dir) }
            assertTrue(!File(dir.parentFile, "evil.txt").exists())
        } finally {
            zip.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsTooManyEntries() {
        val zip = zip((0..5).associate { "f$it" to byteArrayOf(1) })
        val dir = File.createTempFile("model-out", "").let { it.delete(); it }
        try {
            assertFailsWith<IllegalArgumentException> { ModelZip.extract(zip, dir, maxEntries = 3) }
        } finally {
            zip.delete()
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsExpansionBomb() {
        val zip = zip(mapOf("big" to ByteArray(1024)))
        val dir = File.createTempFile("model-out", "").let { it.delete(); it }
        try {
            assertFailsWith<IllegalArgumentException> {
                ModelZip.extract(zip, dir, maxTotalBytes = 100)
            }
        } finally {
            zip.delete()
            dir.deleteRecursively()
        }
    }
}
