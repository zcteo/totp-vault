package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.TextView

/** 与应用卡片风格一致的文本弹窗：白底圆角卡片 + 可滚动/可选中文本 +「关闭」。 */
object TextDialog {
    fun show(
        activity: Activity,
        text: String,
        title: String? = null,
        closeText: String? = null,
        onClose: (() -> Unit)? = null
    ) {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_text)
        dialog.findViewById<TextView>(R.id.dialog_title).apply {
            if (title != null) {
                this.text = title
                visibility = View.VISIBLE
            } else {
                visibility = View.GONE
            }
        }
        dialog.findViewById<TextView>(R.id.dialog_text).text = text
        dialog.findViewById<TextView>(R.id.dialog_close).apply {
            this.text = closeText ?: activity.getString(R.string.action_close)
            setOnClickListener { dialog.dismiss() }
        }
        dialog.setOnDismissListener { onClose?.invoke() }
        // 内容过长时限制滚动区域高度，保证底部「关闭」按钮始终在屏幕内可点
        dialog.findViewById<MaxHeightScrollView>(R.id.dialog_scroll).maxHeight =
            (activity.resources.displayMetrics.heightPixels * 0.6f).toInt()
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
