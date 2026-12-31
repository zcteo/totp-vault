package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView

/** 阻塞式进度蒙版：不可取消、不可点外部关闭，用于导出加密等必须等待的操作。 */
object BlockingProgressDialog {
    fun show(activity: Activity, message: String): Dialog {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_progress)
        dialog.findViewById<TextView>(R.id.dialog_progress_message).text = message
        dialog.setCancelable(false)
        dialog.setCanceledOnTouchOutside(false)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.78f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (Prefs.blockScreenshots(activity)) {
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
        return dialog
    }
}
