package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.PopupWindow
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 导出到文件：默认密码加密，同一页面提供两次密码输入；
 * 勾选「明文导出（不推荐）」后禁用并清空两个密码框。
 */
class ExportFileActivity : Activity() {

    private lateinit var passwordEdit: EditText
    private lateinit var confirmEdit: EditText
    private lateinit var passwordToggle: ImageView
    private lateinit var confirmToggle: ImageView
    private lateinit var plaintextCheck: CheckBox
    private lateinit var exportButton: TextView

    private var entries: List<TotpEntry> = emptyList()
    private var exporting = false
    private var passwordVisible = false
    private var confirmVisible = false
    private var suppressPlaintextChange = false
    private var pendingPlaintext = false
    private var pendingPassword: CharArray? = null
    private var pickerOpen = false
    private var skipAuthCheckOnce = false
    private var progressDialog: Dialog? = null
    private var passwordErrorPopup: PopupWindow? = null
    private var firstFieldErrorShowing = false
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_export_file)
        findViewById<View>(R.id.export_file_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
            val bottom = maxOf(bars.bottom, imeBottom)
            if (view.paddingLeft != bars.left || view.paddingTop != bars.top ||
                view.paddingRight != bars.right || view.paddingBottom != bottom
            ) {
                view.setPadding(bars.left, bars.top, bars.right, bottom)
                if (imeBottom > 0) {
                    view.post {
                        val focused = currentFocus
                        if (focused != null) {
                            focused.requestRectangleOnScreen(
                                android.graphics.Rect(0, 0, focused.width, focused.height),
                                true
                            )
                        }
                    }
                }
            }
            insets
        }

        passwordEdit = findViewById(R.id.password_edit)
        confirmEdit = findViewById(R.id.confirm_password_edit)
        passwordToggle = findViewById(R.id.password_toggle)
        confirmToggle = findViewById(R.id.confirm_password_toggle)
        plaintextCheck = findViewById(R.id.plaintext_checkbox)
        exportButton = findViewById(R.id.export_button)
        passwordEdit.isSaveEnabled = false
        confirmEdit.isSaveEnabled = false
        passwordEdit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
        confirmEdit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS

        val loaded = try {
            entries = VaultStore.entries(this)
            true
        } catch (e: Exception) {
            toast(getString(R.string.vault_load_failed, e.displayMessage(this)))
            false
        }
        if (!loaded) {
            finish()
            return
        }
        if (entries.isEmpty()) {
            toast(getString(R.string.no_entries))
            finish()
            return
        }
        findViewById<TextView>(R.id.export_file_count).text =
            getString(R.string.export_file_count, entries.size)

        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        passwordEdit.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                hidePasswordError()
            } else if (passwordEdit.isEnabled && !plaintextCheck.isChecked) {
                PasswordRules.validate(passwordEdit.text.toString())?.let { error ->
                    showPasswordError(passwordEdit, getString(error.messageRes), overlapAnchor = true)
                }
            }
        }
        confirmEdit.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                if (!firstFieldErrorShowing) hidePasswordError()
            } else if (confirmEdit.isEnabled && !plaintextCheck.isChecked) {
                val first = passwordEdit.text.toString()
                val second = confirmEdit.text.toString()
                val firstError = PasswordRules.validate(first)
                when {
                    firstError != null -> showPasswordError(
                        passwordEdit,
                        getString(firstError.messageRes),
                        overlapAnchor = true
                    )
                    first != second -> showPasswordError(
                        confirmEdit,
                        getString(R.string.password_mismatch)
                    )
                }
            }
        }
        passwordToggle.setOnClickListener { togglePasswordVisibility(true) }
        confirmToggle.setOnClickListener { togglePasswordVisibility(false) }
        val firstFieldWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { hidePasswordError() }
        }
        val confirmFieldWatcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (!firstFieldErrorShowing) hidePasswordError()
            }
        }
        passwordEdit.addTextChangedListener(firstFieldWatcher)
        confirmEdit.addTextChangedListener(confirmFieldWatcher)
        plaintextCheck.setOnCheckedChangeListener { _, checked ->
            if (suppressPlaintextChange) return@setOnCheckedChangeListener
            if (checked) {
                clearFocusAndKeyboard()
                PlaintextExportDialog.show(
                    activity = this,
                    onConfirm = { updatePlaintextState(true) },
                    onCancel = {
                        setPlaintextChecked(false)
                        updatePlaintextState(false)
                    }
                )
            } else {
                updatePlaintextState(false)
            }
        }
        exportButton.setOnClickListener { startExport() }
        updatePlaintextState(false)
    }

    override fun onRestoreInstanceState(savedInstanceState: Bundle) {
        super.onRestoreInstanceState(savedInstanceState)
        updatePlaintextState(plaintextCheck.isChecked)
    }

    override fun onPause() {
        hidePasswordError()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        if (skipAuthCheckOnce) {
            skipAuthCheckOnce = false
            return
        }
        if (!pickerOpen && !AuthGate.isExportSessionValid(this)) {
            clearPending()
            clearPasswordFields()
            toast(getString(R.string.auth_expired))
            finish()
        }
    }

    override fun onDestroy() {
        dismissProgress()
        hidePasswordError()
        clearPending()
        super.onDestroy()
    }

    private fun updatePlaintextState(plaintext: Boolean) {
        if (plaintext) {
            clearPasswordFields()
            setPasswordFieldsEnabled(false)
            exportButton.setText(R.string.action_export_plain_file)
            exportButton.setBackgroundResource(R.drawable.bg_button_danger)
            clearFocusAndKeyboard()
        } else {
            setPasswordFieldsEnabled(true)
            exportButton.setText(R.string.action_export_file)
            exportButton.setBackgroundResource(R.drawable.bg_button_primary)
        }
    }

    private fun startExport() {
        if (exporting) return
        val plaintext = plaintextCheck.isChecked
        hidePasswordError()
        if (plaintext) {
            clearPending()
            pendingPassword = null
        } else {
            val first = passwordEdit.text.toString()
            val second = confirmEdit.text.toString()
            val error = PasswordRules.validate(first)
            if (error != null) {
                passwordEdit.requestFocus()
                showPasswordError(passwordEdit, getString(error.messageRes), overlapAnchor = true)
                return
            }
            if (first != second) {
                confirmEdit.requestFocus()
                showPasswordError(confirmEdit, getString(R.string.password_mismatch))
                return
            }
            clearPending()
            pendingPassword = first.toCharArray()
        }
        pendingPlaintext = plaintext

        val filename = "totpvault-" +
            SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) +
            ".totpvault"
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, filename)
        }
        pickerOpen = true
        startActivityForResult(intent, REQ_CREATE_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CREATE_FILE) {
            pickerOpen = false
            val password = pendingPassword
            val plaintext = pendingPlaintext
            pendingPassword = null
            pendingPlaintext = false
            val uri = data?.data
            if (resultCode != RESULT_OK || uri == null) {
                skipAuthCheckOnce = false
                password?.fill('\u0000')
                return
            }
            if (!plaintext && password == null) {
                skipAuthCheckOnce = false
                toast(getString(R.string.export_file_reenter_password))
                return
            }
            skipAuthCheckOnce = true
            performExport(uri, plaintext, password)
            return
        }
        AuthGate.onActivityResult(requestCode, resultCode)
    }

    private fun performExport(uri: Uri, plaintext: Boolean, password: CharArray?) {
        exporting = true
        exportButton.isEnabled = false
        plaintextCheck.isEnabled = false
        setPasswordFieldsEnabled(false)
        exportButton.text = getString(R.string.exporting_file)
        progressDialog = BlockingProgressDialog.show(this, getString(R.string.exporting_file))
        val snapshot = entries
        val resolver = contentResolver
        Thread {
            var ok = false
            try {
                val uris = snapshot.map { OtpauthUri.build(it) }
                val json = if (plaintext) {
                    ExportFileCodec.buildPlaintextJson(uris)
                } else {
                    ExportFileCodec.buildEncryptedJson(uris, password!!)
                }
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(json.toByteArray(Charsets.UTF_8))
                    out.flush()
                } ?: throw IllegalStateException("output stream unavailable")
                ok = true
            } catch (_: Exception) {
                ok = false
            } finally {
                password?.fill('\u0000')
            }
            mainHandler.post {
                dismissProgress()
                if (isFinishing || isDestroyed) return@post
                exporting = false
                exportButton.isEnabled = true
                if (ok) {
                    clearPasswordFields()
                    TextDialog.show(
                        activity = this,
                        text = getString(
                            if (plaintext) R.string.export_file_plain_success else R.string.export_file_encrypted_success
                        ),
                        title = getString(R.string.dialog_success),
                        closeText = getString(R.string.action_confirm),
                        onClose = { finish() }
                    )
                } else {
                    plaintextCheck.isEnabled = true
                    updatePlaintextState(plaintextCheck.isChecked)
                    TextDialog.show(
                        activity = this,
                        text = getString(R.string.export_failed),
                        title = getString(R.string.dialog_failure),
                        closeText = getString(R.string.action_confirm)
                    )
                }
            }
        }.start()
    }

    private fun setPlaintextChecked(checked: Boolean) {
        suppressPlaintextChange = true
        plaintextCheck.isChecked = checked
        suppressPlaintextChange = false
    }
    private fun togglePasswordVisibility(first: Boolean) {
        if (first) {
            if (!passwordEdit.isEnabled) return
            passwordVisible = !passwordVisible
            PasswordVisibility.apply(passwordEdit, passwordToggle, passwordVisible, animate = true)
        } else {
            if (!confirmEdit.isEnabled) return
            confirmVisible = !confirmVisible
            PasswordVisibility.apply(confirmEdit, confirmToggle, confirmVisible, animate = true)
        }
    }

    private fun setPasswordFieldsEnabled(enabled: Boolean) {
        if (!enabled) {
            passwordVisible = false
            confirmVisible = false
        }
        passwordEdit.isEnabled = enabled
        confirmEdit.isEnabled = enabled
        passwordToggle.isEnabled = enabled
        confirmToggle.isEnabled = enabled
        val background = if (enabled) R.drawable.bg_input else R.drawable.bg_input_disabled
        passwordEdit.setBackgroundResource(background)
        confirmEdit.setBackgroundResource(background)
        passwordToggle.alpha = if (enabled) 1f else 0.35f
        confirmToggle.alpha = if (enabled) 1f else 0.35f
        PasswordVisibility.apply(passwordEdit, passwordToggle, passwordVisible)
        PasswordVisibility.apply(confirmEdit, confirmToggle, confirmVisible)
    }
    private fun dismissProgress() {
        progressDialog?.let {
            try {
                it.dismiss()
            } catch (_: Exception) {
            }
        }
        progressDialog = null
    }
    private fun clearPending() {
        pendingPassword?.fill('\u0000')
        pendingPassword = null
    }

    private fun clearPasswordFields() {
        passwordEdit.text.clear()
        confirmEdit.text.clear()
        hidePasswordError()
    }

    private fun showPasswordError(anchor: View, message: String, overlapAnchor: Boolean = false) {
        hidePasswordError()
        firstFieldErrorShowing = overlapAnchor
        val popupView = layoutInflater.inflate(R.layout.popup_password_error, null)
        popupView.findViewById<TextView>(R.id.popup_error_text).text = message
        val popup = PopupWindow(
            popupView,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).apply {
            isOutsideTouchable = false
            setTouchable(false)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            elevation = dp(6).toFloat()
        }
        popup.showAsDropDown(anchor, 0, if (overlapAnchor) -dp(12) else dp(4))
        passwordErrorPopup = popup
    }

    private fun hidePasswordError() {
        firstFieldErrorShowing = false
        passwordErrorPopup?.dismiss()
        passwordErrorPopup = null
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun clearFocusAndKeyboard() {
        currentFocus?.clearFocus()
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val REQ_CREATE_FILE = 9_203
    }
}
