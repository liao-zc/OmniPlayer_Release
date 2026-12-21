package com.omniplayer.core.media

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.util.AttributeSet
import android.view.View

/** Draws cached byte ranges over a player's seek bar. */
class CachedContentTimelineView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {
    private val rangePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private var ranges: List<Pair<Long, Long>> = emptyList()
    private var contentLength = 0L

    fun submit(coverage: List<Pair<Long, Long>>, totalBytes: Long, description: String) {
        ranges = coverage
        contentLength = totalBytes
        contentDescription = description
        visibility = if (coverage.isEmpty() || totalBytes <= 0L) INVISIBLE else VISIBLE
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val width = width.toFloat()
        if (contentLength <= 0L || width <= 0f) return
        val center = height / 2f
        val thickness = resources.displayMetrics.density * 4f
        ranges.forEach { (start, endExclusive) ->
            val left = (width * start.coerceAtLeast(0L).toDouble() / contentLength).toFloat().coerceIn(0f, width)
            val right = (width * endExclusive.coerceAtLeast(start).toDouble() / contentLength).toFloat().coerceIn(left, width)
            if (right > left) canvas.drawRect(left, center - thickness / 2f, right, center + thickness / 2f, rangePaint)
        }
    }
}
