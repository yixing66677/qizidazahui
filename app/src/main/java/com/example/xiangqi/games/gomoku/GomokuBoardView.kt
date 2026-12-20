package com.example.xiangqi.games.gomoku

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 五子棋棋盘 View：N×N 交叉点(尺寸随 board.size 动态，自由规则 13～22 路)，黑白实心子 + 星位 + 高亮 + 触摸。
 */
class GomokuBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    var board: Array<CharArray> = GomokuRule.emptyBoard()
        set(v) { field = v; invalidate() }
    var flipped: Boolean = false
        set(v) { field = v; invalidate() }
    var lastMove: Pair<Int, Int>? = null
        set(v) { field = v; invalidate() }
    var hintMove: Pair<Int, Int>? = null
        set(v) { field = v; invalidate() }
    /** 多手提示（六子棋一回合两子）：依次用橙、蓝圆环标出。 */
    var hintMoves: List<Pair<Int, Int>> = emptyList()
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var originX = 0f
    private var originY = 0f

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A2E12"); style = Paint.Style.STROKE; strokeWidth = 1.5f
    }
    private val woodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E7C586") }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4A2E12") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1B1B1B") }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAFAFA") }
    private val whiteRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8A8A8A"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E53935"); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8F00"); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val hintPaint2 = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1E88E5"); style = Paint.Style.STROKE; strokeWidth = 5f
    }

    private fun n() = board.size
    /** 星位：四角(3,size-4) + 天元。 */
    private fun stars(): List<Pair<Int, Int>> {
        val s = n(); val a = 3; val b = s - 4; val m = s / 2
        return listOf(a to a, a to b, b to a, b to b, m to m)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (w > 0 && h > 0) min(w, h) else w
        setMeasuredDimension(size, size)
    }

    private fun computeMetrics() {
        val s = n()
        val total = min(width, height)
        cell = total / (s - 1 + 1.0f)
        val content = (s - 1) * cell
        originX = (width - content) / 2f
        originY = (height - content) / 2f
    }

    private fun drawCol(c: Int) = if (flipped) n() - 1 - c else c
    private fun drawRow(r: Int) = if (flipped) n() - 1 - r else r
    private fun px(dc: Int) = originX + dc * cell
    private fun py(dr: Int) = originY + dr * cell

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        drawWood(canvas)
        drawGrid(canvas)
        drawStars(canvas)
        drawPieces(canvas)
        drawLast(canvas)
        drawHint(canvas)
    }

    private fun drawWood(canvas: Canvas) {
        val s = n(); val half = cell * 0.5f
        val rect = RectF(px(0) - half, py(0) - half, px(s - 1) + half, py(s - 1) + half)
        canvas.drawRect(rect, woodPaint)
    }

    private fun drawGrid(canvas: Canvas) {
        val s = n()
        val left = px(0); val right = px(s - 1)
        val top = py(0); val bottom = py(s - 1)
        for (i in 0 until s) {
            canvas.drawLine(left, py(i), right, py(i), gridPaint)
            canvas.drawLine(px(i), top, px(i), bottom, gridPaint)
        }
    }

    private fun drawStars(canvas: Canvas) {
        val r = cell * 0.12f
        for ((row, col) in stars()) canvas.drawCircle(px(drawCol(col)), py(drawRow(row)), r, starPaint)
    }

    private fun drawPieces(canvas: Canvas) {
        val s = n(); val radius = cell * 0.44f
        for (r in 0 until s) for (c in 0 until s) {
            val p = board[r][c]
            if (p == GomokuRule.EMPTY) continue
            val cx = px(drawCol(c)); val cy = py(drawRow(r))
            if (p == GomokuRule.BLACK) canvas.drawCircle(cx, cy, radius, blackPaint)
            else {
                canvas.drawCircle(cx, cy, radius, whitePaint)
                canvas.drawCircle(cx, cy, radius, whiteRingPaint)
            }
        }
    }

    private fun drawLast(canvas: Canvas) {
        val mv = lastMove ?: return
        canvas.drawCircle(px(drawCol(mv.second)), py(drawRow(mv.first)), cell * 0.5f, lastPaint)
    }

    private fun drawHint(canvas: Canvas) {
        if (hintMoves.isNotEmpty()) {
            for ((i, mv) in hintMoves.withIndex()) {
                canvas.drawCircle(px(drawCol(mv.second)), py(drawRow(mv.first)), cell * 0.5f, if (i == 0) hintPaint else hintPaint2)
            }
            return
        }
        val mv = hintMove ?: return
        canvas.drawCircle(px(drawCol(mv.second)), py(drawRow(mv.first)), cell * 0.5f, hintPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics()
            val s = n()
            val gx = ((event.x - originX) / cell).roundToInt()
            val gy = ((event.y - originY) / cell).roundToInt()
            if (gx in 0 until s && gy in 0 until s) {
                val logicalCol = if (flipped) s - 1 - gx else gx
                val logicalRow = if (flipped) s - 1 - gy else gy
                onPointTap?.invoke(logicalRow, logicalCol)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
