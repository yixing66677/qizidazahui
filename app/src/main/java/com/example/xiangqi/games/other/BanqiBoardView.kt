package com.example.xiangqi.games.other

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * 翻棋盘面：木纹背景、4×8 浅木棋盘、橙金圆形木子、被吃棋子竖排在左右两侧。
 * 选中格用四角红框标出；走法提示开启时显示可走/可吃标记。
 */
class BanqiBoardView(context: Context) : View(context) {

    var state: BanqiState? = null
    var selectedCell: Int = -1
    var legalTargets: Set<Int> = emptySet()
    var hintCells: Set<Int> = emptySet()
    var showHints: Boolean = true
    var showCaptured: Boolean = true
    /** 是否翻转棋盘视角（180° 旋转，逻辑格与显示格一一对应）。 */
    var flipped: Boolean = false
    var onCellTap: ((Int) -> Unit)? = null

    private fun displayCell(logicalCell: Int): Int =
        if (flipped) BanqiRules.CELLS - 1 - logicalCell else logicalCell

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private var cellSize = 0f
    private var frame = 0f
    private var plateLeft = 0f
    private var plateTop = 0f
    private var gridLeft = 0f
    private var gridTop = 0f
    private var gridRight = 0f
    private var gridBottom = 0f
    private var boardW = 0f
    private var boardH = 0f
    private var leftColCx = 0f
    private var rightColCx = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var downX = 0f
    private var downY = 0f

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        computeLayout(w, h)
        setMeasuredDimension(w, h)
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computeLayout(w, h)
    }

    private fun computeLayout(w: Int, h: Int) {
        if (w <= 0 || h <= 0) return
        val sideW = min(dp(40f), w * 0.12f)
        val pad = dp(3f)
        val frameRatio = 0.34f
        val cellW = (w - 2f * sideW - 2f * pad) / (4f + 2f * frameRatio)
        val cellH = (h - 2f * pad) / (8f + 2f * frameRatio)
        cellSize = max(1f, min(cellW, cellH))
        frame = cellSize * frameRatio
        boardW = cellSize * 4f + frame * 2f
        boardH = cellSize * 8f + frame * 2f
        plateLeft = (w - boardW) / 2f
        plateTop = (h - boardH) / 2f
        gridLeft = plateLeft + frame
        gridTop = plateTop + frame
        gridRight = gridLeft + cellSize * 4f
        gridBottom = gridTop + cellSize * 8f
        leftColCx = plateLeft * 0.5f
        rightColCx = plateLeft + boardW + (w - (plateLeft + boardW)) * 0.5f
    }

    fun cellRect(cell: Int): RectF {
        val shown = displayCell(cell)
        val r = BanqiRules.row(shown)
        val c = BanqiRules.col(shown)
        return RectF(
            gridLeft + c * cellSize,
            gridTop + r * cellSize,
            gridLeft + (c + 1) * cellSize,
            gridTop + (r + 1) * cellSize
        )
    }

    fun cellRectOnScreen(cell: Int): RectF {
        val loc = IntArray(2)
        getLocationOnScreen(loc)
        val r = cellRect(cell)
        r.offset(loc[0].toFloat(), loc[1].toFloat())
        return r
    }

    private fun cellAt(x: Float, y: Float): Int {
        if (cellSize <= 0f) return -1
        if (x < gridLeft || x > gridRight || y < gridTop || y > gridBottom) return -1
        val c = ((x - gridLeft) / cellSize).toInt().coerceIn(0, BanqiRules.COLS - 1)
        val r = ((y - gridTop) / cellSize).toInt().coerceIn(0, BanqiRules.ROWS - 1)
        val shown = r * BanqiRules.COLS + c
        return if (flipped) BanqiRules.CELLS - 1 - shown else shown
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (abs(event.x - downX) <= dp(18f) && abs(event.y - downY) <= dp(18f)) {
                    val cell = cellAt(event.x, event.y)
                    if (cell >= 0) {
                        performClick()
                        onCellTap?.invoke(cell)
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> return true
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cellSize <= 0f) computeLayout(width, height)
        val s = state ?: return

        // 棋盘投影
        val corner = cellSize * 0.05f
        fillPaint.style = Paint.Style.FILL
        fillPaint.shader = null
        fillPaint.color = 0x55000000
        rect.set(plateLeft + dp(2f), plateTop + dp(5f), plateLeft + boardW + dp(2f), plateTop + boardH + dp(5f))
        canvas.drawRoundRect(rect, corner, corner, fillPaint)

        // 外框木板
        fillPaint.shader = LinearGradient(
            0f, plateTop, 0f, plateTop + boardH,
            intArrayOf(0xFFF8E7C0.toInt(), 0xFFEFD6A3.toInt(), 0xFFDEBF85.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        rect.set(plateLeft, plateTop, plateLeft + boardW, plateTop + boardH)
        canvas.drawRoundRect(rect, corner, corner, fillPaint)
        fillPaint.shader = null

        // 外框木纹细线
        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeCap = Paint.Cap.BUTT
        strokePaint.strokeWidth = 1f
        for (i in 1..11) {
            val fx = plateLeft + boardW * (i / 12f)
            strokePaint.color = if (i % 2 == 0) 0x12805A2B else 0x16FFF5DC
            canvas.drawLine(fx, plateTop + dp(2f), fx, plateTop + boardH - dp(2f), strokePaint)
        }
        // 木框高光/暗边
        strokePaint.strokeWidth = dp(1.8f)
        strokePaint.color = 0x99FFF5D8.toInt()
        canvas.drawLine(plateLeft + dp(2f), plateTop + dp(2f), plateLeft + boardW - dp(2f), plateTop + dp(2f), strokePaint)
        canvas.drawLine(plateLeft + dp(2f), plateTop + dp(2f), plateLeft + dp(2f), plateTop + boardH - dp(2f), strokePaint)
        strokePaint.color = 0x997A5628.toInt()
        canvas.drawLine(plateLeft + dp(2f), plateTop + boardH - dp(2f), plateLeft + boardW - dp(2f), plateTop + boardH - dp(2f), strokePaint)
        canvas.drawLine(plateLeft + boardW - dp(2f), plateTop + dp(2f), plateLeft + boardW - dp(2f), plateTop + boardH - dp(2f), strokePaint)

        // 棋格区域底色
        fillPaint.shader = LinearGradient(
            0f, gridTop, 0f, gridBottom,
            intArrayOf(0xFFF1DFB9.toInt(), 0xFFE8CFA2.toInt(), 0xFFDFC18D.toInt()),
            floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, fillPaint)
        fillPaint.shader = null

        // 棋盘网格
        gridPaint.style = Paint.Style.STROKE
        gridPaint.color = 0xFF4B3118.toInt()
        gridPaint.strokeWidth = max(dp(1.1f), cellSize * 0.03f)
        for (c in 0..BanqiRules.COLS) {
            val x = gridLeft + c * cellSize
            canvas.drawLine(x, gridTop, x, gridBottom, gridPaint)
        }
        for (r in 0..BanqiRules.ROWS) {
            val y = gridTop + r * cellSize
            canvas.drawLine(gridLeft, y, gridRight, y, gridPaint)
        }
        gridPaint.strokeWidth = cellSize * 0.045f
        gridPaint.color = 0xFF35200D.toInt()
        canvas.drawRect(gridLeft, gridTop, gridRight, gridBottom, gridPaint)

        // 棋子（翻转棋盘时按 180° 映射到显示格）
        for (i in 0 until BanqiRules.CELLS) {
            val shown = displayCell(i)
            val r = BanqiRules.row(shown)
            val c = BanqiRules.col(shown)
            val cx = gridLeft + (c + 0.5f) * cellSize
            val cy = gridTop + (r + 0.5f) * cellSize
            val radius = cellSize * 0.435f
            if (s.hidden[i]) {
                BanqiArt.drawPiece(canvas, cx, cy, radius, 0, hidden = true)
            } else if (s.piece[i] > 0) {
                BanqiArt.drawPiece(canvas, cx, cy, radius, s.piece[i], hidden = false)
            }
        }

        // 走法提示：目标格标记
        if (showHints && selectedCell in 0 until BanqiRules.CELLS) {
            for (cell in legalTargets) {
                if (cell !in 0 until BanqiRules.CELLS) continue
                val shown = displayCell(cell)
                val r = BanqiRules.row(shown)
                val c = BanqiRules.col(shown)
                val cx = gridLeft + (c + 0.5f) * cellSize
                val cy = gridTop + (r + 0.5f) * cellSize
                val occupied = !s.hidden[cell] && s.piece[cell] > 0
                if (occupied) {
                    val ringR = cellSize * 0.40f
                    strokePaint.style = Paint.Style.STROKE
                    strokePaint.strokeWidth = max(dp(2.2f), cellSize * 0.06f)
                    strokePaint.color = 0xDDD32F2F.toInt()
                    canvas.drawCircle(cx, cy, ringR + cellSize * 0.045f, strokePaint)
                } else {
                    fillPaint.style = Paint.Style.FILL
                    fillPaint.shader = null
                    fillPaint.color = 0xCC2E7D32.toInt()
                    canvas.drawCircle(cx, cy, cellSize * 0.105f, fillPaint)
                    strokePaint.style = Paint.Style.STROKE
                    strokePaint.strokeWidth = max(dp(1.5f), cellSize * 0.025f)
                    strokePaint.color = 0x992E7D32.toInt()
                    canvas.drawCircle(cx, cy, cellSize * 0.19f, strokePaint)
                }
            }
        }

        // 走法提示/提示高亮框
        if (hintCells.isNotEmpty()) {
            for (cell in hintCells) {
                if (cell !in 0 until BanqiRules.CELLS) continue
                val rr = cellRect(cell)
                val inset = cellSize * 0.035f
                BanqiArt.drawRoundedFrame(
                    canvas,
                    rr.left + inset, rr.top + inset, rr.right - inset, rr.bottom - inset,
                    0xFFFFB300.toInt(), max(dp(2.5f), cellSize * 0.045f), cellSize * 0.08f
                )
            }
        }

        // 选中格的红色四角框
        if (selectedCell in 0 until BanqiRules.CELLS) {
            val rr = cellRect(selectedCell)
            val inset = cellSize * 0.045f
            BanqiArt.drawCornerBrackets(
                canvas,
                rr.left + inset, rr.top + inset, rr.right - inset, rr.bottom - inset,
                0xFFE53935.toInt(), max(dp(2.4f), cellSize * 0.058f), cellSize * 0.24f
            )
        }

        // 被吃掉的棋子分列左右两侧（翻转棋盘时左右随之交换）
        if (showCaptured) {
            val leftList = if (flipped) s.capturedBlack else s.capturedRed
            val rightList = if (flipped) s.capturedRed else s.capturedBlack
            drawCapturedColumn(canvas, leftList, leftColCx)
            drawCapturedColumn(canvas, rightList, rightColCx)
        }
    }

    private fun drawCapturedColumn(canvas: Canvas, list: List<Int>, cx: Float) {
        if (list.isEmpty()) return
        val baseR = min(dp(15.8f), cellSize * 0.26f)
        val naturalSlot = baseR * 2.2f
        val maxSlot = (gridBottom - gridTop) / list.size
        val slot = min(naturalSlot, maxSlot)
        val radius = min(baseR, slot * 0.43f)
        val total = slot * list.size
        val startCy = gridTop + (gridBottom - gridTop - total) / 2f + slot / 2f
        for (i in list.indices) {
            val cy = startCy + i * slot
            BanqiArt.drawPiece(canvas, cx, cy, radius, list[i], hidden = false)
        }
    }
}