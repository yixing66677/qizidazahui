package com.example.xiangqi.games.draughts

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/** 跳棋棋盘 View：支持 8×8 与 10×10，深浅格、棋子、王冠标记、选中/可走格/上一步高亮。 */
class DraughtsBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var board: Array<IntArray> = emptyArray()
    var selected: Pair<Int, Int>? = null
    var targets: Set<Pair<Int, Int>> = emptySet()
    var lastMove: DraughtsMove? = null
    var onSquareTap: ((row: Int, col: Int) -> Unit)? = null

    private var cell = 0f
    private var ox = 0f
    private var oy = 0f

    private val lightPaint = Paint().apply { color = Color.parseColor("#F2D9A6") }
    private val darkPaint = Paint().apply { color = Color.parseColor("#8B5A2B") }
    private val selPaint = Paint().apply { color = Color.parseColor("#66FFD54F") }
    private val targetPaint = Paint().apply { color = Color.parseColor("#8034A853") }
    private val lastPaint = Paint().apply { color = Color.parseColor("#66EF5350") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212121") }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAFAFA") }

    /** 西洋跳棋官方为先手深色（红/黑）棋；其余跳棋变种为先手白棋。 */
    var side0IsDark: Boolean = false
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#757575"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val crownPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFD54F"); style = Paint.Style.STROKE; strokeWidth = 3.5f
    }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5D4037"); style = Paint.Style.STROKE; strokeWidth = 1.5f
    }

    private fun setupMetrics() {
        val n = board.size
        if (n == 0) return
        val total = min(width, height).toFloat()
        cell = total / n
        ox = (width - total) / 2f
        oy = (height - total) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        setupMetrics()
        val n = board.size
        if (n == 0 || cell <= 0f) return
        canvas.drawRect(ox, oy, ox + cell * n, oy + cell * n, lightPaint)
        val lm = lastMove
        for (r in 0 until n) for (c in 0 until n) {
            val left = ox + c * cell; val top = oy + r * cell
            if ((r + c) % 2 == 1) canvas.drawRect(left, top, left + cell, top + cell, darkPaint)
            if (selected == (r to c)) canvas.drawRect(left, top, left + cell, top + cell, selPaint)
            if (targets.contains(r to c)) {
                canvas.drawCircle(left + cell / 2, top + cell / 2, cell * 0.22f, targetPaint)
            }
            if (lm != null && ((lm.fr == r && lm.fc == c) || (lm.tr == r && lm.tc == c))) {
                canvas.drawRect(left, top, left + cell, top + cell, lastPaint)
            }
            canvas.drawRect(left, top, left + cell, top + cell, gridPaint)
        }
        for (r in 0 until n) for (c in 0 until n) {
            val p = board[r][c]
            if (p == 0) continue
            val cx = ox + (c + 0.5f) * cell; val cy = oy + (r + 0.5f) * cell
            val rad = cell * 0.36f
            val darkSide0 = side0IsDark
            if (p <= 2) {
                // side0 为官方先手棋（西洋跳棋深色、其余白方，位于下方）
                if (darkSide0) canvas.drawCircle(cx, cy, rad, blackPaint) else {
                    canvas.drawCircle(cx, cy, rad, whitePaint)
                    canvas.drawCircle(cx, cy, rad, ringPaint)
                }
            } else {
                if (darkSide0) {
                    canvas.drawCircle(cx, cy, rad, whitePaint)
                    canvas.drawCircle(cx, cy, rad, ringPaint)
                } else canvas.drawCircle(cx, cy, rad, blackPaint)
            }
            if (p == 2 || p == 4) {
                val cr = rad * 0.45f
                canvas.drawCircle(cx, cy, cr, crownPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            setupMetrics()
            val n = board.size
            if (n > 0 && cell > 0f) {
                val c = ((event.x - ox) / cell).toInt()
                val r = ((event.y - oy) / cell).toInt()
                if (r in 0 until n && c in 0 until n) {
                    onSquareTap?.invoke(r, c)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}