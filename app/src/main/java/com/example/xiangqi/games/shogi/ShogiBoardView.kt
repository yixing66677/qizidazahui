package com.example.xiangqi.games.shogi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/**
 * 将棋棋盘 View：9×9 方格 + 汉字棋子(先手红/后手蓝) + 左右持子盘 + 高亮 + 触摸 + 翻转。
 *
 * 坐标：board[row][col]，row0=rank9(顶)、row8=rank1(底)。flipped 时整体上下/左右镜像（后手视角）。
 * 触摸：中间棋盘→onCellTap(row,col)；左右持子栏→onHandTap(piece, sente)。
 */
class ShogiBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onCellTap: ((row: Int, col: Int) -> Unit)? = null
    var onHandTap: ((piece: Char, sente: Boolean) -> Unit)? = null

    var state: ShogiState = ShogiRule.initial()
    var flipped: Boolean = false
        set(v) { field = v; invalidate() }
    var selected: IntArray? = null
        set(v) { field = v; invalidate() }
    var legalTargets: List<ShogiMove> = emptyList()
        set(v) { field = v; invalidate() }
    var lastMove: ShogiMove? = null
        set(v) { field = v; invalidate() }
    var selectedHand: Char = ' '
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var boardLeft = 0f
    private var boardTop = 0f
    private var handW = 0f

    private val light = Color.parseColor("#E8C48A")
    private val senteColor = Color.parseColor("#C62828")   // 先手红
    private val goteColor = Color.parseColor("#1565C0")    // 后手蓝
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A2410"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3367D6"); style = Paint.Style.STROKE; strokeWidth = 5f
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#661B5E20") }
    private val lastPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#55FF5252") }
    private val handBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CCD7B98A") }

    private fun kanji(p: Char, promoted: Boolean): String {
        val b = ShogiRule.base(p)
        if (promoted) when (b) {
            ShogiRule.PAWN -> return "と"; ShogiRule.LANCE -> return "杏"; ShogiRule.KNIGHT -> return "圭"
            ShogiRule.SILVER -> return "全"; ShogiRule.BISHOP -> return "馬"; ShogiRule.ROOK -> return "龍"
        }
        return when (b) {
            ShogiRule.KING -> "王"; ShogiRule.ROOK -> "飛"; ShogiRule.BISHOP -> "角"; ShogiRule.GOLD -> "金"
            ShogiRule.SILVER -> "銀"; ShogiRule.KNIGHT -> "桂"; ShogiRule.LANCE -> "香"; ShogiRule.PAWN -> "歩"
            else -> ""
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    private fun computeMetrics() {
        cell = min(height / 9.5f, width / 11f)
        handW = cell
        boardLeft = (width - 9 * cell) / 2f
        boardTop = (height - 9 * cell) / 2f
    }

    // 逻辑坐标 → 绘制坐标（翻转时镜像）
    private fun drawCol(c: Int) = if (flipped) SHOGI_SIZE - 1 - c else c
    private fun drawRow(r: Int) = if (flipped) SHOGI_SIZE - 1 - r else r
    private fun cellLeft(dc: Int) = boardLeft + dc * cell
    private fun cellTop(dr: Int) = boardTop + dr * cell

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        drawBoard(canvas)
        drawLast(canvas)
        drawPieces(canvas)
        drawSelectionAndTargets(canvas)
        drawHands(canvas)
    }

    private fun drawBoard(canvas: Canvas) {
        boardBgPaint.color = light
        canvas.drawRect(boardLeft, boardTop, boardLeft + 9 * cell, boardTop + 9 * cell, boardBgPaint)
        for (i in 0..9) {
            canvas.drawLine(boardLeft + i * cell, boardTop, boardLeft + i * cell, boardTop + 9 * cell, gridPaint)
            canvas.drawLine(boardLeft, boardTop + i * cell, boardLeft + 9 * cell, boardTop + i * cell, gridPaint)
        }
    }

    private fun drawLast(canvas: Canvas) {
        val m = lastMove ?: return
        if (m.fromRow >= 0) canvas.drawRect(cellLeft(drawCol(m.fromCol)), cellTop(drawRow(m.fromRow)),
            cellLeft(drawCol(m.fromCol)) + cell, cellTop(drawRow(m.fromRow)) + cell, lastPaint)
        canvas.drawRect(cellLeft(drawCol(m.toCol)), cellTop(drawRow(m.toRow)),
            cellLeft(drawCol(m.toCol)) + cell, cellTop(drawRow(m.toRow)) + cell, lastPaint)
    }

    private fun drawPieces(canvas: Canvas) {
        textPaint.textSize = cell * 0.72f
        for (r in 0 until SHOGI_SIZE) for (c in 0 until SHOGI_SIZE) {
            val p = state.board[r][c]
            if (p == ShogiRule.EMPTY) continue
            val dc = drawCol(c); val dr = drawRow(r)
            val cx = cellLeft(dc) + cell / 2f
            val cy = cellTop(dr) + cell * 0.74f
            val sente = ShogiRule.isSente(p)
            val promoted = (r to c) in state.promoted
            textPaint.color = if (sente) senteColor else goteColor
            canvas.save()
            // 朝向：远离观察者一侧倒置。先手默认(不翻)在底=正；翻转后先手在顶=倒。
            if (sente == flipped) canvas.rotate(180f, cx, cellTop(dr) + cell / 2f)
            canvas.drawText(kanji(p, promoted), cx, cy, textPaint)
            canvas.restore()
        }
    }

    private fun drawSelectionAndTargets(canvas: Canvas) {
        selected?.let {
            val dc = drawCol(it[1]); val dr = drawRow(it[0])
            canvas.drawRect(cellLeft(dc), cellTop(dr), cellLeft(dc) + cell, cellTop(dr) + cell, selPaint)
        }
        for (m in legalTargets) {
            if (m.fromRow < 0) continue
            val cx = cellLeft(drawCol(m.toCol)) + cell / 2f
            val cy = cellTop(drawRow(m.toRow)) + cell / 2f
            if (state.board[m.toRow][m.toCol] == ShogiRule.EMPTY)
                canvas.drawCircle(cx, cy, cell * 0.14f, dotPaint)
            else
                canvas.drawRect(cellLeft(drawCol(m.toCol)) + 2, cellTop(drawRow(m.toRow)) + 2,
                    cellLeft(drawCol(m.toCol)) + cell - 2, cellTop(drawRow(m.toRow)) + cell - 2, selPaint)
        }
    }

    /** 左右持子盘：默认右=先手、左=后手；翻转时交换。 */
    private fun drawHands(canvas: Canvas) {
        val rightX = boardLeft + 9 * cell
        val leftX = boardLeft - handW
        canvas.drawRect(rightX, boardTop, rightX + handW, boardTop + 9 * cell, handBgPaint)
        canvas.drawRect(leftX, boardTop, boardLeft, boardTop + 9 * cell, handBgPaint)
        textPaint.textSize = cell * 0.42f
        val rightSente = !flipped
        drawOneHand(canvas, if (rightSente) state.senteHands else state.goteHands, rightX + handW / 2f, rightSente)
        drawOneHand(canvas, if (rightSente) state.goteHands else state.senteHands, leftX + handW / 2f, !rightSente)
    }

    private fun drawOneHand(canvas: Canvas, hands: Map<Char, Int>, cx: Float, sente: Boolean) {
        var y = boardTop + cell * 0.8f
        textPaint.color = if (sente) senteColor else goteColor
        for ((piece, cnt) in hands) {
            if (cnt <= 0) continue
            val label = if (cnt > 1) "${kanji(piece, false)}$cnt" else kanji(piece, false)
            canvas.drawText(label, cx, y, textPaint)
            y += cell * 0.9f
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_DOWN) return true
        if (cell <= 0f) computeMetrics()
        val x = event.x; val y = event.y
        if (x >= boardLeft && x < boardLeft + 9 * cell && y >= boardTop && y < boardTop + 9 * cell) {
            val gx = kotlin.math.floor((x - boardLeft) / cell).toInt()
            val gy = kotlin.math.floor((y - boardTop) / cell).toInt()
            if (gx in 0 until SHOGI_SIZE && gy in 0 until SHOGI_SIZE) {
                val logicalCol = if (flipped) SHOGI_SIZE - 1 - gx else gx
                val logicalRow = if (flipped) SHOGI_SIZE - 1 - gy else gy
                onCellTap?.invoke(logicalRow, logicalCol)
                performClick(); return true
            }
        }
        val rightX = boardLeft + 9 * cell
        if (x >= rightX && x < rightX + handW) { handleHandTap(!flipped, y); return true }
        val leftX = boardLeft - handW
        if (x >= leftX && x < boardLeft) { handleHandTap(flipped, y); return true }
        return true
    }

    private fun handleHandTap(sente: Boolean, y: Float) {
        val hands = if (sente) state.senteHands else state.goteHands
        val idx = kotlin.math.floor((y - boardTop - cell * 0.4f) / (cell * 0.9f)).toInt()
        val keys = hands.filter { it.value > 0 }.keys.toList()
        if (idx in keys.indices) onHandTap?.invoke(keys[idx], sente)
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}
