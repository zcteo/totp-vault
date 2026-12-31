package io.github.zcteo.totpvault

import org.json.JSONObject

enum class TotpAlgorithm(val id: String, val macName: String) {
    SHA1("SHA1", "HmacSHA1"),
    SHA256("SHA256", "HmacSHA256"),
    SHA512("SHA512", "HmacSHA512");

    companion object {
        fun fromId(value: String?): TotpAlgorithm =
            entries.firstOrNull { it.id.equals(value?.trim(), ignoreCase = true) }
                ?: throw LocalizedException(
                    R.string.parse_error_unsupported_algorithm,
                    listOf(value.orEmpty())
                )
    }
}

data class TotpEntry(
    val id: String,
    val issuer: String,
    val account: String,
    val secret: String,
    val algorithm: TotpAlgorithm = TotpAlgorithm.SHA1,
    val digits: Int = 6,
    val period: Int = 30
) {
    /** 列表和二维码中展示的名称。 */
    val displayName: String
        get() = when {
            issuer.isNotEmpty() && account.isNotEmpty() -> "$issuer · $account"
            issuer.isNotEmpty() -> issuer
            account.isNotEmpty() -> account
            else -> ""
        }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("issuer", issuer)
        put("account", account)
        put("secret", secret)
        put("algorithm", algorithm.id)
        put("digits", digits)
        put("period", period)
    }

    companion object {
        const val MIN_DIGITS = 6
        const val MAX_DIGITS = 8
        const val MIN_PERIOD = 1
        const val MAX_PERIOD = 300

        fun fromJson(json: JSONObject): TotpEntry {
            val secret = Base32.normalize(json.getString("secret"))
                ?: throw LocalizedException(R.string.secret_invalid)
            val digits = json.optInt("digits", 6)
            val period = json.optInt("period", 30)
            requireValid(digits, period)
            return TotpEntry(
                id = json.getString("id"),
                issuer = json.optString("issuer", "").trim(),
                account = json.optString("account", "").trim(),
                secret = secret,
                algorithm = TotpAlgorithm.fromId(json.optString("algorithm", "SHA1")),
                digits = digits,
                period = period
            )
        }

        fun requireValid(digits: Int, period: Int) {
            if (digits !in MIN_DIGITS..MAX_DIGITS) throw LocalizedException(R.string.digits_invalid)
            if (period !in MIN_PERIOD..MAX_PERIOD) throw LocalizedException(R.string.period_invalid)
        }
    }
}
