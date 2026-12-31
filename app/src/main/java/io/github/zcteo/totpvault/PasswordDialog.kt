package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView

/** 文件导入密码弹窗：校验/解密失败时留在当前弹窗，错误显示在输入框上方。 */
class PasswordDialog(
    private val activity: Activity,
    private val title: String,
    private val message: String,
    private val confirmText: String,
    private val validator: ((String) -> String?)? = null,
    private val onConfirm: (String, PasswordDialog) -> Unit
) {
    private val dialog = Dialog(activity, R.style.Theme_TotpVault_Dialog)
    private lateinit var input: EditText
    private lateinit var errorView: TextView
    private lateinit var toggle: ImageView
    private var passwordVisible = false

    fun show() {
        dialog.setContentView(R.layout.dialog_password)
        dialog.findViewById<TextView>(R.id.dialog_password_title).text = title
        dialog.findViewById<TextView>(R.id.dialog_password_message).apply {
            text = message
            visibility = if (message.isBlank()) View.GONE else View.VISIBLE
        }
        input = dialog.findViewById(R.id.dialog_password_input)
        toggle = dialog.findViewById(R.id.dialog_password_toggle)
        errorView = dialog.findViewById(R.id.dialog_password_error)
        input.isSaveEnabled = false
        input.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        PasswordVisibility.apply(input, toggle, passwordVisible)
        toggle.setOnClickListener {
            passwordVisible = !passwordVisible
            PasswordVisibility.apply(input, toggle, passwordVisible, animate = true)
        }

        dialog.findViewById<TextView>(R.id.dialog_cancel).setOnClickListener {
            input.text.clear()
            dialog.dismiss()
        }
        dialog.findViewById<TextView>(R.id.dialog_confirm).apply {
            text = confirmText
            setOnClickListener {
                val value = input.text.toString()
                val error = validator?.invoke(value)
                if (error != null) {
                    this@PasswordDialog.setError(error)
                    return@setOnClickListener
                }
                this@PasswordDialog.setError(null)
                onConfirm(value, this@PasswordDialog)
            }
        }
        dialog.setOnDismissListener { input.text.clear() }
        dialog.show()
        applyWindowLayout()
        input.requestFocus()
    }

    fun setError(message: String?) {
        if (!::errorView.isInitialized) return
        errorView.text = message.orEmpty()
        errorView.visibility = if (message.isNullOrBlank()) View.GONE else View.VISIBLE
        errorView.requestLayout()
        applyWindowLayout()
    }

    private fun applyWindowLayout() {
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                (activity.resources.displayMetrics.widthPixels * 0.88f).toInt(),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            if (Prefs.blockScreenshots(activity)) {
                addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            }
            setSoftInputMode(
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or
                    WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
            )
        }
    }

    fun clearInput() {
        if (!::input.isInitialized) return
        input.text.clear()
        input.requestFocus()
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
    }

    fun dismiss() {
        if (::input.isInitialized) input.text.clear()
        dialog.dismiss()
    }
}
