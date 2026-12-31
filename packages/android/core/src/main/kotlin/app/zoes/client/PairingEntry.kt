package app.zoes.client

/** Turns what the user scanned, pasted or typed into a pairing link. */
object PairingEntry {
    /** pocketd's port in a release build, for an address typed without one. */
    const val DEFAULT_PORT = 4517

    /** A scanned or pasted `zoes://pair` or `anywhere://pair` link, or the "host code" pair `pocketd pair` prints. */
    fun link(text: String): PairingLink? {
        val trimmed = text.trim()
        PairingLink.parse(trimmed)?.let { return it }
        val words = trimmed.split(Regex("\\s+")).map { it.trim('.', ',', ';') }
        words.firstNotNullOfOrNull(PairingLink::parse)?.let { return it }
        val host = words.firstOrNull(PairingLink::isHost) ?: return null
        val code = words.firstOrNull(PairingLink::isCode) ?: return null
        return PairingLink(host, code, host)
    }

    /** An address and a code typed apart. The address may leave out pocketd's port. */
    fun link(host: String, code: String): PairingLink? {
        val address = address(host) ?: return null
        val trimmed = code.trim()
        return if (PairingLink.isCode(trimmed)) PairingLink(address, trimmed, address) else null
    }

    /** `name:port`, adding the default port to a bare name, IPv4 or IPv6 address. */
    fun address(typed: String): String? {
        val host = typed.trim()
        if (PairingLink.isHost(host)) return host
        val bare = if (':' in host && !host.startsWith("[")) "[$host]" else host
        return "$bare:$DEFAULT_PORT".takeIf(PairingLink::isHost)
    }
}
