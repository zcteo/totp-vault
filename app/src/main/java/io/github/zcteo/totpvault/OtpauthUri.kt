package io.github.zcteo.totpvault

/** 标准 otpauth URI 的解析与生成，兼容 Google Authenticator 密钥 URI 格式。 */
object OtpauthUri {
    private const val SCHEME_PREFIX = "otpauth://"
    private const val HEX = "0123456789ABCDEF"
    private const val DEFAULT_ALGORITHM = "SHA1"
    private const val DEFAULT_DIGITS = 6
    private const val DEFAULT_PERIOD = 30

    data class Data(
        val issuer: String,
        val account: String,
        val secret: String,
        val algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
        val digits: Int = 6,
        val period: Int = 30
    )

    fun parse(raw: String): Data {
        val text = raw.trim()
        if (!text.startsWith(SCHEME_PREFIX, ignoreCase = true)) {
            throw IllegalArgumentException("不是 otpauth 二维码")
        }
        val rest = text.substring(SCHEME_PREFIX.length)
        val queryIndex = rest.indexOf('?')
        val head = if (queryIndex >= 0) rest.substring(0, queryIndex) else rest
        val query = if (queryIndex >= 0) rest.substring(queryIndex + 1) else ""
        val slash = head.indexOf('/')
        if (slash <= 0) throw IllegalArgumentException("缺少二维码类型")
        val type = head.substring(0, slash)
        if (!type.equals("totp", ignoreCase = true)) {
            throw IllegalArgumentException("仅支持 totp 类型")
        }
        val label = decode(head.substring(slash + 1)).trim()
        val params = HashMap<String, String>()
        for (part in query.split('&')) {
            if (part.isEmpty()) continue
            val eq = part.indexOf('=')
            val key = decode(if (eq >= 0) part.substring(0, eq) else part).trim().lowercase()
            val value = if (eq >= 0) decode(part.substring(eq + 1)) else ""
            if (key.isNotEmpty()) params[key] = value
        }
        var issuer = params["issuer"]?.trim().orEmpty()
        val account: String
        val colon = label.indexOf(':')
        if (colon >= 0) {
            if (issuer.isEmpty()) issuer = label.substring(0, colon).trim()
            account = label.substring(colon + 1).trim()
        } else {
            // 无冒号（没有名称前缀）：? 前面的 label 内容默认填入账户栏
            account = label
        }

        val secretRaw = params["secret"]?.trim().orEmpty()
        if (secretRaw.isEmpty()) throw IllegalArgumentException("二维码缺少密钥")
        val secret = Base32.normalize(secretRaw)
            ?: throw IllegalArgumentException("二维码密钥不是有效的 Base32")

        val algorithm = TotpAlgorithm.fromId(params["algorithm"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ALGORITHM)
        val digits = params["digits"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            it.toIntOrNull() ?: throw IllegalArgumentException("位数无效：$it")
        } ?: DEFAULT_DIGITS
        val period = params["period"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            it.toIntOrNull() ?: throw IllegalArgumentException("周期无效：$it")
        } ?: DEFAULT_PERIOD
        TotpEntry.requireValid(digits, period)

        return Data(
            issuer = issuer,
            account = account,
            secret = secret,
            algorithm = algorithm,
            digits = digits,
            period = period
        )
    }

    fun build(entry: TotpEntry): String {
        val issuer = entry.issuer.trim()
        val account = entry.account.trim()
        val label = when {
            issuer.isNotEmpty() && account.isNotEmpty() -> "${encode(issuer)}:${encode(account)}"
            issuer.isNotEmpty() -> encode(issuer)
            else -> encode(account)
        }
        val sb = StringBuilder("otpauth://totp/").append(label)
        sb.append("?secret=").append(encode(entry.secret))
        if (issuer.isNotEmpty()) sb.append("&issuer=").append(encode(issuer))
        // 默认参数（SHA1 / 6 位 / 30 秒）不写入 query，解析端缺省即默认值
        if (entry.algorithm != TotpAlgorithm.SHA1) sb.append("&algorithm=").append(entry.algorithm.id)
        if (entry.digits != DEFAULT_DIGITS) sb.append("&digits=").append(entry.digits)
        if (entry.period != DEFAULT_PERIOD) sb.append("&period=").append(entry.period)
        return sb.toString()
    }

    private fun encode(value: String): String {
        val sb = StringBuilder()
        for (b in value.toByteArray(Charsets.UTF_8)) {
            val c = b.toInt() and 0xFF
            if (c in 'A'.code..'Z'.code || c in 'a'.code..'z'.code || c in '0'.code..'9'.code ||
                c == '-'.code || c == '.'.code || c == '_'.code || c == '~'.code
            ) {
                sb.append(c.toChar())
            } else {
                sb.append('%').append(HEX[c shr 4]).append(HEX[c and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun decode(value: String): String {
        val out = java.io.ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%') {
                if (i + 2 >= value.length) throw IllegalArgumentException("无效的 URL 编码")
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi < 0 || lo < 0) throw IllegalArgumentException("无效的 URL 编码")
                out.write((hi shl 4) or lo)
                i += 3
            } else if (c == '+') {
                out.write(' '.code)
                i++
            } else {
                val bytes = value.substring(i, i + 1).toByteArray(Charsets.UTF_8)
                out.write(bytes, 0, bytes.size)
                i++
            }
        }
        return out.toString("UTF-8")
    }
}

