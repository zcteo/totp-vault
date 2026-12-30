package io.github.zcteo.totpvault

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View

/** 条目右侧的环形倒计时：细环 + 中间显示剩余秒数。 */
class CountdownRingView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        color = context.getColor(R.color.primary)
    }
    private val rect = RectF()
    private val trackColor = context.getColor(R.color.ring_track)
    private val primaryColor = context.getColor(R.color.primary)
    private val warningColor = context.getColor(R.color.failure)
    private var fraction = 1f
    private var remainingText = ""

    fun update(remainingSeconds: Int, period: Int) {
        val safePeriod = period.coerceAtLeast(1)
        val newFraction = (remainingSeconds.toFloat() / safePeriod).coerceIn(0f, 1f)
        val newText = remainingSeconds.toString()
        if (newFraction == fraction && newText == remainingText) return
        fraction = newFraction
        remainingText = newText
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        val size = minOf(w, h).toFloat()
        val stroke = size * 0.09f
        ringPaint.strokeWidth = stroke
        val inset = stroke / 2f
        rect.set(inset, inset, w - inset, h - inset)
        textPaint.textSize = size * 0.42f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        ringPaint.color = trackColor
        canvas.drawArc(rect, 0f, 360f, false, ringPaint)
        val color = if (fraction <= 0.2f) warningColor else primaryColor
        ringPaint.color = color
        // 顺时针收：弧的起点从 12 点顺时针前进，终点固定在 12 点
        val sweep = 360f * fraction
        canvas.drawArc(rect, -90f + (360f - sweep), sweep, false, ringPaint)
        textPaint.color = color
        val baseline = height / 2f - (textPaint.descent() + textPaint.ascent()) / 2f
        canvas.drawText(remainingText, width / 2f, baseline, textPaint)
    }
}
