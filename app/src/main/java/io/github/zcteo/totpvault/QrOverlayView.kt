package io.github.zcteo.totpvault

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** 多码选择遮罩：画面变暗，在每个二维码中心显示可点击的圆形箭头，顶部「取消」，底部提示。 */
class QrOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    data class Target(val text: String, val x: Float, val y: Float)

    var onSelect: ((String) -> Unit)? = null
    var onCancel: (() -> Unit)? = null

    private var targets: List<Target> = emptyList()
    private val density = resources.displayMetrics.density
    private val buttonRadius = 16f * density
    private val cancelText = context.getString(R.string.action_cancel)
    private val hintText = context.getString(R.string.scan_multi_qr_hint)

    private val buttonPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = context.getColor(R.color.primary)
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 2.6f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val cancelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 20f * density
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 16f * density
        textAlign = Paint.Align.CENTER
    }
    private val arrowPath = Path()
    private val cancelRect = RectF()

    fun setTargets(targets: List<Target>) {
        this.targets = targets
        visibility = if (targets.isEmpty()) GONE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (targets.isEmpty()) return
        canvas.drawColor(0x99000000.toInt())
        for (t in targets) drawTarget(canvas, t.x, t.y)
        drawTexts(canvas)
    }

    private fun drawTarget(canvas: Canvas, x: Float, y: Float) {
        canvas.drawCircle(x, y, buttonRadius, buttonPaint)
        canvas.drawCircle(x, y, buttonRadius, ringPaint)
        val a = buttonRadius * 0.45f
        arrowPath.reset()
        arrowPath.moveTo(x - a, y)
        arrowPath.lineTo(x + a * 0.95f, y)
        arrowPath.moveTo(x + a * 0.3f, y - a * 0.55f)
        arrowPath.lineTo(x + a * 0.95f, y)
        arrowPath.lineTo(x + a * 0.3f, y + a * 0.55f)
        canvas.drawPath(arrowPath, arrowPaint)
    }

    private fun drawTexts(canvas: Canvas) {
        val pad = 20f * density
        val top = 16f * density
        val fm = cancelPaint.fontMetrics
        val baseline = top - fm.ascent
        canvas.drawText(cancelText, pad, baseline, cancelPaint)
        cancelRect.set(
            pad - 16f * density,
            top - 8f * density,
            pad + cancelPaint.measureText(cancelText) + 16f * density,
            baseline + fm.descent + 8f * density
        )
        canvas.drawText(hintText, width / 2f, height - 56f * density, hintPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (cancelRect.contains(event.x, event.y)) {
                onCancel?.invoke()
                return true
            }
            val hitRadius = buttonRadius * 1.6f
            val hit = targets.firstOrNull { t ->
                val dx = event.x - t.x
                val dy = event.y - t.y
                dx * dx + dy * dy <= hitRadius * hitRadius
            }
            if (hit != null) onSelect?.invoke(hit.text) else onCancel?.invoke()
            return true
        }
        return true
    }
}
