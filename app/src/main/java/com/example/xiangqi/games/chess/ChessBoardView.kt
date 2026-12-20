package com.example.xiangqi.games.chess

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 国际象棋棋盘 View（8×8 方格 + 圆形棋子 + 高亮 + 触摸）。
 *
 * 坐标：内部 row/col 0..7，row0=第8横线(黑底)、row7=第1横线(白底)。默认白方在底部。
 * 本 View 只负责显示与输入，规则由 ChessRule/ChessGameManager 提供。
 */
class ChessBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    var board: Array<CharArray> = ChessRule.initial().board
    var flipped: Boolean = false
        set(v) { field = v; invalidate() }
    var selected: IntArray? = null
        set(v) { field = v; invalidate() }
    var legalTargets: List<ChessMove> = emptyList()
        set(v) { field = v; invalidate() }
    var lastMove: ChessMove? = null
        set(v) { field = v; invalidate() }
    var hintMove: ChessMove? = null
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var originX = 0f
    private var originY = 0f

    private val lightSquare = Color.parseColor("#F0D9B5")
    private val darkSquare = Color.parseColor("#B58863")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pieceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3367D6"); style = Paint.Style.STROKE; strokeWidth = 7f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#661B5E20") }
    private val capturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC2222"); style = Paint.Style.STROKE; strokeWidth = 7f
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8F00"); style = Paint.Style.STROKE; strokeWidth = 8f
    }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4DD0E1") }

    /** 按棋子类型取 Unicode 符号（实心），颜色区分双方。 */
    private fun symbol(p: Char): String = when (ChessRule.typeOf(p)) {
        'K' -> "♚"; 'Q' -> "♛"; 'R' -> "♜"; 'B' -> "♝"; 'N' -> "♞"; 'P' -> "♟"; else -> ""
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
        drawSquares(canvas)
        drawLastMove(canvas)
        drawPieces(canvas)
        drawSelectionAndTargets(canvas)
        drawHint(canvas)
    }

    private fun drawSquares(canvas: Canvas) {
        for (r in 0..7) for (c in 0..7) {
            fillPaint.color = if ((r + c) % 2 == 0) lightSquare else darkSquare
            val left = px(drawCol(c)); val top = py(drawRow(r))
            canvas.drawRect(left, top, left + cell, top + cell, fillPaint)
        }
    }

    private fun drawLastMove(canvas: Canvas) {
        val m = lastMove ?: return
        for ((r, c) in listOf(Pair(m.fromRow, m.fromCol), Pair(m.toRow, m.toCol))) {
            val left = px(drawCol(c)); val top = py(drawRow(r))
            canvas.drawRect(left, top, left + cell, top + cell, lastPaint)
        }
    }

    private fun drawPieces(canvas: Canvas) {
        val radius = cell * 0.42f
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (ChessRule.isEmpty(p)) continue
            val cx = px(drawCol(c)) + cell / 2f
            val cy = py(drawRow(r)) + cell / 2f
            drawPiece(canvas, cx, cy, radius, p)
        }
    }

    private fun drawPiece(canvas: Canvas, cx: Float, cy: Float, radius: Float, p: Char) {
        val white = ChessRule.isWhite(p)
        // 圆形底：白子浅底、黑子深底
        pieceBgPaint.color = if (white) Color.parseColor("#FAFAFA") else Color.parseColor("#2B2B2B")
        canvas.drawCircle(cx, cy, radius, pieceBgPaint)
        pieceRingPaint.color = if (white) Color.parseColor("#9E9E9E") else Color.parseColor("#000000")
        pieceRingPaint.strokeWidth = radius * 0.1f
        canvas.drawCircle(cx, cy, radius, pieceRingPaint)
        // 符号：白子深字、黑子浅字
        pieceTextPaint.color = if (white) Color.parseColor("#212121") else Color.parseColor("#FAFAFA")
        pieceTextPaint.textSize = radius * 1.4f
        val fm = pieceTextPaint.fontMetrics
        canvas.drawText(symbol(p), cx, cy - (fm.ascent + fm.descent) / 2f, pieceTextPaint)
    }

    private fun drawSelectionAndTargets(canvas: Canvas) {
        for (m in legalTargets) {
            val cx = px(drawCol(m.toCol)) + cell / 2f
            val cy = py(drawRow(m.toRow)) + cell / 2f
            val target = board[m.toRow][m.toCol]
            if (ChessRule.isEmpty(target)) canvas.drawCircle(cx, cy, cell * 0.14f, dotPaint)
            else canvas.drawCircle(cx, cy, cell * 0.46f, capturePaint)
        }
        selected?.let {
            val left = px(drawCol(it[1])); val top = py(drawRow(it[0]))
            canvas.drawRect(left, top, left + cell, top + cell, selPaint)
        }
    }

    private fun drawHint(canvas: Canvas) {
        val m = hintMove ?: return
        for ((r, c) in listOf(Pair(m.fromRow, m.fromCol), Pair(m.toRow, m.toCol))) {
            val left = px(drawCol(c)); val top = py(drawRow(r))
            canvas.drawRect(left + 3, top + 3, left + cell - 3, top + cell - 3, hintPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics()
            // 国际象棋是“格子”落子：用 floor 取所在格（roundToInt 会偏到右下一格）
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
