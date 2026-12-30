package io.github.zcteo.totpvault

import java.io.ByteArrayOutputStream

/** RFC 4648 Base32（大写、无填充），解码时容忍小写、空格、'-' 与末尾 '='。 */
object Base32 {
    private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"
    private val DECODE_TABLE = IntArray(128) { -1 }.also { table ->
        for (i in ALPHABET.indices) table[ALPHABET[i].code] = i
    }

    fun decode(text: String): ByteArray {
        val cleaned = StringBuilder(text.length)
        for (ch in text) {
            when (ch) {
                ' ', '-', '=', '\t', '\n', '\r' -> Unit
                else -> {
                    val upper = if (ch in 'a'..'z') ch.uppercaseChar() else ch
                    if (upper.code >= 128 || DECODE_TABLE[upper.code] < 0) {
                        throw IllegalArgumentException("密钥包含非 Base32 字符：$ch")
                    }
                    cleaned.append(upper)
                }
            }
        }
        if (cleaned.isEmpty()) throw IllegalArgumentException("密钥为空")
        val out = ByteArrayOutputStream(cleaned.length * 5 / 8)
        var buffer = 0
        var bits = 0
        for (ch in cleaned) {
            buffer = (buffer shl 5) or DECODE_TABLE[ch.code]
            bits += 5
            if (bits >= 8) {
                bits -= 8
                out.write((buffer shr bits) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun encode(data: ByteArray): String {
        val sb = StringBuilder((data.size * 8 + 4) / 5)
        var buffer = 0
        var bits = 0
        for (b in data) {
            buffer = (buffer shl 8) or (b.toInt() and 0xFF)
            bits += 8
            while (bits >= 5) {
                bits -= 5
                sb.append(ALPHABET[(buffer shr bits) and 0x1F])
            }
        }
        if (bits > 0) {
            sb.append(ALPHABET[(buffer shl (5 - bits)) and 0x1F])
        }
        return sb.toString()
    }

    /** 规范化：解码后重新编码，得到大写、无填充的标准形式；非法时返回 null。 */
    fun normalize(text: String): String? = try {
        encode(decode(text))
    } catch (_: IllegalArgumentException) {
        null
    }
}
