package com.example.xiangqi.games.shogi

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.ceil
import kotlin.math.min
import kotlin.math.sin

/**
 * 将棋棋盘 View：桧木棋盘 + 开源 3D 立体棋子 + 两侧持驹盘 + 落点/升变/最近一步高亮。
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
    private var handGap = 0f
    private var framePad = 0f

    private val density = resources.displayMetrics.density
    private val rectF = RectF()
    private val path = Path()

    private val boardPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        color = Color.WHITE
    }
    private val boardInsetPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#22351C0B")
        style = Paint.Style.STROKE
    }
    private var cachedWood: Bitmap? = null
    private var cachedWoodSize = 0

    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#7A3E1B0A"); style = Paint.Style.STROKE
    }
    private val starPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D93A1D0B")
    }
    private val coordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.RIGHT
        typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
    }

    private val framePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val frameEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handPanelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val handEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val handAccentPaint = Paint(Paint.ANTI_ALIAS_FLAG)

    private val piecePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pieceBitmaps = HashMap<String, Bitmap>()
    private var piecesLoadAttempted = false

    // 后手统一染成冷青色（与左侧持驹栏青色标记呼应）；先手保留原木象牙色。
    // 纯线性矩阵不会把黑色毛笔字提亮，只改变浅木底与侧面木色。
    private val gotePieceFilter = ColorMatrixColorFilter(
        floatArrayOf(
            0.62f, 0.06f, 0.00f, 0f, 0f,
            0.05f, 0.85f, 0.05f, 0f, 0f,
            0.10f, 0.20f, 1.00f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f
        )
    )

    private val lastFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#45FFC857")
    }
    private val lastStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#99FFE39A"); style = Paint.Style.STROKE
    }
    private val selFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3DFFC857")
    }
    private val selGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5CFFD166"); style = Paint.Style.STROKE
    }
    private val selPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFE39A"); style = Paint.Style.STROKE
    }
    private val dotOuterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#661A9C86")
    }
    private val dotInnerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F218A085")
    }
    private val dotRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCFFF6D8")
    }
    private val captureGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#40E04A4A"); style = Paint.Style.STROKE
    }
    private val capturePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2E85B4F"); style = Paint.Style.STROKE
    }
    private val dropFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3330C6AA")
    }
    private val dropStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CC7FF7E8"); style = Paint.Style.STROKE
    }
    private val badgeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E62A190D")
    }
    private val badgeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#CCFFE39A"); style = Paint.Style.STROKE
    }
    private val badgeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFF2D6"); textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }

    private val handOrder = charArrayOf(
        ShogiRule.ROOK, ShogiRule.BISHOP, ShogiRule.GOLD,
        ShogiRule.SILVER, ShogiRule.KNIGHT, ShogiRule.LANCE, ShogiRule.PAWN
    )

    private fun ensurePiecesLoaded() {
        if (piecesLoadAttempted) return
        piecesLoadAttempted = true
        val codes = arrayOf(
            "0FU", "0KY", "0KE", "0GI", "0KI", "0KA", "0HI",
            "0OU", "0TO", "0NY", "0NK", "0NG", "0UM", "0RY"
        )
        for (code in codes) {
            try {
                context.assets.open("shogi/$code.png").use { ins ->
                    BitmapFactory.decodeStream(ins)?.let { pieceBitmaps[code] = it }
                }
            } catch (_: Exception) {
                // 资源缺失时回退到文字棋子绘制。
            }
        }
    }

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

    private fun pieceAssetCode(p: Char, promoted: Boolean): String {
        val b = ShogiRule.base(p)
        return when (b) {
            ShogiRule.KING -> "0OU"
            ShogiRule.ROOK -> if (promoted) "0RY" else "0HI"
            ShogiRule.BISHOP -> if (promoted) "0UM" else "0KA"
            ShogiRule.GOLD -> "0KI"
            ShogiRule.SILVER -> if (promoted) "0NG" else "0GI"
            ShogiRule.KNIGHT -> if (promoted) "0NK" else "0KE"
            ShogiRule.LANCE -> if (promoted) "0NY" else "0KY"
            ShogiRule.PAWN -> if (promoted) "0TO" else "0FU"
            else -> "0FU"
        }
    }

    private fun handItems(hands: Map<Char, Int>): List<Pair<Char, Int>> {
        val out = ArrayList<Pair<Char, Int>>(handOrder.size)
        for (t in handOrder) {
            val n = hands[t] ?: 0
            if (n > 0) out.add(Pair(t, n))
        }
        return out
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.getSize(heightMeasureSpec))
    }

    private fun computeMetrics() {
        // 9 格棋盘 + 左右持驹盘（各 0.82 格）+ 间隔与外框，尽量把格子做大。
        cell = min(height / 9.24f, width / 11.0f)
        handW = cell * 0.82f
        handGap = cell * 0.07f
        framePad = cell * 0.11f
        boardLeft = (width - 9f * cell) / 2f
        boardTop = (height - 9f * cell) / 2f
    }

    // 逻辑坐标 → 绘制坐标（翻转时镜像）
    private fun drawCol(c: Int) = if (flipped) SHOGI_SIZE - 1 - c else c
    private fun drawRow(r: Int) = if (flipped) SHOGI_SIZE - 1 - r else r
    private fun cellLeft(dc: Int) = boardLeft + dc * cell
    private fun cellTop(dr: Int) = boardTop + dr * cell
    private fun boardRight() = boardLeft + 9f * cell
    private fun boardBottom() = boardTop + 9f * cell

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeMetrics()
        if (cell <= 0f) return
        ensurePiecesLoaded()

        drawFrame(canvas)
        drawHandPanels(canvas)
        drawBoard(canvas)
        drawLast(canvas)
        drawPieces(canvas)
        drawTargets(canvas)
        drawSelection(canvas)
        drawHands(canvas)
    }

    private fun drawFrame(canvas: Canvas) {
        val l = boardLeft - handGap - handW - framePad
        val t = boardTop - framePad
        val r = boardRight() + handGap + handW + framePad
        val b = boardBottom() + framePad
        val corner = cell * 0.16f

        framePaint.color = Color.parseColor("#59000000")
        canvas.drawRoundRect(l + cell * 0.02f, t + cell * 0.045f, r + cell * 0.02f, b + cell * 0.065f, corner, corner, framePaint)

        framePaint.shader = LinearGradient(
            l, t, r, b,
            intArrayOf(Color.parseColor("#805A2F"), Color.parseColor("#4B2C15"),
                Color.parseColor("#2E190B"), Color.parseColor("#6A4423")),
            floatArrayOf(0f, 0.36f, 0.72f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(l, t, r, b, corner, corner, framePaint)
        framePaint.shader = null

        frameEdgePaint.color = Color.parseColor("#99D9B36A")
        frameEdgePaint.strokeWidth = density * 1.1f
        canvas.drawRoundRect(l + density * 0.7f, t + density * 0.7f, r - density * 0.7f, b - density * 0.7f, corner, corner, frameEdgePaint)
    }

    private fun drawHandPanels(canvas: Canvas) {
        val top = boardTop
        val bottom = boardBottom()
        val corner = cell * 0.10f
        val panels = listOf(
            Pair(boardRight() + handGap, !flipped),
            Pair(boardLeft - handGap - handW, flipped)
        )
        for ((left, sente) in panels) {
            rectF.set(left, top, left + handW, bottom)
            handPanelPaint.shader = LinearGradient(
                left, top, left + handW, bottom,
                intArrayOf(Color.parseColor("#E2B574"), Color.parseColor("#C7924C")),
                null, Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(rectF, corner, corner, handPanelPaint)
            handPanelPaint.shader = null
            handEdgePaint.color = Color.parseColor("#995A3415")
            handEdgePaint.strokeWidth = cell * 0.025f
            canvas.drawRoundRect(rectF, corner, corner, handEdgePaint)
            // 顶部阵营色条：金=先手，青=后手。
            handAccentPaint.color = if (sente) Color.parseColor("#FFE39A") else Color.parseColor("#7FD4E8")
            rectF.set(left + cell * 0.16f, top + cell * 0.035f, left + handW - cell * 0.16f, top + cell * 0.085f)
            canvas.drawRoundRect(rectF, cell * 0.03f, cell * 0.03f, handAccentPaint)
        }
    }

    private fun ensureWoodTexture(sizePx: Int) {
        if (cachedWood != null && cachedWoodSize == sizePx) return
        if (sizePx <= 0) return
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        bg.shader = LinearGradient(
            0f, 0f, sizePx.toFloat(), sizePx.toFloat(),
            intArrayOf(Color.parseColor("#ECCA8B"), Color.parseColor("#D8A75C"), Color.parseColor("#C18A3E")),
            floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), bg)
        bg.shader = null

        // 细腻的桧木直纹，使用确定性曲线，避免每次重绘闪烁。
        val grain = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        val lines = 22
        for (i in 0 until lines) {
            val baseY = (i + 0.5f) * sizePx / lines
            val alpha = if (i % 3 == 0) 22 else 12
            grain.color = Color.argb(alpha, 92, 48, 14)
            grain.strokeWidth = if (i % 4 == 0) 1.6f else 1.0f
            val p = Path()
            p.moveTo(-sizePx * 0.05f, baseY)
            val step = sizePx / 5f
            for (k in 1..6) {
                val x = -sizePx * 0.05f + step * k
                val wave = sin((i * 1.7f + k * 1.31f)) * sizePx * 0.006f
                val midX = x - step / 2f
                val midWave = sin((i * 1.7f + k * 1.31f) + 1.0f) * sizePx * 0.008f
                p.quadTo(midX, baseY + midWave, x, baseY + wave)
            }
            c.drawPath(p, grain)
        }
        // 轻微高光，模拟桧木表面反光。
        val sheen = Paint(Paint.ANTI_ALIAS_FLAG)
        sheen.shader = LinearGradient(
            0f, 0f, sizePx.toFloat(), sizePx.toFloat(),
            intArrayOf(Color.parseColor("#24FFFFFF"), Color.parseColor("#00FFFFFF"), Color.parseColor("#18000000")),
            floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP
        )
        c.drawRect(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), sheen)
        cachedWood?.recycle()
        cachedWood = bmp
        cachedWoodSize = sizePx
    }

    private fun drawBoard(canvas: Canvas) {
        val sidePx = ceil(9f * cell).toInt().coerceAtLeast(1).coerceAtMost(1400)
        ensureWoodTexture(sidePx)
        rectF.set(boardLeft, boardTop, boardRight(), boardBottom())
        val wood = cachedWood
        if (wood != null) {
            // 必须保持不透明：此前这里与深色内阴影共用 paint，第二帧起 bitmap 会以 13% 透明度
            // 叠在深棕背景上，导致退出重进/重绘后棋盘整块发黑。
            boardPaint.color = Color.WHITE
            canvas.drawBitmap(wood, null, rectF, boardPaint)
        } else {
            boardPaint.color = Color.parseColor("#D9A95F")
            canvas.drawRect(rectF, boardPaint)
            boardPaint.color = Color.WHITE
        }

        // 棋盘四周内阴影（独立画笔，避免污染棋盘 bitmap 的透明度）。
        boardInsetPaint.strokeWidth = cell * 0.06f
        canvas.drawRect(rectF, boardInsetPaint)

        gridPaint.strokeWidth = (cell * 0.022f).coerceAtLeast(density * 1.05f)
        for (i in 0..9) {
            val x = boardLeft + i * cell
            val y = boardTop + i * cell
            canvas.drawLine(x, boardTop, x, boardBottom(), gridPaint)
            canvas.drawLine(boardLeft, y, boardRight(), y, gridPaint)
        }
        // 星位
        val stars = arrayOf(Pair(3, 3), Pair(3, 6), Pair(6, 3), Pair(6, 6))
        for ((gx, gy) in stars) {
            canvas.drawCircle(boardLeft + gx * cell, boardTop + gy * cell, cell * 0.052f, starPaint)
        }
        // 顶部文件号 9…1（随翻转方向变化），低调不抢棋子。
        coordPaint.textSize = cell * 0.16f
        coordPaint.color = Color.parseColor("#8C3A1B0A")
        for (dc in 0..8) {
            val fileNum = if (flipped) dc + 1 else 9 - dc
            val x = boardLeft + (dc + 1) * cell - cell * 0.045f
            val y = boardTop + cell * 0.183f
            canvas.drawText(fileNum.toString(), x, y, coordPaint)
        }
    }

    private fun cellRect(dc: Int, dr: Int): RectF {
        val left = cellLeft(dc)
        val top = cellTop(dr)
        rectF.set(left, top, left + cell, top + cell)
        return rectF
    }

    private fun drawLast(canvas: Canvas) {
        val m = lastMove ?: return
        val inset = cell * 0.055f
        lastStrokePaint.strokeWidth = cell * 0.032f
        fun mark(r: Int, c: Int) {
            val left = cellLeft(drawCol(c))
            val top = cellTop(drawRow(r))
            rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
            val radius = cell * 0.12f
            canvas.drawRoundRect(rectF, radius, radius, lastFillPaint)
            canvas.drawRoundRect(rectF, radius, radius, lastStrokePaint)
        }
        if (m.fromRow >= 0) mark(m.fromRow, m.fromCol)
        mark(m.toRow, m.toCol)
    }

    private fun drawPieces(canvas: Canvas) {
        for (r in 0 until SHOGI_SIZE) for (c in 0 until SHOGI_SIZE) {
            val p = state.board[r][c]
            if (p == ShogiRule.EMPTY) continue
            val dc = drawCol(c)
            val dr = drawRow(r)
            val sente = ShogiRule.isSente(p)
            val promoted = (r to c) in state.promoted
            val code = pieceAssetCode(p, promoted)
            val bmp = pieceBitmaps[code]
            val cx = cellLeft(dc) + cell / 2f
            val cy = cellTop(dr) + cell / 2f
            if (bmp != null) {
                val size = cell * 0.94f
                // 双方棋子都正对当前玩家，避免上家棋子倒置难读；阵营由颜色区分。
                piecePaint.colorFilter = if (sente) null else gotePieceFilter
                rectF.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
                canvas.drawBitmap(bmp, null, rectF, piecePaint)
                piecePaint.colorFilter = null
            } else {
                drawFallbackPiece(canvas, cx, cy, p, promoted, sente)
            }
        }
    }

    private fun drawFallbackPiece(
        canvas: Canvas, cx: Float, cy: Float, p: Char, promoted: Boolean, sente: Boolean
    ) {
        val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        // 资源缺失时的文字棋子回退：先手象牙木色，后手冷青色，同样保持正立。
        fill.color = if (sente) Color.parseColor("#F2DDA8") else Color.parseColor("#A9D6EC")
        val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            color = if (sente) Color.parseColor("#7A4B1A") else Color.parseColor("#3B6D86")
            strokeWidth = cell * 0.04f
        }
        val h = cell * 0.78f
        val w = cell * 0.62f
        rectF.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        val r = cell * 0.08f
        canvas.drawRoundRect(rectF, r, r, fill)
        canvas.drawRoundRect(rectF, r, r, edge)
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            textSize = cell * 0.62f
            color = if (promoted) Color.parseColor("#C62828") else Color.parseColor("#2A1B0E")
        }
        val fm = textPaint.fontMetrics
        canvas.drawText(kanji(p, promoted), cx, cy - (fm.ascent + fm.descent) / 2f, textPaint)
    }

    private fun drawTargets(canvas: Canvas) {
        selPaint.strokeWidth = cell * 0.045f
        for (m in legalTargets) {
            val dc = drawCol(m.toCol)
            val dr = drawRow(m.toRow)
            val cx = cellLeft(dc) + cell / 2f
            val cy = cellTop(dr) + cell / 2f
            val isEmpty = state.board[m.toRow][m.toCol] == ShogiRule.EMPTY
            if (m.fromRow < 0) {
                // 持驹打入目标：青绿色方框 + 中心小点。
                val left = cellLeft(dc)
                val top = cellTop(dr)
                val inset = cell * 0.12f
                rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
                val radius = cell * 0.13f
                canvas.drawRoundRect(rectF, radius, radius, dropFillPaint)
                dropStrokePaint.strokeWidth = cell * 0.05f
                canvas.drawRoundRect(rectF, radius, radius, dropStrokePaint)
                canvas.drawCircle(cx, cy, cell * 0.085f, dotInnerPaint)
                canvas.drawCircle(cx, cy, cell * 0.085f, dropStrokePaint)
            } else if (isEmpty) {
                canvas.drawCircle(cx, cy, cell * 0.27f, dotOuterPaint)
                canvas.drawCircle(cx, cy, cell * 0.145f, dotRimPaint)
                canvas.drawCircle(cx, cy, cell * 0.105f, dotInnerPaint)
            } else {
                val radius = cell * 0.42f
                captureGlowPaint.strokeWidth = cell * 0.13f
                capturePaint.strokeWidth = cell * 0.06f
                canvas.drawCircle(cx, cy, radius, captureGlowPaint)
                canvas.drawCircle(cx, cy, radius, capturePaint)
            }
        }
    }

    private fun drawSelection(canvas: Canvas) {
        val sel = selected ?: return
        val left = cellLeft(drawCol(sel[1]))
        val top = cellTop(drawRow(sel[0]))
        val inset = cell * 0.05f
        rectF.set(left + inset, top + inset, left + cell - inset, top + cell - inset)
        val radius = cell * 0.12f
        canvas.drawRoundRect(rectF, radius, radius, selFillPaint)
        selGlowPaint.strokeWidth = cell * 0.12f
        canvas.drawRoundRect(rectF, radius, radius, selGlowPaint)
        selPaint.strokeWidth = cell * 0.045f
        canvas.drawRoundRect(rectF, radius, radius, selPaint)
    }

    private fun handRowHeight(): Float = cell * 0.88f

    private fun handStartY(): Float = boardTop + cell * 0.13f

    /** 左右持子盘：默认右=先手、左=后手；翻转时交换。 */
    private fun drawHands(canvas: Canvas) {
        val rightX = boardRight() + handGap
        val leftX = boardLeft - handGap - handW
        val rightSente = !flipped
        drawOneHand(
            canvas,
            if (rightSente) state.senteHands else state.goteHands,
            rightX,
            rightSente
        )
        drawOneHand(
            canvas,
            if (rightSente) state.goteHands else state.senteHands,
            leftX,
            !rightSente
        )
    }

    private fun drawOneHand(canvas: Canvas, hands: Map<Char, Int>, panelLeft: Float, sente: Boolean) {
        val items = handItems(hands)
        val rowH = handRowHeight()
        val startY = handStartY()
        for ((idx, item) in items.withIndex()) {
            val piece = item.first
            val count = item.second
            val top = startY + idx * rowH
            val rowSel = selectedHand == piece && sente == state.senteToMove
            val rowLeft = panelLeft + cell * 0.055f
            val rowRight = panelLeft + handW - cell * 0.055f
            val rowRect = RectF(rowLeft, top + cell * 0.02f, rowRight, top + rowH - cell * 0.02f)
            val radius = cell * 0.10f
            if (rowSel) {
                val handSelFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#4DFFC857")
                }
                val handSelGlow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#5CFFD166")
                    style = Paint.Style.STROKE
                    strokeWidth = cell * 0.11f
                }
                val handSelStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.parseColor("#FFFFE39A")
                    style = Paint.Style.STROKE
                    strokeWidth = cell * 0.04f
                }
                canvas.drawRoundRect(rowRect, radius, radius, handSelFill)
                canvas.drawRoundRect(rowRect, radius, radius, handSelGlow)
                canvas.drawRoundRect(rowRect, radius, radius, handSelStroke)
            }

            val bmp = pieceBitmaps[pieceAssetCode(piece, false)]
            val cx = panelLeft + handW / 2f
            val cy = top + rowH / 2f + cell * 0.015f
            if (bmp != null) {
                val size = min(handW * 0.90f, rowH * 0.84f)
                piecePaint.colorFilter = if (sente) null else gotePieceFilter
                rectF.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f)
                canvas.drawBitmap(bmp, null, rectF, piecePaint)
                piecePaint.colorFilter = null
            } else {
                drawFallbackPiece(canvas, cx, cy, piece, false, sente)
            }

            if (count > 1 || count == 1) {
                val bx = rowRight - cell * 0.07f
                val by = top + rowH - cell * 0.10f
                val br = cell * 0.14f
                canvas.drawCircle(bx, by, br, badgeFillPaint)
                badgeStrokePaint.strokeWidth = cell * 0.025f
                canvas.drawCircle(bx, by, br, badgeStrokePaint)
                badgeTextPaint.textSize = cell * 0.20f
                val fm = badgeTextPaint.fontMetrics
                canvas.drawText(count.toString(), bx, by - (fm.ascent + fm.descent) / 2f, badgeTextPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action != MotionEvent.ACTION_DOWN) return true
        if (cell <= 0f) computeMetrics()
        val x = event.x
        val y = event.y
        if (x >= boardLeft && x < boardRight() && y >= boardTop && y < boardBottom()) {
            val gx = kotlin.math.floor((x - boardLeft) / cell).toInt()
            val gy = kotlin.math.floor((y - boardTop) / cell).toInt()
            if (gx in 0 until SHOGI_SIZE && gy in 0 until SHOGI_SIZE) {
                val logicalCol = if (flipped) SHOGI_SIZE - 1 - gx else gx
                val logicalRow = if (flipped) SHOGI_SIZE - 1 - gy else gy
                onCellTap?.invoke(logicalRow, logicalCol)
                performClick()
                return true
            }
        }
        val rightX = boardRight() + handGap
        if (x >= rightX && x < rightX + handW) {
            handleHandTap(!flipped, y)
            return true
        }
        val leftX = boardLeft - handGap - handW
        if (x >= leftX && x < boardLeft - handGap) {
            handleHandTap(flipped, y)
            return true
        }
        return true
    }

    private fun handleHandTap(sente: Boolean, y: Float) {
        val hands = if (sente) state.senteHands else state.goteHands
        val items = handItems(hands)
        val top = handStartY()
        val rowH = handRowHeight()
        if (y < top || y >= top + rowH * items.size) return
        val idx = kotlin.math.floor((y - top) / rowH).toInt()
        if (idx in items.indices) {
            onHandTap?.invoke(items[idx].first, sente)
            performClick()
        }
    }

    override fun performClick(): Boolean { super.performClick(); return true }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        cachedWood?.recycle()
        cachedWood = null
        cachedWoodSize = 0
    }
}