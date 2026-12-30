package io.github.zcteo.totpvault

import java.nio.ByteBuffer
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/** RFC 6238 TOTP 计算。 */
object TotpGenerator {
    private val POWERS_OF_TEN = intArrayOf(
        1, 10, 100, 1000, 10_000, 100_000, 1_000_000, 10_000_000, 100_000_000, 1_000_000_000
    )

    fun nowSeconds(): Long = System.currentTimeMillis() / 1000L

    fun code(entry: TotpEntry, epochSecond: Long = nowSeconds()): String {
        val counter = epochSecond / entry.period
        val message = ByteBuffer.allocate(8).putLong(counter).array()
        val key = Base32.decode(entry.secret)
        val mac = Mac.getInstance(entry.algorithm.macName)
        mac.init(SecretKeySpec(key, entry.algorithm.macName))
        val hash = mac.doFinal(message)
        val offset = hash[hash.size - 1].toInt() and 0x0F
        val binary = ((hash[offset].toInt() and 0x7F) shl 24) or
            ((hash[offset + 1].toInt() and 0xFF) shl 16) or
            ((hash[offset + 2].toInt() and 0xFF) shl 8) or
            (hash[offset + 3].toInt() and 0xFF)
        val value = binary % POWERS_OF_TEN[entry.digits]
        return value.toString().padStart(entry.digits, '0')
    }

    /** 当前验证码剩余有效秒数，范围 1..period。 */
    fun remainingSeconds(entry: TotpEntry, epochSecond: Long = nowSeconds()): Int {
        val period = entry.period
        val rem = epochSecond % period
        return (if (rem == 0L) period else period - rem).toInt()
    }

    /** 把验证码分成两组显示，如 123 456 / 1234 5678。 */
    fun formatForDisplay(code: String): String {
        val half = (code.length + 1) / 2
        return if (code.length >= 6) code.substring(0, half) + " " + code.substring(half) else code
    }
}
