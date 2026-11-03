package com.omniplayer.magnet

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** White verified-piece marks drawn over the player's single seek bar. */
class CacheCoverageView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private var ranges: List<CacheRange> = emptyList()
    private var fileSize: Long = 0

    fun submit(verifiedRanges: List<CacheRange>, totalBytes: Long, description: String) {
        ranges = verifiedRanges
        fileSize = totalBytes
        contentDescription = description
        visibility = if (ranges.isEmpty()) INVISIBLE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        if (fileSize <= 0 || width <= 0f) return
        val center = height / 2f
        val thickness = resources.displayMetrics.density * 2f
        ranges.forEach { range ->
            val left = (width * range.start.toDouble() / fileSize).toFloat().coerceIn(0f, width)
            val right = (width * range.endExclusive.toDouble() / fileSize).toFloat().coerceIn(left, width)
            if (right > left) canvas.drawRect(left, center - thickness / 2f, right, center + thickness / 2f, rangePaint)
        }
    }
}
