package com.urc.controller.model

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * 已解析的三角网格。顶点按三角面展开（平面着色），位置与法线各 3 个 float。
 *
 * 展开而非索引化是有意为之：422k 面的模型索引化需要额外的哈希表，内存占用更大；
 * 平面着色更符合机械零件的观感，也避免在手机上做顶点法线合并。
 */
class TriMesh(
    val positions: FloatArray,
    val normals: FloatArray,
    val triangleCount: Int,
    val assetBytes: Long,
) {
    val boundsMin = FloatArray(3)
    val boundsMax = FloatArray(3)

    init {
        boundsMin[0] = Float.MAX_VALUE; boundsMin[1] = Float.MAX_VALUE; boundsMin[2] = Float.MAX_VALUE
        boundsMax[0] = -Float.MAX_VALUE; boundsMax[1] = -Float.MAX_VALUE; boundsMax[2] = -Float.MAX_VALUE
        var i = 0
        while (i < positions.size) {
            for (k in 0 until 3) {
                val v = positions[i + k]
                if (v < boundsMin[k]) boundsMin[k] = v
                if (v > boundsMax[k]) boundsMax[k] = v
            }
            i += 3
        }
    }

    val byteSize: Long get() = positions.size.toLong() * 4L + normals.size.toLong() * 4L
}

/** 二进制 STL 读取：80 B 头 + u32 面数 + 每面 50 B（法线 3f、3 顶点、2 B 属性）。 */
object StlLoader {
    fun load(source: ModelFileSource, assetPath: String): TriMesh {
        val bytes = source.open(assetPath).use { it.readBytes() }
        require(bytes.size >= 84) { "$assetPath: STL 数据过短（${bytes.size} B）" }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        buffer.position(80)
        val count = buffer.int
        require(count in 1..2_000_000) { "$assetPath: 三角面数异常 $count" }
        require(84L + count.toLong() * 50L <= bytes.size) {
            "$assetPath: STL 不完整（声明 $count 面，实际 ${bytes.size} B）"
        }

        val positions = FloatArray(count * 9)
        val normals = FloatArray(count * 9)
        var out = 0
        repeat(count) {
            var nx = buffer.float
            var ny = buffer.float
            var nz = buffer.float
            val v = FloatArray(9)
            for (k in 0 until 9) v[k] = buffer.float
            buffer.short // attribute byte count

            if (nx * nx + ny * ny + nz * nz < 1e-12f) {
                val ax = v[3] - v[0]; val ay = v[4] - v[1]; val az = v[5] - v[2]
                val bx = v[6] - v[0]; val by = v[7] - v[1]; val bz = v[8] - v[2]
                nx = ay * bz - az * by
                ny = az * bx - ax * bz
                nz = ax * by - ay * bx
            }
            for (k in 0 until 3) {
                positions[out] = v[k * 3]
                positions[out + 1] = v[k * 3 + 1]
                positions[out + 2] = v[k * 3 + 2]
                normals[out] = nx
                normals[out + 1] = ny
                normals[out + 2] = nz
                out += 3
            }
        }
        return TriMesh(positions, normals, count, bytes.size.toLong())
    }
}
