package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.TextView

/** 明文导出安全提醒弹窗：确认按钮在倒计时结束后才可点击。 */
object PlaintextExportDialog {
    private const val WAIT_SECONDS = 5

    fun show(activity: Activity, onConfirm: () -> Unit, onCancel: () -> Unit) {
        val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
        dialog.setContentView(R.layout.dialog_plaintext_warning)
        dialog.findViewById<TextView>(R.id.dialog_message).text =
            activity.getString(R.string.export_file_plaintext_warning)

        val cancelButton = dialog.findViewById<TextView>(R.id.dialog_cancel)
        val confirmButton = dialog.findViewById<TextView>(R.id.dialog_confirm)
        cancelButton.text = activity.getString(R.string.action_cancel)

        val handler = Handler(Looper.getMainLooper())
        var remaining = WAIT_SECONDS

        fun renderConfirm() {
            if (remaining > 0) {
                confirmButton.isEnabled = false
                confirmButton.alpha = 0.45f
                confirmButton.text = activity.getString(R.string.plaintext_confirm_wait, remaining)
            } else {
                confirmButton.isEnabled = true
                confirmButton.alpha = 1f
                confirmButton.text = activity.getString(R.string.action_confirm_plaintext)
            }
        }

        val ticker = object : Runnable {
            override fun run() {
                if (remaining <= 0) return
                remaining--
                renderConfirm()
                if (remaining > 0) handler.postDelayed(this, 1_000L)
            }
        }

        cancelButton.setOnClickListener {
            dialog.dismiss()
            onCancel()
        }
        confirmButton.setOnClickListener {
            if (remaining > 0) return@setOnClickListener
            dialog.dismiss()
            onConfirm()
        }
        dialog.setOnCancelListener { onCancel() }
        dialog.setOnDismissListener { handler.removeCallbacks(ticker) }

        renderConfirm()
        handler.postDelayed(ticker, 1_000L)
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.88f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (Prefs.blockScreenshots(activity)) {
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
        }
    }
}
