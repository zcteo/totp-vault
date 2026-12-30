package io.github.zcteo.totpvault

import android.content.Context

object Prefs {
    private const val FILE = "totp_vault_prefs"
    private const val KEY_REQUIRE_AUTH_ON_OPEN = "require_auth_on_open"
    private const val KEY_BLOCK_SCREENSHOTS = "block_screenshots"

    private fun prefs(context: Context) =
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** 打开应用主页时是否要求验证身份；默认关闭。 */
    fun requireAuthOnOpen(context: Context): Boolean =
        prefs(context).getBoolean(KEY_REQUIRE_AUTH_ON_OPEN, false)

    fun setRequireAuthOnOpen(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_REQUIRE_AUTH_ON_OPEN, enabled).apply()
    }

    /** 是否禁止截屏/最近任务预览；默认开启。 */
    fun blockScreenshots(context: Context): Boolean =
        prefs(context).getBoolean(KEY_BLOCK_SCREENSHOTS, true)

    fun setBlockScreenshots(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_BLOCK_SCREENSHOTS, enabled).apply()
    }
}

