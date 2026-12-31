package io.github.zcteo.totpvault

import android.app.UiModeManager
import android.content.Context

/** 按「主题」设置切换应用级夜间模式（API 31+），系统会重建 Activity 应用新资源。 */
object ThemeController {
    fun apply(context: Context) {
        val manager = context.getSystemService(UiModeManager::class.java) ?: return
        val nightMode = when (Prefs.themeMode(context)) {
            Prefs.THEME_LIGHT -> UiModeManager.MODE_NIGHT_NO
            Prefs.THEME_DARK -> UiModeManager.MODE_NIGHT_YES
            else -> UiModeManager.MODE_NIGHT_AUTO
        }
        manager.setApplicationNightMode(nightMode)
    }
}
