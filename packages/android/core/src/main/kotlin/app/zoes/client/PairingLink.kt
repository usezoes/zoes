package app.zoes.client

import java.net.URLDecoder
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/**
 * `zoes://pair?v=1&h=<host:port>&c=<code>&n=<machine name>`, from the machine's QR code. pocketd still writes the
 * scheme as `anywhere`, so both are read.
 */
data class PairingLink(
    val host: String,
    val code: String,
    /** The machine's name, or its host when the link names none. */
    val name: String,
) {
    companion object {
        private val prefixes = listOf("anywhere://pair?", "zoes://pair?")

        fun parse(link: String): PairingLink? {
            val prefix = prefixes.firstOrNull(link::startsWith) ?: return null
            val params = query(link.removePrefix(prefix)) ?: return null
            val host = params["h"].orEmpty()
            val code = params["c"].orEmpty()
            if (params["v"] != "1" || !isCode(code) || !isHost(host)) return null
            return PairingLink(host, code, params["n"].orEmpty().ifEmpty { host })
        }

        /** A pairing code is the 22 URL-safe base64 characters the machine shows. */
        fun isCode(code: String) = code.length == 22 && code.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '_' || it == '-' }

        /** `name:port` or `[v6]:port`, port 1 to 65535. */
        fun isHost(host: String): Boolean {
            val colon = host.lastIndexOf(':')
            if (colon < 0) return false
            val name = host.substring(0, colon)
            val port = host.substring(colon + 1)
            if (port.length !in 1..5 || !port.all { it in '0'..'9' } || port.toInt() !in 1..65535) return false
            if ("http://$host".toHttpUrlOrNull() == null) return false
            if (name.startsWith("[")) {
                if (!name.endsWith("]")) return false
                val v6 = name.substring(1, name.length - 1)
                return v6.isNotEmpty() && v6.all { it == ':' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }
            }
            return name.isNotEmpty() && name.all { it in 'A'..'Z' || it in 'a'..'z' || it in '0'..'9' || it == '.' || it == '-' }
        }

        /** Splits by hand so a bad escape refuses the whole link. The charset goes by name: the `Charset` overload is Android 13's. */
        private fun query(search: String): Map<String, String>? {
            val params = mutableMapOf<String, String>()
            for (part in search.split("&")) {
                val eq = part.indexOf('=')
                if (eq <= 0) continue
                params[part.substring(0, eq)] = try {
                    URLDecoder.decode(part.substring(eq + 1), "UTF-8")
                } catch (_: IllegalArgumentException) {
                    return null
                }
            }
            return params
        }
    }
}
