package com.xjb.linti.data.lanweb

import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.SocketException
import java.util.Locale

object LanNetworkResolver {
    private val ignoredPrefixes = listOf(
        "lo",
        "docker",
        "veth",
        "br-",
        "virbr",
        "vmnet",
        "vboxnet",
        "cni",
        "flannel",
        "cali",
        "rmnet",
        "ccmni",
        "dummy",
        "sit",
        "ip6tnl",
    )

    fun resolveAddresses(): List<LanAddressOption> {
        val interfaces = try {
            NetworkInterface.getNetworkInterfaces()
        } catch (_: SocketException) {
            null
        } catch (_: SecurityException) {
            null
        } ?: return emptyList()

        val bestByIp = LinkedHashMap<String, LanAddressOption>()
        while (interfaces.hasMoreElements()) {
            val iface = interfaces.nextElement()
            val isUsable = try {
                iface.isUp && !iface.isLoopback
            } catch (_: SocketException) {
                false
            }
            if (!isUsable) continue

            val name = iface.name.orEmpty().lowercase(Locale.ROOT)
            if (name.isEmpty() || ignoredPrefixes.any { name.startsWith(it) }) continue

            val addresses = iface.inetAddresses ?: continue
            while (addresses.hasMoreElements()) {
                val addr = addresses.nextElement()
                if (addr !is Inet4Address) continue
                if (addr.isLoopbackAddress || addr.isLinkLocalAddress ||
                    addr.isAnyLocalAddress || addr.isMulticastAddress
                ) {
                    continue
                }
                val ip = addr.hostAddress ?: continue
                if (ip.startsWith("169.254.") || ip.startsWith("127.")) continue

                val option = classify(iface.name.orEmpty(), name, ip)
                val existing = bestByIp[ip]
                if (existing == null || option.priority < existing.priority) {
                    bestByIp[ip] = option
                }
            }
        }

        return bestByIp.values.sortedWith(
            compareBy<LanAddressOption>({ it.priority }, { it.interfaceName }, { it.ip }),
        )
    }

    private fun classify(rawName: String, lowerName: String, ip: String): LanAddressOption {
        return when {
            lowerName.startsWith("wlan") ->
                LanAddressOption(rawName, ip, "Wi-Fi", priority = 10)

            lowerName.startsWith("ap") || lowerName.startsWith("swlan") ->
                LanAddressOption(rawName, ip, "热点", priority = 20)

            lowerName.startsWith("rndis") || lowerName.startsWith("usb") ->
                LanAddressOption(rawName, ip, "USB 共享", priority = 21)

            lowerName.startsWith("eth") || lowerName.startsWith("en") -> {
                if (isPrivateLan(ip)) {
                    LanAddressOption(rawName, ip, "以太网", priority = 30)
                } else {
                    LanAddressOption(rawName, ip, "有线 ($rawName)", priority = 45)
                }
            }

            isPrivateLan(ip) && !lowerName.startsWith("tun") ->
                LanAddressOption(rawName, ip, "局域网 ($rawName)", priority = 31)

            lowerName.startsWith("tun") -> {
                val label = if (isTailscaleRange(ip)) "组网 (Tailscale)" else "组网 ($rawName)"
                LanAddressOption(rawName, ip, label, priority = 40)
            }

            else ->
                LanAddressOption(rawName, ip, rawName, priority = 50)
        }
    }

    private fun isPrivateLan(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return when {
            a == 192 && b == 168 -> true
            a == 10 -> true
            a == 172 && b in 16..31 -> true
            else -> false
        }
    }

    private fun isTailscaleRange(ip: String): Boolean {
        val parts = ip.split('.')
        if (parts.size != 4) return false
        val a = parts[0].toIntOrNull() ?: return false
        val b = parts[1].toIntOrNull() ?: return false
        return a == 100 && b in 64..127
    }
}
