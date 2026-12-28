package com.meserp.mobile

import android.content.Context
import android.net.wifi.WifiManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException

data class DiscoveredServer(
    val httpsUrl: String,
    val httpUrl: String,
    val ip: String,
    val hostname: String
)

object ServerDiscovery {
    private const val DISCOVERY_PORT = 45353
    private const val DISCOVERY_QUERY = "MES_ERP_DISCOVER_V1"
    private const val TOTAL_TIMEOUT_MS = 2200L
    private const val PROBE_INTERVAL_MS = 750L

    suspend fun discoverLanServer(context: Context): DiscoveredServer? = withContext(Dispatchers.IO) {
        val wifiManager = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = try {
            wifiManager?.createMulticastLock("mes_erp_discovery")?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {
            null
        }

        var socket: DatagramSocket? = null
        try {
            socket = DatagramSocket().apply {
                broadcast = true
                soTimeout = 400
            }

            val payload = DISCOVERY_QUERY.toByteArray(Charsets.UTF_8)
            val targets = collectBroadcastTargets()
            val deadline = System.currentTimeMillis() + TOTAL_TIMEOUT_MS
            var lastProbeAt = 0L
            val receiveBuffer = ByteArray(2048)

            while (System.currentTimeMillis() < deadline) {
                val now = System.currentTimeMillis()
                if (now - lastProbeAt >= PROBE_INTERVAL_MS) {
                    for (target in targets) {
                        try {
                            val packet = DatagramPacket(payload, payload.size, target, DISCOVERY_PORT)
                            socket.send(packet)
                        } catch (_: Exception) {
                            // Ignore individual interface send failures
                        }
                    }
                    lastProbeAt = now
                }

                try {
                    val replyPacket = DatagramPacket(receiveBuffer, receiveBuffer.size)
                    socket.receive(replyPacket)
                    val text = String(replyPacket.data, 0, replyPacket.length, Charsets.UTF_8).trim()
                    val parsed = parseReply(text, replyPacket.address?.hostAddress)
                    if (parsed != null) {
                        return@withContext parsed
                    }
                } catch (_: SocketTimeoutException) {
                    // Continue polling until deadline
                }
            }
            null
        } catch (_: Exception) {
            null
        } finally {
            try {
                socket?.close()
            } catch (_: Exception) {
            }
            try {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            } catch (_: Exception) {
            }
        }
    }

    private fun collectBroadcastTargets(): List<InetAddress> {
        val targets = linkedSetOf<InetAddress>()
        try {
            targets.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Exception) {
        }

        try {
            val interfaces = NetworkInterface.getNetworkInterfaces() ?: return targets.toList()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (!iface.isUp || iface.isLoopback) continue
                for (ifaceAddr in iface.interfaceAddresses) {
                    val addr = ifaceAddr.address
                    val broadcast = ifaceAddr.broadcast
                    if (addr is Inet4Address && broadcast != null) {
                        targets.add(broadcast)
                    }
                }
            }
        } catch (_: Exception) {
        }
        return targets.toList()
    }

    private fun parseReply(rawJson: String, fallbackIp: String?): DiscoveredServer? {
        return try {
            val obj = JSONObject(rawJson)
            if (obj.optString("app") != "MES_ERP") return null
            val ip = fallbackIp?.takeIf { it.isNotBlank() } ?: obj.optString("ip")
            if (ip.isBlank()) return null

            val httpsUrl = "https://$ip:18443"
            val httpUrl = "http://$ip:18080"
            val hostname = obj.optString("hostname").ifBlank { "mes-erp.local" }
            DiscoveredServer(
                httpsUrl = httpsUrl,
                httpUrl = httpUrl,
                ip = ip,
                hostname = hostname
            )
        } catch (_: Exception) {
            null
        }
    }

    fun isPrivateLanHost(host: String?): Boolean {
        if (host.isNullOrBlank()) return false
        val normalized = host.trim().lowercase()
        if (normalized == "localhost" || normalized == "127.0.0.1" || normalized.endsWith(".local")) {
            return true
        }
        val parts = normalized.split(".")
        if (parts.size != 4) return false
        val octets = parts.mapNotNull { it.toIntOrNull() }
        if (octets.size != 4 || octets.any { it !in 0..255 }) return false

        val a = octets[0]
        val b = octets[1]
        return when {
            a == 10 -> true
            a == 192 && b == 168 -> true
            a == 172 && b in 16..31 -> true
            else -> false
        }
    }
}
