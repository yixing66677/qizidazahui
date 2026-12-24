package com.example.xiangqi.games.bughouse

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.example.xiangqi.games.chess.ChessRule
import kotlin.math.floor
import kotlin.math.min

/**
 * Bughouse 专用棋盘 View。
 *
 * 视觉：深蓝金主题牌桌 + 胡桃木/黄铜外框 + 暖象牙/深海蓝格面 + cburnett 矢量棋子。
 * 交互：普通走法、空投目标、被将军、最近一步、选子和提示均使用分层高亮。
 */
class BughouseBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onPointTap: ((row: Int, col: Int) -> Unit)? = null

    var board: Array<CharArray> = ChessRule.initial().board
        set(v) { field = v; invalidate() }

    var flipped: Boolean = false
        set(v) { field = v; invalidate() }

    var selected: Pair<Int, Int>? = null
        set(v) { field = v; invalidate() }

    var legalTargets: List<BughouseMove.Normal> = emptyList()
        set(v) { field = v; invalidate() }

    var dropTargets: Set<Pair<Int, Int>> = emptySet()
        set(v) { field = v; invalidate() }

    var lastSquares: Set<Pair<Int, Int>> = emptySet()
        set(v) { field = v; invalidate() }

    var hintMove: BughouseMove? = null
        set(v) { field = v; invalidate() }

    var inCheck: Boolean = false
        set(v) { field = v; invalidate() }

    var checkWhite: Boolean = true
        set(v) { field = v; invalidate() }

    private var cell = 0f
    private var originX = 0f
    private var originY = 0f

    private val density = resources.displayMetrics.density

    private val lightSquare = Color.parseColor("#EFE3CB")
    private val lightSquareAlt = Color.parseColor("#E9DBC0")
    private val darkSquare = Color.parseColor("#31536A")
    private val darkSquareAlt = Color.parseColor("#29485E")

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sheenPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frameEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val boardClipPath = Path()
    private val rectF = RectF()
    private val srcRect = Rect()

    private val piecePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pieceShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#40060A12")
    }
    private val pieceFallbackBg = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pieceFallbackRing = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val pieceFallbackText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val pieceBitmaps = HashMap<Char, Bitmap>()
    private var piecesLoadAttempted = false

    private val lastFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3CFFD166")
    }
    private val lastStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8CFFD166"); style = Paint.Style.STROKE
    }
    private val checkPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val checkRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2FF5C5C"); style = Paint.Style.STROKE
    }
    private val selGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55FFC857"); style = Paint.Style.STROKE
    }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFE39A"); style = Paint.Style.STROKE
    }
    private val selFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3DFFC857")
    }
    private val dotOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6685F5E6")
    }
    private val dotInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2D9FFF8")
    }
    private val captureGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#40FF6B6B"); style = Paint.Style.STROKE
    }
    private val capturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2FF7A70"); style = Paint.Style.STROKE
    }
    private val dropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3342E6CC")
    }
    private val dropStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B37FF7E8"); style = Paint.Style.STROKE
    }
    private val dropMarkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E6D8FFF9"); style = Paint.Style.STROKE
    }
    private val hintGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#55FFD166"); style = Paint.Style.STROKE
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFD166"); style = Paint.Style.STROKE
    }
    private val coordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.LEFT
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private fun symbol(p: Char): String = when (ChessRule.typeOf(p)) {
        'K' -> "♚"; 'Q' -> "♛"; 'R' -> "♜"; 'B' -> "♝"; 'N' -> "♞"; 'P' -> "♟"; else -> ""
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        val size = if (w > 0 && h > 0) min(w, h) else maxOf(w, h)
        setMeasuredDimension(size, size)
    }

    private fun computeMetrics() {
        // 留出约 3% 的牌桌外框，使棋盘更有立体感，同时几乎不损失格子尺寸。
        cell = min(width, height) / 8.26f
        originX = (width - 8f * cell) / 2f
        originY = (height - 8f * cell) / 2f
    }

    private fun drawCol(c: Int) = if (flipped) 7 - c else c
    private fun drawRow(r: Int) = if (flipped) 7 - r else r
    private fun px(dc: Int) = originX + dc * cell
    private fun py(dr: Int) = originY + dr * cell

    private fun ensurePiecesLoaded() {
        if (piecesLoadAttempted) return
        piecesLoadAttempted = true
        val chars = charArrayOf('K', 'Q', 'R', 'B', 'N', 'P', 'k', 'q', 'r', 'b', 'n', 'p')
        for (p in chars) {
            val white = ChessRule.isWhite(p)
            val name = (if (white) "w" else "b") + p.uppercaseChar()
            try {
                context.assets.open("bughouse/$name.png").use { ins ->
                    BitmapFactory.decodeStream(ins)?.let { pieceBitmaps[p] = it }
                }
            } catch (_: Exception) {
                // 资源缺失时回退到内置 Unicode 字形。
            }
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        ensurePiecesLoaded()
        drawFrame(canvas)
        drawBoard(canvas)
        drawLastMove(canvas)
        drawCheck(canvas)
        drawPieces(canvas)
        drawTargets(canvas)
        drawSelection(canvas)
        drawHint(canvas)
    }

    private fun drawFrame(canvas: Canvas) {
        val frame = cell * 0.13f
        val l = originX - frame
        val t = originY - frame
        val r = originX + 8f * cell + frame
        val b = originY + 8f * cell + frame
        val corner = cell * 0.16f

        // 外投影
        fillPaint.color = Color.parseColor("#66050A12")
        canvas.drawRoundRect(l + cell * 0.02f, t + cell * 0.055f, r + cell * 0.02f, b + cell * 0.075f, corner, corner, fillPaint)

        // 金属木框渐变
        framePaint.shader = LinearGradient(
            l, t, r, b,
            intArrayOf(Color.parseColor("#7D684B"), Color.parseColor("#3A3027"),
                Color.parseColor("#1C1D26"), Color.parseColor("#5F513D")),
            floatArrayOf(0f, 0.38f, 0.7f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(l, t, r, b, corner, corner, framePaint)
        framePaint.shader = null

        frameEdgePaint.color = Color.parseColor("#99D3AE66")
        frameEdgePaint.strokeWidth = density * 1.1f
        canvas.drawRoundRect(l + density * 0.7f, t + density * 0.7f, r - density * 0.7f, b - density * 0.7f, corner, corner, frameEdgePaint)
    }

    private fun drawBoard(canvas: Canvas) {
        val boardRadius = cell * 0.07f
        rectF.set(originX, originY, originX + 8f * cell, originY + 8f * cell)
        boardClipPath.reset()
        boardClipPath.addRoundRect(rectF, boardRadius, boardRadius, Path.Direction.CW)
        val save = canvas.save()
        canvas.clipPath(boardClipPath)

        for (r in 0..7) for (c in 0..7) {
            val light = (r + c) % 2 == 0
            fillPaint.color = when {
                light && r < 4 -> lightSquare
                light -> lightSquareAlt
                r < 4 -> darkSquare
                else -> darkSquareAlt
            }
            val left = px(drawCol(c))
            val top = py(drawRow(r))
            canvas.drawRect(left, top, left + cell + 0.5f, top + cell + 0.5f, fillPaint)
        }

        // 格面柔光：左上略亮、右下略沉，提升材质层次。
        sheenPaint.shader = LinearGradient(
            originX, originY, originX + 8f * cell, originY + 8f * cell,
            intArrayOf(Color.parseColor("#22FFFFFF"), Color.parseColor("#00FFFFFF"),
                Color.parseColor("#1A030812")),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRect(originX, originY, originX + 8f * cell, originY + 8f * cell, sheenPaint)
        sheenPaint.shader = null
        canvas.restoreToCount(save)

        // 内沿阴影线
        frameEdgePaint.color = Color.parseColor("#B3060B14")
        frameEdgePaint.strokeWidth = cell * 0.055f
        canvas.drawRoundRect(rectF, boardRadius, boardRadius, frameEdgePaint)

        drawCoordinates(canvas)
    }

    private fun drawCoordinates(canvas: Canvas) {
        coordPaint.textSize = cell * 0.20f
        for (dc in 0..7) {
            val logicalCol = if (flipped) 7 - dc else dc
            val label = ('a' + logicalCol).toString()
            val x = originX + dc * cell + cell * 0.075f
            val y = originY + 8f * cell - cell * 0.075f
            coordPaint.color = if ((7 + dc) % 2 == 0) Color.parseColor("#99263E50") else Color.parseColor("#99806D4E")
            canvas.drawText(label, x, y, coordPaint)
        }
        for (dr in 0..7) {
            val logicalRow = if (flipped) 7 - dr else dr
            val label = (8 - logicalRow).toString()
            val x = originX + cell * 0.075f
            val y = originY + dr * cell + cell * 0.23f
            coordPaint.color = if (dr % 2 == 0) Color.parseColor("#99806D4E") else Color.parseColor("#99263E50")
            canvas.drawText(label, x, y, coordPaint)
        }
    }

    private fun drawLastMove(canvas: Canvas) {
        lastStrokePaint.strokeWidth = cell * 0.035f
        val inset = cell * 0.055f
        for ((r, c) in lastSquares) {
            if (r !in 0..7 || c !in 0..7) continue
            val left = px(drawCol(c)) + inset
            val top = py(drawRow(r)) + inset
            rectF.set(left, top, left + cell - inset * 2, top + cell - inset * 2)
            val radius = cell * 0.13f
            canvas.drawRoundRect(rectF, radius, radius, lastFillPaint)
            canvas.drawRoundRect(rectF, radius, radius, lastStrokePaint)
        }
    }

    private fun drawCheck(canvas: Canvas) {
        if (!inCheck) return
        val king = if (checkWhite) 'K' else 'k'
        outer@ for (r in 0..7) {
            for (c in 0..7) {
                if (board[r][c] == king) {
                    val left = px(drawCol(c))
                    val top = py(drawRow(r))
                    val cx = left + cell / 2f
                    val cy = top + cell / 2f
                    checkPaint.shader = RadialGradient(
                        cx, cy, cell * 0.7f,
                        intArrayOf(Color.parseColor("#D9E53935"), Color.parseColor("#59E53935"), Color.parseColor("#00E53935")),
                        floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP
                    )
                    canvas.drawRect(left, top, left + cell, top + cell, checkPaint)
                    checkPaint.shader = null
                    checkRingPaint.strokeWidth = cell * 0.055f
                    rectF.set(left + cell * 0.06f, top + cell * 0.06f, left + cell * 0.94f, top + cell * 0.94f)
                    canvas.drawRoundRect(rectF, cell * 0.12f, cell * 0.12f, checkRingPaint)
                    break@outer
                }
            }
        }
    }

    private fun drawPieces(canvas: Canvas) {
        srcRect.set(0, 0, 1, 1)
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (ChessRule.isEmpty(p)) continue
            val left = px(drawCol(c))
            val top = py(drawRow(r))
            val cx = left + cell / 2f
            val cy = top + cell / 2f
            val bmp = pieceBitmaps[p]
            if (bmp != null) {
                val size = cell * 0.86f
                // 轻微底座投影，让棋子在格面上“立起来”。
                canvas.drawOval(
                    cx - cell * 0.28f, cy + cell * 0.30f,
                    cx + cell * 0.28f, cy + cell * 0.40f,
                    pieceShadowPaint
                )
                rectF.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
                canvas.drawBitmap(bmp, null, rectF, piecePaint)
            } else {
                drawFallbackPiece(canvas, cx, cy, cell * 0.40f, p)
            }
        }
    }

    private fun drawFallbackPiece(canvas: Canvas, cx: Float, cy: Float, radius: Float, p: Char) {
        val white = ChessRule.isWhite(p)
        canvas.drawCircle(cx + radius * 0.07f, cy + radius * 0.10f, radius, pieceShadowPaint)
        pieceFallbackBg.color = if (white) Color.parseColor("#FAF7EF") else Color.parseColor("#202632")
        canvas.drawCircle(cx, cy, radius, pieceFallbackBg)
        pieceFallbackRing.color = if (white) Color.parseColor("#A08B6E") else Color.parseColor("#7DC8D9")
        pieceFallbackRing.strokeWidth = radius * 0.10f
        canvas.drawCircle(cx, cy, radius, pieceFallbackRing)
        pieceFallbackText.color = if (white) Color.parseColor("#1D2430") else Color.parseColor("#FFF4DC")
        pieceFallbackText.textSize = radius * 1.4f
        val fm = pieceFallbackText.fontMetrics
        canvas.drawText(symbol(p), cx, cy - (fm.ascent + fm.descent) / 2f, pieceFallbackText)
    }

    private fun drawTargets(canvas: Canvas) {
        for (m in legalTargets) {
            val left = px(drawCol(m.toCol))
            val top = py(drawRow(m.toRow))
            val cx = left + cell / 2f
            val cy = top + cell / 2f
            val target = board[m.toRow][m.toCol]
            val moving = board[m.move.fromRow][m.move.fromCol]
            val isEnPassant = ChessRule.typeOf(moving) == 'P' &&
                m.move.fromCol != m.toCol && ChessRule.isEmpty(target)
            if (ChessRule.isEmpty(target) && !isEnPassant) {
                canvas.drawCircle(cx, cy, cell * 0.29f, dotOuterPaint)
                canvas.drawCircle(cx, cy, cell * 0.13f, dotInnerPaint)
            } else {
                val radius = cell * 0.43f
                captureGlowPaint.strokeWidth = cell * 0.14f
                capturePaint.strokeWidth = cell * 0.06f
                canvas.drawCircle(cx, cy, radius, captureGlowPaint)
                canvas.drawCircle(cx, cy, radius, capturePaint)
            }
        }
        if (dropTargets.isNotEmpty()) {
            dropStrokePaint.strokeWidth = cell * 0.055f
            dropMarkPaint.strokeWidth = cell * 0.06f
            dropMarkPaint.strokeCap = Paint.Cap.ROUND
            for ((r, c) in dropTargets) {
                val left = px(drawCol(c))
                val top = py(drawRow(r))
                val inset = cell * 0.13f
                val radius = cell * 0.13f
                rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
                canvas.drawRoundRect(rectF, radius, radius, dropFillPaint)
                canvas.drawRoundRect(rectF, radius, radius, dropStrokePaint)
                val cx = left + cell / 2f
                val cy = top + cell / 2f
                val arm = cell * 0.11f
                canvas.drawLine(cx - arm, cy, cx + arm, cy, dropMarkPaint)
                canvas.drawLine(cx, cy - arm, cx, cy + arm, dropMarkPaint)
            }
        }
    }

    private fun drawSelection(canvas: Canvas) {
        val sel = selected ?: return
        val left = px(drawCol(sel.second))
        val top = py(drawRow(sel.first))
        val inset = cell * 0.055f
        rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
        val radius = cell * 0.13f
        canvas.drawRoundRect(rectF, radius, radius, selFillPaint)
        selGlowPaint.strokeWidth = cell * 0.13f
        canvas.drawRoundRect(rectF, radius, radius, selGlowPaint)
        selPaint.strokeWidth = cell * 0.045f
        canvas.drawRoundRect(rectF, radius, radius, selPaint)
    }

    private fun drawHint(canvas: Canvas) {
        val hint = hintMove ?: return
        hintGlowPaint.strokeWidth = cell * 0.15f
        hintPaint.strokeWidth = cell * 0.05f
        fun mark(r: Int, c: Int) {
            val left = px(drawCol(c))
            val top = py(drawRow(r))
            val inset = cell * 0.07f
            rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
            val radius = cell * 0.14f
            canvas.drawRoundRect(rectF, radius, radius, hintGlowPaint)
            canvas.drawRoundRect(rectF, radius, radius, hintPaint)
        }
        when (hint) {
            is BughouseMove.Normal -> {
                mark(hint.move.fromRow, hint.move.fromCol)
                mark(hint.toRow, hint.toCol)
            }
            is BughouseMove.Drop -> mark(hint.row, hint.col)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            if (cell <= 0f) computeMetrics()
            if (cell <= 0f) return true
            val gx = floor((event.x - originX) / cell).toInt()
            val gy = floor((event.y - originY) / cell).toInt()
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