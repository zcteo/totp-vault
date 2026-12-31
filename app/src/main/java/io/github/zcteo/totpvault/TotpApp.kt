package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Application
import android.os.Bundle

/** 跟踪整个 App 的前后台切换，供“打开应用时验证身份”的 60 秒宽限使用。 */
class TotpApp : Application() {

    private var resumedCount = 0

    override fun onCreate() {
        super.onCreate()
        ThemeController.apply(this)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(activity: Activity) {
                resumedCount++
                if (resumedCount == 1) AuthGate.onAppForeground()
                ScreenPolicy.apply(activity)
            }

            override fun onActivityPaused(activity: Activity) {
                resumedCount = (resumedCount - 1).coerceAtLeast(0)
                if (resumedCount == 0) AuthGate.onAppBackground()
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
                ScreenPolicy.apply(activity)
            }
            override fun onActivityStarted(activity: Activity) = Unit
            override fun onActivityStopped(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}
