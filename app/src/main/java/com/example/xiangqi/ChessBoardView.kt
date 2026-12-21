package com.example.xiangqi

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.example.xiangqi.i18n.I18n
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 自定义象棋棋盘 View。
 *
 * 负责：
 *  - 木纹背景 + 网格线 + 九宫斜线 + 炮/兵位标记 + 楚河汉界文字；
 *  - 绘制棋子（红方红色、黑方黄色，圆形渐变 + 描边 + 汉字）；
 *  - 选中高亮、合法落子点标记、上一步高亮、AI 提示高亮；
 *  - 棋盘翻转（红方在底 / 黑方在底）；
 *  - 触摸点 → 逻辑坐标换算，回调给外部处理走子逻辑。
 *
 * 本 View 只负责“显示与输入”，不内置规则判断，规则由 ChessRule/GameManager 提供。
 */
class ChessBoardView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    /** 点击交叉点回调（逻辑坐标 row/col）。 */
    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    /** 棋盘数据（引用外部棋盘，绘制时读取）。 */
    var board: Array<CharArray> = ChessRule.initialBoard()

    /** 是否翻转（true：黑方在底部）。 */
    var flipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    /** 当前选中的棋子逻辑坐标；null 表示未选中。 */
    var selected: IntArray? = null
        set(value) {
            field = value
            invalidate()
        }

    /** 选中棋子的合法落点集合。 */
    var legalTargets: List<Move> = emptyList()
        set(value) {
            field = value
            invalidate()
        }

    /** 上一步走法（高亮起止点）。 */
    var lastMove: Move? = null
        set(value) {
            field = value
            invalidate()
        }

    /** AI 提示走法（高亮推荐起止点，不落子）。 */
    var hintMove: Move? = null
        set(value) {
            field = value
            invalidate()
        }

    // ---- 尺寸与画笔 ----
    private var cell = 0f          // 交叉点间距
    private var originX = 0f       // drawCol=0 的像素 x
    private var originY = 0f       // drawRow=0 的像素 y
    private val marginFactor = 0.6f

    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#4A2E12")
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A2410")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3A2410")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val riverPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5A3A18")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val pieceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }
    private val pieceFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55000000")
    }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2E7D32")
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val targetDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1565C0")
    }
    private val captureRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#C62828")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF8F00")
        style = Paint.Style.STROKE
        strokeWidth = 6f
    }
    private val lastMovePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#00897B")
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    // 木纹颜色
    private val woodLight = Color.parseColor("#E7C586")
    private val woodDark = Color.parseColor("#C9A25E")

    init {
        // 棋子文字大小随格子在 onDraw 中设置
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        // 期望高度 = 宽度 * (10.2/9.2)，保证格子为正方形
        val desiredH = if (w > 0) (w * (9 + 2 * marginFactor) / (8 + 2 * marginFactor)).roundToInt() else w
        val h = resolveSize(desiredH, heightMeasureSpec)
        setMeasuredDimension(w, h)
    }

    /** 计算格子与原点（在尺寸确定后）。 */
    private fun computeMetrics(w: Int, h: Int) {
        val cellByW = w / (8 + 2 * marginFactor)
        val cellByH = h / (9 + 2 * marginFactor)
        cell = min(cellByW, cellByH)
        val contentW = 8 * cell + 2 * marginFactor * cell
        val contentH = 9 * cell + 2 * marginFactor * cell
        originX = (w - contentW) / 2f + marginFactor * cell
        originY = (h - contentH) / 2f + marginFactor * cell
    }

    /** 逻辑列 → 绘制列。 */
    private fun drawCol(col: Int) = if (flipped) BOARD_COLS - 1 - col else col

    /** 逻辑行 → 绘制行。 */
    private fun drawRow(row: Int) = if (flipped) BOARD_ROWS - 1 - row else row

    /** 绘制坐标像素 x（按绘制列）。 */
    private fun px(dc: Int) = originX + dc * cell

    /** 绘制坐标像素 y（按绘制行）。 */
    private fun py(dr: Int) = originY + dr * cell

    /** 逻辑坐标像素。 */
    private fun pxOf(row: Int, col: Int): FloatArray = floatArrayOf(px(drawCol(col)), py(drawRow(row)))

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics(width, height)
        if (cell <= 0f) return

        drawWoodBackground(canvas)
        drawGrid(canvas)
        drawRiverText(canvas)
        drawLastMove(canvas)
        drawPieces(canvas)
        drawSelectionAndTargets(canvas)
        drawHint(canvas)
    }

    /** 木纹背景：整体浅色渐变 + 竖向纹理线 + 外框。 */
    private fun drawWoodBackground(canvas: Canvas) {
        val left = originX - marginFactor * cell
        val top = originY - marginFactor * cell
        val right = px(BOARD_COLS - 1) + marginFactor * cell
        val bottom = py(BOARD_ROWS - 1) + marginFactor * cell
        val rect = RectF(left, top, right, bottom)

        // 基础渐变
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = RadialGradient(
            rect.centerX(), rect.centerY(), maxOf(rect.width(), rect.height()) * 0.7f,
            woodLight, woodDark, Shader.TileMode.CLAMP
        )
        canvas.drawRect(rect, paint)

        // 竖向木纹线（确定性伪随机，避免每帧抖动）
        val grain = Paint(Paint.ANTI_ALIAS_FLAG)
        grain.color = Color.parseColor("#226B4A1E")
        grain.strokeWidth = 2f
        var x = left
        var i = 0
        while (x < right) {
            val offset = ((i * 37) % 11) * 2f
            canvas.drawLine(x + offset, top, x + offset, bottom, grain)
            x += cell / 3f
            i++
        }

        // 外框
        canvas.drawRect(rect, framePaint)
    }

    /** 网格线、九宫斜线、炮/兵位标记。 */
    private fun drawGrid(canvas: Canvas) {
        // 横线 10 条
        for (r in 0 until BOARD_ROWS) {
            canvas.drawLine(px(0), py(r), px(BOARD_COLS - 1), py(r), linePaint)
        }
        // 竖线：两侧贯通，中间在楚河处断开
        for (c in 0 until BOARD_COLS) {
            if (c == 0 || c == BOARD_COLS - 1) {
                canvas.drawLine(px(c), py(0), px(c), py(BOARD_ROWS - 1), linePaint)
            } else {
                canvas.drawLine(px(c), py(0), px(c), py(4), linePaint)
                canvas.drawLine(px(c), py(5), px(c), py(BOARD_ROWS - 1), linePaint)
            }
        }
        // 九宫斜线（上：绘制行 0..2，下：7..9；列 3..5）
        canvas.drawLine(px(3), py(0), px(5), py(2), linePaint)
        canvas.drawLine(px(5), py(0), px(3), py(2), linePaint)
        canvas.drawLine(px(3), py(7), px(5), py(9), linePaint)
        canvas.drawLine(px(5), py(7), px(3), py(9), linePaint)

        // 炮位、兵位的直角标记
        val cannonPoints = listOf(2 to 1, 2 to 7, 7 to 1, 7 to 7)
        val pawnPoints = listOf(
            3 to 0, 3 to 2, 3 to 4, 3 to 6, 3 to 8,
            6 to 0, 6 to 2, 6 to 4, 6 to 6, 6 to 8
        )
        for ((r, c) in cannonPoints + pawnPoints) drawCornerMarks(canvas, px(c), py(r))
    }

    /** 在交叉点画四个角的短标记（装饰）。 */
    private fun drawCornerMarks(canvas: Canvas, cx: Float, cy: Float) {
        val d = cell * 0.12f
        val g = cell * 0.04f
        val p = Paint(linePaint).apply { strokeWidth = 2.5f }
        // 每个方向画两条短线
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
            canvas.drawLine(cx + sx * g, cy + sy * g, cx + sx * (g + d), cy + sy * g, p)
            canvas.drawLine(cx + sx * g, cy + sy * g, cx + sx * g, cy + sy * (g + d), p)
        }
    }

    /** 楚河汉界文字（保持正向，居中）。 */
    private fun drawRiverText(canvas: Canvas) {
        riverPaint.textSize = cell * 0.7f
        val midY = (py(4) + py(5)) / 2f
        val riverLeft = I18n.tr(context, "楚  河")
        val riverRight = I18n.tr(context, "漢  界")
        riverPaint.textSize = cell * 0.7f
        val rw = riverPaint.measureText(riverLeft)
        if (rw > cell * 1.9f) riverPaint.textSize *= cell * 1.9f / rw
        canvas.drawText(riverLeft, (px(1) + px(3)) / 2f, midY + riverPaint.textSize / 3f, riverPaint)
        canvas.drawText(riverRight, (px(5) + px(7)) / 2f, midY + riverPaint.textSize / 3f, riverPaint)
    }

    /** 上一步起止点高亮。 */
    private fun drawLastMove(canvas: Canvas) {
        val m = lastMove ?: return
        for ((r, c) in listOf(Pair(m.fromRow, m.fromCol), Pair(m.toRow, m.toCol))) {
            val (x, y) = pxOf(r, c)
            drawBrackets(canvas, x, y, lastMovePaint)
        }
    }

    /** 绘制棋子。 */
    private fun drawPieces(canvas: Canvas) {
        val radius = cell * 0.46f
        textPaint.textSize = cell * 0.6f
        for (r in 0 until BOARD_ROWS) for (c in 0 until BOARD_COLS) {
            val p = board[r][c]
            if (Piece.isEmpty(p)) continue
            val (x, y) = pxOf(r, c)
            drawPiece(canvas, x, y, radius, p)
        }
    }

    /** 绘制单个棋子。 */
    private fun drawPiece(canvas: Canvas, cx: Float, cy: Float, radius: Float, piece: Char) {
        val isRed = Piece.isRed(piece)
        // 阴影
        canvas.drawCircle(cx + radius * 0.08f, cy + radius * 0.12f, radius, shadowPaint)

        // 棋身径向渐变：红方偏米白、黑方偏金黄
        val inner = if (isRed) Color.parseColor("#FFF6E0") else Color.parseColor("#FFE9A0")
        val outer = if (isRed) Color.parseColor("#EBC98C") else Color.parseColor("#D9A441")
        pieceFillPaint.shader = RadialGradient(cx, cy, radius, inner, outer, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, radius, pieceFillPaint)

        // 描边环
        pieceRingPaint.color = if (isRed) Color.parseColor("#B03A2E") else Color.parseColor("#7A5210")
        pieceRingPaint.strokeWidth = radius * 0.12f
        canvas.drawCircle(cx, cy, radius * 0.9f, pieceRingPaint)

        // 汉字：红方红字、黑方深字
        pieceTextPaint.color = if (isRed) Color.parseColor("#C0392B") else Color.parseColor("#3B2A00")
        pieceTextPaint.textSize = radius * 1.05f
        val fm = pieceTextPaint.fontMetrics
        val ty = cy - (fm.ascent + fm.descent) / 2f
        canvas.drawText(Piece.displayChar(piece), cx, ty, pieceTextPaint)
    }

    /** 选中高亮 + 合法落点。 */
    private fun drawSelectionAndTargets(canvas: Canvas) {
        // 合法落点
        for (m in legalTargets) {
            val (x, y) = pxOf(m.toRow, m.toCol)
            val targetPiece = board[m.toRow][m.toCol]
            if (Piece.isEmpty(targetPiece)) {
                canvas.drawCircle(x, y, cell * 0.14f, targetDotPaint)
            } else {
                canvas.drawCircle(x, y, cell * 0.5f, captureRingPaint)
            }
        }
        // 选中棋子
        selected?.let {
            val (x, y) = pxOf(it[0], it[1])
            drawBrackets(canvas, x, y, highlightPaint)
        }
    }

    /** AI 提示高亮（起止点方框）。 */
    private fun drawHint(canvas: Canvas) {
        val m = hintMove ?: return
        for ((r, c) in listOf(Pair(m.fromRow, m.fromCol), Pair(m.toRow, m.toCol))) {
            val (x, y) = pxOf(r, c)
            canvas.drawCircle(x, y, cell * 0.5f, hintPaint)
        }
    }

    /** 交叉点四角括号高亮。 */
    private fun drawBrackets(canvas: Canvas, cx: Float, cy: Float, paint: Paint) {
        val half = cell * 0.5f
        val len = cell * 0.22f
        val l = cx - half; val t = cy - half; val r = cx + half; val b = cy + half
        // 左上
        canvas.drawLine(l, t, l + len, t, paint); canvas.drawLine(l, t, l, t + len, paint)
        // 右上
        canvas.drawLine(r - len, t, r, t, paint); canvas.drawLine(r, t, r, t + len, paint)
        // 左下
        canvas.drawLine(l, b - len, l, b, paint); canvas.drawLine(l, b, l + len, b, paint)
        // 右下
        canvas.drawLine(r - len, b, r, b, paint); canvas.drawLine(r, b - len, r, b, paint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics(width, height)
            val gx = ((event.x - originX) / cell).roundToInt()
            val gy = ((event.y - originY) / cell).roundToInt()
            if (gx in 0 until BOARD_COLS && gy in 0 until BOARD_ROWS) {
                // 命中判定：距交叉点在半径内
                val dx = event.x - px(gx)
                val dy = event.y - py(gy)
                if (dx * dx + dy * dy <= (cell * 0.5f) * (cell * 0.5f)) {
                    val logicalCol = if (flipped) BOARD_COLS - 1 - gx else gx
                    val logicalRow = if (flipped) BOARD_ROWS - 1 - gy else gy
                    onPointTap?.invoke(logicalRow, logicalCol)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
