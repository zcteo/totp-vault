package io.github.zcteo.totpvault

import android.app.Activity
import android.view.WindowManager

/** 按设置项“禁止截屏”统一给 Activity 加/去 FLAG_SECURE。 */
object ScreenPolicy {
    fun apply(activity: Activity) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        if (Prefs.blockScreenshots(activity)) {
            activity.window.addFlags(flag)
        } else {
            activity.window.clearFlags(flag)
        }
    }
}
