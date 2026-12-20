package com.example.xiangqi.games.other

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.Typeface

/** 翻棋界面自绘素材：橙金木纹圆子、红方/黑方字色、选中四角红框。 */
object BanqiArt {
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceTypeface: Typeface = Typeface.create("serif", Typeface.BOLD)

    fun drawPiece(canvas: Canvas, cx: Float, cy: Float, r: Float, code: Int, hidden: Boolean) {
        // 底部投影
        fillPaint.style = Paint.Style.FILL
        fillPaint.shader = null
        fillPaint.color = 0x55351F0B
        canvas.drawCircle(cx, cy + r * 0.075f, r * 1.01f, fillPaint)

        val isRed = !hidden && BanqiRules.side(code) == 1
        val colors = when {
            isRed -> intArrayOf(0xFFFFE9BD.toInt(), 0xFFF2B873.toInt(), 0xFFC46B3B.toInt())
            else -> intArrayOf(0xFFFFE293.toInt(), 0xFFE9AB44.toInt(), 0xFFB8721B.toInt())
        }
        val shader = RadialGradient(
            cx - r * 0.34f, cy - r * 0.40f, r * 1.72f,
            colors, floatArrayOf(0f, 0.56f, 1f), Shader.TileMode.CLAMP
        )
        fillPaint.shader = shader
        canvas.drawCircle(cx, cy, r * 0.94f, fillPaint)
        fillPaint.shader = null

        // 外圈深色边
        strokePaint.style = Paint.Style.STROKE
        strokePaint.shader = null
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeWidth = r * 0.11f
        strokePaint.color = when {
            isRed -> 0xFF9E3C26.toInt()
            else -> 0xFF7B4B14.toInt()
        }
        canvas.drawCircle(cx, cy, r * 0.90f, strokePaint)

        // 内圈高光/凹槽
        strokePaint.strokeWidth = r * 0.055f
        strokePaint.color = if (isRed) 0xCCFFE7CE.toInt() else 0xCCFFE7A6.toInt()
        canvas.drawCircle(cx, cy, r * 0.72f, strokePaint)

        // 左上角弧形高光
        strokePaint.strokeWidth = r * 0.035f
        strokePaint.color = 0x55FFF9E6
        canvas.drawArc(cx - r * 0.84f, cy - r * 0.84f, cx + r * 0.84f, cy + r * 0.84f, 196f, 76f, false, strokePaint)

        if (!hidden) {
            val ch = BanqiRules.pieceName(code)
            if (ch.isNotEmpty()) {
                textPaint.shader = null
                textPaint.style = Paint.Style.FILL
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.typeface = pieceTypeface
                textPaint.textSize = r * 1.24f
                textPaint.color = if (isRed) 0xFFAA2218.toInt() else 0xFF22150A.toInt()
                val fm = textPaint.fontMetrics
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText(ch, cx, baseline, textPaint)
            }
        }
    }

    /** 在格子四角画红色直角框（参考截图的选中样式）。 */
    fun drawCornerBrackets(
        canvas: Canvas,
        left: Float, top: Float, right: Float, bottom: Float,
        color: Int, stroke: Float, cornerLen: Float
    ) {
        strokePaint.style = Paint.Style.STROKE
        strokePaint.shader = null
        strokePaint.strokeCap = Paint.Cap.SQUARE
        strokePaint.strokeWidth = stroke
        strokePaint.color = color
        // 左上
        canvas.drawLine(left, top, left + cornerLen, top, strokePaint)
        canvas.drawLine(left, top, left, top + cornerLen, strokePaint)
        // 右上
        canvas.drawLine(right, top, right - cornerLen, top, strokePaint)
        canvas.drawLine(right, top, right, top + cornerLen, strokePaint)
        // 左下
        canvas.drawLine(left, bottom, left + cornerLen, bottom, strokePaint)
        canvas.drawLine(left, bottom, left, bottom - cornerLen, strokePaint)
        // 右下
        canvas.drawLine(right, bottom, right - cornerLen, bottom, strokePaint)
        canvas.drawLine(right, bottom, right, bottom - cornerLen, strokePaint)
    }

    fun drawRoundedFrame(
        canvas: Canvas,
        left: Float, top: Float, right: Float, bottom: Float,
        color: Int, stroke: Float, radius: Float
    ) {
        strokePaint.style = Paint.Style.STROKE
        strokePaint.shader = null
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.strokeWidth = stroke
        strokePaint.color = color
        canvas.drawRoundRect(left, top, right, bottom, radius, radius, strokePaint)
    }

    fun drawFillRect(canvas: Canvas, left: Float, top: Float, right: Float, bottom: Float, color: Int) {
        fillPaint.style = Paint.Style.FILL
        fillPaint.shader = null
        fillPaint.color = color
        canvas.drawRect(left, top, right, bottom, fillPaint)
    }
}