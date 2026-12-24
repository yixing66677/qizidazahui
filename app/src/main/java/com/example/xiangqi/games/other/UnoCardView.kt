package com.example.xiangqi.games.other

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

import com.example.xiangqi.i18n.I18n

/** 自绘 UNO 牌面：红黄绿蓝四色 + 万能变色/万能+4，选中为金边；card=null 时画牌背。 */
class UnoCardView(context: Context) : View(context) {
    var card: UnoCard? = null
        private set
    var selected: Boolean = false
        private set
    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val rect = RectF()
    private val oval = RectF()
    private val path = Path()

    init { setWillNotDraw(false) }

    fun setCard(card: UnoCard?, selected: Boolean = false) {
        this.card = card; this.selected = selected
        contentDescription = I18n.tr(context, card?.let { UnoRules.cardLabel(it) } ?: "牌堆")
        invalidate()
    }

    private fun dp(v: Float) = v * density

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(
            resolveSize(dp(44f).toInt(), widthMeasureSpec),
            resolveSize(dp(64f).toInt(), heightMeasureSpec)
        )
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = dp(1.5f)
        val r = w * 0.14f
        val c = card
        // 阴影
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#66000000")
        rect.set(pad + dp(1f), pad + dp(2f), w - pad + dp(1f), h - pad + dp(2f))
        canvas.drawRoundRect(rect, r, r, paint)
        // 牌体
        rect.set(pad, pad, w - pad, h - pad)
        path.reset(); path.addRoundRect(rect, r, r, Path.Direction.CW)
        if (c == null) {
            paint.color = Color.parseColor("#1E1E1E")
            canvas.drawRoundRect(rect, r, r, paint)
            canvas.save(); canvas.clipPath(path)
            canvas.rotate(-24f, rect.centerX(), rect.centerY())
            oval.set(rect.left - w * 0.04f, rect.centerY() - h * 0.21f, rect.right + w * 0.04f, rect.centerY() + h * 0.21f)
            paint.color = Color.parseColor("#C62828")
            canvas.drawOval(oval, paint)
            border.color = Color.parseColor("#FFD600"); border.strokeWidth = dp(1.2f)
            canvas.drawOval(oval, border)
            paint.color = Color.parseColor("#FFD600")
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = w * 0.36f
            canvas.drawText("UNO", rect.centerX(), rect.centerY() - (paint.descent() + paint.ascent()) / 2f, paint)
            canvas.restore()
            border.color = Color.parseColor("#FFF8E1"); border.strokeWidth = dp(1.4f)
            canvas.drawRoundRect(rect, r, r, border)
            return
        }
        val wild = c.isWild
        paint.color = if (wild) Color.parseColor("#212121") else UnoRules.COLOR_VALUES[c.color.coerceIn(0, 3)]
        canvas.drawRoundRect(rect, r, r, paint)
        canvas.save(); canvas.clipPath(path)
        // 中央白色斜椭圆
        canvas.save(); canvas.rotate(-24f, rect.centerX(), rect.centerY())
        oval.set(rect.left + w * 0.07f, rect.centerY() - h * 0.23f, rect.right - w * 0.07f, rect.centerY() + h * 0.23f)
        paint.color = Color.WHITE
        canvas.drawOval(oval, paint)
        if (wild) {
            // 万能牌：椭圆里四个色块
            canvas.save(); canvas.clipPath(Path().apply { addOval(oval, Path.Direction.CW) })
            val cx = oval.centerX(); val cy = oval.centerY(); val rx = oval.width() / 2f; val ry = oval.height() / 2f
            val cols = intArrayOf(0xFFD32F2F.toInt(), 0xFFFBC02D.toInt(), 0xFF2E7D32.toInt(), 0xFF1565C0.toInt())
            for (i in 0..3) {
                paint.color = cols[i]
                canvas.drawArc(RectF(cx - rx, cy - ry, cx + rx, cy + ry), i * 90f, 90f, true, paint)
            }
            canvas.restore()
        }
        val sym = displaySymbol(UnoRules.symbol(c))
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = if (sym.length >= 2) w * 0.40f else w * 0.50f
        val ty = oval.centerY() - (paint.descent() + paint.ascent()) / 2f
        // 带描边的醒目大字
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = dp(2.4f)
        paint.color = Color.parseColor("#212121")
        canvas.drawText(sym, oval.centerX(), ty, paint)
        paint.style = Paint.Style.FILL
        paint.color = if (wild) Color.WHITE else Color.parseColor("#FFFDE7")
        canvas.drawText(sym, oval.centerX(), ty, paint)
        canvas.restore()
        canvas.restore()
        // 左上角小字
        val mini = displaySymbol(UnoRules.symbol(c))
        paint.style = Paint.Style.FILL
        paint.textAlign = Paint.Align.LEFT
        paint.typeface = Typeface.DEFAULT_BOLD
        paint.textSize = w * 0.24f
        paint.color = Color.WHITE
        paint.setShadowLayer(dp(1.2f), 0f, dp(0.8f), Color.BLACK)
        canvas.drawText(mini, rect.left + w * 0.10f, rect.top + h * 0.22f, paint)
        // 右下角倒置小字
        canvas.save(); canvas.rotate(180f, rect.right - w * 0.22f, rect.bottom - h * 0.13f)
        paint.textAlign = Paint.Align.RIGHT
        canvas.drawText(mini, rect.right - w * 0.10f, rect.bottom - h * 0.07f, paint)
        canvas.restore()
        paint.clearShadowLayer()
        // 描边
        border.color = if (selected) Color.parseColor("#FFC107") else Color.parseColor("#FFF8E1")
        border.strokeWidth = if (selected) dp(3f) else dp(1.2f)
        canvas.drawRoundRect(rect, r, r, border)
        if (selected) {
            border.color = Color.parseColor("#80FFE082"); border.strokeWidth = dp(1f)
            val outer = RectF(rect.left - dp(1.4f), rect.top - dp(1.4f), rect.right + dp(1.4f), rect.bottom + dp(1.4f))
            canvas.drawRoundRect(outer, r + dp(1.4f), r + dp(1.4f), border)
        }
    }

    private fun displaySymbol(raw: String): String {
        if (!I18n.isEnglish(context)) return raw
        return when (raw) {
            "禁" -> "S"
            "反" -> "R"
            "变" -> "W"
            else -> raw
        }
    }
}