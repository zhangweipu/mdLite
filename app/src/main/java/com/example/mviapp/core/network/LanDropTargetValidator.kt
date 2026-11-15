package com.example.mviapp.core.network

/**
 * LanDrop 目标地址白名单（纯 Kotlin，可 JVM 单测）。
 *
 * 应用为了支持局域网 HTTP 传文件保留了明文流量能力（见 network_security_config.xml）。
 * 明文能力必须限定在「本机 / 私有网段」：否则手动输入一个公网域名，
 * 就会把本该只在局域网用的明文请求发到公网，等于把全局 cleartext 变成任意明文代理。
 *
 * NSD 解析出来的 host 是 IP 字面量；手动输入允许 IP、localhost 与 .local 主机名。
 * 不做 DNS 解析：主机名解析后可能落到公网，这里只按字面量判断。
 */
object LanDropTargetValidator {

    private val IPV4 = Regex("""^(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})$""")

    fun isAllowed(host: String): Boolean {
        val normalized = host.trim()
            .removeSurrounding("[", "]")
            .substringBefore('%') // IPv6 链路本地地址可能带 zone id：fe80::1%wlan0
            .lowercase()
        if (normalized.isEmpty()) return false

        if (normalized == "localhost" ||
            normalized == "::1" ||
            normalized == "0:0:0:0:0:0:0:1" ||
            normalized.endsWith(".local") ||
            normalized.endsWith(".localdomain")
        ) {
            return true
        }

        IPV4.matchEntire(normalized)?.let { match ->
            val bytes = match.groupValues.drop(1).map { it.toIntOrNull() ?: return false }
            if (bytes.any { it > 255 }) return false
            val (a, b) = bytes
            // 127/8 本机、10/8、172.16/12、192.168/16 私网、169.254/16 链路本地
            return a == 127 || a == 10 ||
                (a == 172 && b in 16..31) ||
                (a == 192 && b == 168) ||
                (a == 169 && b == 254)
        }

        return isPrivateIpv6(normalized)
    }

    /** 只按第一段判断 fe80::/10 与 fc00::/7，避免实现完整的 IPv6 缩写解析 */
    private fun isPrivateIpv6(host: String): Boolean {
        if (':' !in host) return false
        val firstGroup = host.substringBefore(':').toIntOrNull(16) ?: return false
        return firstGroup in 0xFE80..0xFEBF || firstGroup in 0xFC00..0xFDFF
    }
}
