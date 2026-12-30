package io.github.zcteo.totpvault

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Rect
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.ImageView
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import java.util.UUID

/** 条目详情 / 编辑 / 手动添加。 */
class EntryEditActivity : Activity() {

    private lateinit var issuerEdit: EditText
    private lateinit var accountEdit: EditText
    private lateinit var secretEdit: EditText
    private lateinit var algorithmGroup: RadioGroup
    private lateinit var digitsGroup: RadioGroup
    private lateinit var periodEdit: EditText
    private lateinit var exportButton: View
    private lateinit var deleteButton: View
    private var entryId: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_entry_edit)
        findViewById<View>(R.id.edit_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            val imeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
            val bottom = maxOf(bars.bottom, imeBottom)
            if (view.paddingLeft != bars.left || view.paddingTop != bars.top ||
                view.paddingRight != bars.right || view.paddingBottom != bottom
            ) {
                view.setPadding(bars.left, bars.top, bars.right, bottom)
                if (imeBottom > 0) {
                    // 键盘弹出：把当前聚焦的输入框滚动到键盘上方
                    view.post {
                        val focused = currentFocus
                        if (focused != null) {
                            focused.requestRectangleOnScreen(Rect(0, 0, focused.width, focused.height), true)
                        }
                    }
                }
            }
            insets
        }
        issuerEdit = findViewById(R.id.issuer_edit)
        accountEdit = findViewById(R.id.account_edit)
        secretEdit = findViewById(R.id.secret_edit)
        algorithmGroup = findViewById(R.id.algorithm_group)
        digitsGroup = findViewById(R.id.digits_group)
        periodEdit = findViewById(R.id.period_edit)
        exportButton = findViewById(R.id.export_button)
        deleteButton = findViewById(R.id.delete_button)

        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        val advancedSection = findViewById<View>(R.id.advanced_section)
        val advancedArrow = findViewById<ImageView>(R.id.advanced_arrow)
        findViewById<View>(R.id.advanced_toggle).setOnClickListener {
            val show = advancedSection.visibility != View.VISIBLE
            advancedSection.visibility = if (show) View.VISIBLE else View.GONE
            advancedArrow.rotation = if (show) 270f else 90f
        }
        findViewById<View>(R.id.save_button).setOnClickListener { save() }
        exportButton.setOnClickListener { exportQr() }
        deleteButton.setOnClickListener { confirmDelete() }

        val existing = VaultStore.find(this, intent.getStringExtra(EXTRA_ENTRY_ID))
        if (existing != null) {
            entryId = existing.id
            findViewById<TextView>(R.id.page_title).setText(R.string.title_edit_entry)
            bind(existing)
            // 编辑已有条目时只能改名称和账号，密钥/算法/位数/周期隐藏且不可编辑
            findViewById<View>(R.id.advanced_fields).visibility = View.GONE
        } else {
            entryId = null
            exportButton.visibility = View.GONE
            deleteButton.visibility = View.GONE
            periodEdit.setText("30")
            digitsGroup.check(R.id.digits_6)
            algorithmGroup.check(R.id.algorithm_sha1)
            findViewById<TextView>(R.id.page_title).setText(R.string.title_add_manual)
            // 扫码结果：预填到确认编辑页，用户确认后保存
            val prefill = intent.getStringExtra(EXTRA_PREFILL_URI)
            if (prefill != null) {
                try {
                    val data = OtpauthUri.parse(prefill)
                    issuerEdit.setText(data.issuer)
                    accountEdit.setText(data.account)
                    secretEdit.setText(data.secret)
                    algorithmGroup.check(
                        when (data.algorithm) {
                            TotpAlgorithm.SHA1 -> R.id.algorithm_sha1
                            TotpAlgorithm.SHA256 -> R.id.algorithm_sha256
                            TotpAlgorithm.SHA512 -> R.id.algorithm_sha512
                        }
                    )
                    digitsGroup.check(if (data.digits == 8) R.id.digits_8 else R.id.digits_6)
                    periodEdit.setText(data.period.toString())
                    findViewById<TextView>(R.id.page_title).setText(R.string.title_confirm_add)
                } catch (_: Exception) {
                }
            }
        }
    }

    private fun bind(entry: TotpEntry) {
        issuerEdit.setText(entry.issuer)
        accountEdit.setText(entry.account)
        secretEdit.setText(entry.secret)
        algorithmGroup.check(
            when (entry.algorithm) {
                TotpAlgorithm.SHA1 -> R.id.algorithm_sha1
                TotpAlgorithm.SHA256 -> R.id.algorithm_sha256
                TotpAlgorithm.SHA512 -> R.id.algorithm_sha512
            }
        )
        digitsGroup.check(if (entry.digits == 8) R.id.digits_8 else R.id.digits_6)
        periodEdit.setText(entry.period.toString())
    }

    private fun save() {
        val secret = Base32.normalize(secretEdit.text.toString())
        if (secret == null) {
            toast(getString(R.string.secret_invalid))
            return
        }
        val period = periodEdit.text.toString().trim().toIntOrNull() ?: 30
        if (period !in TotpEntry.MIN_PERIOD..TotpEntry.MAX_PERIOD) {
            toast(getString(R.string.period_invalid))
            return
        }
        val digits = if (digitsGroup.checkedRadioButtonId == R.id.digits_8) 8 else 6
        val algorithm = when (algorithmGroup.checkedRadioButtonId) {
            R.id.algorithm_sha256 -> TotpAlgorithm.SHA256
            R.id.algorithm_sha512 -> TotpAlgorithm.SHA512
            else -> TotpAlgorithm.SHA1
        }
        val issuer = issuerEdit.text.toString().trim()
        val account = accountEdit.text.toString().trim()
        if (issuer.isEmpty() && account.isEmpty()) {
            toast(getString(R.string.name_required))
            return
        }
        try {
            val id = entryId
            if (id == null) {
                val entry = TotpEntry(UUID.randomUUID().toString(), issuer, account, secret, algorithm, digits, period)
                if (!VaultStore.add(this, entry)) {
                    toast(getString(R.string.duplicate_entry))
                    return
                }
            } else {
                val entry = TotpEntry(id, issuer, account, secret, algorithm, digits, period)
                if (!VaultStore.update(this, entry)) {
                    toast(getString(R.string.duplicate_entry))
                    return
                }
            }
        } catch (e: Exception) {
            toast(getString(R.string.save_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        toast(getString(R.string.saved))
        finish()
    }

    private fun exportQr() {
        val id = entryId ?: return
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_export),
            onSuccess = {
                startActivity(
                    Intent(this, ExportQrActivity::class.java)
                        .putExtra(ExportQrActivity.EXTRA_MODE, ExportQrActivity.MODE_SINGLE)
                        .putExtra(ExportQrActivity.EXTRA_ENTRY_ID, id)
                )
            },
            onCancel = { message -> toast(message) }
        )
    }

    private fun confirmDelete() {
        val id = entryId ?: return
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(R.string.delete_message)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                try {
                    VaultStore.delete(this, id)
                    toast(getString(R.string.deleted))
                    finish()
                } catch (e: Exception) {
                    toast(getString(R.string.save_failed, e.message ?: e.javaClass.simpleName))
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        AuthGate.onActivityResult(requestCode, resultCode)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_ENTRY_ID = "entry_id"
        const val EXTRA_PREFILL_URI = "prefill_uri"
    }
}






