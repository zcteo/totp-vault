package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView

/** 主题选择弹窗：单选立即生效并关闭；点击已选项仅关闭。 */
object ThemeDialog {
    fun show(activity: Activity) {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_theme)
        val group = dialog.findViewById<RadioGroup>(R.id.theme_group)
        group.check(
            when (Prefs.themeMode(activity)) {
                Prefs.THEME_LIGHT -> R.id.theme_light
                Prefs.THEME_DARK -> R.id.theme_dark
                else -> R.id.theme_system
            }
        )
        dialog.findViewById<TextView>(R.id.dialog_cancel).setOnClickListener { dialog.dismiss() }
        for (id in intArrayOf(R.id.theme_system, R.id.theme_light, R.id.theme_dark)) {
            dialog.findViewById<RadioButton>(id).setOnClickListener { dialog.dismiss() }
        }
        group.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                R.id.theme_light -> Prefs.THEME_LIGHT
                R.id.theme_dark -> Prefs.THEME_DARK
                else -> Prefs.THEME_SYSTEM
            }
            dialog.dismiss()
            if (mode == Prefs.themeMode(activity)) return@setOnCheckedChangeListener
            Prefs.setThemeMode(activity, mode)
            ThemeController.apply(activity)
        }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.88f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }
}
