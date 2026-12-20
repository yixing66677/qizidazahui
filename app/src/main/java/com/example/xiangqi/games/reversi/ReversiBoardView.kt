package com.example.xiangqi.games.reversi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 黑白棋棋盘 View：8×8 方格 + 黑白圆子 + 合法落点提示 + 高亮 + 触摸。
 * 只负责显示与输入，规则由 ReversiRule/GameManager 提供。
 */
class ReversiBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    var board: Array<CharArray> = ReversiRule.initial()
    var flipped: Boolean = false
        set(v) { field = v; invalidate() }
    var lastMove: ReversiMove? = null
        set(v) { field = v; invalidate() }
    /** 当前方合法落点（显示为半透明小点，辅助提示）。 */
    var legalTargets: List<ReversiMove> = emptyList()
        set(v) { field = v; invalidate() }
    var hintMove: ReversiMove? = null
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var originX = 0f
    private var originY = 0f

    private val boardGreen = Color.parseColor("#0B6E4F")
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#053A28"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111111") }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F5F5F5") }
    private val hintDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFE100") }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFF5252"); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val hintRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFB300"); style = Paint.Style.STROKE; strokeWidth = 6f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (w > 0 && h > 0) min(w, h) else w
        setMeasuredDimension(size, size)
    }

    private fun computeMetrics() {
        cell = min(width, height) / 8f
        originX = (width - 8 * cell) / 2f
        originY = (height - 8 * cell) / 2f
    }

    private fun drawCol(c: Int) = if (flipped) 7 - c else c
    private fun drawRow(r: Int) = if (flipped) 7 - r else r
    private fun px(dc: Int) = originX + dc * cell
    private fun py(dr: Int) = originY + dr * cell

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        drawBoard(canvas)
        drawLegalHints(canvas)
        drawLast(canvas)
        drawPieces(canvas)
        drawHint(canvas)
    }

    private fun drawBoard(canvas: Canvas) {
        fillPaint.color = boardGreen
        canvas.drawRect(px(0), py(0), px(8), py(8), fillPaint)
        for (i in 0..8) {
            canvas.drawLine(px(0), py(i), px(8), py(i), gridPaint)
            canvas.drawLine(px(i), py(0), px(i), py(8), gridPaint)
        }
    }

    private fun drawLegalHints(canvas: Canvas) {
        for (m in legalTargets) {
            val cx = px(drawCol(m.col)) + cell / 2f
            val cy = py(drawRow(m.row)) + cell / 2f
            canvas.drawCircle(cx, cy, cell * 0.14f, hintDotPaint)
        }
    }

    private fun drawLast(canvas: Canvas) {
        val m = lastMove ?: return
        val left = px(drawCol(m.col)); val top = py(drawRow(m.row))
        canvas.drawRect(left + 3, top + 3, left + cell - 3, top + cell - 3, lastPaint)
    }

    private fun drawPieces(canvas: Canvas) {
        val radius = cell * 0.4f
        for (r in 0 until 8) for (c in 0 until 8) {
            val p = board[r][c]
            if (p == ReversiRule.EMPTY) continue
            val cx = px(drawCol(c)) + cell / 2f
            val cy = py(drawRow(r)) + cell / 2f
            canvas.drawCircle(cx, cy, radius, if (p == ReversiRule.BLACK) blackPaint else whitePaint)
        }
    }

    private fun drawHint(canvas: Canvas) {
        val m = hintMove ?: return
        val cx = px(drawCol(m.col)) + cell / 2f
        val cy = py(drawRow(m.row)) + cell / 2f
        canvas.drawCircle(cx, cy, cell * 0.46f, hintRingPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics()
            // 黑白棋是“格子”落子：用 floor 取所在格（roundToInt 会偏到右下一格）
            val gx = kotlin.math.floor((event.x - originX) / cell).toInt()
            val gy = kotlin.math.floor((event.y - originY) / cell).toInt()
            if (gx in 0..7 && gy in 0..7) {
                val logicalCol = if (flipped) 7 - gx else gx
                val logicalRow = if (flipped) 7 - gy else gy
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
