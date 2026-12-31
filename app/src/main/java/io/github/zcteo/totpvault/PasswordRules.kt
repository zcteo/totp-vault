package io.github.zcteo.totpvault

/** 文件导出密码规则：仅允许标准 ASCII 可见字符，至少 8 位。 */
object PasswordRules {
    const val MIN_LENGTH = 8

    enum class Error(val messageRes: Int) {
        EMPTY(R.string.password_empty),
        TOO_SHORT(R.string.password_too_short),
        INVALID_CHARACTER(R.string.password_invalid_chars)
    }

    fun validate(password: String): Error? {
        if (password.isEmpty()) return Error.EMPTY
        for (ch in password) {
            if (!isAllowedCharacter(ch)) return Error.INVALID_CHARACTER
        }
        if (password.length < MIN_LENGTH) return Error.TOO_SHORT
        return null
    }

    /** 0x21..0x7E：英文大小写、数字和标准 ASCII 可见符号，不含空格。 */
    fun isAllowedCharacter(ch: Char): Boolean = ch.code in 0x21..0x7E
}
