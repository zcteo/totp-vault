package io.github.zcteo.totpvault

import android.app.Activity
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

/**
 * 文本导入：在输入框中粘贴 otpauth 文本（每行一个，与「导出到剪贴板」的文本格式一致）。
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
        findViewById<View>(R.id.import_button).setOnClickListener {
            ImportFlow.importText(this, inputEdit.text.toString())
        }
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
