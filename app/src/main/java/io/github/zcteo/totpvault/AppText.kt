package io.github.zcteo.totpvault

import android.content.Context

/**
 * 带字符串资源 ID 的应用异常：纯逻辑层（无 Context）抛出，
 * UI 层统一用 [displayMessage] 取当前语言文案。
 */
class LocalizedException(
    val messageRes: Int,
    val messageArgs: List<Any> = emptyList(),
    cause: Throwable? = null
) : Exception(cause)

/** 解析错误转成当前语言文案。 */
fun OtpauthUri.ParseError.displayMessage(context: Context): String =
    context.getString(detailRes, *detailArgs)

/** 异常转成当前语言文案；未资源化的异常回退到 message 或类名。 */
fun Throwable.displayMessage(context: Context): String = when (this) {
    is LocalizedException -> context.getString(messageRes, *messageArgs.toTypedArray())
    is OtpauthUri.ParseException -> error.displayMessage(context)
    else -> message ?: javaClass.simpleName
}
