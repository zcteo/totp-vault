package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** 与应用卡片风格一致的确认弹窗：白底圆角卡片 + 文案 + 可选中性文字按钮 +「取消」/ 主色胶囊确认按钮。 */
object ConfirmDialog {
    fun show(
        activity: Activity,
        message: String,
        confirmText: String,
        cancelText: String,
        destructive: Boolean = false,
        neutralText: String? = null,
        onNeutral: (() -> Unit)? = null,
        onConfirm: () -> Unit
    ) {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_confirm)
        dialog.findViewById<TextView>(R.id.dialog_message).text = message
        dialog.findViewById<TextView>(R.id.dialog_neutral).apply {
            if (neutralText != null) {
                visibility = View.VISIBLE
                text = neutralText
                setOnClickListener { onNeutral?.invoke() }
            } else {
                visibility = View.GONE
            }
        }
        dialog.findViewById<TextView>(R.id.dialog_cancel).apply {
            text = cancelText
            setOnClickListener { dialog.dismiss() }
        }
        dialog.findViewById<TextView>(R.id.dialog_confirm).apply {
            text = confirmText
            if (destructive) setBackgroundResource(R.drawable.bg_button_danger)
            setOnClickListener {
                dialog.dismiss()
                onConfirm()
            }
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
