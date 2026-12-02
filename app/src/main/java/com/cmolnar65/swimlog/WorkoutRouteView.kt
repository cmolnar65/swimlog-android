package com.cmolnar65.swimlog

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.cos

internal class WorkoutRouteView(
    context: Context,
    private val segments: List<List<Point>>,
) : View(context) {
    data class Point(val latitude: Double, val longitude: Double)

    private val density = resources.displayMetrics.density
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF0074C8.toInt()
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3 * density
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val track = Path()
    private val points = segments.flatten()
    private val first = points.first()
    private val last = points.last()
    private val longitudeScale = cos(Math.toRadians(points.map { it.latitude }.average())).coerceAtLeast(0.01)
    private fun east(point: Point) =
        ((point.longitude - first.longitude + 540.0) % 360.0 - 180.0) * longitudeScale

    init {
        setBackgroundColor(0xFFF0F6FA.toInt())
        contentDescription = "Saved GPS track. The green dot marks the start and the dark dot marks the finish."
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val minX = points.minOf(::east)
        val maxX = points.maxOf(::east)
        val minY = points.minOf { it.latitude }
        val maxY = points.maxOf { it.latitude }
        val inset = 16 * density
        val scale = minOf(
            (width - inset * 2).coerceAtLeast(1f) / (maxX - minX).coerceAtLeast(0.000001),
            (height - inset * 2).coerceAtLeast(1f) / (maxY - minY).coerceAtLeast(0.000001),
        )
        fun x(point: Point) = (width / 2 + (east(point) - (minX + maxX) / 2) * scale).toFloat()
        fun y(point: Point) = (height / 2 - (point.latitude - (minY + maxY) / 2) * scale).toFloat()
        track.reset()
        for (segment in segments) {
            segment.forEachIndexed { index, point ->
                if (index == 0) track.moveTo(x(point), y(point)) else track.lineTo(x(point), y(point))
            }
        }
        canvas.drawPath(track, trackPaint)
        dotPaint.color = 0xFF247546.toInt()
        canvas.drawCircle(x(first), y(first), 6 * density, dotPaint)
        dotPaint.color = 0xFF123451.toInt()
        canvas.drawCircle(x(last), y(last), 4 * density, dotPaint)
    }
}
