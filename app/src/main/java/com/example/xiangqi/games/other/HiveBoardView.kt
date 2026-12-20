package com.example.xiangqi.games.other

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** 昆虫棋棋盘视图：六角蜂巢棋盘 + 底部一排 11 枚待放棋子（当前行动方）。 */
class HiveBoardView(context: Context) : View(context) {
    var state: HiveState? = null
    var selectedReserve: Int = -1
    var selectedBoard: Int = -1
    var highlights: Set<Hex> = emptySet()
    var onCellTap: ((Hex) -> Unit)? = null
    var onReserveTap: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val path = Path()
    private val cellRadius = FloatArray(8)
    private var hexSize = 24f
    private var originX = 0f
    private var originY = 0f
    private var reserveTop = 0f
    private var chipR = 14f

    private val colHumanFill = Color.parseColor("#FFF8E1")
    private val colHumanStroke = Color.parseColor("#8D6E63")
    private val colHumanText = Color.parseColor("#4E342E")
    private val colAiFill = Color.parseColor("#37474F")
    private val colAiStroke = Color.parseColor("#B0BEC5")
    private val colAiText = Color.parseColor("#ECEFF1")

    init { setWillNotDraw(false) }

    private fun dp(v: Float) = v * density

    fun update(s: HiveState, selReserve: Int, selBoard: Int, hl: Set<Hex>) {
        state = s; selectedReserve = selReserve; selectedBoard = selBoard; highlights = hl
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    private fun screenPos(c: Hex, size: Float, cx: Float, cy: Float): Pair<Float, Float> {
        val x = cx + size * sqrt(3f) * (c.q + c.r / 2f)
        val y = cy + size * 1.5f * c.r
        return x to y
    }

    private fun computeLayout() {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        reserveTop = max(0f, h - dp(58f))
        chipR = min(dp(17f), (reserveTop) * 0.30f).coerceAtLeast(dp(10f))
        val s = state
        val pts = ArrayList<Hex>()
        if (s != null) {
            for (k in s.cells.keys) pts.add(Hex.ofKey(k))
            if (pts.isEmpty()) pts.add(Hex(0, 0))
        } else pts.add(Hex(0, 0))
        pts.addAll(highlights)
        // 把原点也纳入范围，避免开局棋盘跳动太大
        var minUx = Float.MAX_VALUE; var maxUx = -Float.MAX_VALUE
        var minUy = Float.MAX_VALUE; var maxUy = -Float.MAX_VALUE
        val k3 = sqrt(3f)
        for (c in pts) {
            val ux = k3 * (c.q + c.r / 2f)
            val uy = 1.5f * c.r
            if (ux < minUx) minUx = ux; if (ux > maxUx) maxUx = ux
            if (uy < minUy) minUy = uy; if (uy > maxUy) maxUy = uy
        }
        val rangeX = maxUx - minUx + k3
        val rangeY = maxUy - minUy + 2.1f
        val availW = w - dp(16f)
        val availH = reserveTop - dp(12f)
        hexSize = min(availW / rangeX, availH / rangeY).coerceIn(dp(10f), dp(54f))
        val midUx = (minUx + maxUx) / 2f; val midUy = (minUy + maxUy) / 2f
        originX = w / 2f - hexSize * midUx
        originY = reserveTop / 2f - hexSize * midUy
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeLayout()
        val s = state ?: return
        val w = width.toFloat(); val h = height.toFloat()
        // 底栏背景
        fill.style = Paint.Style.FILL
        fill.color = Color.parseColor("#66000000")
        canvas.drawRect(0f, reserveTop, w, h, fill)
        stroke.color = Color.parseColor("#55FFFFFF"); stroke.strokeWidth = dp(1f)
        canvas.drawLine(0f, reserveTop, w, reserveTop, stroke)
        // 高亮可落子/可走格
        for (c in highlights) {
            val (x, y) = screenPos(c, hexSize, originX, originY)
            drawHex(canvas, x, y, hexSize * 0.96f)
            fill.color = Color.parseColor("#B3FFD54F")
            canvas.drawPath(path, fill)
            stroke.color = Color.parseColor("#FF8F00"); stroke.strokeWidth = dp(2f)
            canvas.drawPath(path, stroke)
        }
        // 已占格与棋子
        for ((k, stack) in s.cells) {
            val c = Hex.ofKey(k)
            val (x, y) = screenPos(c, hexSize, originX, originY)
            drawHex(canvas, x, y, hexSize * 0.96f)
            fill.color = Color.parseColor("#F3E5C0")
            canvas.drawPath(path, fill)
            stroke.color = Color.parseColor("#A1887F"); stroke.strokeWidth = dp(1.2f)
            canvas.drawPath(path, stroke)
        }
        for ((k, stack) in s.cells) {
            val c = Hex.ofKey(k)
            val (x, y) = screenPos(c, hexSize, originX, originY)
            drawStack(canvas, stack, x, y)
        }
        // 底部待放棋子
        val seat = s.turn
        val slotW = w / 11f
        val cy = (reserveTop + h) / 2f
        for (i in 0 until 11) {
            val id = seat * HiveRules.PER_PLAYER + i
            val cx = slotW * (i + 0.5f)
            val onBoard = s.pos[id] != null
            if (onBoard) {
                // 已出场的棋子留淡影
                stroke.color = Color.parseColor("#33FFFFFF"); stroke.strokeWidth = dp(1.2f)
                stroke.pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(3f)), 0f)
                canvas.drawCircle(cx, cy, chipR * 0.9f, stroke)
                stroke.pathEffect = null
                continue
            }
            val selected = id == selectedReserve
            if (selected) {
                stroke.color = Color.parseColor("#FFC107"); stroke.strokeWidth = dp(2.5f)
                canvas.drawCircle(cx, cy, chipR + dp(3f), stroke)
            }
            drawPiece(canvas, id, cx, cy, chipR)
        }
    }

    private fun drawHex(canvas: Canvas, cx: Float, cy: Float, r: Float) {
        path.reset()
        for (i in 0 until 6) {
            val ang = Math.toRadians((60 * i + 30).toDouble())
            val px = cx + r * Math.cos(ang).toFloat()
            val py = cy + r * Math.sin(ang).toFloat()
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        path.close()
    }

    private fun drawStack(canvas: Canvas, stack: List<Int>, x: Float, y: Float) {
        val r = hexSize * 0.64f
        val n = stack.size
        for (i in 0 until n) {
            val isTop = i == n - 1
            val off = if (n == 1) 0f else (i - (n - 1) / 2f) * r * 0.22f
            val px = x + off; val py = y - off * 0.8f
            drawPiece(canvas, stack[i], px, py, r, isTop)
        }
        val top = stack.last()
        if (selectedBoard == top) {
            val off = if (n == 1) 0f else ((n - 1) - (n - 1) / 2f) * r * 0.22f
            stroke.color = Color.parseColor("#FFC107"); stroke.strokeWidth = dp(2.5f)
            canvas.drawCircle(x + off, y - off * 0.8f, r + dp(2.5f), stroke)
        }
        if (n > 1) {
            val bx = x + r * 0.62f; val by = y + r * 0.55f
            fill.color = Color.parseColor("#FF6F00")
            canvas.drawCircle(bx, by, r * 0.34f, fill)
            text.color = Color.WHITE; text.textSize = r * 0.42f
            canvas.drawText(n.toString(), bx, by - (text.descent() + text.ascent()) / 2f, text)
        }
    }

    private fun drawPiece(canvas: Canvas, id: Int, cx: Float, cy: Float, r: Float, top: Boolean = true) {
        val seat = HiveRules.ownerOf(id)
        val fillCol = if (seat == 0) colHumanFill else colAiFill
        val strokeCol = if (seat == 0) colHumanStroke else colAiStroke
        val textCol = if (seat == 0) colHumanText else colAiText
        // 阴影
        fill.color = Color.parseColor("#55000000")
        canvas.drawCircle(cx + dp(1.2f), cy + dp(1.8f), r, fill)
        fill.color = fillCol
        canvas.drawCircle(cx, cy, r, fill)
        stroke.color = strokeCol; stroke.strokeWidth = dp(1.4f)
        canvas.drawCircle(cx, cy, r, stroke)
        // 内圈细线
        stroke.color = if (seat == 0) Color.parseColor("#338D6E63") else Color.parseColor("#33FFFFFF")
        stroke.strokeWidth = dp(1f)
        canvas.drawCircle(cx, cy, r * 0.80f, stroke)
        if (top) {
            text.color = textCol
            text.textSize = r * 0.95f
            val ch = if (com.example.xiangqi.i18n.I18n.isEnglish(context)) {
                when (HiveRules.typeOf(id)) {
                    HiveRules.Q -> "Q"; HiveRules.S -> "S"; HiveRules.B -> "B"; HiveRules.G -> "G"; else -> "A"
                }
            } else HiveRules.typeChar(HiveRules.typeOf(id))
            canvas.drawText(ch, cx, cy - (text.descent() + text.ascent()) / 2f, text)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            val s = state ?: return true
            computeLayout()
            val x = event.x; val y = event.y
            val h = height.toFloat(); val w = width.toFloat()
            if (y >= reserveTop) {
                val idx = (x / (w / 11f)).toInt().coerceIn(0, 10)
                val id = s.turn * HiveRules.PER_PLAYER + idx
                if (s.pos[id] == null && onReserveTap != null) {
                    performClick()
                    onReserveTap?.invoke(id)
                }
                return true
            }
            // 棋盘：先看高亮格，再看已占格
            var bestKey: Int? = null; var bestDist = Float.MAX_VALUE
            val candidates = ArrayList<Hex>()
            candidates.addAll(highlights)
            for (k in s.cells.keys) candidates.add(Hex.ofKey(k))
            for (c in candidates) {
                val (cx, cy) = screenPos(c, hexSize, originX, originY)
                val d = (cx - x) * (cx - x) + (cy - y) * (cy - y)
                if (d < hexSize * hexSize * 0.95f && d < bestDist) {
                    bestDist = d; bestKey = Hex.key(c.q, c.r)
                }
            }
            if (bestKey != null) {
                performClick()
                onCellTap?.invoke(Hex.ofKey(bestKey))
            }
        }
        return true
    }

    override fun performClick(): Boolean = super.performClick()
}