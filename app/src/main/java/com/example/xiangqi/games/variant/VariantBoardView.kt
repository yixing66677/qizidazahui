package com.example.xiangqi.games.variant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View

import com.example.xiangqi.i18n.I18n

/**
 * 通用变体棋盘：根据引擎返回的 FEN 绘制任意行列棋盘与棋子；
 * 合法性完全由引擎（Fairy-Stockfish）提供的合法着法列表决定。
 */
class VariantBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null
) : View(context, attrs) {

    var rows: Int = 8
        private set
    var cols: Int = 8
        private set
    private var cells: Array<Array<String>> = Array(8) { Array(8) { "" } }
    var useKanji: Boolean = false
        set(value) {
            field = value
            invalidate()
        }
    var variantId: String = ""
        set(value) {
            field = value
            useKanji = VariantPieceStyles.useKanji(value)
            invalidate()
        }
    var selected: Pair<Int, Int>? = null
    var targets: Set<Pair<Int, Int>> = emptySet()
    var onSquareTap: ((Int, Int) -> Unit)? = null
    /** 是否翻转棋盘 180°（翻转后黑方在下、白方在上，棋子文字保持正向便于阅读）。 */
    var flipped: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    private val lightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F0D9B5") }
    private val darkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#B58863") }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFEB3B") }
    private val targetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#AA43A047") }
    private val whitePiecePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF8E7") }
    private val blackPiecePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#3B2A1A") }
    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#4E342E") }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55000000"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }

    /** 解析 FEN 的棋盘部分（如 rnbqkbnr/pppppppp/8/8/...）。 */
    fun setFen(fen: String) {
        val boardPart = fen.substringBefore(' ').let { it.substringBefore('[') }
        val rowStrings = boardPart.split('/').filter { it.isNotEmpty() }
        if (rowStrings.isEmpty()) return
        val parsedRows = ArrayList<ArrayList<String>>()
        var maxCols = 0
        for (rs in rowStrings) {
            val row = ArrayList<String>()
            var i = 0
            while (i < rs.length) {
                val ch = rs[i]
                if (ch.isDigit()) {
                    var num = ch - '0'
                    // 支持多位数空位（10 列以上棋盘）
                    while (i + 1 < rs.length && rs[i + 1].isDigit()) { i++; num = num * 10 + (rs[i] - '0') }
                    repeat(num) { row.add("") }
                } else if (ch == '+') {
                    if (i + 1 < rs.length) { row.add("+" + rs[i + 1]); i++ } else row.add("+")
                } else if (ch == '~') {
                    // Fairy-Stockfish FEN 用 ~ 后缀标记升变棋子，不能当成单独一格
                    if (row.isNotEmpty()) {
                        val last = row.size - 1
                        if (!row[last].endsWith("~")) row[last] = row[last] + "~"
                    }
                } else {
                    row.add(ch.toString())
                }
                i++
            }
            maxCols = maxOf(maxCols, row.size)
            parsedRows.add(row)
        }
        rows = parsedRows.size
        cols = maxCols.coerceAtLeast(1)
        cells = Array(rows) { r ->
            Array(cols) { c -> parsedRows[r].getOrElse(c) { "" } }
        }
        invalidate()
    }

    fun pieceAt(row: Int, col: Int): String =
        if (row in 0 until rows && col in 0 until cols) cells[row][col] else ""

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val cell = minOf(w / cols, h / rows).coerceAtLeast(1)
        setMeasuredDimension(w, h)
    }

    private fun metrics(): Triple<Float, Float, Float> {
        val cell = minOf(width.toFloat() / cols, height.toFloat() / rows)
        val ox = (width - cell * cols) / 2f
        val oy = (height - cell * rows) / 2f
        return Triple(cell, ox, oy)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val (cell, ox, oy) = metrics()
        if (cell <= 0f) return
        for (r in 0 until rows) {
            for (c in 0 until cols) {
                val vr = if (flipped) rows - 1 - r else r
                val vc = if (flipped) cols - 1 - c else c
                val left = ox + vc * cell
                val top = oy + vr * cell
                val rect = RectF(left, top, left + cell, top + cell)
                canvas.drawRect(rect, if ((vr + vc) % 2 == 0) lightPaint else darkPaint)
                if (selected == (r to c)) canvas.drawRect(rect, selPaint)
                if ((r to c) in targets) canvas.drawRect(rect, targetPaint)

                val piece = cells[r][c]
                if (piece.isNotEmpty()) drawPiece(canvas, piece, left + cell / 2f, top + cell / 2f, cell)
            }
        }
        // 网格线
        for (r in 0..rows) {
            val y = oy + r * cell
            canvas.drawLine(ox, y, ox + cols * cell, y, strokePaint)
        }
        for (c in 0..cols) {
            val x = ox + c * cell
            canvas.drawLine(x, oy, x, oy + rows * cell, strokePaint)
        }
    }

    private fun drawPiece(canvas: Canvas, piece: String, cx: Float, cy: Float, cell: Float) {
        if (piece == "*") {
            if (variantId == "duck") {
                // 鸭子棋的鸭子：淡黄色圆底 + “鸭”
                val duckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFE082") }
                canvas.drawCircle(cx, cy, cell * 0.36f, duckPaint)
                textPaint.color = Color.parseColor("#4E342E")
                val english = I18n.isEnglish(context)
                textPaint.textSize = cell * if (english) 0.26f else 0.44f
                canvas.drawText(if (english) "Duck" else "鸭", cx, cy + cell * 0.10f, textPaint)
            } else {
                // 墙格 / 已封锁格 / 蜗牛痕迹；特罗伊茨基等带墙棋盘需要明显区分
                canvas.drawRect(cx - cell * 0.5f, cy - cell * 0.5f, cx + cell * 0.5f, cy + cell * 0.5f, wallPaint)
                val wallLine = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#8D6E63"); style = Paint.Style.STROKE; strokeWidth = cell * 0.06f
                }
                canvas.drawLine(cx - cell * 0.32f, cy - cell * 0.32f, cx + cell * 0.32f, cy + cell * 0.32f, wallLine)
                canvas.drawLine(cx + cell * 0.32f, cy - cell * 0.32f, cx - cell * 0.32f, cy + cell * 0.32f, wallLine)
            }
            return
        }
        val base = piece.trimStart('+').trimEnd('~')
        val isUpper = base.firstOrNull()?.isUpperCase() == true
        val label = VariantPieceStyles.pieceLabel(variantId, piece)

        // 黑白棋 / Ataxx / 夹吃棋等：棋子就是纯色圆片，不应画成国际象棋兵形
        if (VariantPieceStyles.isPlainDisc(variantId)) {
            val radius = cell * 0.40f
            canvas.drawCircle(cx, cy, radius, if (isUpper) whitePiecePaint else blackPiecePaint)
            canvas.drawCircle(cx, cy, radius, strokePaint)
            // 给翻棋/夹吃棋一个很小的中心标记，便于区分棋子的归属同时不破坏观感
            val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = if (isUpper) Color.parseColor("#D7CCC8") else Color.parseColor("#795548")
            }
            canvas.drawCircle(cx, cy, radius * 0.28f, dot)
            return
        }

        // 普通国际象棋体系用 Unicode 棋子符号（K/Q/R/B/N/P 且不是汉字系变种）
        // 疯狂象棋等变种的升变棋子 FEN 会带 ~ 后缀（如 Q~），应按原棋子形态显示而不是退化成圆牌。
        if (!useKanji && !piece.startsWith("+") && base.length == 1) {
            val chessGlyph = chessGlyph(base.firstOrNull(), isUpper)
            if (chessGlyph != null) {
                textPaint.color = if (isUpper) Color.parseColor("#FFFDF5") else Color.BLACK
                textPaint.textSize = cell * 0.72f
                if (isUpper) {
                    val outline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = cell * 0.035f
                        textAlign = Paint.Align.CENTER; typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
                    }
                    outline.textSize = cell * 0.72f
                    canvas.drawText(chessGlyph, cx, cy + cell * 0.25f, outline)
                }
                canvas.drawText(chessGlyph, cx, cy + cell * 0.25f, textPaint)
                return
            }
        }

        val radius = cell * 0.42f
        canvas.drawCircle(cx, cy, radius, if (isUpper) whitePiecePaint else blackPiecePaint)
        canvas.drawCircle(cx, cy, radius, strokePaint)
        val glyph = label.ifEmpty { "棋" }
        textPaint.color = if (isUpper) Color.parseColor("#111111") else Color.parseColor("#FFF8E7")
        textPaint.textSize = when {
            glyph.length >= 3 -> cell * 0.28f
            glyph.length == 2 -> cell * 0.36f
            else -> cell * 0.54f
        }
        canvas.drawText(glyph, cx, cy + cell * 0.19f, textPaint)
    }

    private fun chessGlyph(ch: Char?, upper: Boolean): String? {
        return when (ch?.uppercaseChar()) {
            'K' -> if (upper) "♔" else "♚"
            'Q' -> if (upper) "♕" else "♛"
            'R' -> if (upper) "♖" else "♜"
            'B' -> if (upper) "♗" else "♝"
            'N' -> if (upper) "♘" else "♞"
            'P' -> if (upper) "♙" else "♟"
            else -> null
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val (cell, ox, oy) = metrics()
            if (cell > 0f) {
                val vc = kotlin.math.floor(((event.x - ox) / cell).toDouble()).toInt()
                val vr = kotlin.math.floor(((event.y - oy) / cell).toDouble()).toInt()
                if (vr in 0 until rows && vc in 0 until cols) {
                    // 翻转时屏幕显示格 → 引擎原始格；未翻转时直接相等
                    val r = if (flipped) rows - 1 - vr else vr
                    val c = if (flipped) cols - 1 - vc else vc
                    onSquareTap?.invoke(r, c)
                }
            }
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