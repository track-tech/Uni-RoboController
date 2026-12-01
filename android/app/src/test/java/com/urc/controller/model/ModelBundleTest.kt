package com.urc.controller.model

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals

class ModelBundleTest {
    private val files = mapOf(
        "M20.urdf" to "<robot/>".toByteArray(),
        "meshes/b.STL" to byteArrayOf(2, 0, 2),
        "meshes/a.STL" to byteArrayOf(1, 0, 1),
    )

    private fun hash(paths: Collection<String>) =
        ModelBundle.hash(paths) { path -> ByteArrayInputStream(files.getValue(path)) }

    @Test
    fun deterministicAndOrderIndependent() {
        val first = hash(listOf("M20.urdf", "meshes/a.STL", "meshes/b.STL"))
        val second = hash(listOf("meshes/b.STL", "M20.urdf", "meshes/a.STL"))
        assertEquals(first, second)
        assertEquals(64, first.length)
    }

    @Test
    fun contentChangeChangesHash() {
        val original = hash(files.keys)
        val changed = ModelBundle.hash(files.keys) { path ->
            if (path == "meshes/a.STL") ByteArrayInputStream(byteArrayOf(9, 9, 9))
            else ByteArrayInputStream(files.getValue(path))
        }
        assertEquals(false, original == changed)
    }

    @Test
    fun normalizesPrefixAndSlashes() {
        assertEquals("meshes/a.STL", ModelBundle.normalize("./meshes/a.STL"))
        assertEquals("meshes/a.STL", ModelBundle.normalize("meshes\\a.STL"))
        assertEquals("abcdef", ModelBundle.normalizeHash("sha256:ABCDEF"))
    }
}
