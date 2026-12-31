package app.zoes.client

/** Where a machine's pocketd listens. */
object DaemonEndpoint {
    /** Plain `ws://` to this device itself and across the tailnet, which WireGuard already encrypts; else `wss://`. */
    fun url(host: String): String? {
        val colon = host.lastIndexOf(':')
        if (colon < 0) return null
        return "${if (onTailnet(host.substring(0, colon))) "ws" else "wss"}://$host"
    }

    fun onTailnet(hostname: String): Boolean {
        if (hostname == "localhost" || hostname == "[::1]" || hostname.endsWith(".ts.net")) return true
        if (hostname.lowercase().startsWith("[fd7a:115c:a1e0:")) return true
        val octets = ipv4(hostname) ?: return false
        return octets[0] == 127 || (octets[0] == 100 && octets[1] in 64..127)
    }

    /** Four decimal octets with no leading zeros, so `100.064.0.1` isn't read as the tailnet. */
    private fun ipv4(hostname: String): List<Int>? {
        val parts = hostname.split(".")
        if (parts.size != 4) return null
        return parts.map { part ->
            if (part.length !in 1..3 || !part.all { it in '0'..'9' } || (part != "0" && part.startsWith("0"))) return null
            part.toInt().takeIf { it <= 255 } ?: return null
        }
    }
}
