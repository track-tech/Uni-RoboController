package com.urc.protocol

import java.io.File
import java.net.DatagramSocket
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue

/**
 * Kotlin 客户端 ↔ C++ mock 的真实 UDP 集成测试。
 *
 * 覆盖：HELLO/AUTH/claim、加密帧、CAPS 分片、TELEM、MODEL_STATE、PING 保活。
 * mock_robot 未构建时跳过（CI 的 android-build 会先构建）。
 */
class MockIntegrationTest {
    @Test
    fun connectAndReceiveCapsTelemetryModelState() {
        val repoRoot = File(System.getProperty("urc.repoRoot") ?: "../../..").canonicalFile
        val binary = File(repoRoot, "agent/build/mock_robot")
        assumeTrue(binary.exists(), "mock_robot 未构建：${binary.path}")
        val capability = File(repoRoot, "protocol/examples/capability.m20_piper.json")
        assertTrue(capability.exists(), "缺少 capability：${capability.path}")

        val secret = ByteArray(32) { (it * 3 + 1).toByte() }
        val secretFile = Files.createTempFile("urc-mock-secret", ".bin").toFile()
        secretFile.writeBytes(secret)
        val ctrlPort = freePort()
        val discoveryPort = freePort()
        val process = ProcessBuilder(
            binary.absolutePath,
            "--bind", "127.0.0.1",
            "--ctrl-port", ctrlPort.toString(),
            "--discovery-port", discoveryPort.toString(),
            "--capability", capability.absolutePath,
            "--secret-file", secretFile.absolutePath,
            "--no-camera",
            "--test-hooks",
            "--drop-caps", "1",
            "--drop-hello-ack", "1",
            "--drop-auth-ok", "1",
        ).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start()

        try {
            Thread.sleep(500)
            val caps = AtomicReference<Capability?>()
            val model = AtomicReference<ModelState?>()
            val telemetry = AtomicReference<Telemetry?>()
            val capsLatch = CountDownLatch(1)
            val modelLatch = CountDownLatch(1)
            val telemetryLatch = CountDownLatch(1)

            val client = UrcClient("127.0.0.1", ctrlPort, secret)
            val listener = object : UrcClient.Listener {
                override fun onCaps(value: Capability) {
                    caps.set(value)
                    capsLatch.countDown()
                }

                override fun onModelState(value: ModelState) {
                    model.set(value)
                    modelLatch.countDown()
                }

                override fun onTelemetry(value: Telemetry) {
                    telemetry.set(value)
                    telemetryLatch.countDown()
                }
            }
            try {
                val returned = client.connect(listener, timeoutMs = 10000)
                assertNotNull(returned, "HELLO_ACK 不应为空")
                assertTrue(capsLatch.await(5, TimeUnit.SECONDS), "未收到 CAPS")
                assertTrue(modelLatch.await(5, TimeUnit.SECONDS), "未收到 MODEL_STATE")
                assertTrue(telemetryLatch.await(5, TimeUnit.SECONDS), "未收到 TELEM")

                assertTrue(caps.get()!!.rawJson.contains("\"joint_order\""))
                val state = model.get()!!
                assertEquals(24, state.jointCount, "M20 capability 应为 24 关节")
                assertEquals(24, state.jointPos.size)
                assertEquals(0x04, state.flags and 0x04, "根位姿有效位应置位")

                @Suppress("UNCHECKED_CAST")
                val capJson = TestJson.parse(capability.readText(Charsets.UTF_8)) as Map<String, Any?>
                val modelMeta = capJson["model"] as Map<*, *>
                val order = (modelMeta["joint_order"] as List<*>).map { it as String }
                val expectedHash = Crc32c.of(order.joinToString("\n").toByteArray(Charsets.UTF_8))
                assertEquals(expectedHash, state.jointOrderHash, "MODEL_STATE 与 capability joint_order 不一致")
                val ranges = (capJson["limits"] as? Map<*, *>)?.get("joint_ranges") as? List<*>
                if (ranges != null) {
                    assertEquals(order.size, ranges.size)
                    for (i in order.indices) {
                        val bounds = ranges[i] as List<*>
                        val lo = (bounds[0] as Number).toFloat()
                        val hi = (bounds[1] as Number).toFloat()
                        assertTrue(
                            state.jointPos[i] in lo..hi,
                            "关节 ${order[i]} 越界：${state.jointPos[i]} not in [$lo, $hi]",
                        )
                    }
                }
                assertEquals(88, telemetry.get()!!.batteryPct)
                assertTrue(telemetry.get()!!.fsmState in 0..3)

                // 第二个控制端必须拿到 0x0103，而不是被误报成 CAPS 超时
                val second = UrcClient("127.0.0.1", ctrlPort, secret)
                try {
                    val conflict = assertFailsWith<UrcException>("第二控制端应被拒绝") {
                        second.connect(object : UrcClient.Listener {}, timeoutMs = 5000)
                    }
                    assertEquals(0x0103, conflict.code, "应返回 controller occupied：${conflict.message}")
                } finally {
                    second.close()
                }

                // viewer 角色：不占 controller 席位，能收 CAPS/TELEM
                val viewerCaps = AtomicReference<Capability?>()
                val viewerTelem = AtomicReference<Telemetry?>()
                val viewerCapsLatch = CountDownLatch(1)
                val viewerTelemLatch = CountDownLatch(1)
                val viewer = UrcClient("127.0.0.1", ctrlPort, secret)
                try {
                    viewer.connect(object : UrcClient.Listener {
                        override fun onCaps(value: Capability) {
                            viewerCaps.set(value)
                            viewerCapsLatch.countDown()
                        }

                        override fun onTelemetry(value: Telemetry) {
                            viewerTelem.set(value)
                            viewerTelemLatch.countDown()
                        }
                    }, timeoutMs = 5000, viewer = true)
                    assertTrue(viewerCapsLatch.await(2, TimeUnit.SECONDS), "viewer 未收到 CAPS")
                    assertTrue(viewerTelemLatch.await(3, TimeUnit.SECONDS), "viewer 未收到 TELEM")
                    assertTrue(viewerCaps.get()!!.rawJson.contains("joint_order"))
                    assertEquals(88, viewerTelem.get()!!.batteryPct)
                } finally {
                    viewer.close()
                }
            } finally {
                client.close()
            }
        } finally {
            process.destroy()
            if (!process.waitFor(3, TimeUnit.SECONDS)) process.destroyForcibly()
            secretFile.delete()
        }
    }

    private fun freePort(): Int = DatagramSocket(0).use { it.localPort }
}
