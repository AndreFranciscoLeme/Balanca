package com.leme.balanca

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.util.AttributeSet
import android.view.View
import kotlin.math.max
import kotlin.math.min

class WeightChartView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private var entries: List<WeightEntry> = emptyList()
    private var goalKg: Double = 80.0
    private var lightTheme: Boolean = false

    fun setTheme(light: Boolean) {
        lightTheme = light
        gridPaint.color = if (light) Color.parseColor("#E6E8EE") else Color.parseColor("#1E3A46")
        textPaint.color = if (light) Color.parseColor("#64748B") else Color.parseColor("#8FA8B2")
        val accent = if (light) Color.parseColor("#D4A037") else Color.parseColor("#00D1B2")
        linePaint.color = accent
        dotPaint.color = accent
        invalidate()
    }

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00D1B2")
        strokeWidth = 6f
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }

    private val goalPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F59E0B")
        strokeWidth = 3f
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(12f, 10f), 0f)
    }

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E3A46")
        strokeWidth = 2f
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8FA8B2")
        textSize = 28f
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00D1B2")
        style = Paint.Style.FILL
    }

    fun setData(data: List<WeightEntry>, goal: Double) {
        entries = data.sortedBy { it.timestamp }
        goalKg = goal
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (entries.isEmpty()) {
            canvas.drawText("Sem medições neste período", width / 2f - 140f, height / 2f, textPaint)
            return
        }

        val padLeft = 96f
        val padRight = 32f
        val padTop = 36f
        val padBottom = 52f
        val chartW = width - padLeft - padRight
        val chartH = height - padTop - padBottom

        val weights = entries.map { it.weight }
        var minW = min(weights.minOrNull() ?: 70.0, goalKg) - 1.5
        var maxW = max(weights.maxOrNull() ?: 90.0, goalKg) + 1.5
        if (maxW - minW < 2.0) {
            minW -= 1.0
            maxW += 1.0
        }

        fun yFor(w: Double): Float {
            val ratio = (w - minW) / (maxW - minW)
            return (padTop + chartH * (1.0 - ratio)).toFloat()
        }

        // Linhas horizontais de referência
        for (i in 0..3) {
            val v = minW + (maxW - minW) * (i / 3.0)
            val y = yFor(v)
            canvas.drawLine(padLeft, y, width - padRight, y, gridPaint)
            canvas.drawText(String.format("%.1f", v), 12f, y + 9f, textPaint)
        }

        // Linha tracejada da meta
        val goalY = yFor(goalKg)
        canvas.drawLine(padLeft, goalY, width - padRight, goalY, goalPaint)
        textPaint.color = Color.parseColor("#F59E0B")
        canvas.drawText("Meta ${String.format("%.0f", goalKg)}kg", width - padRight - 145f, goalY - 10f, textPaint)
        textPaint.color = Color.parseColor("#8FA8B2")

        val path = Path()
        val fillPath = Path()
        val step = if (entries.size > 1) chartW / (entries.size - 1) else 0f

        entries.forEachIndexed { idx, e ->
            val x = if (entries.size > 1) padLeft + idx * step else padLeft + chartW / 2f
            val y = yFor(e.weight)
            if (idx == 0) {
                path.moveTo(x, y)
                fillPath.moveTo(x, padTop + chartH)
                fillPath.lineTo(x, y)
            } else {
                path.lineTo(x, y)
                fillPath.lineTo(x, y)
            }
        }

        val lastX = if (entries.size > 1) padLeft + (entries.size - 1) * step else padLeft + chartW / 2f
        fillPath.lineTo(lastX, padTop + chartH)
        fillPath.close()

        fillPaint.shader = LinearGradient(
            0f, padTop, 0f, padTop + chartH,
            Color.parseColor(if (lightTheme) "#44D4A037" else "#5500D1B2"),
            Color.parseColor(if (lightTheme) "#00D4A037" else "#0000D1B2"),
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(fillPath, fillPaint)
        canvas.drawPath(path, linePaint)

        // Pontos (mostra todos se forem poucos, senão só início/fim)
        if (entries.size <= 35) {
            entries.forEachIndexed { idx, e ->
                val x = if (entries.size > 1) padLeft + idx * step else padLeft + chartW / 2f
                val y = yFor(e.weight)
                canvas.drawCircle(x, y, 6f, dotPaint)
            }
        } else {
            val first = entries.first()
            val last = entries.last()
            canvas.drawCircle(padLeft, yFor(first.weight), 8f, dotPaint)
            canvas.drawCircle(lastX, yFor(last.weight), 8f, dotPaint)
        }

        // Datas nas extremidades
        canvas.drawText(WeightStore.shortDateFormat.format(entries.first().timestamp), padLeft, height - 12f, textPaint)
        if (entries.size > 1) {
            canvas.drawText(WeightStore.shortDateFormat.format(entries.last().timestamp), width - padRight - 72f, height - 12f, textPaint)
        }
    }
}
