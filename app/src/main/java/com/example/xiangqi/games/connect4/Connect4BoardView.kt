package com.example.xiangqi.games.connect4

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

/** 四子棋棋盘视图：蓝色棋盘 + 42 个圆孔 + 红黄棋子。点按列落子。 */
class Connect4BoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var game: Connect4GameManager? = null
    var onColumnTap: ((Int) -> Unit)? = null
    var hintColumn: Int = -1

    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#1E6FD9") }
    private val holePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F5F1E6") }
    private val p1Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E53935") }
    private val p2Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FDD835") }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB300"); style = Paint.Style.STROKE; strokeWidth = 6f
    }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = 5f
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cell = minOf(w / Connect4GameManager.COLS, h / Connect4GameManager.ROWS)
        val bw = cell * Connect4GameManager.COLS
        val bh = cell * Connect4GameManager.ROWS
        setMeasuredDimension(bw.coerceAtMost(w), bh.coerceAtMost(h))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cw = width.toFloat() / Connect4GameManager.COLS
        val ch = height.toFloat() / Connect4GameManager.ROWS
        val cell = minOf(cw, ch)
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), cell * 0.15f, cell * 0.15f, boardPaint)

        val g = game ?: return
        for (r in 0 until Connect4GameManager.ROWS) {
            for (c in 0 until Connect4GameManager.COLS) {
                val cx = c * cw + cw / 2f
                val cy = r * ch + ch / 2f
                val radius = cell * 0.40f
                canvas.drawCircle(cx, cy, radius, holePaint)
                val v = g.board[r][c]
                if (v != Connect4GameManager.EMPTY) {
                    val p = if (v == Connect4GameManager.P1) p1Paint else p2Paint
                    canvas.drawCircle(cx, cy, radius * 0.88f, p)
                    canvas.drawCircle(cx, cy, radius * 0.88f, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.argb(110, 255, 255, 255); style = Paint.Style.STROKE; strokeWidth = cell * 0.05f
                    })
                    if (g.lastMove == (r to c)) canvas.drawCircle(cx, cy, radius * 0.72f, lastPaint)
                }
            }
        }
        if (hintColumn in 0 until Connect4GameManager.COLS) {
            val cx = hintColumn * cw + cw / 2f
            canvas.drawCircle(cx, ch / 2f, cell * 0.25f, rimPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val col = (event.x / width * Connect4GameManager.COLS).toInt().coerceIn(0, Connect4GameManager.COLS - 1)
            onColumnTap?.invoke(col)
            performClick()
            return true
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}