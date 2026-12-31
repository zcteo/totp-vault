package io.github.zcteo.totpvault

import android.app.Activity
import android.content.Intent
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.text.Editable
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.LineHeightSpan
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.Toast
import java.util.UUID

/**
 * 文本导入：在输入框中粘贴 otpauth 文本（每行一个，与「全部导出」自动复制的文本格式一致）。
 * 单条跳「确认添加」页；多条弹确认框后批量导入，重复项跳过；
 * 有成功有失败时在确认弹窗中提示失败行数并可查看失败文本。
 */
class TextImportActivity : Activity() {

    private lateinit var inputEdit: EditText
    private lateinit var paragraphSpacing: ParagraphSpacingSpan

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_text_import)
        findViewById<View>(R.id.text_import_root).setOnApplyWindowInsetsListener { view, insets ->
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
                            focused.requestRectangleOnScreen(Rect(0, 0, focused.width, focused.height), true)
                        }
                    }
                }
            }
            insets
        }
        inputEdit = findViewById(R.id.text_input)
        paragraphSpacing = ParagraphSpacingSpan(dp(12))
        inputEdit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                applyParagraphSpacing(s)
                // TextView 不会因为 ParagraphStyle span 变化重建已缓存的 text layout：
                // 在 0 与极小非零值之间切换 lineSpacingExtra 以强制丢弃旧 layout 并重新布局，
                // 保证粘贴多行文本后段间距立即生效（视觉上仍为 0）。
                inputEdit.setLineSpacing(if (inputEdit.lineSpacingExtra == 0f) 0.01f else 0f, 1f)
            }
        })
        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        findViewById<View>(R.id.import_button).setOnClickListener { startImport() }
    }

    /** 给整段文本挂上段间距 span；是否加间距由 span 按“硬换行处”判断。 */
    private fun applyParagraphSpacing(text: Editable?) {
        if (text == null) return
        for (span in text.getSpans(0, text.length, ParagraphSpacingSpan::class.java)) {
            text.removeSpan(span)
        }
        if (text.isNotEmpty()) {
            text.setSpan(paragraphSpacing, 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun startImport() {
        val text = inputEdit.text.toString().trim()
        if (text.isEmpty()) {
            toast(getString(R.string.text_import_empty))
            return
        }
        val result = OtpauthUri.parseLines(text)
        val parsed = result.entries
        val failed = result.failedLines
        if (parsed.isEmpty()) {
            // 全部解析失败：通过弹窗展示强类型错误
            showFailedLines(failed)
            return
        }
        val items = parsed.map { it.toEntry() }
        if (failed.isNotEmpty()) {
            // 有成功有失败：弹窗提示失败行数，并可查看失败文本
            ConfirmDialog.show(
                activity = this,
                message = getString(R.string.text_import_partial_confirm, items.size, failed.size),
                confirmText = getString(R.string.action_import),
                cancelText = getString(R.string.action_cancel),
                neutralText = getString(R.string.text_import_view_failed),
                onNeutral = { showFailedLines(failed) },
                onConfirm = { importAfterConfirm(items) }
            )
            return
        }
        if (items.size == 1) {
            openConfirmAdd(items[0])
            return
        }
        ConfirmDialog.show(
            activity = this,
            message = getString(R.string.text_import_batch_confirm, items.size),
            confirmText = getString(R.string.action_import),
            cancelText = getString(R.string.action_cancel),
            onConfirm = { importBatch(items) }
        )
    }

    /** 已在弹窗中确认导入：单条跳「确认添加」页，多条直接批量导入。 */
    private fun importAfterConfirm(items: List<TotpEntry>) {
        if (items.size == 1) openConfirmAdd(items[0]) else importBatch(items)
    }

    private fun openConfirmAdd(entry: TotpEntry) {
        startActivity(
            Intent(this, EntryEditActivity::class.java)
                .putExtra(EntryEditActivity.EXTRA_PREFILL_URI, OtpauthUri.build(entry))
        )
        finish()
    }

    private fun importBatch(items: List<TotpEntry>) {
        val added = try {
            VaultStore.addAll(this, items)
        } catch (e: Exception) {
            toast(getString(R.string.save_failed, e.message ?: e.javaClass.simpleName))
            return
        }
        val skipped = items.size - added
        when {
            added == 0 -> toast(getString(R.string.duplicate_entry))
            skipped > 0 -> toast(getString(R.string.batch_imported_skipped, added, skipped))
            else -> toast(getString(R.string.batch_imported, added))
        }
        if (added > 0) finish()
    }

    private fun showFailedLines(failed: List<OtpauthUri.FailedLine>) {
        if (failed.isEmpty()) return
        TextDialog.show(
            activity = this,
            text = formatFailedLines(failed)
        )
    }

    /** 每条失败行展示为「第 N 行：错误类型」+ 原始行文本。 */
    private fun formatFailedLines(failed: List<OtpauthUri.FailedLine>): String =
        failed.joinToString("\n\n") { "第 ${it.lineNumber} 行：${it.error.detail}\n${it.text}" }

    private fun OtpauthUri.Data.toEntry(): TotpEntry = TotpEntry(
        id = UUID.randomUUID().toString(),
        issuer = issuer,
        account = account,
        secret = secret,
        algorithm = algorithm,
        digits = digits,
        period = period
    )

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    /**
     * 只在硬换行（\n）结束的行下方增加间距：
     * 自动换行的行（软换行）不加额外间距，方便一眼分辨文本里的行数。
     */
    private class ParagraphSpacingSpan(private val extraPx: Int) : LineHeightSpan {
        override fun chooseHeight(
            text: CharSequence,
            start: Int,
            end: Int,
            spanstartv: Int,
            lineHeight: Int,
            fm: Paint.FontMetricsInt
        ) {
            if (end <= 0 || end >= text.length) return
            val prev = text[end - 1]
            val next = text[end]
            if (prev == '\n' || prev == '\r' || next == '\n' || next == '\r') {
                fm.descent += extraPx
            }
        }
    }
}