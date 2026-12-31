package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.widget.RadioButton
import android.widget.TextView

/** 检查更新来源选择弹窗：点选 GitHub 或 Gitee 后关闭并回调。 */
object UpdateSourceDialog {
    fun show(activity: Activity, onGitHub: () -> Unit, onGitee: () -> Unit) {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_update_source)
        dialog.findViewById<TextView>(R.id.dialog_cancel).setOnClickListener { dialog.dismiss() }
        dialog.findViewById<RadioButton>(R.id.update_source_github).setOnClickListener {
            dialog.dismiss()
            onGitHub()
        }
        dialog.findViewById<RadioButton>(R.id.update_source_gitee).setOnClickListener {
            dialog.dismiss()
            onGitee()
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
