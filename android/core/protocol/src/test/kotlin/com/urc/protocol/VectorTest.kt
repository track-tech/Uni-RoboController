package com.urc.protocol

import java.io.File
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNull

/**
 * 直接消费 protocol/vectors 下全部 83 个用例。
 *
 * 与 C++/Python 共用同一份向量，避免“Kotlin 手抄几个值”造成的伪覆盖。
 */
class VectorTest {
    private val repoRoot: File = System.getProperty("urc.repoRoot")?.let(::File)
        ?: File("../../..").canonicalFile

    // ---------- JSON 访问 ----------

    @Suppress("UNCHECKED_CAST")
    private fun obj(value: Any?): Map<String, Any?> = value as Map<String, Any?>

    @Suppress("UNCHECKED_CAST")
    private fun arr(value: Any?): List<Any?> = value as List<Any?>

    private fun str(m: Map<String, Any?>, key: String): String = m[key] as String

    private fun int(m: Map<String, Any?>, key: String): Int = (m[key] as? Number)?.toInt() ?: 0

    private fun long(m: Map<String, Any?>, key: String): Long = (m[key] as? Number)?.toLong() ?: 0L

    private fun float(m: Map<String, Any?>, key: String): Float = (m[key] as? Number)?.toFloat() ?: 0f

    private fun bool(m: Map<String, Any?>, key: String): Boolean = m[key] as? Boolean ?: false

    private fun floats(m: Map<String, Any?>, key: String): FloatArray =
        (m[key] as? List<*>)?.map { (it as Number).toFloat() }?.toFloatArray() ?: FloatArray(0)

    private fun strings(m: Map<String, Any?>, key: String): List<String> =
        (m[key] as? List<*>)?.map { it as String } ?: emptyList()

    private fun vector(name: String): List<Map<String, Any?>> {
        val file = File(repoRoot, "protocol/vectors/$name.json")
        require(file.exists()) { "缺少向量文件：$file" }
        val root = TestJson.parse(file.readText(Charsets.UTF_8))
        return arr(obj(root)["cases"]).map(::obj)
    }

    private fun hex(text: String): ByteArray {
        require(text.length % 2 == 0) { "hex 长度错误" }
        return ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }

    private fun context(m: Map<String, Any?>): CryptoContext? {
        val secret = m["secret_hex"] as? String ?: return null
        return CryptoContext(
            hex(secret),
            hex(str(m, "app_nonce_hex")),
            hex(str(m, "robot_nonce_hex")),
        )
    }

    // ---------- frames: 26 ----------

    @Test
    fun framesMatchVectors() {
        for (case in vector("frames")) {
            val name = str(case, "name")
            val given = obj(case["given"])
            val expect = obj(case["expect"])
            when (str(case, "mode")) {
                "encode" -> {
                    val frame = Frame(
                        type = int(given, "type"),
                        payload = hex(str(given, "payload_hex")),
                        flags = int(given, "flags"),
                        stream = int(given, "stream"),
                        sessionId = int(given, "session_id"),
                        seq = int(given, "seq"),
                        tsUs = long(given, "ts_us"),
                    )
                    val ctx = context(given)
                    val packed = FrameCodec.pack(
                        frame,
                        crypto = ctx,
                        toRobot = given["to_robot"] as? Boolean ?: true,
                    )
                    assertEquals(str(expect, "hex"), packed.hex(), "frames/$name")
                }
                "decode" -> {
                    val raw = hex(str(given, "hex"))
                    val ctx = context(given)
                    val fromRobot = given["from_robot"] as? Boolean ?: false
                    if (expect["ok"] == true) {
                        val frame = FrameCodec.unpack(raw, ctx, fromRobot)
                        assertEquals(int(expect, "type"), frame.type, "frames/$name type")
                        assertEquals(int(expect, "flags"), frame.flags, "frames/$name flags")
                        assertEquals(int(expect, "stream"), frame.stream, "frames/$name stream")
                        assertEquals(int(expect, "session_id"), frame.sessionId, "frames/$name session")
                        assertEquals(int(expect, "seq"), frame.seq, "frames/$name seq")
                        assertEquals(long(expect, "ts_us"), frame.tsUs, "frames/$name ts")
                        assertEquals(str(expect, "payload_hex"), frame.payload.hex(), "frames/$name payload")
                    } else {
                        assertFails("frames/$name 应拒绝") { FrameCodec.unpack(raw, ctx, fromRobot) }
                    }
                }
                else -> error("未知 frames mode: ${case["mode"]}")
            }
        }
    }

    @Test
    fun packWithoutKeyMustFail() {
        val frame = Frame(Urc.T_TELEM, byteArrayOf(1, 2, 3), seq = 1, sessionId = 7)
        assertFails("请求加密但没有密钥必须失败") {
            FrameCodec.pack(frame, crypto = null, encrypt = true)
        }
    }

    // ---------- crypto: 21 ----------

    @Test
    fun cryptoMatchesVectors() {
        for (case in vector("crypto")) {
            val name = str(case, "name")
            val given = obj(case["given"])
            val expect = obj(case["expect"])
            when (str(case, "kind")) {
                "derive" -> {
                    val secret = hex(str(given, "secret_hex"))
                    val prk = UrcCrypto.hkdfExtract(
                        hex(str(given, "app_nonce_hex")) + hex(str(given, "robot_nonce_hex")),
                        secret,
                    )
                    assertEquals(
                        str(expect, "app2robot_hex"),
                        UrcCrypto.hkdfExpand(prk, "urc/session/v1/app2robot".toByteArray(), 32).hex(),
                        "crypto/$name app2robot",
                    )
                    assertEquals(
                        str(expect, "robot2app_hex"),
                        UrcCrypto.hkdfExpand(prk, "urc/session/v1/robot2app".toByteArray(), 32).hex(),
                        "crypto/$name robot2app",
                    )
                    assertEquals(
                        str(expect, "confirm_hex"),
                        UrcCrypto.hkdfExpand(prk, "urc/session/v1/confirm".toByteArray(), 8).hex(),
                        "crypto/$name confirm",
                    )
                }
                "auth" -> {
                    val proof = UrcCrypto.authProof(
                        hex(str(given, "secret_hex")),
                        hex(str(given, "app_nonce_hex")),
                        hex(str(given, "robot_nonce_hex")),
                        int(given, "session_id"),
                    )
                    assertEquals(str(expect, "proof_hex"), proof.hex(), "crypto/$name")
                }
                "aead" -> {
                    val key = hex(str(given, "key_hex"))
                    val nonce = hex(str(given, "nonce_hex"))
                    val aad = hex(str(given, "aad_hex"))
                    val plain = hex(str(given, "plaintext_hex"))
                    val cipher = UrcCrypto.aesGcm(true, key, nonce, aad, plain)
                    assertEquals(str(expect, "ciphertext_hex"), cipher.hex(), "crypto/$name")
                    assertContentEquals(plain, UrcCrypto.aesGcm(false, key, nonce, aad, cipher), "crypto/$name decrypt")
                }
                "aead_bad_aad" -> {
                    assertFails("crypto/$name 应解密失败") {
                        UrcCrypto.aesGcm(
                            false,
                            hex(str(given, "key_hex")),
                            hex(str(given, "nonce_hex")),
                            hex(str(given, "bad_aad_hex")),
                            hex(str(given, "ciphertext_hex")),
                        )
                    }
                }
                "nonce" -> {
                    val nonce = UrcCrypto.nonce(long(given, "seq"), bool(given, "to_robot"))
                    assertEquals(str(expect, "nonce_hex"), nonce.hex(), "crypto/$name")
                }
                "replay" -> {
                    val window = ReplayWindow(int(given, "window"))
                    for (seq in arr(given["previous"])) window.accept((seq as Number).toInt())
                    assertEquals(bool(expect, "accept"), window.accept(int(given, "incoming")), "crypto/$name")
                }
                else -> error("未知 crypto kind: ${case["kind"]}")
            }
        }
    }

    // ---------- frag: 9 ----------

    @Test
    fun fragmentMatchVectors() {
        for (case in vector("frag")) {
            val name = str(case, "name")
            val given = obj(case["given"])
            val expect = obj(case["expect"])
            when (str(case, "mode")) {
                "fragment" -> {
                    val fragments = Messages.fragment(
                        hex(str(given, "payload_hex")),
                        int(given, "mtu"),
                        int(given, "msg_id"),
                    )
                    assertEquals(strings(expect, "fragments"), fragments.map { it.hex() }, "frag/$name")
                }
                "reassemble" -> {
                    val assembler = FragmentAssembler()
                    var assembled: ByteArray? = null
                    for (raw in strings(given, "fragments")) {
                        assembler.add(Messages.parseFragment(hex(raw)))?.let { assembled = it }
                    }
                    val expected = expect["payload_hex"] as? String
                    if (expected == null) {
                        assertNull(assembled, "frag/$name 不应完整")
                    } else {
                        assertEquals(expected, assembled?.hex(), "frag/$name")
                    }
                }
                else -> error("未知 frag mode: ${case["mode"]}")
            }
        }
    }

    // ---------- session: 22 ----------

    @Test
    fun sessionMatchVectors() {
        for (case in vector("session")) {
            val name = str(case, "name")
            val given = obj(case["given"])
            val expect = obj(case["expect"])
            val expectedHex = expect["hex"] as? String
            when (str(case, "kind")) {
                "hello" -> {
                    val payload = Messages.packHello(
                        Hello(
                            int(given, "proto_major"),
                            int(given, "proto_minor"),
                            int(given, "role"),
                            int(given, "flags"),
                            hex(str(given, "app_id_hex")),
                            hex(str(given, "app_nonce_hex")),
                            str(given, "app_version"),
                        ),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseHello(payload)
                    assertEquals(int(given, "role"), parsed.role)
                    assertEquals(str(given, "app_version"), parsed.appVersion)
                }
                "hello_ack" -> {
                    val ack = HelloAck(
                        int(given, "proto_major"), int(given, "proto_minor"), int(given, "session_id"),
                        str(given, "robot_id"), str(given, "robot_name"), str(given, "form"),
                        hex(str(given, "robot_nonce_hex")), int(given, "caps_hash"),
                        int(given, "ctrl_port"), int(given, "video_port"), int(given, "depth_port"),
                        int(given, "map_port"), int(given, "web_port"), int(given, "auth_required"),
                    )
                    val payload = Messages.packHelloAck(ack)
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseHelloAck(payload)
                    assertEquals(ack.sessionId, parsed.sessionId)
                    assertEquals(ack.robotName, parsed.robotName)
                    assertEquals(ack.capsHash, parsed.capsHash)
                    assertContentEquals(ack.robotNonce, parsed.robotNonce)
                }
                "auth" -> {
                    val payload = Messages.packAuth(
                        hex(str(given, "proof_hex")),
                        hex(str(given, "client_id_hex")),
                        str(given, "client_name"),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val (proof, id, client) = Messages.parseAuth(payload)
                    assertContentEquals(hex(str(given, "proof_hex")), proof)
                    assertContentEquals(hex(str(given, "client_id_hex")), id)
                    assertEquals(str(given, "client_name"), client)
                }
                "auth_ok" -> {
                    val payload = Messages.packAuthOk(
                        int(given, "role"),
                        hex(str(given, "key_confirm_hex")),
                        long(given, "server_ts_us"),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseAuthOk(payload)
                    assertEquals(int(given, "role"), parsed.role)
                    assertContentEquals(hex(str(given, "key_confirm_hex")), parsed.keyConfirm)
                    assertEquals(long(given, "server_ts_us"), parsed.serverTsUs)
                }
                "caps" -> {
                    val payload = Messages.packCaps(hex(str(given, "json_hex")), int(given, "encoding"))
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    assertContentEquals(hex(str(given, "json_hex")), Messages.parseCaps(payload))
                }
                "telem" -> {
                    val telem = telemetry(given)
                    val payload = Messages.packTelemetry(telem)
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseTelemetry(payload)
                    assertEquals(telem.seq, parsed.seq)
                    assertEquals(telem.tsUs, parsed.tsUs)
                    assertEquals(telem.fsmState, parsed.fsmState)
                    assertEquals(telem.batteryPct, parsed.batteryPct)
                    assertEquals(telem.x, parsed.x)
                    assertEquals(telem.y, parsed.y)
                    assertEquals(telem.yaw, parsed.yaw)
                    assertContentEquals(telem.jointQ, parsed.jointQ)
                    assertContentEquals(telem.jointDq, parsed.jointDq)
                    assertContentEquals(telem.imuQuat, parsed.imuQuat)
                    assertEquals(telem.policyName, parsed.policyName)
                    assertEquals(telem.inferenceUs, parsed.inferenceUs)
                    assertEquals(telem.linkRttUs, parsed.linkRttUs)
                    assertEquals(telem.remoteAgeMs, parsed.remoteAgeMs)
                }
                "model_state" -> {
                    val state = modelState(given)
                    val payload = Messages.packModelState(state)
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseModelState(payload)
                    assertEquals(state.jointOrderHash, parsed.jointOrderHash)
                    assertEquals(state.jointCount, parsed.jointCount)
                    assertContentEquals(state.rootPos, parsed.rootPos)
                    assertContentEquals(state.rootQuat, parsed.rootQuat)
                    assertContentEquals(state.jointPos, parsed.jointPos)
                }
                "discover" -> {
                    val payload = Messages.packDiscover(
                        hex(str(given, "app_nonce_hex")),
                        hex(str(given, "app_id_hex")),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseDiscover(payload)
                    assertContentEquals(hex(str(given, "app_nonce_hex")), parsed.appNonce)
                    assertContentEquals(hex(str(given, "app_id_hex")), parsed.appId)
                }
                "announce" -> {
                    val announce = Announce(
                        str(given, "robot_id"), str(given, "robot_name"), str(given, "form"),
                        int(given, "ctrl_port"), int(given, "video_port"), int(given, "depth_port"),
                        int(given, "map_port"), int(given, "web_port"), int(given, "caps_hash"),
                        int(given, "pair_state"),
                    )
                    val payload = Messages.packAnnounce(announce)
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseAnnounce(payload)
                    assertEquals(announce.robotId, parsed.robotId)
                    assertEquals(announce.capsHash, parsed.capsHash)
                    assertEquals(announce.pairState, parsed.pairState)
                }
                "session_ctrl" -> {
                    val payload = Messages.packSessionCtrl(int(given, "action"))
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    assertEquals(int(given, "action"), Messages.parseSessionCtrl(payload))
                }
                "event" -> {
                    val payload = Messages.packEvent(
                        int(given, "code"), int(given, "level"), str(given, "message"),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseEvent(payload)
                    assertEquals(int(given, "code"), parsed.code)
                    assertEquals(str(given, "message"), parsed.message)
                }
                "error" -> {
                    val payload = Messages.packError(int(given, "code"), str(given, "message"))
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseError(payload)
                    assertEquals(int(given, "code"), parsed.code)
                    assertEquals(str(given, "message"), parsed.message)
                }
                "ping" -> {
                    val payload = Messages.packPing(long(given, "ts_us"))
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    assertEquals(long(given, "ts_us"), Messages.parsePing(payload))
                }
                "pong" -> {
                    val payload = Messages.packPong(long(given, "ts_us"))
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    assertEquals(long(given, "ts_us"), Messages.parsePong(payload))
                }
                "feedback" -> {
                    val feedback = Feedback(
                        int(given, "video_ok"), int(given, "video_lost"), int(given, "packets_lost"),
                        int(given, "recv_kbps"), int(given, "decode_fps"), int(given, "decode_ms"),
                        int(given, "rtt_us"), int(given, "jitter_us"), int(given, "target_kbps"),
                        int(given, "flags"),
                    )
                    val payload = Messages.packFeedback(feedback)
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseFeedback(payload)
                    assertEquals(feedback.rttUs, parsed.rttUs)
                    assertEquals(feedback.flags, parsed.flags)
                }
                "video" -> {
                    val payload = Messages.packVideo(
                        int(given, "frame_id"), long(given, "frame_ts_us"), int(given, "frame_bytes"),
                        int(given, "pkt_idx"), int(given, "pkt_cnt"), int(given, "group_id"),
                        int(given, "media_flags"), hex(str(given, "data_hex")),
                    )
                    assertEquals(expectedHex, payload.hex(), "session/$name")
                    val parsed = Messages.parseVideo(payload)
                    assertEquals(int(given, "frame_id"), parsed.frameId)
                    assertContentEquals(hex(str(given, "data_hex")), parsed.data)
                }
                else -> error("未知 session kind: ${case["kind"]}")
            }
        }
    }

    // ---------- 构造辅助 ----------

    private fun telemetry(given: Map<String, Any?>): Telemetry = Telemetry(
        seq = int(given, "seq"),
        tsUs = long(given, "ts_us"),
        fsmState = int(given, "fsm_state"),
        faultFlags = int(given, "fault_flags"),
        batteryPct = int(given, "battery_pct"),
        x = float(given, "x"),
        y = float(given, "y"),
        yaw = float(given, "yaw"),
        jointQ = floats(given, "joint_q"),
        jointDq = floats(given, "joint_dq"),
        jointTau = floats(given, "joint_tau"),
        imuQuat = floats(given, "imu_quat"),
        imuGyro = floats(given, "imu_gyro"),
        policyName = given["policy_name"] as? String ?: "",
        inferenceUs = int(given, "inference_us"),
        episodeLen = int(given, "episode_len"),
        queueDepth = int(given, "queue_depth"),
        linkRttUs = int(given, "link_rtt_us"),
        linkLossPct = int(given, "link_loss_pct"),
        remoteAgeMs = int(given, "remote_age_ms"),
        mapRevision = int(given, "map_revision"),
    )

    private fun modelState(given: Map<String, Any?>): ModelState = ModelState(
        seq = int(given, "seq"),
        tsUs = long(given, "ts_us"),
        jointOrderHash = int(given, "joint_order_hash"),
        jointCount = int(given, "joint_count"),
        flags = int(given, "flags"),
        frameId = int(given, "frame_id"),
        rootPos = floats(given, "root_pos"),
        rootQuat = floats(given, "root_quat"),
        jointPos = floats(given, "joint_pos"),
        jointVel = null,
        jointEff = null,
    )
}
