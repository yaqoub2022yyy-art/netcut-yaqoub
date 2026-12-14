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
    private const val MAX_ADDRESSES = 4094L
    private const val PROBE_TIMEOUT_MS = 250
    private const val SCAN_TIMEOUT_SECONDS = 60L
    private const val IPV4_MASK = 0xFFFFFFFFL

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
        var localAddress: Long? = null
        var prefixLength: Int? = null

        // Use conventional network-byte order for all IPv4 arithmetic.
        val linkAddress = linkProperties?.linkAddresses
            ?.firstOrNull { it.address is java.net.Inet4Address && !it.address.isLoopbackAddress && !it.address.isLinkLocalAddress }
        if (linkAddress != null) {
            localAddress = addressToUnsignedLong(linkAddress.address.address)
            prefixLength = linkAddress.prefixLength
        }

        // DhcpInfo stores IPv4 integers in little-endian order on Android.
        if ((localAddress == null || prefixLength == null) && isWifi) {
            val wifi = appContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: error("خدمة Wi-Fi غير متاحة على هذا الجهاز.")
            @Suppress("DEPRECATION")
            val dhcp = wifi.dhcpInfo ?: error("تعذر قراءة معلومات الشبكة من Wi-Fi.")
            if (dhcp.ipAddress != 0 && dhcp.netmask != 0) {
                localAddress = Integer.reverseBytes(dhcp.ipAddress).toLong() and IPV4_MASK
                prefixLength = Integer.bitCount(dhcp.netmask)
            }
        }

        val localIp = localAddress ?: error("لم يتم العثور على عنوان IPv4 محلي.")
        val prefix = prefixLength ?: error("تعذر تحديد قناع الشبكة.")
        if (prefix !in 1..30) {
            error("نطاق IPv4 الحالي غير مناسب للفحص (بادئة الشبكة: /$prefix).")
        }

        // Long avoids signed-Int overflow for addresses whose final octet is >= 128.
        val mask = (IPV4_MASK shl (32 - prefix)) and IPV4_MASK
        val network = localIp and mask
        val broadcast = network or (mask xor IPV4_MASK)
        val firstHost = network + 1L
        val lastHost = broadcast - 1L
        if (lastHost < firstHost) error("نطاق الشبكة غير صالح.")

        // For large subnets, scan a bounded window around this phone.
        val hostCount = lastHost - firstHost + 1L
        val scanStart: Long
        val scanEnd: Long
        if (hostCount <= MAX_ADDRESSES) {
            scanStart = firstHost
            scanEnd = lastHost
        } else {
            val halfWindow = MAX_ADDRESSES / 2L
            scanStart = maxOf(firstHost, localIp - halfWindow)
                .coerceAtMost(lastHost - MAX_ADDRESSES + 1L)
            scanEnd = minOf(lastHost, scanStart + MAX_ADDRESSES - 1L)
        }

        val addresses = (scanStart..scanEnd).filter { it != localIp }
        val executor = Executors.newFixedThreadPool(64)
        try {
            val probes = addresses.map { address ->
                Callable {
                    val ip = longToIp(address)
                    val host = InetAddress.getByAddress(longToBytes(address))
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

    private fun addressToUnsignedLong(bytes: ByteArray): Long {
        return ((bytes[0].toLong() and 0xffL) shl 24) or
            ((bytes[1].toLong() and 0xffL) shl 16) or
            ((bytes[2].toLong() and 0xffL) shl 8) or
            (bytes[3].toLong() and 0xffL)
    }

    private fun isInSubnet(ip: String, network: Long, mask: Long): Boolean {
        val value = ipToUnsignedLong(ip)
        return value != Long.MAX_VALUE && (value and mask) == network
    }

    private fun ipToUnsignedLong(ip: String): Long {
        val parts = ip.split(".")
        if (parts.size != 4) return Long.MAX_VALUE
        return try {
            val octets = parts.map { it.toInt() }
            if (octets.any { it !in 0..255 }) return Long.MAX_VALUE
            (octets[0].toLong() shl 24) or
                (octets[1].toLong() shl 16) or
                (octets[2].toLong() shl 8) or
                octets[3].toLong()
        } catch (_: Exception) {
            Long.MAX_VALUE
        }
    }

    private fun longToIp(value: Long): String =
        "${(value shr 24) and 0xff}.${(value shr 16) and 0xff}.${(value shr 8) and 0xff}.${value and 0xff}"

    private fun longToBytes(value: Long): ByteArray = byteArrayOf(
        ((value shr 24) and 0xff).toByte(),
        ((value shr 16) and 0xff).toByte(),
        ((value shr 8) and 0xff).toByte(),
        (value and 0xff).toByte()
    )
}
