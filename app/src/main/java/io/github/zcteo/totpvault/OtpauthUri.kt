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

    /** 解析错误类型（强类型），展示文案在 strings.xml 中按 `detailRes`/`detailArgs` 解析。 */
    sealed class ParseError(val detailRes: Int, vararg val detailArgs: Any) {
        object NotOtpauth : ParseError(R.string.parse_error_not_otpauth)
        object MissingType : ParseError(R.string.parse_error_missing_type)
        object UnsupportedType : ParseError(R.string.parse_error_unsupported_type)
        object InvalidEncoding : ParseError(R.string.parse_error_invalid_encoding)
        object MissingSecret : ParseError(R.string.parse_error_missing_secret)
        object InvalidSecret : ParseError(R.string.secret_invalid)
        data class UnsupportedAlgorithm(val value: String) :
            ParseError(R.string.parse_error_unsupported_algorithm, value)
        data class InvalidDigits(val value: String) :
            ParseError(R.string.parse_error_invalid_digits, value)
        data class InvalidPeriod(val value: String) :
            ParseError(R.string.parse_error_invalid_period, value)
        object OutOfRange : ParseError(R.string.parse_error_out_of_range)
        object Unknown : ParseError(R.string.parse_error_unknown)
    }

    /** 解析失败时抛出，携带强类型错误。 */
    class ParseException(val error: ParseError) : IllegalArgumentException()

    /** 多行文本中无法解析的一行。 */
    data class FailedLine(val lineNumber: Int, val text: String, val error: ParseError)

    fun parse(raw: String): Data {
        val text = raw.trim()
        if (!text.startsWith(SCHEME_PREFIX, ignoreCase = true)) {
            throw ParseException(ParseError.NotOtpauth)
        }
        val rest = text.substring(SCHEME_PREFIX.length)
        val queryIndex = rest.indexOf('?')
        val head = if (queryIndex >= 0) rest.substring(0, queryIndex) else rest
        val query = if (queryIndex >= 0) rest.substring(queryIndex + 1) else ""
        val slash = head.indexOf('/')
        if (slash <= 0) throw ParseException(ParseError.MissingType)
        val type = head.substring(0, slash)
        if (!type.equals("totp", ignoreCase = true)) {
            throw ParseException(ParseError.UnsupportedType)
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
            // 无冒号（没有名称前缀）：? 前的 label 内容默认填入账户栏；
            // 若与 query 的 issuer 相同（忽略大小写），则不再重复填入，账户留空
            account = if (issuer.isNotEmpty() && label.equals(issuer, ignoreCase = true)) "" else label
        }

        val secretRaw = params["secret"]?.trim().orEmpty()
        if (secretRaw.isEmpty()) throw ParseException(ParseError.MissingSecret)
        val secret = Base32.normalize(secretRaw)
            ?: throw ParseException(ParseError.InvalidSecret)

        val algorithmValue = params["algorithm"]?.takeIf { it.isNotBlank() } ?: DEFAULT_ALGORITHM
        val algorithm = try {
            TotpAlgorithm.fromId(algorithmValue)
        } catch (_: Exception) {
            throw ParseException(ParseError.UnsupportedAlgorithm(algorithmValue))
        }
        val digits = params["digits"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            it.toIntOrNull() ?: throw ParseException(ParseError.InvalidDigits(it))
        } ?: DEFAULT_DIGITS
        val period = params["period"]?.trim()?.takeIf { it.isNotEmpty() }?.let {
            it.toIntOrNull() ?: throw ParseException(ParseError.InvalidPeriod(it))
        } ?: DEFAULT_PERIOD
        try {
            TotpEntry.requireValid(digits, period)
        } catch (_: Exception) {
            throw ParseException(ParseError.OutOfRange)
        }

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

    /** 多条导出文本：每行一个 otpauth URI。 */
    fun buildLines(entries: List<TotpEntry>): String = entries.joinToString("\n") { build(it) }

    /** 多行文本解析结果：成功解析的条目 + 无法解析的行（空行不计）。 */
    data class ParsedLines(val entries: List<Data>, val failedLines: List<FailedLine>)

    /** 解析多行文本（每行一个 otpauth URI）：忽略空行，返回成功条目与带强类型错误的失败行。 */
    fun parseLines(text: String): ParsedLines {
        val entries = ArrayList<Data>()
        val failed = ArrayList<FailedLine>()
        var lineNumber = 0
        for (line in text.lineSequence()) {
            lineNumber++
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            try {
                entries.add(parse(trimmed))
            } catch (e: ParseException) {
                failed.add(FailedLine(lineNumber, trimmed, e.error))
            } catch (_: Exception) {
                failed.add(FailedLine(lineNumber, trimmed, ParseError.Unknown))
            }
        }
        return ParsedLines(entries, failed)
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
                if (i + 2 >= value.length) throw ParseException(ParseError.InvalidEncoding)
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi < 0 || lo < 0) throw ParseException(ParseError.InvalidEncoding)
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
