package io.github.zcteo.totpvault

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast

/**
 * 导出标准 TOTP 二维码：
 * - MODE_SINGLE：单个条目（进入前已验证）；
 * - MODE_ALL：全部导出，从第一个条目开始，用户扫码后点击“下一个”直到“完成”；进入页面时自动把全部条目的 otpauth 文本（每行一个）复制到剪贴板。
 * 二维码下方有「复制文本」按钮，复制当前条目的 otpauth URI 文本。
 */
class ExportQrActivity : Activity() {

    private lateinit var qrImage: ImageView
    private lateinit var titleView: TextView
    private lateinit var nameView: TextView
    private lateinit var progressView: TextView
    private lateinit var hintView: TextView
    private lateinit var nextButton: TextView
    private lateinit var copyButton: TextView

    private var modeAll = false
    private var items: List<TotpEntry> = emptyList()
    private var index = 0
    private var bright = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_export_qr)
        findViewById<View>(R.id.export_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        qrImage = findViewById(R.id.qr_image)
        titleView = findViewById(R.id.page_title)
        nameView = findViewById(R.id.export_name)
        progressView = findViewById(R.id.export_progress)
        hintView = findViewById(R.id.export_hint)
        nextButton = findViewById(R.id.next_button)
        copyButton = findViewById(R.id.copy_button)

        findViewById<View>(R.id.back_button).setOnClickListener { finish() }
        nextButton.setOnClickListener {
            if (modeAll && index < items.size - 1) {
                index++
                showCurrent()
            } else {
                finish()
            }
        }

        copyButton.setOnClickListener { copyCurrentText() }
        findViewById<View>(R.id.qr_card).setOnClickListener { toggleBrightness() }

        modeAll = intent.getStringExtra(EXTRA_MODE) == MODE_ALL
        index = savedInstanceState?.getInt(KEY_INDEX, 0) ?: 0
        bright = savedInstanceState?.getBoolean(KEY_BRIGHT, false) ?: false
        titleView.setText(if (modeAll) R.string.title_export_all else R.string.title_export_qr)
        hintView.setText(if (modeAll) R.string.export_all_hint else R.string.export_hint)
        loadItems()
        if (items.isEmpty()) {
            toast(getString(R.string.no_entries))
            finish()
            return
        }
        index = index.coerceIn(0, items.size - 1)
        showCurrent()
        applyBrightness()
        // 进入全部导出页即把全部条目的 otpauth 文本（每行一个）复制到剪贴板；旋转屏幕恢复时不重复复制
        if (modeAll && savedInstanceState == null) copyAllText()
    }

    override fun onResume() {
        super.onResume()
        // 退到后台超过宽限期再回来时结束导出会话（回到主页重新验证）
        window.decorView.post {
            if (!isFinishing && !isDestroyed && !AuthGate.isVerified()) finish()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt(KEY_INDEX, index)
        outState.putBoolean(KEY_BRIGHT, bright)
        super.onSaveInstanceState(outState)
    }

    private fun loadItems() {
        items = try {
            if (modeAll) {
                VaultStore.entries(this)
            } else {
                listOfNotNull(VaultStore.find(this, intent.getStringExtra(EXTRA_ENTRY_ID)))
            }
        } catch (e: Exception) {
            toast(getString(R.string.vault_load_failed, e.message ?: e.javaClass.simpleName))
            emptyList()
        }
    }

    private fun showCurrent() {
        val entry = items[index]
        val widthPx = resources.displayMetrics.widthPixels
        val sizePx = minOf(widthPx - dp(96), dp(400))
        qrImage.setImageBitmap(QrCodec.encode(OtpauthUri.build(entry), sizePx))
        nameView.text = entry.displayName
        progressView.visibility = if (modeAll) View.VISIBLE else View.GONE
        progressView.text = getString(R.string.export_progress, index + 1, items.size)
        nextButton.text = when {
            !modeAll -> getString(R.string.action_close)
            index < items.size - 1 -> getString(R.string.action_next)
            else -> getString(R.string.action_done)
        }
    }

    /** 复制当前条目的 otpauth 文本（与二维码内容一致）。 */
    private fun copyCurrentText() {
        if (index !in items.indices) return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("otpauth", OtpauthUri.build(items[index])))
        toast(getString(R.string.text_copied))
    }

    /** 复制全部条目的 otpauth 文本，每行一个（进入全部导出页时自动调用）。 */
    private fun copyAllText() {
        if (items.isEmpty()) return
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("otpauth", OtpauthUri.buildLines(items)))
        toast(getString(R.string.all_text_copied, items.size))
    }

    /** 点击二维码切换最高亮度，再次点击还原为系统亮度。 */
    private fun toggleBrightness() {
        bright = !bright
        applyBrightness()
    }

    private fun applyBrightness() {
        val attrs = window.attributes
        attrs.screenBrightness = if (bright) {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_FULL
        } else {
            WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        }
        window.attributes = attrs
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_ENTRY_ID = "entry_id"
        const val MODE_SINGLE = "single"
        const val MODE_ALL = "all"
        private const val KEY_INDEX = "index"
        private const val KEY_BRIGHT = "bright"
    }
}




