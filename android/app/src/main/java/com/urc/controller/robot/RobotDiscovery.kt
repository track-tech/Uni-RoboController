package com.urc.controller.robot

import com.urc.protocol.Messages
import com.urc.protocol.UrcClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import kotlin.random.Random

/** 局域网发现到的机器人（不包含 secret）。 */
data class DiscoveredRobot(
    val robotId: String,
    val name: String,
    val form: String,
    val host: String,
    val ctrlPort: Int,
    val webPort: Int,
    val pairState: Int,
)

/**
 * 发送 DISCOVER 并收集 ANNOUNCE。
 *
 * 同时发全局广播与本机网卡的定向广播；模拟器下全局广播可能被 NAT 丢弃，
 * 因此再补一个 10.0.2.2（Android emulator host loopback）目标，真实设备忽略即可。
 */
object RobotDiscovery {
    const val DEFAULT_DISCOVERY_PORT = 47810

    suspend fun scan(timeoutMs: Int = 1600): List<DiscoveredRobot> = withContext(Dispatchers.IO) {
        val result = LinkedHashMap<String, DiscoveredRobot>()
        DatagramSocket().use { socket ->
            socket.broadcast = true
            socket.soTimeout = 250
            val nonce = ByteArray(16).also { Random.nextBytes(it) }
            val appId = UrcClient.DEFAULT_APP_ID.copyOf(16)
            val probe = Messages.packDiscover(nonce, appId)
            val targets = buildList {
                add(InetAddress.getByName("255.255.255.255"))
                interfaces().forEach { add(it) }
                add(InetAddress.getByName("10.0.2.2"))
            }.distinct()
            targets.forEach { address ->
                try {
                    socket.send(DatagramPacket(probe, probe.size, address, DEFAULT_DISCOVERY_PORT))
                } catch (_: Throwable) {
                }
            }
            val deadline = System.nanoTime() + timeoutMs * 1_000_000L
            val buffer = ByteArray(1500)
            while (System.nanoTime() < deadline) {
                val packet = DatagramPacket(buffer, buffer.size)
                try {
                    socket.receive(packet)
                } catch (_: SocketTimeoutException) {
                    continue
                } catch (_: Throwable) {
                    break
                }
                val payload = packet.data.copyOfRange(0, packet.length)
                val announce = try {
                    Messages.parseAnnounce(payload)
                } catch (_: Throwable) {
                    continue
                }
                val host = packet.address?.hostAddress ?: continue
                val key = "${announce.robotId}@$host:${announce.ctrlPort}"
                result[key] = DiscoveredRobot(
                    robotId = announce.robotId,
                    name = announce.robotName.ifBlank { "URC robot" },
                    form = announce.form,
                    host = host,
                    ctrlPort = announce.ctrlPort,
                    webPort = announce.webPort,
                    pairState = announce.pairState,
                )
            }
        }
        result.values.toList()
    }

    private fun interfaces(): List<InetAddress> {
        val out = mutableListOf<InetAddress>()
        try {
            for (nif in NetworkInterface.getNetworkInterfaces()) {
                if (!nif.isUp || nif.isLoopback) continue
                for (address in nif.interfaceAddresses) {
                    val broadcast = address.broadcast ?: continue
                    out.add(broadcast)
                }
            }
        } catch (_: Throwable) {
        }
        return out
    }
}
