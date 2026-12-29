package id.cukurikik.core.extractor

/**
 * Pure Kotlin unpacker for Dean Edwards p,a,c,k,e,d JavaScript blocks
 * plus RFC-4648 Base64 & Base64URL decoders compatible with Android minSdk 23 and JVM.
 */
object CoreJsUnpacker {

    private val PACKED_REGEX = Regex(
        """eval\(function\(p,a,c,k,e,[dr]\)\{.*?\}\('((?:\\'|[^'])*)',\s*(\d+),\s*(\d+),\s*'((?:\\'|[^'])*)'\.split\('\|'\)""",
        setOf(RegexOption.DOT_MATCHES_ALL),
    )

    private val WORD_REGEX = Regex("""\b\w+\b""")
    private const val BASE_ALPHABET = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun detectAndUnpackAll(script: String): List<String> {
        val unpacked = mutableListOf<String>()
        for (match in PACKED_REGEX.findAll(script)) {
            val payload = match.groupValues[1]
                .replace("\\'", "'")
                .replace("\\\\", "\\")
            val radix = match.groupValues[2].toIntOrNull() ?: continue
            val count = match.groupValues[3].toIntOrNull() ?: continue
            val symtab = match.groupValues[4].split("|")
            if (radix !in 2..62 || count <= 0 || symtab.isEmpty()) continue
            val decoded = unpackBlock(payload, radix, count, symtab)
            if (decoded.isNotBlank()) {
                unpacked.add(decoded)
            }
        }
        return unpacked
    }

    internal fun unpackBlock(payload: String, radix: Int, count: Int, symtab: List<String>): String {
        val lookup = HashMap<String, String>(count)
        for (i in 0 until minOf(count, symtab.size)) {
            val word = symtab[i]
            if (word.isNotEmpty()) {
                lookup[encodeBase(i, radix)] = word
            }
        }
        return WORD_REGEX.replace(payload) { m ->
            lookup[m.value] ?: m.value
        }
    }

    private fun encodeBase(value: Int, radix: Int): String {
        if (value == 0) return "0"
        var n = value
        val sb = StringBuilder()
        while (n > 0) {
            sb.append(BASE_ALPHABET[n % radix])
            n /= radix
        }
        return sb.reverse().toString()
    }

    fun decodeBase64(input: String): String? = decodeBase64Bytes(input)?.toString(Charsets.UTF_8)

    fun decodeBase64Bytes(input: String): ByteArray? {
        val normalized = input
            .replace("\\s+".toRegex(), "")
            .replace('-', '+')
            .replace('_', '/')
            .trimEnd('=')
        if (normalized.isEmpty()) return null
        val out = ArrayList<Byte>(normalized.length * 3 / 4)
        var buffer = 0
        var bits = 0
        for (ch in normalized) {
            val idx = B64_ALPHABET.indexOf(ch)
            if (idx < 0) return null
            buffer = (buffer shl 6) or idx
            bits += 6
            if (bits >= 8) {
                bits -= 8
                out.add(((buffer shr bits) and 0xFF).toByte())
            }
        }
        return out.toByteArray()
    }

    fun decodeHexBytes(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val out = ByteArray(clean.length / 2)
        for (i in out.indices) {
            val hi = clean[i * 2].digitToIntOrNull(16) ?: return null
            val lo = clean[i * 2 + 1].digitToIntOrNull(16) ?: return null
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
