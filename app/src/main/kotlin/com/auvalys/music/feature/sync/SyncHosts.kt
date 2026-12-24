package com.auvalys.music.feature.sync

/**
 * Where a PC sync may connect to (security audit SEC-01). The phone and the PC sit on the same network, so a sync code
 * may only name a private, loopback, link-local, unique-local or shared-address-space (100.64.0.0/10, the range of
 * Tailscale and carrier NAT) address, or a local name. A code that points anywhere else (a public server) is refused
 * before anything is sent, because the phone sends its library as soon as the connection is open and the key comes from
 * the same code.
 *
 * Pure, no DNS and no Android: a name passes here by its look only, and the address it resolves to is checked again by
 * the connector with [isLocalAddress].
 */
object SyncHosts {
    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".localdomain", ".internal")

    /** True when [host] (an IPv4 or IPv6 address, a bare name or a local name) may be connected to. */
    fun isLocalHost(host: String): Boolean {
        // the brackets some codes keep around an IPv6 address do not count
        val h = host.trim().removePrefix("[").removeSuffix("]")
        if (h.isEmpty() || h.length > 255) return false
        if (h.contains(':')) return parseV6(h)?.let(::isLocalAddress) ?: false
        parseV4(h)?.let { return isLocalAddress(it) }
        // "0x7f.1", "010.0.0.1", "2130706433": forms the system's resolver reads in odd ways; never taken as a name
        if (looksNumeric(h)) return false
        return isLocalName(h)
    }

    /** The hosts of [hosts] that pass [isLocalHost], in their order. */
    fun onlyLocal(hosts: List<String>): List<String> = hosts.filter(::isLocalHost)

    /** True for the raw address of an IPv4 (4 bytes) or IPv6 (16 bytes) address that is on a local network. */
    fun isLocalAddress(bytes: ByteArray): Boolean {
        if (bytes.size == 4) {
            val a = bytes[0].toInt() and 0xff
            val b = bytes[1].toInt() and 0xff
            return when {
                a == 10 -> true
                a == 127 -> true
                a == 169 && b == 254 -> true
                a == 172 && b in 16..31 -> true
                a == 192 && b == 168 -> true
                a == 100 && b in 64..127 -> true
                else -> false
            }
        }
        if (bytes.size == 16) {
            // ::ffff:a.b.c.d is the IPv4 address a.b.c.d
            if ((0 until 10).all { bytes[it].toInt() == 0 } && (bytes[10].toInt() and 0xff) == 0xff && (bytes[11].toInt() and 0xff) == 0xff) {
                return isLocalAddress(bytes.copyOfRange(12, 16))
            }
            val b0 = bytes[0].toInt() and 0xff
            val b1 = bytes[1].toInt() and 0xff
            return when {
                (0 until 15).all { bytes[it].toInt() == 0 } && bytes[15].toInt() == 1 -> true // ::1
                b0 == 0xfe && (b1 and 0xc0) == 0x80 -> true // fe80::/10
                (b0 and 0xfe) == 0xfc -> true // fc00::/7
                else -> false
            }
        }
        return false
    }

    /** A bare name ("pc"), or a name under a local suffix; letters, digits, "-" and "_" only. */
    private fun isLocalName(host: String): Boolean {
        val name = host.lowercase().trimEnd('.')
        if (name.isEmpty()) return false
        val labels = name.split('.')
        if (labels.any { it.isEmpty() || it.length > 63 || !it.all { c -> c in 'a'..'z' || c in '0'..'9' || c == '-' || c == '_' } || it.startsWith("-") || it.endsWith("-") }) return false
        if (labels.size == 1) return true
        val dotted = "." + name
        return LOCAL_SUFFIXES.any { dotted.endsWith(it) }
    }

    private fun looksNumeric(host: String): Boolean =
        host[0].isDigit() && host.all { it.isDigit() || it == '.' || it in 'a'..'f' || it in 'A'..'F' || it == 'x' || it == 'X' }

    /** A strict dotted quad: four decimal parts of 0 to 255, no sign and no leading zeros. */
    internal fun parseV4(host: String): ByteArray? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val out = ByteArray(4)
        for ((i, p) in parts.withIndex()) {
            if (p.isEmpty() || p.length > 3 || !p.all { it in '0'..'9' }) return null
            if (p.length > 1 && p[0] == '0') return null
            val v = p.toInt()
            if (v > 255) return null
            out[i] = v.toByte()
        }
        return out
    }

    /** An IPv6 address as text (optionally with a `%zone`, optionally ending in a dotted quad); null when it is not one. */
    internal fun parseV6(text: String): ByteArray? {
        var s = text
        val pct = s.indexOf('%')
        if (pct >= 0) {
            val zone = s.substring(pct + 1)
            if (zone.isEmpty() || zone.length > 32 || !zone.all { it.isLetterOrDigit() && it.code < 128 || it == '.' || it == '_' || it == '~' || it == '-' }) return null
            s = s.substring(0, pct)
        }
        val gap = s.indexOf("::")
        if (gap >= 0 && s.indexOf("::", gap + 1) >= 0) return null
        val head = split(if (gap >= 0) s.substring(0, gap) else s) ?: return null
        val tail = (if (gap >= 0) split(s.substring(gap + 2)) else emptyList()) ?: return null
        // a dotted quad may only end the whole address: the end of the head without "::", else the end of the tail
        val headWords = words(head, allowQuadLast = gap < 0) ?: return null
        val tailWords = words(tail, allowQuadLast = gap >= 0) ?: return null
        val total = headWords.size + tailWords.size
        if (gap >= 0) {
            if (total > 7) return null
        } else if (total != 8) {
            return null
        }
        val all = IntArray(8)
        headWords.forEachIndexed { i, w -> all[i] = w }
        tailWords.forEachIndexed { i, w -> all[8 - tailWords.size + i] = w }
        val out = ByteArray(16)
        for (i in 0 until 8) {
            out[2 * i] = (all[i] shr 8).toByte()
            out[2 * i + 1] = (all[i] and 0xff).toByte()
        }
        return out
    }

    private fun split(part: String): List<String>? {
        if (part.isEmpty()) return emptyList()
        val tokens = part.split(':')
        return if (tokens.any { it.isEmpty() }) null else tokens
    }

    /** 16-bit words of [tokens]; a dotted quad as the last token gives two words. */
    private fun words(tokens: List<String>, allowQuadLast: Boolean): List<Int>? {
        val out = ArrayList<Int>()
        for ((i, t) in tokens.withIndex()) {
            if (t.contains('.')) {
                if (!allowQuadLast || i != tokens.size - 1) return null
                val q = parseV4(t) ?: return null
                out += ((q[0].toInt() and 0xff) shl 8) or (q[1].toInt() and 0xff)
                out += ((q[2].toInt() and 0xff) shl 8) or (q[3].toInt() and 0xff)
            } else {
                if (t.length > 4 || !t.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) return null
                out += t.toInt(16)
            }
        }
        return out
    }
}
