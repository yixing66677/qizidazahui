package com.example.xiangqi.games.popular

import com.example.xiangqi.i18n.I18n
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.max
import kotlin.math.min

enum class SolitaireMode { SPIDER, KLONDIKE, FREECELL }

/**
 * 纸牌三合一视图：蜘蛛纸牌、纸牌接龙（克朗代克）、空当接龙（自由细胞）。
 * 全部采用“点选牌 → 点目标列/回收区”的操作，纯 Canvas 绘制。
 */
class SolitaireView(context: Context, val mode: SolitaireMode) : View(context) {

    private data class Card(val id: Int, var up: Boolean)
    private data class CardSnap(val id: Int, val up: Boolean)
    private data class SpiderSnap(val tab: List<List<CardSnap>>, val stock: List<CardSnap>, val completed: Int)
    private data class KlonSnap(val tab: List<List<CardSnap>>, val stock: List<CardSnap>, val waste: List<CardSnap>, val fnd: List<Int>)
    private data class FreeSnap(val tab: List<List<CardSnap>>, val free: List<CardSnap?>, val fnd: List<Int>)

    private val density = resources.displayMetrics.density
    private fun d(v: Float): Float = v * density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#14532D") }
    private val cardPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d(1.5f)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val smallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D9F2E0")
        textAlign = Paint.Align.CENTER
    }
    private val placeholderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#F2FFF4")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    }
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val rect = RectF()
    private val dst = RectF()
    private val path = Path()

    private val suits = charArrayOf('♠', '♥', '♦', '♣')
    private val rankNames = arrayOf("", "A", "2", "3", "4", "5", "6", "7", "8", "9", "10", "J", "Q", "K")

    var onStatus: ((String) -> Unit)? = null
    var statusText: String = ""
        private set

    private fun setStatus(s: String) {
        statusText = s
        onStatus?.invoke(s)
    }

    // ---------------- 状态 ----------------
    // 蜘蛛
    private var spTab = Array(10) { mutableListOf<Card>() }
    private var spStock = mutableListOf<Card>()
    private var spCompleted = 0
    private var spSuits = 1
    private var spSelCol = -1
    private var spSelIdx = -1
    private var spWon = false
    private val spUndo = ArrayDeque<SpiderSnap>()

    // 接龙
    private var klTab = Array(7) { mutableListOf<Card>() }
    private var klStock = mutableListOf<Card>()
    private var klWaste = mutableListOf<Card>()
    private var klFnd = IntArray(4)
    private var klSelSource = -1 // -1 无，0 废牌堆，1..7 桌面列
    private var klSelIdx = -1
    private var klWon = false
    private val klUndo = ArrayDeque<KlonSnap>()

    // 空当接龙
    private var frTab = Array(8) { mutableListOf<Card>() }
    private val frFree = arrayOfNulls<Card>(4)
    private var frFnd = IntArray(4)
    private var frSelKind = 0 // 0 无，1 桌面，2 单元格
    private var frSelCol = -1
    private var frSelIdx = -1
    private var frSelFree = -1
    private var frWon = false
    private val frUndo = ArrayDeque<FreeSnap>()

    // 布局缓存
    private var cw = 0f
    private var chh = 0f
    private var gap = 0f
    private var margin = 0f
    private var left = 0f
    private var cols = 0

    init {
        setBackgroundColor(Color.parseColor("#14532D"))
        when (mode) {
            SolitaireMode.SPIDER -> newSpider(1)
            SolitaireMode.KLONDIKE -> newKlondike()
            SolitaireMode.FREECELL -> newFreeCell()
        }
    }

    private fun Card.suit(): Int = SolitaireRules.suit(id)
    private fun Card.rank(): Int = SolitaireRules.rank(id)
    private fun isRed(id: Int): Boolean = SolitaireRules.isRed(id)

    private fun snap(list: List<Card>) = list.map { CardSnap(it.id, it.up) }
    private fun restore(list: List<CardSnap>) = list.map { Card(it.id, it.up) }.toMutableList()

    val currentSpiderSuits: Int get() = spSuits

    private fun encodeCards(list: List<Card>): String =
        list.joinToString(",") { "${it.id}:${if (it.up) 1 else 0}" }

    private fun decodeCards(s: String): List<Card>? {
        if (s.isBlank()) return emptyList()
        val out = ArrayList<Card>()
        for (part in s.split(",")) {
            val kv = part.split(":")
            if (kv.size != 2) return null
            val id = kv[0].toIntOrNull() ?: return null
            val up = kv[1].toIntOrNull() ?: return null
            if (id !in 0..51 || up !in 0..1) return null
            out.add(Card(id, up == 1))
        }
        return out
    }

    private fun encodeCols(cols: Array<MutableList<Card>>): String =
        cols.joinToString("/") { encodeCards(it) }

    private fun decodeCols(s: String, n: Int): Array<MutableList<Card>>? {
        val parts = s.split("/")
        if (parts.size != n) return null
        val out = Array(n) { mutableListOf<Card>() }
        for (i in 0 until n) {
            val col = decodeCards(parts[i]) ?: return null
            out[i].addAll(col)
        }
        return out
    }

    private fun decodeFnd(s: String): IntArray? {
        val parts = s.split(",")
        if (parts.size != 4) return null
        val out = IntArray(4)
        for (i in 0 until 4) {
            val v = parts[i].toIntOrNull() ?: return null
            if (v !in 0..13) return null
            out[i] = v
        }
        return out
    }

    fun saveState(): String {
        return when (mode) {
            SolitaireMode.SPIDER -> listOf(
                "SPIDER", spSuits.toString(), spCompleted.toString(), if (spWon) "1" else "0",
                encodeCols(spTab), encodeCards(spStock)
            ).joinToString("|")
            SolitaireMode.KLONDIKE -> listOf(
                "KLONDIKE", if (klWon) "1" else "0", encodeCols(klTab),
                encodeCards(klStock), encodeCards(klWaste), klFnd.joinToString(",")
            ).joinToString("|")
            SolitaireMode.FREECELL -> {
                val freeEnc = frFree.joinToString(",") { c -> c?.let { "${it.id}:${if (it.up) 1 else 0}" } ?: "-" }
                listOf(
                    "FREECELL", if (frWon) "1" else "0", encodeCols(frTab), freeEnc, frFnd.joinToString(",")
                ).joinToString("|")
            }
        }
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|")
            if (p.isEmpty() || p[0] != mode.name) return false
            when (mode) {
                SolitaireMode.SPIDER -> {
                    if (p.size < 6) return false
                    val suits = p[1].toIntOrNull() ?: return false
                    val completed = p[2].toIntOrNull() ?: return false
                    if (suits !in listOf(1, 2, 4) || completed !in 0..8) return false
                    val tab = decodeCols(p[4], 10) ?: return false
                    val stock = decodeCards(p[5]) ?: return false
                    spSuits = suits; spCompleted = completed; spWon = p[3] == "1"
                    spTab = tab; spStock = stock.toMutableList()
                    spSelCol = -1; spSelIdx = -1; spUndo.clear()
                    setStatus(spiderStatus()); invalidate(); return true
                }
                SolitaireMode.KLONDIKE -> {
                    if (p.size < 6) return false
                    val tab = decodeCols(p[2], 7) ?: return false
                    val stock = decodeCards(p[3]) ?: return false
                    val waste = decodeCards(p[4]) ?: return false
                    val fnd = decodeFnd(p[5]) ?: return false
                    klWon = p[1] == "1"
                    klTab = tab; klStock = stock.toMutableList(); klWaste = waste.toMutableList(); klFnd = fnd
                    klSelSource = -1; klSelIdx = -1; klUndo.clear()
                    setStatus(klStatus()); invalidate(); return true
                }
                SolitaireMode.FREECELL -> {
                    if (p.size < 5) return false
                    val tab = decodeCols(p[2], 8) ?: return false
                    val freeParts = p[3].split(",")
                    if (freeParts.size != 4) return false
                    val free = arrayOfNulls<Card>(4)
                    for (i in 0 until 4) {
                        val part = freeParts[i]
                        if (part == "-") { free[i] = null; continue }
                        val kv = part.split(":")
                        if (kv.size != 2) return false
                        val id = kv[0].toIntOrNull() ?: return false
                        val up = kv[1].toIntOrNull() ?: return false
                        if (id !in 0..51 || up !in 0..1) return false
                        free[i] = Card(id, up == 1)
                    }
                    val fnd = decodeFnd(p[4]) ?: return false
                    frWon = p[1] == "1"
                    frTab = tab
                    for (i in 0 until 4) frFree[i] = free[i]
                    frFnd = fnd
                    frSelKind = 0; frSelCol = -1; frSelIdx = -1; frSelFree = -1; frUndo.clear()
                    setStatus(frStatus()); invalidate(); return true
                }
            }
        } catch (_: Exception) {
            return false
        }
    }

    // ---------------- 新局 ----------------
    fun newSpider(suits: Int) {
        spSuits = when (suits) { 2 -> 2; 4 -> 4; else -> 1 }
        spTab = Array(10) { mutableListOf<Card>() }
        spStock.clear(); spCompleted = 0; spSelCol = -1; spSelIdx = -1; spWon = false
        spUndo.clear()
        val deck = ArrayList<Card>(104)
        for (set in 0 until 8) for (r in 0 until 13) {
            val suit = when (spSuits) {
                1 -> 0
                2 -> set % 2
                else -> set % 4
            }
            deck.add(Card(suit * 13 + r, false))
        }
        deck.shuffle()
        for (c in 0 until 10) {
            val count = if (c < 4) 6 else 5
            repeat(count) { j ->
                val card = deck.removeAt(deck.size - 1)
                card.up = (j == count - 1)
                spTab[c].add(card)
            }
        }
        while (deck.isNotEmpty()) spStock.add(deck.removeAt(deck.size - 1))
        setStatus(spiderStatus())
        invalidate()
    }

    fun newKlondike() {
        klTab = Array(7) { mutableListOf<Card>() }
        klStock.clear(); klWaste.clear(); klFnd = IntArray(4)
        klSelSource = -1; klSelIdx = -1; klWon = false
        klUndo.clear()
        val deck = (0 until 52).map { Card(it, false) }.shuffled().toMutableList()
        for (c in 0 until 7) {
            for (j in 0..c) {
                val card = deck.removeAt(deck.size - 1)
                card.up = (j == c)
                klTab[c].add(card)
            }
        }
        klStock.addAll(deck)
        setStatus(klStatus())
        invalidate()
    }

    fun newFreeCell() {
        frTab = Array(8) { mutableListOf<Card>() }
        for (i in 0 until 4) frFree[i] = null
        frFnd = IntArray(4)
        frSelKind = 0; frSelCol = -1; frSelIdx = -1; frSelFree = -1; frWon = false
        frUndo.clear()
        val deck = (0 until 52).map { Card(it, true) }.shuffled().toMutableList()
        for (c in 0 until 8) {
            val count = if (c < 4) 7 else 6
            repeat(count) { frTab[c].add(deck.removeAt(deck.size - 1)) }
        }
        setStatus(frStatus())
        invalidate()
    }

    private fun spiderStatus(): String {
        val names = when (spSuits) { 1 -> "单色"; 2 -> "双色"; else -> "四色" }
        return "蜘蛛纸牌·$names · 已完成 $spCompleted/8 · 发牌堆 ${spStock.size} 张"
    }

    private fun klStatus(): String {
        val done = klFnd.sum()
        return "纸牌接龙 · 已归位 $done/52 · 点发牌堆翻牌"
    }

    private fun frStatus(): String {
        val done = frFnd.sum()
        return "空当接龙 · 已归位 $done/52 · 点牌选中，再点目标位置"
    }

    // ---------------- 撤销 ----------------
    fun undo() {
        when (mode) {
            SolitaireMode.SPIDER -> {
                if (spUndo.isEmpty()) { setStatus("没有可撤销的步骤"); return }
                val s = spUndo.removeLast()
                spTab = Array(10) { restore(s.tab[it]) }
                spStock = restore(s.stock)
                spCompleted = s.completed
                spSelCol = -1; spSelIdx = -1; spWon = false
                setStatus(spiderStatus() + " · 已撤销")
            }
            SolitaireMode.KLONDIKE -> {
                if (klUndo.isEmpty()) { setStatus("没有可撤销的步骤"); return }
                val s = klUndo.removeLast()
                klTab = Array(7) { restore(s.tab[it]) }
                klStock = restore(s.stock)
                klWaste = restore(s.waste)
                klFnd = s.fnd.toIntArray()
                klSelSource = -1; klSelIdx = -1; klWon = false
                setStatus(klStatus() + " · 已撤销")
            }
            SolitaireMode.FREECELL -> {
                if (frUndo.isEmpty()) { setStatus("没有可撤销的步骤"); return }
                val s = frUndo.removeLast()
                frTab = Array(8) { restore(s.tab[it]) }
                for (i in 0 until 4) frFree[i] = s.free[i]?.let { Card(it.id, it.up) }
                frFnd = s.fnd.toIntArray()
                frSelKind = 0; frSelCol = -1; frSelIdx = -1; frSelFree = -1; frWon = false
                setStatus(frStatus() + " · 已撤销")
            }
        }
        invalidate()
    }

    // ---------------- 绘制 ----------------
    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        margin = d(3f)
        gap = d(2.5f)
        cols = when (mode) {
            SolitaireMode.SPIDER -> 10
            SolitaireMode.KLONDIKE -> 7
            SolitaireMode.FREECELL -> 8
        }
        // 横屏高度很有限：牌面不能只按宽度算（否则牌高超过整个 View 高度，底部牌列必被裁切）。
        // 同时受宽度和高度约束，保持标准扑克牌比例，并把整桌牌水平居中。
        val availW = (w - 2 * margin - (cols - 1) * gap).coerceAtLeast(d(40f))
        val cwByW = availW / cols
        val maxCardH = (h * 0.285f).coerceAtLeast(d(50f))
        cw = min(cwByW, maxCardH / 1.45f).coerceAtLeast(d(18f))
        chh = cw * 1.45f
        left = (w - (cols * cw + (cols - 1) * gap)) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)
        if (cw <= 0f) return
        when (mode) {
            SolitaireMode.SPIDER -> drawSpider(canvas)
            SolitaireMode.KLONDIKE -> drawKlondike(canvas)
            SolitaireMode.FREECELL -> drawFreeCell(canvas)
        }
    }

    private fun drawCard(canvas: Canvas, card: Card, x: Float, y: Float, selected: Boolean = false) {
        rect.set(x, y, x + cw, y + chh)
        val radius = cw * 0.085f

        // 轻微投影，让牌面有实体感
        cardPaint.shader = null
        cardPaint.style = Paint.Style.FILL
        cardPaint.color = Color.parseColor("#4D000000")
        canvas.drawRoundRect(rect.left + d(0.8f), rect.top + d(1.2f), rect.right + d(0.8f), rect.bottom + d(1.2f), radius, radius, cardPaint)

        cardPaint.color = Color.WHITE
        canvas.drawRoundRect(rect, radius, radius, cardPaint)

        path.reset()
        path.addRoundRect(rect, radius, radius, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(path)
        if (!card.up) {
            drawCardBack(canvas, rect, radius)
        } else {
            val bmp = GameArt.standardCardBitmap(context, card.rank(), card.suit())
            if (bmp != null) {
                val pad = cw * 0.012f
                dst.set(rect.left + pad, rect.top + pad, rect.right - pad, rect.bottom - pad)
                canvas.drawBitmap(bmp, null, dst, cardPaint)
            } else {
                // 素材异常时退回文字牌面，避免空白
                val red = isRed(card.id)
                val color = if (red) Color.parseColor("#C62828") else Color.parseColor("#222222")
                val rn = rankNames[card.rank()]
                val su = suits[card.suit()]
                textPaint.color = color
                textPaint.textAlign = Paint.Align.LEFT
                textPaint.textSize = cw * 0.36f
                canvas.drawText(rn, rect.left + cw * 0.09f, rect.top + chh * 0.30f, textPaint)
                textPaint.textAlign = Paint.Align.CENTER
                textPaint.textSize = cw * 0.45f
                canvas.drawText(su.toString(), rect.centerX(), rect.top + chh * 0.78f, textPaint)
            }
        }
        canvas.restore()

        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = if (selected) d(2.4f) else d(0.9f)
        strokePaint.color = if (selected) Color.parseColor("#FFC107") else Color.parseColor("#8A7660")
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
        if (selected) {
            strokePaint.strokeWidth = d(1.2f)
            strokePaint.color = Color.parseColor("#88FFE082")
            val glow = d(1.4f)
            canvas.drawRoundRect(RectF(rect.left - glow, rect.top - glow, rect.right + glow, rect.bottom + glow),
                radius + glow, radius + glow, strokePaint)
        }
    }

    /** 标准扑克牌牌背：深蓝菱格 + 金色内框与中心菱形，和斗地主/21 点的牌背风格统一。 */
    private fun drawCardBack(canvas: Canvas, rct: RectF, radius: Float) {
        cardPaint.shader = null
        cardPaint.style = Paint.Style.FILL
        cardPaint.color = Color.parseColor("#1E4B86")
        canvas.drawRect(rct, cardPaint)

        strokePaint.style = Paint.Style.STROKE
        strokePaint.color = Color.parseColor("#26FFFFFF")
        strokePaint.strokeWidth = d(0.7f)
        val step = (cw * 0.16f).coerceAtLeast(d(3f))
        var lx = rct.left - rct.height()
        while (lx < rct.right + rct.height()) {
            canvas.drawLine(lx, rct.top, lx + rct.height(), rct.bottom, strokePaint)
            canvas.drawLine(lx, rct.bottom, lx + rct.height(), rct.top, strokePaint)
            lx += step
        }

        val inset = cw * 0.085f
        val inner = RectF(rct.left + inset, rct.top + inset, rct.right - inset, rct.bottom - inset)
        strokePaint.color = Color.parseColor("#E8C97A")
        strokePaint.strokeWidth = d(1.1f)
        canvas.drawRoundRect(inner, radius * 0.55f, radius * 0.55f, strokePaint)

        val cx = rct.centerX()
        val cy = rct.centerY()
        val dr = cw * 0.19f
        path.reset()
        path.moveTo(cx, cy - dr)
        path.lineTo(cx + dr * 0.72f, cy)
        path.lineTo(cx, cy + dr)
        path.lineTo(cx - dr * 0.72f, cy)
        path.close()
        cardPaint.style = Paint.Style.FILL
        cardPaint.color = Color.parseColor("#E5C067")
        canvas.drawPath(path, cardPaint)
    }

    private fun drawPlaceholderBox(canvas: Canvas, x: Float, y: Float) {
        rect.set(x, y, x + cw, y + chh)
        val radius = cw * 0.085f
        // 空位内铺一层很浅的暗色，让亮色边框和花色更清楚
        cardPaint.shader = null
        cardPaint.style = Paint.Style.FILL
        cardPaint.color = Color.parseColor("#26000000")
        canvas.drawRoundRect(rect, radius, radius, cardPaint)
        strokePaint.style = Paint.Style.STROKE
        strokePaint.color = Color.parseColor("#C4FFFFFF")
        strokePaint.strokeWidth = d(1.8f)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)
    }

    private fun drawPlaceholder(canvas: Canvas, label: String, x: Float, y: Float) {
        drawPlaceholderBox(canvas, x, y)
        if (label.isEmpty()) return
        placeholderPaint.textSize = cw * 0.32f
        canvas.drawText(label, x + cw * 0.5f, y + chh * 0.58f, placeholderPaint)
    }

    /** 回收位/自由单元的空位：自己画花色，避免安卓把 ♠♥♦♣ 渲染成低对比度彩色表情。 */
    private fun drawSuitPlaceholder(canvas: Canvas, suit: Int, x: Float, y: Float) {
        rect.set(x, y, x + cw, y + chh)
        val radius = cw * 0.085f
        // 回收空位用浅绿色牌面底，和绿色桌面协调，同时保证黑桃/梅花清楚可见
        cardPaint.shader = null
        cardPaint.style = Paint.Style.FILL
        cardPaint.color = Color.parseColor("#C8E6C9")
        canvas.drawRoundRect(rect, radius, radius, cardPaint)
        strokePaint.style = Paint.Style.STROKE
        strokePaint.color = Color.parseColor("#B0FFFFFF")
        strokePaint.strokeWidth = d(1.6f)
        canvas.drawRoundRect(rect, radius, radius, strokePaint)

        val cx = x + cw * 0.5f
        val cy = y + chh * 0.5f
        iconPaint.color = if (suit == 1 || suit == 2) Color.parseColor("#C62828") else Color.parseColor("#161616")
        when (suit) {
            0 -> {
                // 黑桃：倒置的红桃 + 底部牌柄
                canvas.save()
                canvas.rotate(180f, cx, cy)
                drawHeartIcon(canvas, cx, cy, cw * 0.44f)
                canvas.restore()
                val s = cw * 0.44f
                path.reset()
                path.moveTo(cx - s * 0.035f, cy + s * 0.12f)
                path.lineTo(cx + s * 0.035f, cy + s * 0.12f)
                path.lineTo(cx + s * 0.075f, cy + s * 0.55f)
                path.lineTo(cx - s * 0.075f, cy + s * 0.55f)
                path.close()
                canvas.drawPath(path, iconPaint)
            }
            1 -> drawHeartIcon(canvas, cx, cy, cw * 0.44f)
            2 -> {
                // 方块
                val hw = cw * 0.145f
                val hh = cw * 0.205f
                path.reset()
                path.moveTo(cx, cy - hh)
                path.lineTo(cx + hw, cy)
                path.lineTo(cx, cy + hh)
                path.lineTo(cx - hw, cy)
                path.close()
                canvas.drawPath(path, iconPaint)
            }
            else -> {
                // 梅花：三圆 + 底部牌柄
                val r = cw * 0.094f
                path.reset()
                path.moveTo(cx - r * 0.26f, cy + r * 0.20f)
                path.lineTo(cx + r * 0.26f, cy + r * 0.20f)
                path.lineTo(cx + r * 0.58f, cy + r * 1.92f)
                path.lineTo(cx - r * 0.58f, cy + r * 1.92f)
                path.close()
                canvas.drawPath(path, iconPaint)
                canvas.drawCircle(cx, cy - r * 0.84f, r, iconPaint)
                canvas.drawCircle(cx - r * 0.92f, cy + r * 0.22f, r, iconPaint)
                canvas.drawCircle(cx + r * 0.92f, cy + r * 0.22f, r, iconPaint)
            }
        }
    }

    private fun drawHeartIcon(canvas: Canvas, cx: Float, cy: Float, s: Float) {
        val w = s * 0.34f
        val h = s * 0.42f
        val baseY = cy - h * 0.14f
        path.reset()
        path.moveTo(cx, baseY + h * 1.10f)
        path.cubicTo(cx - w * 1.65f, baseY + h * 0.15f,
            cx - w * 1.45f, baseY - h * 1.15f,
            cx, baseY - h * 0.32f)
        path.cubicTo(cx + w * 1.45f, baseY - h * 1.15f,
            cx + w * 1.65f, baseY + h * 0.15f,
            cx, baseY + h * 1.10f)
        path.close()
        canvas.drawPath(path, iconPaint)
    }

    // -------- 蜘蛛绘制 --------
    private fun drawSpider(canvas: Canvas) {
        val h = height.toFloat()
        val stockX = left + 9 * (cw + gap)
        if (spStock.isNotEmpty()) drawCard(canvas, spStock.last().copy(up = false), stockX, margin)
        else drawPlaceholder(canvas, "空", stockX, margin)
        smallPaint.textSize = cw * 0.32f
        smallPaint.color = Color.parseColor("#DFF5E1")
        smallPaint.textAlign = Paint.Align.LEFT
        canvas.drawText(I18n.tr(context, "剩余发牌：${spStock.size / 10} 次"), left, margin + chh * 0.55f, smallPaint)
        canvas.drawText(I18n.tr(context, "已完成：$spCompleted / 8"), left, margin + chh * 0.95f, smallPaint)
        smallPaint.textAlign = Paint.Align.CENTER

        val top = margin + chh + d(8f)
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        for (c in 0 until 10) {
            val x = left + c * (cw + gap)
            val col = spTab[c]
            if (col.isEmpty()) {
                drawPlaceholder(canvas, "", x, top)
                continue
            }
            val (upOff, downOff) = spiderOffsets(col, avail)
            var y = top
            for ((i, card) in col.withIndex()) {
                val sel = spSelCol == c && spSelIdx >= 0 && i >= spSelIdx
                drawCard(canvas, card, x, y, sel)
                y += if (card.up) upOff else downOff
            }
        }
    }

    // -------- 接龙绘制 --------
    private fun drawKlondike(canvas: Canvas) {
        val h = height.toFloat()
        // 发牌堆
        val stockX = left
        val wasteX = left + (cw + gap)
        if (klStock.isNotEmpty()) drawCard(canvas, klStock.last().copy(up = false), stockX, margin)
        else drawPlaceholder(canvas, "回收", stockX, margin)
        if (klWaste.isNotEmpty()) {
            val sel = klSelSource == 0
            drawCard(canvas, klWaste.last(), wasteX, margin, sel)
        } else drawPlaceholder(canvas, "废牌", wasteX, margin)
        for (i in 0 until 4) {
            val x = left + (3 + i) * (cw + gap)
            if (klFnd[i] > 0) {
                drawCard(canvas, Card(i * 13 + klFnd[i] - 1, true), x, margin)
            } else drawSuitPlaceholder(canvas, i, x, margin)
        }
        val top = margin + chh + d(8f)
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        for (c in 0 until 7) {
            val x = left + c * (cw + gap)
            val col = klTab[c]
            if (col.isEmpty()) { drawPlaceholder(canvas, "", x, top); continue }
            val (upOff, downOff) = klondikeOffsets(col, avail)
            var y = top
            for ((i, card) in col.withIndex()) {
                val sel = klSelSource == c + 1 && klSelIdx >= 0 && i >= klSelIdx
                drawCard(canvas, card, x, y, sel)
                y += if (card.up) upOff else downOff
            }
        }
    }

    // -------- 空当接龙绘制 --------
    private fun drawFreeCell(canvas: Canvas) {
        val h = height.toFloat()
        for (i in 0 until 4) {
            val x = left + i * (cw + gap)
            val card = frFree[i]
            if (card != null) drawCard(canvas, card, x, margin, frSelKind == 2 && frSelFree == i)
            else drawPlaceholder(canvas, "空", x, margin)
        }
        for (i in 0 until 4) {
            val x = left + (4 + i) * (cw + gap)
            if (frFnd[i] > 0) drawCard(canvas, Card(i * 13 + frFnd[i] - 1, true), x, margin)
            else drawSuitPlaceholder(canvas, i, x, margin)
        }
        val top = margin + chh + d(8f)
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        for (c in 0 until 8) {
            val x = left + c * (cw + gap)
            val col = frTab[c]
            if (col.isEmpty()) { drawPlaceholder(canvas, "", x, top); continue }
            val upOff = freeCellOffsets(col, avail)
            var y = top
            for ((i, card) in col.withIndex()) {
                val sel = frSelKind == 1 && frSelCol == c && frSelIdx >= 0 && i >= frSelIdx
                drawCard(canvas, card, x, y, sel)
                y += upOff
            }
        }
    }

    // ---------------- 触摸分发 ----------------
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var gestureMoved = false
    private var gestureMulti = false

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x; downY = event.y
                gestureMoved = false; gestureMulti = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> gestureMulti = true
            MotionEvent.ACTION_MOVE -> {
                if (event.pointerCount > 1) gestureMulti = true
                if (kotlin.math.hypot((event.x - downX).toDouble(), (event.y - downY).toDouble()) > touchSlop) {
                    gestureMoved = true
                }
            }
            MotionEvent.ACTION_UP -> {
                // 只有“按下-基本没移动-单指抬起”才算点击；划动/多指松手不误触发
                if (!gestureMoved && !gestureMulti && event.pointerCount <= 1) {
                    performClick()
                    when (mode) {
                        SolitaireMode.SPIDER -> spiderTap(event.x, event.y)
                        SolitaireMode.KLONDIKE -> klondikeTap(event.x, event.y)
                        SolitaireMode.FREECELL -> freeCellTap(event.x, event.y)
                    }
                    invalidate()
                }
            }
            MotionEvent.ACTION_CANCEL -> { gestureMoved = false; gestureMulti = false }
        }
        return true
    }

    private fun colOf(x: Float): Int {
        if (cw <= 0f) return -1
        val totalW = cols * cw + (cols - 1) * gap
        if (x < left - gap / 2f || x > left + totalW + gap / 2f) return -1
        val c = ((x - left) / (cw + gap)).toInt()
        return if (c in 0 until cols) c else -1
    }

    private fun inTopRow(y: Float): Boolean = y <= margin + chh

    /** 按列内实际牌数计算纵向间距；牌叠太长时整体等比压缩，保证最后一张牌仍落在 View 内。 */
    private fun spiderOffsets(col: List<Card>, avail: Float): Pair<Float, Float> {
        val baseUp = min(chh * 0.30f, avail / 16f).coerceAtLeast(d(4f))
        var up = baseUp
        var down = baseUp * 0.48f
        if (col.size <= 1) return up to down
        val steps = col.dropLast(1)
        val upSteps = steps.count { it.up }
        val downSteps = (col.size - 1) - upSteps
        val need = upSteps * up + downSteps * down
        if (need > avail && need > 0f) {
            val s = (avail / need).coerceAtMost(1f)
            up *= s; down *= s
        }
        return up to down
    }

    private fun klondikeOffsets(col: List<Card>, avail: Float): Pair<Float, Float> {
        val baseUp = min(chh * 0.30f, avail / 15f).coerceAtLeast(d(4f))
        var up = baseUp
        var down = baseUp * 0.48f
        if (col.size <= 1) return up to down
        val steps = col.dropLast(1)
        val upSteps = steps.count { it.up }
        val downSteps = (col.size - 1) - upSteps
        val need = upSteps * up + downSteps * down
        if (need > avail && need > 0f) {
            val s = (avail / need).coerceAtMost(1f)
            up *= s; down *= s
        }
        return up to down
    }

    private fun freeCellOffsets(col: List<Card>, avail: Float): Float {
        var off = min(chh * 0.28f, avail / 17f).coerceAtLeast(d(4f))
        if (col.size > 1) {
            val need = (col.size - 1) * off
            if (need > avail && need > 0f) off *= (avail / need).coerceAtMost(1f)
        }
        return off
    }

    // ---------------- 蜘蛛逻辑 ----------------
    private fun spiderTap(x: Float, y: Float) {
        if (spWon) return
        val stockX = left + 9 * (cw + gap)
        if (y <= margin + chh && x >= stockX - d(4f) && x <= stockX + cw + d(4f)) {
            dealSpider()
            return
        }
        val c = colOf(x)
        if (c !in 0 until 10) {
            if (spSelCol >= 0) { spSelCol = -1; spSelIdx = -1; setStatus(spiderStatus()) }
            return
        }
        val h = height.toFloat()
        val top = margin + chh + d(8f)
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        if (spSelCol >= 0) {
            if (c == spSelCol) {
                spSelCol = -1; spSelIdx = -1; setStatus(spiderStatus()); return
            }
            trySpiderMove(spSelCol, spSelIdx, c)
            return
        }
        val col = spTab[c]
        if (col.isEmpty() || y < top) return
        val (upOff, downOff) = spiderOffsets(col, avail)
        var cy = top
        var hitIdx = -1
        for ((i, card) in col.withIndex()) {
            if (y >= cy && y <= cy + chh) hitIdx = i
            cy += if (card.up) upOff else downOff
        }
        if (hitIdx < 0) return
        val card = col[hitIdx]
        if (!card.up) {
            // 点暗牌无效（暗牌会在上方牌移走时自动翻开）
            setStatus("这张牌还没翻开")
            return
        }
        if (!spiderRunValid(col, hitIdx)) {
            setStatus("只能选择同花色、连续递减的一叠牌")
            return
        }
        spSelCol = c; spSelIdx = hitIdx
        setStatus(spiderStatus() + " · 已选中，点目标列")
    }

    private fun spiderRunValid(col: List<Card>, from: Int): Boolean =
        SolitaireRules.spiderRunValid(col.map { it.id to it.up }, from)

    private fun spiderPushUndo() {
        spUndo.addLast(SpiderSnap(spTab.map { snap(it) }, snap(spStock), spCompleted))
        if (spUndo.size > 60) spUndo.removeFirst()
    }

    private fun trySpiderMove(fromCol: Int, fromIdx: Int, toCol: Int) {
        val src = spTab[fromCol]
        if (fromIdx !in src.indices) { spSelCol = -1; return }
        val run = src.subList(fromIdx, src.size).toList()
        if (run.isEmpty() || !spiderRunValid(src, fromIdx)) { spSelCol = -1; spSelIdx = -1; return }
        val dst = spTab[toCol]
        val top = dst.lastOrNull()
        if (top != null && (!top.up || top.rank() != run.first().rank() + 1)) {
            setStatus("不能放到这里：目标牌顶部必须是 ${rankNames[run.first().rank()]} 的下一位（或空列）")
            return
        }
        spiderPushUndo()
        repeat(run.size) { src.removeAt(src.size - 1) }
        dst.addAll(run)
        if (src.isNotEmpty() && !src.last().up) src.last().up = true
        spSelCol = -1; spSelIdx = -1
        checkSpiderComplete()
        if (spCompleted >= 8) {
            setStatus("恭喜通关！蜘蛛纸牌完成 8 组！")
        } else setStatus(spiderStatus())
    }

    private fun dealSpider() {
        if (spWon) return
        if (spStock.isEmpty()) { setStatus("发牌堆已经空了"); return }
        if (spTab.any { it.isEmpty() }) {
            setStatus("有空列时不能发牌：请先把空列填上牌")
            return
        }
        spiderPushUndo()
        for (c in 0 until 10) {
            val card = spStock.removeAt(spStock.size - 1)
            card.up = true
            spTab[c].add(card)
        }
        spSelCol = -1; spSelIdx = -1
        checkSpiderComplete()
        if (spCompleted >= 8) setStatus("恭喜通关！蜘蛛纸牌完成 8 组！") else setStatus(spiderStatus())
    }

    private fun checkSpiderComplete() {
        for (c in 0 until 10) {
            val col = spTab[c]
            while (col.size >= 13) {
                val start = col.size - 13
                var ok = true
                for (k in 0 until 13) {
                    val card = col[start + k]
                    if (!card.up || card.rank() != 13 - k || card.suit() != col[start].suit()) {
                        ok = false; break
                    }
                }
                if (!ok) break
                repeat(13) { col.removeAt(col.size - 1) }
                spCompleted++
                if (col.isNotEmpty() && !col.last().up) col.last().up = true
            }
        }
        if (spCompleted >= 8) spWon = true
    }

    // ---------------- 接龙逻辑 ----------------
    private fun klPushUndo() {
        klUndo.addLast(KlonSnap(klTab.map { snap(it) }, snap(klStock), snap(klWaste), klFnd.toList()))
        if (klUndo.size > 60) klUndo.removeFirst()
    }

    private fun klRunValid(col: List<Card>, from: Int): Boolean =
        SolitaireRules.alternatingRunValid(col.map { it.id to it.up }, from)

    private fun klondikeTap(x: Float, y: Float) {
        if (klWon) return
        if (cw <= 0f) return
        val c = colOf(x)
        if (inTopRow(y)) {
            if (c == 0) {
                // 点发牌堆
                if (klStock.isNotEmpty()) {
                    klPushUndo()
                    val card = klStock.removeAt(klStock.size - 1)
                    card.up = true
                    klWaste.add(card)
                    klSelSource = -1; klSelIdx = -1
                    setStatus(klStatus())
                } else if (klWaste.isNotEmpty()) {
                    klPushUndo()
                    while (klWaste.isNotEmpty()) {
                        val card = klWaste.removeAt(klWaste.size - 1)
                        card.up = false
                        klStock.add(card)
                    }
                    klSelSource = -1; klSelIdx = -1
                    setStatus(klStatus() + " · 已回收牌堆，重新翻牌")
                } else setStatus("没有牌可以翻了")
                return
            }
            if (c == 1) {
                if (klWaste.isEmpty()) { setStatus("废牌堆是空的"); return }
                if (klSelSource == 0) { klSelSource = -1; klSelIdx = -1; setStatus(klStatus()) }
                else { klSelSource = 0; klSelIdx = klWaste.size - 1; setStatus(klStatus() + " · 已选中废牌顶，点目标列或回收区") }
                return
            }
            if (c in 3..6) {
                val foundation = c - 3
                if (klSelSource >= 0) tryKlondikeToFoundation(foundation)
                return
            }
            return
        }
        val top = margin + chh + d(8f)
        if (c !in 0 until 7 || y < top) {
            if (klSelSource >= 0) { klSelSource = -1; klSelIdx = -1; setStatus(klStatus()) }
            return
        }
        if (klSelSource >= 0) {
            if (klSelSource == c + 1) {
                klSelSource = -1; klSelIdx = -1; setStatus(klStatus()); return
            }
            val srcCol = if (klSelSource == 0) klWaste else klTab[klSelSource - 1]
            if (klSelIdx !in srcCol.indices) { klSelSource = -1; return }
            // 接龙只允许移动单张到回收区，或移动整叠到桌面列
            val run = srcCol.subList(klSelIdx, srcCol.size).toList()
            val dst = klTab[c]
            val dstTop = dst.lastOrNull()
            val okDst = if (dstTop == null) run.first().rank() == 13
            else dstTop.up && dstTop.rank() == run.first().rank() + 1 && isRed(dstTop.id) != isRed(run.first().id)
            if (!okDst) {
                setStatus("不能放到这里：目标列需为红黑交替、点数递减（空列只能放 K）")
                return
            }
            klPushUndo()
            repeat(run.size) { srcCol.removeAt(srcCol.size - 1) }
            dst.addAll(run)
            if (klSelSource >= 1) {
                val sc = klTab[klSelSource - 1]
                if (sc.isNotEmpty() && !sc.last().up) sc.last().up = true
            }
            klSelSource = -1; klSelIdx = -1
            if (!checkKlondikeWin()) setStatus(klStatus())
            return
        }
        // 没有选中：点牌选牌
        val col = klTab[c]
        if (col.isEmpty()) return
        val h = height.toFloat()
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        val (upOff, downOff) = klondikeOffsets(col, avail)
        var cy = top
        var hitIdx = -1
        for ((i, card) in col.withIndex()) {
            if (y >= cy && y <= cy + chh) hitIdx = i
            cy += if (card.up) upOff else downOff
        }
        if (hitIdx < 0) return
        if (!col[hitIdx].up) {
            // 如果点的是最上面一张暗牌（通常不会，因为移动后自动翻），尝试翻开
            if (hitIdx == col.size - 1) {
                klPushUndo(); col[hitIdx].up = true; setStatus(klStatus())
            }
            return
        }
        if (!klRunValid(col, hitIdx)) {
            setStatus("只能选择红黑交替、点数递减的一叠牌")
            return
        }
        klSelSource = c + 1; klSelIdx = hitIdx
        setStatus(klStatus() + " · 已选中，点目标列或回收区")
    }

    private fun tryKlondikeToFoundation(foundationIndex: Int) {
        val srcCol = if (klSelSource == 0) klWaste else if (klSelSource >= 1) klTab[klSelSource - 1] else null
        if (srcCol == null || klSelIdx !in srcCol.indices) { klSelSource = -1; return }
        // 只能把牌堆最上面一张放到回收区；即使之前选中了整叠，也允许直接点回收区收走最上面那张
        val card = srcCol.lastOrNull() ?: return
        if (!card.up) return
        val suit = card.suit()
        if (foundationIndex != suit) {
            setStatus("请放到对应花色的回收区")
            return
        }
        if (frOrKlFndCanAccept(klFnd, card)) {
            klPushUndo()
            srcCol.removeAt(srcCol.size - 1)
            klFnd[suit] = klFnd[suit] + 1
            if (klSelSource >= 1) {
                val tc = klTab[klSelSource - 1]
                if (tc.isNotEmpty() && !tc.last().up) tc.last().up = true
            }
            klSelSource = -1; klSelIdx = -1
            if (!checkKlondikeWin()) setStatus(klStatus())
        } else {
            setStatus("回收区只能按花色从 A 到 K 依次放")
        }
    }

    private fun frOrKlFndCanAccept(fnd: IntArray, card: Card): Boolean {
        return card.up && SolitaireRules.foundationAccepts(fnd[card.suit()], card.id)
    }

    private fun checkKlondikeWin(): Boolean {
        val won = klFnd.sum() == 52
        if (won) {
            klWon = true
            setStatus("恭喜通关！纸牌接龙完成！")
        }
        return won
    }

    // ---------------- 空当接龙逻辑 ----------------
    private fun frPushUndo() {
        frUndo.addLast(FreeSnap(frTab.map { snap(it) }, frFree.map { it?.let { c -> CardSnap(c.id, c.up) } }, frFnd.toList()))
        if (frUndo.size > 60) frUndo.removeFirst()
    }

    private fun frRunValid(col: List<Card>, from: Int): Boolean =
        SolitaireRules.alternatingRunValid(col.map { it.id to it.up }, from)

    private fun freeCellTap(x: Float, y: Float) {
        if (frWon) return
        if (cw <= 0f) return
        val c = colOf(x)
        if (inTopRow(y)) {
            if (c in 0..3) {
                if (frSelKind == 0) {
                    val card = frFree[c]
                    if (card != null) {
                        frSelKind = 2; frSelFree = c; frSelCol = -1; frSelIdx = -1
                        setStatus(frStatus() + " · 已选中单元格的牌")
                    }
                } else {
                    tryFreeToFreeCell(c)
                }
                return
            }
            if (c in 4..7) {
                val foundation = c - 4
                if (frSelKind != 0) tryFreeToFoundation(foundation)
                return
            }
            return
        }
        val top = margin + chh + d(8f)
        if (c !in 0 until 8 || y < top) {
            if (frSelKind != 0) { clearFreeSel(); setStatus(frStatus()) }
            return
        }
        if (frSelKind != 0) {
            if (frSelKind == 1 && frSelCol == c) { clearFreeSel(); setStatus(frStatus()); return }
            tryFreeToTableau(c)
            return
        }
        val col = frTab[c]
        if (col.isEmpty()) return
        val h = height.toFloat()
        val avail = (h - top - chh - d(4f)).coerceAtLeast(d(40f))
        val upOff = freeCellOffsets(col, avail)
        var cy = top
        var hitIdx = -1
        for ((i, card) in col.withIndex()) {
            if (y >= cy && y <= cy + chh) hitIdx = i
            cy += upOff
        }
        if (hitIdx < 0) return
        if (!frRunValid(col, hitIdx)) {
            setStatus("只能选择红黑交替、点数递减的一叠牌")
            return
        }
        frSelKind = 1; frSelCol = c; frSelIdx = hitIdx; frSelFree = -1
        setStatus(frStatus() + " · 已选中，点目标位置")
    }

    private fun clearFreeSel() {
        frSelKind = 0; frSelCol = -1; frSelIdx = -1; frSelFree = -1
    }

    private fun tryFreeToFreeCell(slot: Int) {
        if (frSelKind == 0) return
        if (frSelKind == 2) {
            if (frSelFree == slot) { clearFreeSel(); setStatus(frStatus()) }
            else if (frFree[slot] == null) {
                val card = frFree[frSelFree] ?: run { clearFreeSel(); return }
                frPushUndo()
                frFree[slot] = card
                frFree[frSelFree] = null
                clearFreeSel()
                setStatus(frStatus())
            } else {
                setStatus("这个空当已经占用了")
            }
            return
        }
        // 只允许单张移入单元格
        val col = frTab[frSelCol]
        if (frSelIdx != col.size - 1) {
            setStatus("空当接龙的单元格每次只能放一张牌")
            return
        }
        if (frFree[slot] != null) {
            setStatus("这个空当已经占用了")
            return
        }
        frPushUndo()
        val card = col.removeAt(col.size - 1)
        frFree[slot] = card
        clearFreeSel()
        setStatus(frStatus())
    }

    private fun tryFreeToFoundation(foundationIndex: Int) {
        val card = when (frSelKind) {
            1 -> frTab[frSelCol].lastOrNull()
            2 -> frFree[frSelFree]
            else -> null
        } ?: return
        if (foundationIndex != card.suit()) {
            setStatus("请放到对应花色的回收区")
            return
        }
        if (!frOrKlFndCanAccept(frFnd, card)) {
            setStatus("回收区只能按花色从 A 到 K 依次放")
            return
        }
        frPushUndo()
        if (frSelKind == 1) {
            frTab[frSelCol].removeAt(frTab[frSelCol].size - 1)
        } else {
            frFree[frSelFree] = null
        }
        frFnd[card.suit()] = frFnd[card.suit()] + 1
        clearFreeSel()
        if (frFnd.sum() == 52) { frWon = true; setStatus("恭喜通关！空当接龙完成！") } else setStatus(frStatus())
    }

    private fun frCapacityForEmpty(emptyColsAfterDest: Int): Int {
        val freeEmpty = frFree.count { it == null }
        return SolitaireRules.freeCellCapacity(freeEmpty, emptyColsAfterDest)
    }

    private fun tryFreeToTableau(toCol: Int) {
        if (frSelKind == 0) return
        val run: List<Card>
        val single = frSelKind == 2
        if (frSelKind == 1) {
            val col = frTab[frSelCol]
            if (frSelIdx !in col.indices) { clearFreeSel(); return }
            run = col.subList(frSelIdx, col.size).toList()
            if (!frRunValid(col, frSelIdx)) { clearFreeSel(); return }
        } else {
            val card = frFree[frSelFree] ?: return
            run = listOf(card)
        }
        val dst = frTab[toCol]
        val top = dst.lastOrNull()
        val okDst = if (top == null) true
        else top.up && top.rank() == run.first().rank() + 1 && isRed(top.id) != isRed(run.first().id)
        if (!okDst) {
            setStatus("不能放到这里：目标列需红黑交替、点数递减")
            return
        }
        // 检查空当/空列搬运容量
        val emptyCols = frTab.count { it.isEmpty() } - (if (dst.isEmpty()) 1 else 0)
        val cap = frCapacityForEmpty(emptyCols)
        if (run.size > cap) {
            setStatus("空当和空列不够，最多只能搬 $cap 张")
            return
        }
        frPushUndo()
        if (single) {
            frFree[frSelFree] = null
        } else {
            val col = frTab[frSelCol]
            repeat(run.size) { col.removeAt(col.size - 1) }
        }
        dst.addAll(run)
        clearFreeSel()
        if (frFnd.sum() == 52) { frWon = true; setStatus("恭喜通关！空当接龙完成！") } else setStatus(frStatus())
    }

    // ---------------- 提示 ----------------
    /** 给出当前局面的一个合法推荐走法，并把来源牌选中；返回是否找到可执行走法。 */
    private fun cardName(card: Card): String = "${rankNames[card.rank()]}${suits[card.suit()]}"

    fun hint() {
        if (cw <= 0f) return
        val finished = when (mode) {
            SolitaireMode.SPIDER -> spWon
            SolitaireMode.KLONDIKE -> klWon
            SolitaireMode.FREECELL -> frWon
        }
        if (finished) return
        when (mode) {
            SolitaireMode.SPIDER -> hintSpider()
            SolitaireMode.KLONDIKE -> hintKlondike()
            SolitaireMode.FREECELL -> hintFreeCell()
        }
        invalidate()
    }

    private fun hintSpider() {
        spSelCol = -1; spSelIdx = -1
        var bf = -1; var bi = -1; var bt = -1; var bestScore = Int.MIN_VALUE
        for (from in 0 until 10) {
            val col = spTab[from]
            if (col.isEmpty()) continue
            val starts = SolitaireRules.validRunStarts(col.map { it.id to it.up }, spider = true)
            for (start in starts) {
                for (to in 0 until 10) {
                    if (to == from) continue
                    val dst = spTab[to]
                    val top = dst.lastOrNull()
                    if (top == null) {
                        if (start == 0) continue // 整列搬到空列是无意义操作
                    } else {
                        if (!top.up || top.rank() != col[start].rank() + 1) continue
                    }
                    var score = 10 + (col.size - start)
                    if (start > 0 && !col[start - 1].up) score += 100
                    if (start == 0) score += 20
                    if (top != null) { score += 15; if (top.suit() == col[start].suit()) score += 8 }
                    if (score > bestScore) { bestScore = score; bf = from; bi = start; bt = to }
                }
            }
        }
        if (bt >= 0) {
            spSelCol = bf; spSelIdx = bi
            setStatus("提示：把 ${cardName(spTab[bf][bi])} 从第${bf + 1}列移到第${bt + 1}列（已选中，点目标列即可）")
            return
        }
        if (spStock.isNotEmpty()) {
            if (spTab.none { it.isEmpty() }) {
                setStatus("提示：桌面没有可移动的牌，请点右上角发牌堆发牌")
            } else {
                setStatus("提示：没有可移动的牌；有空列时不能发牌，可先用「撤销」或把牌移出空列")
            }
        } else {
            setStatus("提示：没有可移动的牌，可以「撤销」或点「换难度」重开")
        }
    }

    private fun hintKlondike() {
        klSelSource = -1; klSelIdx = -1
        fun tryFoundation(source: Int, card: Card): Boolean {
            if (!card.up || !frOrKlFndCanAccept(klFnd, card)) return false
            val suit = card.suit()
            klSelSource = source
            klSelIdx = if (source == 0) klWaste.size - 1 else klTab[source - 1].size - 1
            setStatus("提示：把 ${cardName(card)} 移到上方回收区（已选中，点 ${suits[suit]} 回收区）")
            return true
        }
        val wasteTop = klWaste.lastOrNull()
        if (wasteTop != null && tryFoundation(0, wasteTop)) return
        for (c in 0 until 7) {
            val top = klTab[c].lastOrNull() ?: continue
            if (tryFoundation(c + 1, top)) return
        }

        var bestScore = Int.MIN_VALUE
        var bestSource = -1; var bestIdx = -1; var bestDst = -1
        // 废牌堆顶 -> 桌面列
        if (wasteTop != null && wasteTop.up) {
            for (to in 0 until 7) {
                val dstTop = klTab[to].lastOrNull()
                val ok = if (dstTop == null) wasteTop.rank() == 13
                else dstTop.up && dstTop.rank() == wasteTop.rank() + 1 && isRed(dstTop.id) != isRed(wasteTop.id)
                if (!ok) continue
                val score = if (dstTop == null) 25 else 60
                if (score > bestScore) { bestScore = score; bestSource = 0; bestIdx = klWaste.size - 1; bestDst = to }
            }
        }
        // 桌面列合法牌叠 -> 桌面列
        for (from in 0 until 7) {
            val col = klTab[from]
            if (col.isEmpty()) continue
            val starts = SolitaireRules.validRunStarts(col.map { it.id to it.up }, spider = false)
            for (start in starts) {
                val first = col[start]
                for (to in 0 until 7) {
                    if (to == from) continue
                    val dst = klTab[to]
                    val dstTop = dst.lastOrNull()
                    if (dstTop == null) {
                        if (first.rank() != 13 || start == 0) continue
                    } else {
                        if (!dstTop.up || dstTop.rank() != first.rank() + 1 || isRed(dstTop.id) == isRed(first.id)) continue
                    }
                    var score = 50 + (col.size - start)
                    if (start > 0 && !col[start - 1].up) score += 100
                    if (dstTop != null) score += 20
                    if (start == 0) score += 10
                    if (score > bestScore) { bestScore = score; bestSource = from + 1; bestIdx = start; bestDst = to }
                }
            }
        }
        if (bestDst >= 0) {
            klSelSource = bestSource; klSelIdx = bestIdx
            val card = if (bestSource == 0) klWaste.last() else klTab[bestSource - 1][bestIdx]
            val srcText = if (bestSource == 0) "废牌堆" else "第${bestSource}列"
            setStatus("提示：把 ${cardName(card)} 从$srcText 移到第${bestDst + 1}列（已选中，点目标列即可）")
            return
        }
        if (klStock.isNotEmpty()) {
            setStatus("提示：桌面没有可走的牌，点左上角发牌堆翻牌")
        } else if (klWaste.isNotEmpty()) {
            setStatus("提示：桌面没有可走的牌，点左上角发牌堆把废牌回收后重新翻牌")
        } else {
            setStatus("提示：没有可移动的牌，可以「撤销」或点「重开」")
        }
    }

    private fun hintFreeCell() {
        clearFreeSel()
        // 1. 回收区
        for (s in 0..3) {
            val card = frFree[s] ?: continue
            if (frOrKlFndCanAccept(frFnd, card)) {
                frSelKind = 2; frSelFree = s
                val suit = card.suit()
                setStatus("提示：把 ${cardName(card)} 移到上方回收区（已选中，点 ${suits[suit]} 回收区）")
                return
            }
        }
        for (c in 0 until 8) {
            val top = frTab[c].lastOrNull() ?: continue
            if (frOrKlFndCanAccept(frFnd, top)) {
                frSelKind = 1; frSelCol = c; frSelIdx = frTab[c].size - 1
                val suit = top.suit()
                setStatus("提示：把 ${cardName(top)} 移到上方回收区（已选中，点 ${suits[suit]} 回收区）")
                return
            }
        }

        var bestScore = Int.MIN_VALUE
        var bestKind = 0; var bestCol = -1; var bestIdx = -1; var bestFree = -1; var bestDstCol = -1; var bestDstFree = -1
        fun consider(kind: Int, col: Int, idx: Int, free: Int, dstCol: Int, dstFree: Int, score: Int) {
            if (score > bestScore) {
                bestScore = score; bestKind = kind; bestCol = col; bestIdx = idx; bestFree = free
                bestDstCol = dstCol; bestDstFree = dstFree
            }
        }
        // 2. 单元格 -> 桌面列
        for (s in 0..3) {
            val card = frFree[s] ?: continue
            for (to in 0 until 8) {
                val dstTop = frTab[to].lastOrNull()
                val ok = if (dstTop == null) true
                else dstTop.up && dstTop.rank() == card.rank() + 1 && isRed(dstTop.id) != isRed(card.id)
                if (!ok) continue
                consider(2, -1, -1, s, to, -1, if (dstTop == null) 180 else 450)
            }
        }
        // 3. 桌面列合法牌叠 -> 桌面列（检查空当容量，避免提示非法搬运）
        val emptyColsNow = frTab.count { it.isEmpty() }
        val freeEmptyNow = frFree.count { it == null }
        for (from in 0 until 8) {
            val col = frTab[from]
            if (col.isEmpty()) continue
            val starts = SolitaireRules.validRunStarts(col.map { it.id to it.up }, spider = false)
            for (start in starts) {
                val first = col[start]
                val runSize = col.size - start
                for (to in 0 until 8) {
                    if (to == from) continue
                    val dst = frTab[to]
                    val dstTop = dst.lastOrNull()
                    if (dstTop == null) {
                        if (start == 0) continue // 整列搬到空列没有意义
                    } else {
                        if (!dstTop.up || dstTop.rank() != first.rank() + 1 || isRed(dstTop.id) == isRed(first.id)) continue
                    }
                    val emptyColsAfterDest = emptyColsNow - (if (dstTop == null) 1 else 0)
                    val cap = SolitaireRules.freeCellCapacity(freeEmptyNow, emptyColsAfterDest)
                    if (runSize > cap) continue
                    var score = 400 + runSize
                    if (dstTop != null) score += 15 else score -= 230
                    consider(1, from, start, -1, to, -1, score)
                }
            }
        }
        // 4. 桌面列最上面一张 -> 左上空当
        for (from in 0 until 8) {
            val col = frTab[from]
            if (col.isEmpty()) continue
            val slot = frFree.indexOfFirst { it == null }
            if (slot < 0) continue
            consider(1, from, col.size - 1, -1, -1, slot, 120)
        }
        if (bestKind != 0) {
            if (bestKind == 1) {
                frSelKind = 1; frSelCol = bestCol; frSelIdx = bestIdx; frSelFree = -1
            } else {
                frSelKind = 2; frSelCol = -1; frSelIdx = -1; frSelFree = bestFree
            }
            val card = if (bestKind == 1) frTab[bestCol][bestIdx] else frFree[bestFree]!!
            val target = if (bestDstCol >= 0) "第${bestDstCol + 1}列" else "左上空当第${bestDstFree + 1}格"
            setStatus("提示：把 ${cardName(card)} 移到$target（已选中，点目标位置即可）")
            return
        }
        setStatus("提示：没有可移动的牌，可以「撤销」或点「重开」")
    }
}