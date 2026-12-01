package com.urc.controller.model

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader

/** URDF 里的三维向量（长度、角度或轴）。 */
data class Vec3(val x: Float, val y: Float, val z: Float) {
    companion object {
        val ZERO = Vec3(0f, 0f, 0f)
        val AXIS_X = Vec3(1f, 0f, 0f)
    }
}

data class UrdfJointLimit(
    val present: Boolean,
    val lower: Float,
    val upper: Float,
    val effort: Float,
    val velocity: Float,
)

data class UrdfJoint(
    val name: String,
    val type: String,
    val parent: String,
    val child: String,
    val originXyz: Vec3,
    val originRpy: Vec3,
    val axis: Vec3,
    val limit: UrdfJointLimit,
) {
    val movable: Boolean get() = type != "fixed"
    val continuous: Boolean get() = type == "continuous"
}

data class UrdfVisual(
    val meshFile: String,
    val xyz: Vec3,
    val rpy: Vec3,
    val color: Int,
)

data class UrdfLink(val name: String, val visuals: List<UrdfVisual>)

data class UrdfModel(
    val name: String,
    val links: List<UrdfLink>,
    val joints: List<UrdfJoint>,
    val warnings: List<String>,
) {
    val movableJoints: List<UrdfJoint> = joints.filter { it.movable }

    /** 没有父关节的 link 即根（一般是 base_link）。 */
    val rootLink: String = links.firstOrNull { link -> joints.none { it.child == link.name } }?.name
        ?: error("URDF 中没有根 link")
}

/**
 * 最小 URDF 解析器：只读取渲染需要的 link / visual / joint。
 *
 * 设计取舍：
 * - 严格解析数字，遇到非法浮点直接报错（避免把 `0。611` 这类全角字符静默当成 0）；
 * - 唯一例外是上游 M20_Piper 文件的已知问题：检测到 U+3002 时按小数点修正并在 UI 上告警。
 */
object UrdfParser {
    private const val DEFAULT_VISUAL_COLOR = 0xFFB9C0C9.toInt()

    fun parse(source: ModelFileSource, assetPath: String): UrdfModel {
        val raw = source.open(assetPath).use { String(it.readBytes(), Charsets.UTF_8) }
        val warnings = mutableListOf<String>()
        var text = raw
        val badDots = text.count { it == '\u3002' }
        if (badDots > 0) {
            warnings += "源文件含 $badDots 处全角句号（U+3002），已按小数点修正"
            text = text.replace('\u3002', '.')
        }

        val parser = Xml.newPullParser()
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        parser.setInput(StringReader(text))

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG && parser.name == "robot") {
                return parseRobot(parser, warnings)
            }
            event = parser.next()
        }
        error("URDF 中没有 <robot> 根节点")
    }

    private fun parseRobot(parser: XmlPullParser, warnings: MutableList<String>): UrdfModel {
        val robotName = parser.getAttributeValue(null, "name") ?: "robot"
        val links = mutableListOf<UrdfLink>()
        val joints = mutableListOf<UrdfJoint>()

        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "robot")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "link" -> links += parseLink(parser)
                    "joint" -> joints += parseJoint(parser)
                    else -> skip(parser)
                }
            }
            if (parser.eventType == XmlPullParser.END_DOCUMENT) break
            parser.next()
        }
        require(links.isNotEmpty()) { "URDF 中没有 link" }
        require(joints.isNotEmpty()) { "URDF 中没有 joint" }
        return UrdfModel(robotName, links, joints, warnings)
    }

    private fun parseLink(parser: XmlPullParser): UrdfLink {
        val name = parser.getAttributeValue(null, "name") ?: error("link 缺少 name（行 ${parser.lineNumber}）")
        val visuals = mutableListOf<UrdfVisual>()
        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "link")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                if (parser.name == "visual") visuals += parseVisual(parser) else skip(parser)
            }
            parser.next()
        }
        return UrdfLink(name, visuals)
    }

    private fun parseVisual(parser: XmlPullParser): UrdfVisual {
        var xyz = Vec3.ZERO
        var rpy = Vec3.ZERO
        var meshFile: String? = null
        var color = DEFAULT_VISUAL_COLOR
        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "visual")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "origin" -> {
                        xyz = vec3Attr(parser, "xyz")
                        rpy = vec3Attr(parser, "rpy")
                    }
                    "geometry" -> meshFile = parseGeometry(parser)
                    "material" -> color = parseMaterialColor(parser)
                    else -> skip(parser)
                }
            }
            parser.next()
        }
        return UrdfVisual(
            meshFile = meshFile ?: error("visual 缺少 mesh（行 ${parser.lineNumber}）"),
            xyz = xyz,
            rpy = rpy,
            color = color,
        )
    }

    private fun parseGeometry(parser: XmlPullParser): String? {
        var file: String? = null
        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "geometry")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                if (parser.name == "mesh") {
                    file = parser.getAttributeValue(null, "filename")
                } else {
                    skip(parser)
                }
            }
            parser.next()
        }
        return file
    }

    private fun parseMaterialColor(parser: XmlPullParser): Int {
        var color = DEFAULT_VISUAL_COLOR
        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "material")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                if (parser.name == "color") {
                    val rgb = parser.getAttributeValue(null, "rgba")
                    if (rgb != null) color = rgbaToArgb(rgb)
                } else {
                    skip(parser)
                }
            }
            parser.next()
        }
        return color
    }

    private fun parseJoint(parser: XmlPullParser): UrdfJoint {
        val name = parser.getAttributeValue(null, "name") ?: error("joint 缺少 name（行 ${parser.lineNumber}）")
        val type = parser.getAttributeValue(null, "type") ?: error("joint $name 缺少 type")
        require(type in setOf("revolute", "continuous", "prismatic", "fixed", "floating")) {
            "不支持的 joint 类型 $type（$name）"
        }

        var xyz = Vec3.ZERO
        var rpy = Vec3.ZERO
        var parent = ""
        var child = ""
        var axis = Vec3.AXIS_X
        var limit = UrdfJointLimit(false, 0f, 0f, 0f, 0f)

        parser.next()
        while (!(parser.eventType == XmlPullParser.END_TAG && parser.name == "joint")) {
            if (parser.eventType == XmlPullParser.START_TAG) {
                when (parser.name) {
                    "origin" -> {
                        xyz = vec3Attr(parser, "xyz")
                        rpy = vec3Attr(parser, "rpy")
                    }
                    "parent" -> parent = parser.getAttributeValue(null, "link") ?: ""
                    "child" -> child = parser.getAttributeValue(null, "link") ?: ""
                    "axis" -> axis = vec3Attr(parser, "xyz")
                    "limit" -> limit = parseLimit(parser)
                    else -> skip(parser)
                }
            }
            parser.next()
        }
        require(parent.isNotEmpty() && child.isNotEmpty()) { "joint $name 缺少 parent/child" }
        return UrdfJoint(name, type, parent, child, xyz, rpy, axis, limit)
    }

    private fun parseLimit(parser: XmlPullParser): UrdfJointLimit {
        fun attr(key: String) = parser.getAttributeValue(null, key)?.let { strictFloat(it, parser.lineNumber) }
        val limit = UrdfJointLimit(
            present = true,
            lower = attr("lower") ?: 0f,
            upper = attr("upper") ?: 0f,
            effort = attr("effort") ?: 0f,
            velocity = attr("velocity") ?: 0f,
        )
        skip(parser)
        return limit
    }

    private fun vec3Attr(parser: XmlPullParser, key: String): Vec3 {
        val text = parser.getAttributeValue(null, key) ?: return Vec3.ZERO
        val parts = text.trim().split(Regex("\\s+"))
        require(parts.size == 3) { "$key 需要 3 个数字，实际 '$text'（行 ${parser.lineNumber}）" }
        return Vec3(
            strictFloat(parts[0], parser.lineNumber),
            strictFloat(parts[1], parser.lineNumber),
            strictFloat(parts[2], parser.lineNumber),
        )
    }

    private fun strictFloat(text: String, line: Int): Float =
        text.toFloatOrNull() ?: error("非法数字 '$text'（行 $line）：请检查全角字符或单位")

    private fun rgbaToArgb(text: String): Int {
        val parts = text.trim().split(Regex("\\s+"))
        require(parts.size == 4) { "color rgba 需要 4 个数字：'$text'" }
        val r = (parts[0].toFloat() * 255f).toInt().coerceIn(0, 255)
        val g = (parts[1].toFloat() * 255f).toInt().coerceIn(0, 255)
        val b = (parts[2].toFloat() * 255f).toInt().coerceIn(0, 255)
        val a = (parts[3].toFloat() * 255f).toInt().coerceIn(0, 255)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** 跳过当前元素（调用时 parser 位于该元素的 START_TAG）。 */
    private fun skip(parser: XmlPullParser) {
        var depth = 1
        while (depth != 0) {
            when (parser.next()) {
                XmlPullParser.START_TAG -> depth++
                XmlPullParser.END_TAG -> depth--
                XmlPullParser.END_DOCUMENT -> return
                else -> Unit
            }
        }
    }
}
