package com.example.xiangqi.games.go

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
 * 围棋棋盘 View：N×N 线网格(交点落子) + 星位 + 黑白子 + lastMove 高亮 + 触摸。
 * 尺寸随 board.size 动态（9/13/19）。坐标 board[row][col]，row0=第1行。GTP 行号=row+1。
 */
class GoBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    var board: Array<CharArray> = GoRule.emptyBoard(GO_SIZE)
        set(v) { field = v; invalidate() }
    var flipped: Boolean = false
        set(v) { field = v; invalidate() }
    var lastMove: GoMove? = null
        set(v) { field = v; invalidate() }
    /** 死子确认阶段被标记为死子的棋盘点；null/空数组表示不显示标记。 */
    var deadMarks: Array<BooleanArray>? = null
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var originX = 0f
    private var originY = 0f

    private val boardWood = Color.parseColor("#DCB35C")
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A2410"); style = Paint.Style.STROKE; strokeWidth = 1.5f
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111111") }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F5F5F5") }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3A2410") }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFF5252"); style = Paint.Style.STROKE; strokeWidth = 4f
    }
    private val deadPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF1744"); style = Paint.Style.STROKE; strokeWidth = 3.5f
        strokeCap = Paint.Cap.ROUND
    }

    private fun n() = board.size
    private fun starsFor(size: Int): IntArray = when (size) {
        19 -> intArrayOf(3, 9, 15)
        13 -> intArrayOf(3, 9)
        9 -> intArrayOf(2, 6)
        else -> intArrayOf()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    private fun computeMetrics() {
        val size = n()
        cell = min(width, height) / (size + 1f)
        originX = (width - (size - 1) * cell) / 2f
        originY = (height - (size - 1) * cell) / 2f
    }

    private fun drawCol(c: Int) = if (flipped) n() - 1 - c else c
    private fun drawRow(r: Int) = if (flipped) n() - 1 - r else r
    private fun px(dc: Int) = originX + dc * cell
    private fun py(dr: Int) = originY + dr * cell

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        val size = n()
        fillPaint.color = boardWood
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), fillPaint)
        for (i in 0 until size) {
            canvas.drawLine(px(0), py(i), px(size - 1), py(i), gridPaint)
            canvas.drawLine(px(i), py(0), px(i), py(size - 1), gridPaint)
        }
        val stars = starsFor(size)
        for (sr in stars) for (sc in stars) canvas.drawCircle(px(drawCol(sc)), py(drawRow(sr)), cell * 0.11f, starPaint)
        drawPieces(canvas, size)
        drawLast(canvas)
    }

    private fun drawPieces(canvas: Canvas, size: Int) {
        val radius = cell * 0.47f
        val marks = deadMarks
        for (r in 0 until size) for (c in 0 until size) {
            val p = board[r][c]
            if (p == GoRule.EMPTY) continue
            val cx = px(drawCol(c)); val cy = py(drawRow(r))
            canvas.drawCircle(cx, cy, radius, if (p == GoRule.BLACK) blackPaint else whitePaint)
            if (marks != null && r < marks.size && c < marks[r].size && marks[r][c]) {
                // 死子标记：红色叉号（整块死子都会显示）
                val d = radius * 0.55f
                canvas.drawLine(cx - d, cy - d, cx + d, cy + d, deadPaint)
                canvas.drawLine(cx + d, cy - d, cx - d, cy + d, deadPaint)
            }
        }
    }

    private fun drawLast(canvas: Canvas) {
        val m = lastMove ?: return
        canvas.drawCircle(px(drawCol(m.col)), py(drawRow(m.row)), cell * 0.3f, lastPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics()
            val size = n()
            // 交点式：roundToInt 取最近交叉点
            val gx = ((event.x - originX) / cell).roundToInt()
            val gy = ((event.y - originY) / cell).roundToInt()
            if (gx in 0 until size && gy in 0 until size) {
                val logicalCol = if (flipped) size - 1 - gx else gx
                val logicalRow = if (flipped) size - 1 - gy else gy
                onPointTap?.invoke(logicalRow, logicalCol)
                performClick()
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
