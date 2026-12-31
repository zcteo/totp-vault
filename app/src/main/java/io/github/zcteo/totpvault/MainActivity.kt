package io.github.zcteo.totpvault

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.DragEvent
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.animation.OvershootInterpolator
import android.widget.BaseAdapter
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import android.window.OnBackInvokedDispatcher
import kotlin.math.abs
import java.util.UUID

class MainActivity : Activity() {

    private lateinit var listView: ListView
    private lateinit var contentView: View
    private lateinit var lockView: View
    private lateinit var lockMessageView: TextView
    private lateinit var adapter: EntryAdapter
    private lateinit var fab: View
    private lateinit var fabScrim: View
    private lateinit var fabMenuContainer: View
    private lateinit var fabMenuItems: List<View>

    private var entries: List<TotpEntry> = emptyList()
    private var authPromptShowing = false
    private var loadErrorShown = false
    private var fabMenuOpen = false
    private var dragPosition = -1
    private var sortMode = false
    private var sortDownPosition = -1
    private var sortDownY = 0f
    private var sortTouchSlop = 0
    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refreshCountdowns()
            handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setDecorFitsSystemWindows(false)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.main_root).setOnApplyWindowInsetsListener { view, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        contentView = findViewById(R.id.content_container)
        lockView = findViewById(R.id.lock_view)
        lockMessageView = findViewById(R.id.lock_message)
        listView = findViewById(R.id.entry_list)
        adapter = EntryAdapter()
        listView.adapter = adapter
        listView.emptyView = findViewById(R.id.empty_view)
        sortTouchSlop = ViewConfiguration.get(this).scaledTouchSlop
        listView.setOnTouchListener { _, event -> handleSortTouch(event) }
        listView.setOnDragListener { _, event -> handleEntryDrag(event) }
        findViewById<View>(R.id.sort_button).setOnClickListener { toggleSortMode() }
        findViewById<View>(R.id.sort_done_button).setOnClickListener { toggleSortMode() }
        fab = findViewById(R.id.fab)
        fabScrim = findViewById(R.id.fab_menu_scrim)
        fabMenuContainer = findViewById(R.id.fab_menu_container)
        fabMenuItems = listOf(
            findViewById(R.id.fab_menu_scan),
            findViewById(R.id.fab_menu_image),
            findViewById(R.id.fab_menu_clipboard),
            findViewById(R.id.fab_menu_manual)
        )
        for (item in fabMenuItems) {
            item.visibility = View.GONE
            item.alpha = 0f
            item.scaleX = 0.4f
            item.scaleY = 0.4f
        }
        fabScrim.setOnClickListener { closeFabMenu() }
        fab.setOnClickListener { toggleFabMenu() }
        findViewById<View>(R.id.fab_menu_scan).setOnClickListener {
            closeFabMenu()
            startActivity(Intent(this, ScanActivity::class.java))
        }
        findViewById<View>(R.id.fab_menu_image).setOnClickListener {
            closeFabMenu()
            pickImageForScan()
        }
        findViewById<View>(R.id.fab_menu_clipboard).setOnClickListener {
            closeFabMenu()
            importClipboard()
        }
        findViewById<View>(R.id.fab_menu_manual).setOnClickListener {
            closeFabMenu()
            startActivity(Intent(this, EntryEditActivity::class.java))
        }
        findViewById<View>(R.id.settings_button).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<View>(R.id.lock_retry_button).setOnClickListener { requestAuth() }
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT
            ) {
                if (sortMode) toggleSortMode() else if (fabMenuOpen) closeFabMenu() else finish()
            }
        }
        reloadEntries()
    }

    override fun onResume() {
        super.onResume()
        reloadEntries()
        ensureAuthIfNeeded()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        closeFabMenu()
        super.onPause()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (sortMode) {
            toggleSortMode()
        } else if (fabMenuOpen) {
            closeFabMenu()
        } else {
            super.onBackPressed()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_IMAGE) {
            if (resultCode == RESULT_OK) data?.data?.let { importImageEntry(it) }
            return
        }
        AuthGate.onActivityResult(requestCode, resultCode)
    }

    private fun reloadEntries() {
        entries = try {
            VaultStore.entries(this)
        } catch (e: Exception) {
            if (!loadErrorShown) {
                loadErrorShown = true
                toast(getString(R.string.vault_load_failed, e.message ?: e.javaClass.simpleName))
            }
            emptyList()
        }
        adapter.notifyDataSetChanged()
    }

    /** 开启“打开应用时验证身份”后：冷启动或退到后台超过 60 秒再回来时需要先验证。 */
    private fun ensureAuthIfNeeded() {
        if (!Prefs.requireAuthOnOpen(this) || !AuthGate.requiresAuth()) {
            showContent()
            return
        }
        showLock(getString(R.string.lock_hint))
        requestAuth()
    }

    private fun requestAuth() {
        if (authPromptShowing) return
        authPromptShowing = true
        AuthGate.authenticate(
            activity = this,
            title = getString(R.string.auth_title),
            subtitle = getString(R.string.auth_subtitle_open),
            onSuccess = {
                authPromptShowing = false
                showContent()
            },
            onCancel = { message ->
                authPromptShowing = false
                showLock(message)
            }
        )
    }

    private fun showContent() {
        lockView.visibility = View.GONE
        contentView.visibility = View.VISIBLE
        handler.removeCallbacks(ticker)
        handler.post(ticker)
    }

    private fun showLock(message: String?) {
        handler.removeCallbacks(ticker)
        closeFabMenu()
        contentView.visibility = View.GONE
        lockView.visibility = View.VISIBLE
        lockMessageView.text = message ?: getString(R.string.lock_hint)
    }

    // ---- 展开式 FAB 菜单（参考 Aegis 的 FabMenuHelper）----

    private fun toggleFabMenu() {
        if (fabMenuOpen) closeFabMenu() else openFabMenu()
    }

    private fun openFabMenu() {
        if (fabMenuOpen) return
        fabMenuOpen = true
        fabScrim.animate().cancel()
        fabScrim.visibility = View.VISIBLE
        fabScrim.alpha = 0f
        fabScrim.animate().alpha(0.5f).setDuration(ANIMATION_DURATION).start()
        fabMenuContainer.visibility = View.VISIBLE
        var delay = 0L
        for (i in fabMenuItems.indices.reversed()) {
            animateItemIn(fabMenuItems[i], delay)
            delay += ANIMATION_ACTION_DELAY
        }
        fab.animate().cancel()
        fab.animate().rotation(45f).setDuration(150L).start()
    }

    private fun closeFabMenu() {
        if (!fabMenuOpen) return
        fabMenuOpen = false
        fabScrim.animate().cancel()
        fabScrim.animate().alpha(0f).setDuration(ANIMATION_DURATION)
            .withEndAction { if (!fabMenuOpen) fabScrim.visibility = View.GONE }
            .start()
        var delay = 0L
        for (item in fabMenuItems) {
            item.animate().cancel()
            item.animate().alpha(0f).scaleX(0f).scaleY(0f).setDuration(ANIMATION_DURATION)
                .setStartDelay(delay)
                .withEndAction { if (!fabMenuOpen) item.visibility = View.GONE }
                .start()
            delay += ANIMATION_ACTION_DELAY
        }
        fab.animate().cancel()
        fab.animate().rotation(0f).setDuration(150L).start()
        fab.postDelayed({
            if (!fabMenuOpen) fabMenuContainer.visibility = View.GONE
        }, ANIMATION_DURATION + 120L)
    }

    private fun animateItemIn(item: View, delay: Long) {
        item.animate().cancel()
        item.visibility = View.VISIBLE
        item.alpha = 0f
        item.scaleX = 0.4f
        item.scaleY = 0.4f
        item.animate()
            .alpha(1f).scaleX(1f).scaleY(1f)
            .setDuration(ANIMATION_DURATION)
            .setStartDelay(delay)
            .setInterpolator(OvershootInterpolator(1.2f))
            .start()
    }

    // ---- 从图片识别二维码 ----

    private fun pickImageForScan() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "image/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        try {
            startActivityForResult(intent, REQ_PICK_IMAGE)
        } catch (_: Exception) {
            toast(getString(R.string.image_decode_failed))
        }
    }

    private fun importImageEntry(uri: Uri) {
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                toast(getString(R.string.image_decode_failed))
                return
            }
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= 1200 && bounds.outHeight / (sample * 2) >= 1200) {
                sample *= 2
            }
            val options = BitmapFactory.Options().apply { inSampleSize = sample }
            val bitmap = contentResolver.openInputStream(uri)
                ?.use { BitmapFactory.decodeStream(it, null, options) }
            if (bitmap == null) {
                toast(getString(R.string.image_decode_failed))
                return
            }
            val text = QrCodec.decodeBitmap(bitmap)
            bitmap.recycle()
            if (text == null) {
                toast(getString(R.string.image_decode_failed))
                return
            }
            if (!text.startsWith("otpauth://", ignoreCase = true)) {
                toast(getString(R.string.not_totp_qr))
                return
            }
            val parsed = try {
                OtpauthUri.parse(text)
            } catch (e: Exception) {
                toast(getString(R.string.unsupported_qr, e.message.orEmpty()))
                return
            }
            val entry = TotpEntry(
                id = UUID.randomUUID().toString(),
                issuer = parsed.issuer,
                account = parsed.account,
                secret = parsed.secret,
                algorithm = parsed.algorithm,
                digits = parsed.digits,
                period = parsed.period
            )
            if (VaultStore.add(this, entry)) {
                reloadEntries()
                toast(getString(R.string.entry_added, entry.displayName))
            } else {
                toast(getString(R.string.duplicate_entry))
            }
        } catch (_: Exception) {
            toast(getString(R.string.image_decode_failed))
        }
    }


    // ---- 剪贴板导入 ----

    private fun importClipboard() {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val clip = clipboard?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        } else {
            ""
        }
        if (text.isEmpty()) {
            toast(getString(R.string.clipboard_empty))
            return
        }
        if (!text.startsWith("otpauth://", ignoreCase = true)) {
            toast(getString(R.string.clipboard_not_otp))
            return
        }
        try {
            OtpauthUri.parse(text)
        } catch (e: Exception) {
            toast(getString(R.string.clipboard_parse_failed, e.message.orEmpty()))
            return
        }
        startActivity(
            Intent(this, EntryEditActivity::class.java)
                .putExtra(EntryEditActivity.EXTRA_PREFILL_URI, text)
        )
    }

    private fun refreshCountdowns() {
        if (contentView.visibility != View.VISIBLE || entries.isEmpty()) return
        val now = TotpGenerator.nowSeconds()
        val first = listView.firstVisiblePosition
        for (i in 0 until listView.childCount) {
            val position = first + i
            if (position >= entries.size) break
            val child = listView.getChildAt(i) ?: continue
            bindCode(child, entries[position], now)
        }
    }

    private fun bindEntryView(view: View, position: Int) {
        if (position !in entries.indices) return
        // 拖动排序时，被拖走的位置显示空白占位卡片（只在状态变化时切换背景，避免频繁重绑卡顿）
        val card = view.findViewById<View>(R.id.entry_card)
        val content = view.findViewById<View>(R.id.entry_content)
        val chevron = view.findViewById<View>(R.id.entry_chevron)
        val placeholder = sortMode && dragPosition >= 0 && position == dragPosition
        if (placeholder != (view.tag == TAG_PLACEHOLDER)) {
            if (placeholder) {
                card.setBackgroundResource(R.drawable.bg_card_placeholder)
                content.visibility = View.INVISIBLE
                chevron.visibility = View.INVISIBLE
                view.tag = TAG_PLACEHOLDER
            } else {
                card.setBackgroundResource(R.drawable.bg_card_clickable)
                content.visibility = View.VISIBLE
                chevron.visibility = View.VISIBLE
                view.tag = null
            }
        }
        if (placeholder) {
            // 先清监听再关 clickable（setOnClickListener(null) 在不可点击时会重新打开 CLICKABLE）
            card.setOnClickListener(null)
            card.isClickable = false
            return
        }
        val entry = entries[position]
        val issuerView = view.findViewById<TextView>(R.id.entry_issuer)
        val accountView = view.findViewById<TextView>(R.id.entry_account)
        if (entry.issuer.isNotEmpty()) {
            issuerView.text = entry.issuer
            accountView.text = entry.account
            accountView.visibility = if (entry.account.isEmpty()) View.GONE else View.VISIBLE
        } else {
            issuerView.text = entry.account.ifEmpty { getString(R.string.unnamed_entry) }
            accountView.visibility = View.GONE
        }
        bindCode(view, entry, TotpGenerator.nowSeconds())
        val codeView = view.findViewById<TextView>(R.id.entry_code)
        if (sortMode) {
            // 排序模式由列表的触摸监听统一处理拖动，卡片/验证码不能消费 DOWN 事件；
            // 必须先清监听再关 clickable（setOnClickListener(null) 在不可点击时会重新打开 CLICKABLE）
            card.setOnClickListener(null)
            codeView.setOnClickListener(null)
            card.isClickable = false
            codeView.isClickable = false
        } else {
            card.isClickable = true
            codeView.isClickable = true
            card.setOnClickListener { openEntry(entry) }
            codeView.setOnClickListener { copyCode(entry) }
        }
    }

    private fun bindCode(view: View, entry: TotpEntry, now: Long) {
        val codeView = view.findViewById<TextView>(R.id.entry_code)
        val ring = view.findViewById<CountdownRingView>(R.id.entry_ring)
        // 6 位 / 8 位分别固定验证码宽度，圆环横向偏移固定且不随字体变化
        val targetWidth = dp(if (entry.digits >= 8) 170 else 130)
        if (codeView.layoutParams.width != targetWidth) {
            codeView.layoutParams = codeView.layoutParams.apply { width = targetWidth }
        }


        codeView.text = try {
            TotpGenerator.formatForDisplay(TotpGenerator.code(entry, now))
        } catch (_: Exception) {
            "------"
        }
        ring.update(TotpGenerator.remainingSeconds(entry, now), entry.period)
    }

    private fun startEntryDrag(view: View, position: Int) {
        if (position !in entries.indices) return
        dragPosition = position
        listView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        view.startDragAndDrop(null, View.DragShadowBuilder(view), position, 0)
        // 拖影生成后再把原位替换成占位卡片，避免拖影变成空白
        view.post {
            if (sortMode && dragPosition >= 0) {
                val child = listView.getChildAt(dragPosition - listView.firstVisiblePosition)
                if (child != null) bindEntryView(child, dragPosition)
            }
        }
    }

    private fun toggleSortMode() {
        sortMode = !sortMode
        sortDownPosition = -1
        if (sortMode && fabMenuOpen) closeFabMenu()
        findViewById<View>(R.id.sort_banner).visibility = if (sortMode) View.VISIBLE else View.GONE
        if (!sortMode) {
            saveEntryOrder()
            toast(getString(R.string.sort_saved))
        }
        adapter.notifyDataSetChanged()
    }

    /** 排序模式下：按下后移动超过 touchSlop 即开始拖动（不需要长按），并消费触摸避免点击/滚动冲突。 */
    private fun handleSortTouch(event: MotionEvent): Boolean {
        if (!sortMode) return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                sortDownPosition = listView.pointToPosition(event.x.toInt(), event.y.toInt())
                sortDownY = event.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragPosition < 0 && sortDownPosition in entries.indices &&
                    abs(event.y - sortDownY) > sortTouchSlop
                ) {
                    val child = listView.getChildAt(sortDownPosition - listView.firstVisiblePosition)
                    if (child != null) startEntryDrag(child, sortDownPosition) else sortDownPosition = -1
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                sortDownPosition = -1
            }
        }
        return true
    }

    private fun handleEntryDrag(event: DragEvent): Boolean {
        if (dragPosition < 0) return false
        when (event.action) {
            DragEvent.ACTION_DRAG_STARTED -> return true
            DragEvent.ACTION_DRAG_LOCATION -> {
                val y = event.y
                val edge = dp(56)
                if (y < edge) {
                    listView.scrollListBy(-dp(16))
                } else if (y > listView.height - edge) {
                    listView.scrollListBy(dp(16))
                }
                // 手指越过目标条目中线才交换，避免停在两行中间时来回抖动
                var moved = true
                while (moved) {
                    moved = false
                    val first = listView.firstVisiblePosition
                    for (i in 0 until listView.childCount) {
                        val child = listView.getChildAt(i) ?: continue
                        val pos = first + i
                        if (pos >= entries.size || pos == dragPosition) continue
                        val top = child.top
                        val height = (child.bottom - top).toFloat()
                        val threshold = height * DRAG_SWAP_RATIO
                        // 放宽后的迟滞：向下拖越过目标条目 30% 处即可交换，向上拖越过 70% 处即可交换
                        if (pos > dragPosition && y >= top + threshold) {
                            moveEntry(dragPosition, pos)
                            moved = true
                            break
                        }
                        if (pos < dragPosition && y <= child.bottom - threshold) {
                            moveEntry(dragPosition, pos)
                            moved = true
                            break
                        }
                    }
                }
                return true
            }
            DragEvent.ACTION_DRAG_ENTERED, DragEvent.ACTION_DRAG_EXITED -> return true
            DragEvent.ACTION_DROP -> {
                // 松手瞬间就恢复占位卡片（不等 ACTION_DRAG_ENDED 延迟）
                finishEntryDrag()
                return true
            }
            DragEvent.ACTION_DRAG_ENDED -> {
                finishEntryDrag()
                return true
            }
        }
        return false
    }

    /** 拖动结束：立即去掉占位卡片并保存顺序。 */
    private fun finishEntryDrag() {
        if (dragPosition < 0) return
        dragPosition = -1
        val first = listView.firstVisiblePosition
        for (i in 0 until listView.childCount) {
            val child = listView.getChildAt(i) ?: continue
            bindEntryView(child, first + i)
        }
        saveEntryOrder()
    }

    private fun moveEntry(from: Int, to: Int) {
        if (from !in entries.indices || to !in entries.indices || from == to) return
        val list = entries.toMutableList()
        val item = list.removeAt(from)
        list.add(to, item)
        entries = list
        dragPosition = to

        // 交换动画：两个位置都可见时重绑内容，并从对方旧位置滑回本位
        val first = listView.firstVisiblePosition
        val fromChild = listView.getChildAt(from - first)
        val toChild = listView.getChildAt(to - first)
        if (fromChild != null && toChild != null) {
            val fromTop = fromChild.top
            val toTop = toChild.top
            bindEntryView(fromChild, from)
            bindEntryView(toChild, to)
            fromChild.animate().cancel()
            toChild.animate().cancel()
            fromChild.translationY = (toTop - fromTop).toFloat()
            fromChild.animate().translationY(0f).setDuration(MOVE_ANIM_MS).start()
            toChild.translationY = (fromTop - toTop).toFloat()
            toChild.animate().translationY(0f).setDuration(MOVE_ANIM_MS).start()
        } else {
            adapter.notifyDataSetChanged()
        }
    }

    private fun saveEntryOrder() {
        val snapshot = entries
        // 加密 + 写盘（含 fsync）放到后台线程，避免松手瞬间主线程卡顿
        Thread {
            try {
                VaultStore.reorder(this, snapshot)
            } catch (e: Exception) {
                runOnUiThread { toast(getString(R.string.save_failed, e.message ?: e.javaClass.simpleName)) }
            }
        }.start()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun openEntry(entry: TotpEntry) {
        startActivity(
            Intent(this, EntryEditActivity::class.java)
                .putExtra(EntryEditActivity.EXTRA_ENTRY_ID, entry.id)
        )
    }

    private fun copyCode(entry: TotpEntry) {
        val code = try {
            TotpGenerator.code(entry, TotpGenerator.nowSeconds())
        } catch (_: Exception) {
            return
        }
        val clipboard = getSystemService(ClipboardManager::class.java) ?: return
        clipboard.setPrimaryClip(ClipData.newPlainText("TOTP", code))
        toast(getString(R.string.code_copied))
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private inner class EntryAdapter : BaseAdapter() {
        override fun getCount(): Int = entries.size
        override fun getItem(position: Int): Any = entries[position]
        override fun getItemId(position: Int): Long = position.toLong()

        override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
            val view = convertView ?: layoutInflater.inflate(R.layout.item_entry, parent, false)
            bindEntryView(view, position)
            return view
        }
    }

    companion object {
        private const val TICK_MS = 250L
        private const val ANIMATION_DURATION = 300L
        private const val ANIMATION_ACTION_DELAY = 50L
        private const val REQ_PICK_IMAGE = 301
        private const val MOVE_ANIM_MS = 160L
        private const val TAG_PLACEHOLDER = "placeholder"
        private const val DRAG_SWAP_RATIO = 0.3f
    }
}


















