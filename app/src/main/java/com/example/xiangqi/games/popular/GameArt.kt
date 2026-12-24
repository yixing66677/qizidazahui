package com.example.xiangqi.games.popular

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.LruCache
import android.view.View
import com.example.xiangqi.i18n.I18n

/**
 * 牌桌美术资源：斗地主扑克牌面（hayeah/playing-cards-assets，公共领域风格 PNG）
 * 与麻将牌面（FluffyStuff/riichi-mahjong-tiles，CC0）。资源均随 APK 离线打包，不依赖网络。
 */
object GameArt {
    private val cardSuitNames = arrayOf("clubs", "diamonds", "hearts", "spades")
    private val suitSymbols = arrayOf("♣", "♦", "♥", "♠")
    private val mahjongNames = arrayOf(
        "man1", "man2", "man3", "man4", "man5", "man6", "man7", "man8", "man9",
        "sou1", "sou2", "sou3", "sou4", "sou5", "sou6", "sou7", "sou8", "sou9",
        "pin1", "pin2", "pin3", "pin4", "pin5", "pin6", "pin7", "pin8", "pin9",
        "east", "south", "west", "north", "red", "green", "white"
    )

    private val cache = LruCache<String, Bitmap>(72)

    fun suitSymbol(suit: Int): String = suitSymbols[suit.coerceIn(0, 3)]

    /** 斗地主点数名（3..10、J/Q/K/A/2、小王/大王）。 */
    fun rankText(rank: Int): String = when (rank) {
        11 -> "J"; 12 -> "Q"; 13 -> "K"; 14 -> "A"; 15 -> "2"
        16 -> "小王"; 17 -> "大王"
        else -> rank.toString()
    }

    fun cardLabel(rank: Int, suit: Int): String =
        if (rank >= 16) rankText(rank) else rankText(rank) + suitSymbol(suit)

    fun cardAsset(rank: Int, suit: Int): String {
        if (rank >= 16) return if (rank == 16) "cards/16_joker.png" else "cards/17_joker.png"
        val s = cardSuitNames[suit.coerceIn(0, 3)]
        val r = rank.coerceIn(3, 15)
        return "cards/${r}_${s}.png"
    }

    fun mahjongAsset(tile: Int): String {
        val idx = tile.coerceIn(0, 33)
        return "mahjong/${mahjongNames[idx]}.png"
    }

    fun cardBitmap(ctx: Context, rank: Int, suit: Int): Bitmap? {
        val path = cardAsset(rank, suit)
        cache.get(path)?.let { return it }
        val bmp = decode(ctx, path) ?: return null
        cache.put(path, bmp)
        return bmp
    }

    /** 标准扑克牌点数（1..13=A..K）转素材点数（14=A、15=2，其余同数值）。 */
    fun standardRank(rank: Int): Int {
        val r = rank.coerceIn(1, 13)
        return when (r) {
            1 -> 14
            2 -> 15
            else -> r
        }
    }

    /** 标准扑克牌花色（0♠ 1♥ 2♦ 3♣）转素材花色（0♣ 1♦ 2♥ 3♠）。 */
    fun standardSuit(suit: Int): Int = 3 - suit.coerceIn(0, 3)

    /** 按“点数 1..13=A..K、花色 0♠ 1♥ 2♦ 3♣”取正版牌面位图。 */
    fun standardCardBitmap(ctx: Context, rank: Int, suit: Int): Bitmap? =
        cardBitmap(ctx, standardRank(rank), standardSuit(suit))

    fun mahjongBitmap(ctx: Context, tile: Int): Bitmap? {
        val path = mahjongAsset(tile)
        cache.get(path)?.let { return it }
        val bmp = decode(ctx, path) ?: return null
        cache.put(path, bmp)
        return bmp
    }

    private fun decode(ctx: Context, path: String): Bitmap? {
        return try {
            ctx.applicationContext.assets.open(path).use { BitmapFactory.decodeStream(it) }
        } catch (_: Throwable) {
            null
        }
    }
}

/** 带真实花色牌面的扑克牌 View；支持选中金边、暗牌牌背、大小王中文角标。 */
class CardArtView(context: Context) : View(context) {

    var rank: Int = 3
        private set
    var suit: Int = 0
        private set
    var selected: Boolean = false
        private set
    var faceDown: Boolean = false
        private set

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()
    private val dst = RectF()

    init {
        setWillNotDraw(false)
    }

    fun setCard(rank: Int, suit: Int, selected: Boolean = false) {
        this.rank = rank
        this.suit = suit
        this.selected = selected
        this.faceDown = false
        contentDescription = I18n.tr(context, GameArt.cardLabel(rank, suit) + if (selected) "，已选中" else "")
        invalidate()
    }

    fun setFaceDown(down: Boolean) {
        faceDown = down
        contentDescription = I18n.tr(context, if (down) "暗牌" else GameArt.cardLabel(rank, suit))
        invalidate()
    }

    private fun dp(v: Float): Float = v * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val defW = dp(58f).toInt()
        val defH = dp(84f).toInt()
        setMeasuredDimension(
            resolveSize(defW, widthMeasureSpec),
            resolveSize(defH, heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val r = w * 0.095f
        val pad = dp(1.5f)

        // 阴影
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#66000000")
        rect.set(pad, pad + dp(2.5f), w - pad, h - pad + dp(2.5f))
        canvas.drawRoundRect(rect, r, r, paint)

        // 牌体
        rect.set(pad, pad, w - pad, h - pad)
        path.reset()
        path.addRoundRect(rect, r, r, Path.Direction.CW)
        paint.color = Color.parseColor("#FFFDF7")
        canvas.drawRoundRect(rect, r, r, paint)

        canvas.save()
        canvas.clipPath(path)
        if (faceDown) {
            paint.shader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                Color.parseColor("#2E63A8"), Color.parseColor("#14345F"), Shader.TileMode.CLAMP)
            canvas.drawRect(rect, paint)
            paint.shader = null
            // 菱形网格牌背
            borderPaint.color = Color.parseColor("#33FFFFFF")
            borderPaint.strokeWidth = dp(1f)
            val step = dp(7f)
            var x = rect.left - rect.height()
            while (x < rect.right + rect.height()) {
                canvas.drawLine(x, rect.top, x + rect.height(), rect.bottom, borderPaint)
                canvas.drawLine(x, rect.bottom, x + rect.height(), rect.top, borderPaint)
                x += step
            }
            // 牌背内框与中心菱形
            borderPaint.color = Color.parseColor("#F2D48A")
            borderPaint.strokeWidth = dp(1.6f)
            val inset = dp(4f)
            canvas.drawRoundRect(RectF(rect.left + inset, rect.top + inset, rect.right - inset, rect.bottom - inset),
                r * 0.6f, r * 0.6f, borderPaint)
            val cx = rect.centerX()
            val cy = rect.centerY()
            val dr = w * 0.16f
            val diamond = Path()
            diamond.moveTo(cx, cy - dr)
            diamond.lineTo(cx + dr * 0.78f, cy)
            diamond.lineTo(cx, cy + dr)
            diamond.lineTo(cx - dr * 0.78f, cy)
            diamond.close()
            paint.style = Paint.Style.FILL
            paint.color = Color.parseColor("#E5C067")
            canvas.drawPath(diamond, paint)
        } else {
            val bmp = GameArt.cardBitmap(context, rank, suit)
            if (bmp != null) {
                // 留一点白边，避免图案贴边
                val inX = dp(1.2f)
                val inY = dp(1.2f)
                dst.set(rect.left + inX, rect.top + inY, rect.right - inX, rect.bottom - inY)
                // 保持原比例居中裁切
                val scale = maxOf(dst.width() / bmp.width, dst.height() / bmp.height)
                val dw = bmp.width * scale
                val dh = bmp.height * scale
                val left = dst.centerX() - dw / 2f
                val top = dst.centerY() - dh / 2f
                canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
            } else {
                // 素材异常时兜底而不是空白
                paint.shader = null
                paint.style = Paint.Style.FILL
                paint.color = Color.parseColor("#3E2723")
                paint.textAlign = Paint.Align.CENTER
                paint.textSize = w * 0.36f
                paint.typeface = Typeface.DEFAULT_BOLD
                val baseY = rect.centerY() - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText(GameArt.rankText(rank), rect.centerX(), baseY, paint)
                if (rank < 16) {
                    paint.textSize = w * 0.28f
                    paint.color = if (suit == 1 || suit == 2) Color.parseColor("#D32F2F") else Color.BLACK
                    canvas.drawText(GameArt.suitSymbol(suit), rect.centerX(), baseY + w * 0.34f, paint)
                }
            }
            // 大小王中文角标，避免只靠英文 Joker 与颜色区分
            if (rank >= 16) {
                val badgeH = h * 0.22f
                val badgeW = w * 0.74f
                val badge = RectF(rect.centerX() - badgeW / 2f, rect.bottom - badgeH - dp(4f),
                    rect.centerX() + badgeW / 2f, rect.bottom - dp(4f))
                paint.style = Paint.Style.FILL
                paint.color = if (rank == 16) Color.parseColor("#263238") else Color.parseColor("#C62828")
                canvas.drawRoundRect(badge, badgeH * 0.35f, badgeH * 0.35f, paint)
                paint.color = Color.WHITE
                paint.textAlign = Paint.Align.CENTER
                paint.typeface = Typeface.DEFAULT_BOLD
                paint.textSize = badgeH * 0.62f
                val ty = badge.centerY() - (paint.descent() + paint.ascent()) / 2f
                canvas.drawText(I18n.tr(context, if (rank == 16) "小王" else "大王"), badge.centerX(), ty, paint)
            }
        }
        canvas.restore()

        // 描边：选中为亮金色，普通为浅棕灰
        borderPaint.style = Paint.Style.STROKE
        borderPaint.color = if (selected) Color.parseColor("#FFC107") else Color.parseColor("#C9B99C")
        borderPaint.strokeWidth = if (selected) dp(2.6f) else dp(1f)
        canvas.drawRoundRect(rect, r, r, borderPaint)
        if (selected) {
            borderPaint.color = Color.parseColor("#66FFE082")
            borderPaint.strokeWidth = dp(1f)
            val outer = RectF(rect.left - dp(1.2f), rect.top - dp(1.2f), rect.right + dp(1.2f), rect.bottom + dp(1.2f))
            canvas.drawRoundRect(outer, r + dp(1.2f), r + dp(1.2f), borderPaint)
        }
    }
}

/** 真正带万/条/筒/字牌图案的麻将牌 View：象牙牌体 + 底部立体厚度 + 选中金边。 */
class MahjongTileView(context: Context) : View(context) {

    var tile: Int = 0
        private set
    var selected: Boolean = false
        private set

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val path = Path()
    private val rect = RectF()
    private val baseRect = RectF()
    private val dst = RectF()
    private var gradientKey = 0
    private var faceShader: Shader? = null

    init {
        setWillNotDraw(false)
    }

    fun setTile(tile: Int, selected: Boolean = false) {
        this.tile = tile
        this.selected = selected
        contentDescription = I18n.tr(context, MahjongRules.tileName(tile) + if (selected) "，已选中" else "")
        invalidate()
    }

    private fun dp(v: Float): Float = v * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(dp(44f).toInt(), widthMeasureSpec),
            resolveSize(dp(58f).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = dp(1.5f)
        val thickness = dp(3f)
        val r = w * 0.14f
        val faceBottom = h - pad - thickness

        // 阴影
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#66000000")
        rect.set(pad + dp(1f), faceBottom - dp(1f), w - pad + dp(1f), h - pad + dp(1.5f))
        canvas.drawRoundRect(rect, r, r, paint)

        // 立体底座厚度（下层）
        baseRect.set(pad, pad + thickness, w - pad, faceBottom + thickness)
        paint.color = Color.parseColor("#B39A6E")
        canvas.drawRoundRect(baseRect, r, r, paint)

        // 象牙牌面
        rect.set(pad, pad, w - pad, faceBottom)
        path.reset()
        path.addRoundRect(rect, r, r, Path.Direction.CW)
        val key = (w.toInt() shl 16) xor h.toInt()
        if (gradientKey != key) {
            gradientKey = key
            faceShader = LinearGradient(0f, rect.top, 0f, rect.bottom,
                Color.parseColor("#FFFFFD"), Color.parseColor("#F0E4CB"), Shader.TileMode.CLAMP)
        }
        paint.shader = faceShader
        canvas.drawRoundRect(rect, r, r, paint)
        paint.shader = null

        canvas.save()
        canvas.clipPath(path)
        val bmp = GameArt.mahjongBitmap(context, tile)
        if (bmp != null) {
            val inX = w * 0.075f
            val inTop = (faceBottom - pad) * 0.045f
            val inBottom = (faceBottom - pad) * 0.055f
            dst.set(pad + inX, pad + inTop, w - pad - inX, faceBottom - inBottom)
            // 居中等比适配
            val scale = minOf(dst.width() / bmp.width, dst.height() / bmp.height)
            val dw = bmp.width * scale
            val dh = bmp.height * scale
            val left = dst.centerX() - dw / 2f
            val top = dst.centerY() - dh / 2f
            canvas.drawBitmap(bmp, null, RectF(left, top, left + dw, top + dh), paint)
        } else {
            // 素材异常时退回文字
            paint.color = Color.parseColor("#3E2723")
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = w * 0.34f
            val baseY = rect.centerY() - (paint.descent() + paint.ascent()) / 2f
            canvas.drawText(MahjongRules.tileName(tile), rect.centerX(), baseY, paint)
        }
        canvas.restore()

        // 高光边与描边
        borderPaint.style = Paint.Style.STROKE
        borderPaint.color = if (selected) Color.parseColor("#FFC107") else Color.parseColor("#9C8A65")
        borderPaint.strokeWidth = if (selected) dp(2.6f) else dp(1.1f)
        canvas.drawRoundRect(rect, r, r, borderPaint)
        if (selected) {
            borderPaint.color = Color.parseColor("#80FFE082")
            borderPaint.strokeWidth = dp(1f)
            val outer = RectF(rect.left - dp(1.2f), rect.top - dp(1.2f), rect.right + dp(1.2f), rect.bottom + dp(1.2f))
            canvas.drawRoundRect(outer, r + dp(1.2f), r + dp(1.2f), borderPaint)
        }
    }
}