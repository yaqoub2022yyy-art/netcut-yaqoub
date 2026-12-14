package com.yaqoub.netcut

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import java.net.InetAddress
import java.net.Socket
import java.net.InetSocketAddress
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class NetworkDevice(
    val ipAddress: String,
    val macAddress: String?,
    val respondedToProbe: Boolean
)

object NetworkScanner {
    private const val MAX_ADDRESSES = 1022
    private const val PROBE_TIMEOUT_MS = 250
    private const val SCAN_TIMEOUT_SECONDS = 30L

    fun scan(context: Context): List<NetworkDevice> {
        val appContext = context.applicationContext
        val connectivity = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = connectivity.activeNetwork
            ?: error("لا يوجد اتصال شبكة نشط.")

        val capabilities = connectivity.getNetworkCapabilities(activeNetwork)
            ?: error("تعذر تحديد نوع الاتصال الحالي.")
        val isWifi = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isEthernet = capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
        if (!isWifi && !isEthernet) {
            error("اكتشاف الأجهزة المحلية متاح حالياً عبر Wi-Fi أو Ethernet، وليس عبر بيانات الهاتف.")
        }

        val linkProperties = connectivity.getLinkProperties(activeNetwork)
        var localAddress: Int? = null
        var prefixLength: Int? = null

        // LinkProperties supports Wi-Fi and Ethernet without assuming a fixed interface name.
        val linkAddress = linkProperties?.linkAddresses
            ?.firstOrNull { it.address is java.net.Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress }
        if (linkAddress != null) {
            localAddress = addressToLittleEndianInt(linkAddress.address.address)
            prefixLength = linkAddress.prefixLength
        }

        // Older-device / vendor fallback for Wi-Fi DHCP information.
        if ((localAddress == null || prefixLength == null) && isWifi) {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: error("خدمة Wi-Fi غير متاحة على هذا الجهاز.")
            @Suppress("DEPRECATION")
            val dhcp = wifi.dhcpInfo ?: error("تعذر قراءة معلومات الشبكة من Wi-Fi.")
            if (dhcp.ipAddress != 0 && dhcp.netmask != 0) {
                localAddress = dhcp.ipAddress
                prefixLength = Integer.bitCount(dhcp.netmask)
            }
        }

        val localIp = localAddress ?: error("لم يتم العثور على عنوان IPv4 محلي.")
        val prefix = prefixLength ?: error("تعذر تحديد قناع الشبكة.")
        if (prefix !in 1..30) {
            error("نطاق IPv4 الحالي غير مناسب للفحص (بادئة الشبكة: /$prefix).")
        }

        val mask = if (prefix == 32) -1 else ((-1 shl prefix) and 0xffffffff.toInt())
        val network = localIp and mask
        val broadcast = network or mask.inv()
        val firstHost = network + 1
        val lastHost = broadcast - 1
        if (lastHost < firstHost) error("نطاق الشبكة غير صالح.")

        // For large subnets, scan a bounded window around this phone instead of
        // silently scanning only the first addresses of the subnet.
        val hostCount = lastHost.toLong() - firstHost.toLong() + 1L
        val scanStart: Int
        val scanEnd: Int
        if (hostCount <= MAX_ADDRESSES) {
            scanStart = firstHost
            scanEnd = lastHost
        } else {
            val halfWindow = MAX_ADDRESSES / 2
            scanStart = maxOf(firstHost, localIp - halfWindow)
                .coerceAtMost(lastHost - MAX_ADDRESSES + 1)
            scanEnd = minOf(lastHost, scanStart + MAX_ADDRESSES - 1)
        }

        val addresses = (scanStart..scanEnd).filter { it != localIp }
        val executor = Executors.newFixedThreadPool(48)
        try {
            val probes = addresses.map { address ->
                Callable {
                    val ip = intToIp(address)
                    val host = InetAddress.getByAddress(ipToBytes(address))
                    var responded = false
                    try {
                        responded = host.isReachable(PROBE_TIMEOUT_MS)
                    } catch (_: Exception) {
                    }
                    if (!responded) {
                        for (port in intArrayOf(80, 443, 8080)) {
                            try {
                                Socket().use { socket ->
                                    socket.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS)
                                }
                                responded = true
                                break
                            } catch (_: Exception) {
                            }
                        }
                    }
                    ip to responded
                }
            }

            val results = executor.invokeAll(probes, SCAN_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            val arpEntries = readArpTable()
                .filterKeys { isInSubnet(it, network, mask) }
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
                if (found[ip] == null) {
                    found[ip] = NetworkDevice(ip, mac, false)
                }
            }
            return found.values.sortedBy { ipToUnsignedLong(it.ipAddress) }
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

    private fun addressToLittleEndianInt(bytes: ByteArray): Int {
        return (bytes[0].toInt() and 0xff) or
            ((bytes[1].toInt() and 0xff) shl 8) or
            ((bytes[2].toInt() and 0xff) shl 16) or
            ((bytes[3].toInt() and 0xff) shl 24)
    }

    private fun isInSubnet(ip: String, network: Int, mask: Int): Boolean {
        val octets = ip.split(".")
        if (octets.size != 4) return false
        val value = try {
            (octets[0].toInt() and 0xff) or
                ((octets[1].toInt() and 0xff) shl 8) or
                ((octets[2].toInt() and 0xff) shl 16) or
                ((octets[3].toInt() and 0xff) shl 24)
        } catch (_: Exception) {
            return false
        }
        return (value and mask) == network
    }

    private fun ipToUnsignedLong(ip: String): Long {
        val parts = ip.split(".")
        if (parts.size != 4) return Long.MAX_VALUE
        return try {
            (parts[0].toLong() shl 24) or
                (parts[1].toLong() shl 16) or
                (parts[2].toLong() shl 8) or
                parts[3].toLong()
        } catch (_: Exception) {
            Long.MAX_VALUE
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
