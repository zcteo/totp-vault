package io.github.zcteo.totpvault

import android.app.Activity
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.io.IOException

/** 设置里的「导入导出」二级页：导出二维码、导出到剪贴板、导出到文件、从文件导入。 */
class ImportExportActivity : Activity() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var progressDialog: Dialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_import_export)
        findViewById<View>(R.id.import_export_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        findViewById<View>(R.id.export_qr_row).setOnClickListener { exportQr() }
        findViewById<View>(R.id.export_clipboard_row).setOnClickListener { exportClipboard() }
        findViewById<View>(R.id.export_file_row).setOnClickListener { exportFile() }
        findViewById<View>(R.id.import_file_row).setOnClickListener { pickImportFile() }
    }

    override fun onDestroy() {
        dismissProgress()
        super.onDestroy()
    }

    private fun exportQr() {
        val entries = loadEntries() ?: return
        if (entries.isEmpty()) {
            toast(getString(R.string.no_entries))
            return
        }
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_export),
            onSuccess = {
                startActivity(
                    Intent(this, ExportQrActivity::class.java)
                        .putExtra(ExportQrActivity.EXTRA_MODE, ExportQrActivity.MODE_ALL)
                )
            },
            onCancel = { message -> toast(message) }
        )
    }

    private fun exportClipboard() {
        val entries = try {
            VaultStore.entries(this)
        } catch (e: Exception) {
            showFailure(getString(R.string.vault_load_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        if (entries.isEmpty()) {
            showFailure(getString(R.string.no_entries))
            return
        }
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_export),
            onSuccess = { copyAllToClipboard(entries) },
            onCancel = { message -> showFailure(message) }
        )
    }

    private fun copyAllToClipboard(entries: List<TotpEntry>) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        if (clipboard == null) {
            showFailure(getString(R.string.clipboard_unavailable))
            return
        }
        try {
            clipboard.setPrimaryClip(ClipData.newPlainText("otpauth", OtpauthUri.buildLines(entries)))
        } catch (_: Exception) {
            showFailure(getString(R.string.clipboard_copy_failed))
            return
        }
        TextDialog.show(
            activity = this,
            text = getString(R.string.all_text_copied, entries.size),
            title = getString(R.string.dialog_success),
            closeText = getString(R.string.action_confirm)
        )
    }

    private fun showFailure(reason: String) {
        TextDialog.show(
            activity = this,
            text = reason,
            title = getString(R.string.dialog_failure),
            closeText = getString(R.string.action_confirm)
        )
    }

    private fun exportFile() {
        val entries = loadEntries() ?: return
        if (entries.isEmpty()) {
            toast(getString(R.string.no_entries))
            return
        }
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_export),
            onSuccess = {
                startActivity(Intent(this, ExportFileActivity::class.java))
            },
            onCancel = { message -> toast(message) }
        )
    }

    private fun pickImportFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, REQ_OPEN_FILE)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_OPEN_FILE) {
            if (resultCode == RESULT_OK) data?.data?.let { openFile(it) }
            return
        }
        AuthGate.onActivityResult(requestCode, resultCode)
    }

    private fun openFile(uri: Uri) {
        Thread {
            var parsed: ExportFileCodec.ParsedFile? = null
            var errorRes: Int? = null
            try {
                val bytes = readLimited(uri)
                val text = String(bytes, Charsets.UTF_8)
                parsed = ExportFileCodec.parse(text)
            } catch (_: FileTooLargeException) {
                errorRes = R.string.file_import_too_large
            } catch (e: ExportFileCodec.ExportFileException) {
                errorRes = fileErrorRes(e.error)
            } catch (_: Exception) {
                errorRes = R.string.file_import_read_failed
            }
            mainHandler.post {
                if (isFinishing || isDestroyed) return@post
                val result = parsed
                if (result == null) {
                    toast(getString(errorRes ?: R.string.file_import_read_failed))
                    return@post
                }
                when (result) {
                    is ExportFileCodec.ParsedFile.Plain -> importPlainText(result.text)
                    is ExportFileCodec.ParsedFile.Encrypted -> promptPassword(result)
                }
            }
        }.start()
    }

    private fun readLimited(uri: Uri): ByteArray {
        val input = contentResolver.openInputStream(uri) ?: throw IOException("无法打开文件")
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                total += count
                if (total > ExportFileCodec.MAX_FILE_BYTES) throw FileTooLargeException()
                out.write(buffer, 0, count)
            }
            out.toByteArray()
        }
    }

    private fun importPlainText(text: String) {
        if (text.isBlank()) {
            toast(getString(R.string.file_import_empty))
            return
        }
        ImportFlow.importText(
            activity = this,
            text = text,
            emptyMessageRes = R.string.file_import_empty,
            onFinished = { finish() }
        )
    }

    private fun promptPassword(encrypted: ExportFileCodec.ParsedFile.Encrypted) {
        val passwordDialog = PasswordDialog(
            activity = this,
            title = getString(R.string.file_import_password_title),
            message = getString(R.string.file_import_password_message),
            confirmText = getString(R.string.action_decrypt),
            validator = { value ->
                PasswordRules.validate(value)?.let { getString(it.messageRes) }
            },
            onConfirm = { value, dialog -> decryptFile(encrypted, value.toCharArray(), dialog) }
        )
        passwordDialog.show()
    }

    private fun decryptFile(
        encrypted: ExportFileCodec.ParsedFile.Encrypted,
        password: CharArray,
        passwordDialog: PasswordDialog
    ) {
        progressDialog = BlockingProgressDialog.show(this, getString(R.string.file_decrypting))
        Thread {
            var text: String? = null
            var failed = false
            try {
                text = ExportFileCodec.decrypt(encrypted, password)
            } catch (_: Exception) {
                failed = true
            } finally {
                password.fill('\u0000')
            }
            mainHandler.post {
                dismissProgress()
                if (isFinishing || isDestroyed) return@post
                if (failed) {
                    passwordDialog.clearInput()
                    passwordDialog.setError(getString(R.string.file_import_decrypt_failed))
                } else {
                    passwordDialog.dismiss()
                    val decrypted = text.orEmpty()
                    if (decrypted.isBlank()) {
                        TextDialog.show(
                            activity = this,
                            text = getString(R.string.file_import_empty),
                            title = getString(R.string.dialog_failure),
                            closeText = getString(R.string.action_confirm)
                        )
                    } else {
                        importPlainText(decrypted)
                    }
                }
            }
        }.start()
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
    private fun fileErrorRes(error: ExportFileCodec.Error): Int = when (error) {
        ExportFileCodec.Error.INVALID_FORMAT -> R.string.file_import_not_supported
        ExportFileCodec.Error.UNSUPPORTED_VERSION -> R.string.file_import_unsupported_version
        ExportFileCodec.Error.INVALID_CONTENT -> R.string.file_import_invalid
        ExportFileCodec.Error.DECRYPT_FAILED -> R.string.file_import_decrypt_failed
    }

    private fun loadEntries(): List<TotpEntry>? = try {
        VaultStore.entries(this)
    } catch (e: Exception) {
        toast(getString(R.string.vault_load_failed, e.message ?: e.javaClass.simpleName))
        null
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private class FileTooLargeException : Exception()

    companion object {
        private const val REQ_OPEN_FILE = 9_202
    }
}
