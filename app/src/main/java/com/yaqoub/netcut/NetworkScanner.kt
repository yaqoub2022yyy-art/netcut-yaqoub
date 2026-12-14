package com.yaqoub.netcut

import android.content.Context
import android.net.wifi.WifiManager
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class NetworkDevice(
    val ipAddress: String,
    val macAddress: String?,
    val respondedToProbe: Boolean
)

object NetworkScanner {
    fun scan(context: Context): List<NetworkDevice> {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            ?: error("خدمة Wi-Fi غير متاحة على هذا الجهاز.")
        @Suppress("DEPRECATION")
        val dhcp = wifi.dhcpInfo ?: error("تعذر قراءة معلومات الشبكة. تأكد من الاتصال بشبكة Wi-Fi.")
        val localIp = dhcp.ipAddress
        val netmask = dhcp.netmask
        if (localIp == 0 || netmask == 0) {
            error("لم يتم الحصول على عنوان IP وقناع الشبكة من Wi-Fi.")
        }

        val network = localIp and netmask
        val broadcast = network or netmask.inv()
        val firstHost = network + 1
        val lastHost = broadcast - 1
        if (lastHost < firstHost) error("نطاق الشبكة غير صالح.")

        val addresses = (firstHost..lastHost).take(1022)
        val executor = Executors.newFixedThreadPool(32)
        try {
            val probes = addresses.map { address ->
                Callable {
                    val ip = intToIp(address)
                    val host = InetAddress.getByAddress(ipToBytes(address))
                    var responded = false
                    try {
                        responded = host.isReachable(350)
                    } catch (_: Exception) {
                    }
                    if (!responded) {
                        responded = listOf(80, 443, 8080).any { port ->
                            try {
                                Socket().use { socket ->
                                    socket.connect(java.net.InetSocketAddress(host, port), 160)
                                }
                                true
                            } catch (_: Exception) {
                                false
                            }
                        }
                    }
                    ip to responded
                }
            }
            val results = executor.invokeAll(probes, 12, TimeUnit.SECONDS)
            val arpEntries = readArpTable()
            val found = linkedMapOf<String, NetworkDevice>()

            for (future in results) {
                if (future.isCancelled) continue
                val (ip, responded) = try {
                    future.get()
                } catch (_: Exception) {
                    continue
                }
                val mac = arpEntries[ip]
                if (responded || mac != null) {
                    found[ip] = NetworkDevice(ip, mac, responded)
                }
            }
            for ((ip, mac) in arpEntries) {
                if (found[ip] == null && isInSubnet(ip, network, netmask)) {
                    found[ip] = NetworkDevice(ip, mac, false)
                }
            }
            return found.values.sortedBy { ipToLong(it.ipAddress) }
        } finally {
            executor.shutdownNow()
        }
    }

    private fun readArpTable(): Map<String, String> {
        val entries = mutableMapOf<String, String>()
        try {
            java.io.File("/proc/net/arp").forEachLine { line ->
                val parts = line.trim().split(Regex("\\s+"))
                if (parts.size >= 4 && parts[0] != "IP") {
                    val mac = parts[3]
                    if (mac.matches(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) &&
                        mac != "00:00:00:00:00:00"
                    ) {
                        entries[parts[0]] = mac.uppercase()
                    }
                }
            }
        } catch (_: Exception) {
        }
        return entries
    }

    private fun isInSubnet(ip: String, network: Int, mask: Int): Boolean {
        val octets = ip.split(".")
        if (octets.size != 4) return false
        val value = try {
            octets[0].toInt() or
                (octets[1].toInt() shl 8) or
                (octets[2].toInt() shl 16) or
                (octets[3].toInt() shl 24)
        } catch (_: Exception) {
            return false
        }
        return (value and mask) == network
    }

    private fun ipToLong(ip: String): Int {
        val parts = ip.split(".")
        if (parts.size != 4) return -1
        return try {
            (parts[0].toInt() shl 24) or
                (parts[1].toInt() shl 16) or
                (parts[2].toInt() shl 8) or
                parts[3].toInt()
        } catch (_: Exception) {
            -1
        }
    }

    private fun intToIp(value: Int): String =
        "${value and 0xff}.${(value shr 8) and 0xff}.${(value shr 16) and 0xff}.${(value shr 24) and 0xff}"

    private fun ipToBytes(value: Int): ByteArray = byteArrayOf(
        (value and 0xff).toByte(),
        ((value shr 8) and 0xff).toByte(),
        ((value shr 16) and 0xff).toByte(),
        ((value shr 24) and 0xff).toByte()
    )
}
