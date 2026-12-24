package com.example.xiangqi.games.other

import com.example.xiangqi.i18n.I18n
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * 上帝版翻子气泡：展示当前剩余棋子池，点击任意一枚即作为该暗格翻开的棋子。
 * 气泡尖角指向被点击的暗格，可在棋盘上方或下方自动避让。
 */
class BanqiPiecePickerView(context: Context) : View(context) {

    var items: List<Int> = emptyList()
        private set
    var arrowOnTop = false
    var arrowX = 0f
    var onPick: ((Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    private val pad = dp(10f)
    private val arrowH = dp(8f)
    private val titleH = dp(25f)
    private val chipGap = dp(5f)
    private val chipSize = dp(40f)

    private var cols = 6
    private var rows = 1
    private var chipStartX = 0f
    private var chipStartY = 0f
    private var pressedIndex = -1
    private var downX = 0f
    private var downY = 0f

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val titleTypeface: Typeface = Typeface.create("serif", Typeface.BOLD)
    private val arrowPath = Path()

    init {
        isClickable = true
    }

    fun setItems(codes: List<Int>) {
        items = codes.sortedWith(
            compareBy<Int> { if (BanqiRules.side(it) == 1) 0 else 1 }
                .thenByDescending { BanqiRules.type(it) }
        )
        contentDescription = I18n.tr(context, "可选棋子：${items.joinToString(" ") { BanqiRules.pieceName(it) }}")
        requestLayout()
        invalidate()
    }

    private fun computeCols(w: Int) {
        cols = max(1, ((w - 2f * pad + chipGap) / (chipSize + chipGap)).toInt())
        rows = max(1, (items.size + cols - 1) / cols)
        val gridW = cols * chipSize + (cols - 1) * chipGap
        chipStartX = (w - gridW) / 2f
    }

    fun desiredHeight(w: Int): Int {
        computeCols(w)
        return (arrowH + 2f * pad + titleH + rows * chipSize + (rows - 1) * chipGap).toInt()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            dp(350f).toInt()
        } else {
            MeasureSpec.getSize(widthMeasureSpec)
        }
        computeCols(w)
        val needH = desiredHeight(w)
        val h = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) {
            needH
        } else {
            MeasureSpec.getSize(heightMeasureSpec)
        }
        setMeasuredDimension(w, h)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (cols <= 0) computeCols(width)
        val w = width.toFloat()
        val h = height.toFloat()
        val bodyLeft = dp(2f)
        val bodyRight = w - dp(2f)
        val bodyTop = if (arrowOnTop) arrowH else 0f
        val bodyBottom = h - if (arrowOnTop) 0f else arrowH
        val radius = dp(9f)
        chipStartY = bodyTop + pad + titleH

        // 气泡底
        fillPaint.style = Paint.Style.FILL
        fillPaint.color = 0xFFFBF2DE.toInt()
        canvas.drawRoundRect(bodyLeft, bodyTop, bodyRight, bodyBottom, radius, radius, fillPaint)

        strokePaint.style = Paint.Style.STROKE
        strokePaint.strokeWidth = dp(1.6f)
        strokePaint.color = 0xFF7B531F.toInt()
        canvas.drawRoundRect(bodyLeft, bodyTop, bodyRight, bodyBottom, radius, radius, strokePaint)

        // 尖角
        val ax = arrowX.coerceIn(dp(22f), w - dp(22f))
        val half = dp(9f)
        arrowPath.reset()
        if (arrowOnTop) {
            arrowPath.moveTo(ax - half, bodyTop + dp(1.5f))
            arrowPath.lineTo(ax, dp(1.5f))
            arrowPath.lineTo(ax + half, bodyTop + dp(1.5f))
        } else {
            arrowPath.moveTo(ax - half, bodyBottom - dp(1.5f))
            arrowPath.lineTo(ax, h - dp(1.5f))
            arrowPath.lineTo(ax + half, bodyBottom - dp(1.5f))
        }
        arrowPath.close()
        fillPaint.color = 0xFFFBF2DE.toInt()
        canvas.drawPath(arrowPath, fillPaint)
        strokePaint.strokeWidth = dp(1.8f)
        strokePaint.strokeCap = Paint.Cap.ROUND
        strokePaint.strokeJoin = Paint.Join.ROUND
        strokePaint.color = 0xFF7B531F.toInt()
        if (arrowOnTop) {
            canvas.drawLine(ax - half, bodyTop + dp(1.5f), ax, dp(1.5f), strokePaint)
            canvas.drawLine(ax, dp(1.5f), ax + half, bodyTop + dp(1.5f), strokePaint)
        } else {
            canvas.drawLine(ax - half, bodyBottom - dp(1.5f), ax, h - dp(1.5f), strokePaint)
            canvas.drawLine(ax, h - dp(1.5f), ax + half, bodyBottom - dp(1.5f), strokePaint)
        }

        // 标题
        textPaint.textAlign = Paint.Align.LEFT
        textPaint.typeface = titleTypeface
        textPaint.textSize = dp(13f)
        textPaint.color = 0xFF5C3A16.toInt()
        val title = I18n.tr(context, if (items.isEmpty()) "没有可翻的棋子" else "选择翻开的棋子 · 剩余 ${items.size}")
        canvas.drawText(title, pad + dp(2f), bodyTop + pad + titleH * 0.68f, textPaint)

        // 棋子按钮
        for (i in items.indices) {
            val row = i / cols
            val col = i % cols
            val cx = chipStartX + col * (chipSize + chipGap) + chipSize / 2f
            val cy = chipStartY + row * (chipSize + chipGap) + chipSize / 2f
            if (i == pressedIndex) {
                fillPaint.style = Paint.Style.FILL
                fillPaint.color = 0x33FFB300
                canvas.drawCircle(cx, cy, chipSize * 0.49f, fillPaint)
            }
            BanqiArt.drawPiece(canvas, cx, cy, chipSize * 0.43f, items[i], hidden = false)
            if (i == pressedIndex) {
                strokePaint.style = Paint.Style.STROKE
                strokePaint.strokeWidth = dp(2.2f)
                strokePaint.color = 0xFFE53935.toInt()
                canvas.drawCircle(cx, cy, chipSize * 0.47f, strokePaint)
            }
        }
    }

    private fun hitIndex(x: Float, y: Float): Int {
        if (items.isEmpty()) return -1
        val startY = (if (arrowOnTop) arrowH else 0f) + pad + titleH
        val hitR = chipSize * 0.48f
        val hitR2 = hitR * hitR
        for (i in items.indices) {
            val row = i / cols
            val col = i % cols
            val cx = chipStartX + col * (chipSize + chipGap) + chipSize / 2f
            val cy = startY + row * (chipSize + chipGap) + chipSize / 2f
            val dx = x - cx
            val dy = y - cy
            if (dx * dx + dy * dy <= hitR2) return i
        }
        return -1
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                pressedIndex = hitIndex(event.x, event.y)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val moved = kotlin.math.abs(event.x - downX) > dp(14f) || kotlin.math.abs(event.y - downY) > dp(14f)
                if (moved) pressedIndex = -1 else {
                    val idx = hitIndex(event.x, event.y)
                    if (idx != pressedIndex) pressedIndex = idx
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                val idx = pressedIndex
                pressedIndex = -1
                invalidate()
                if (idx in items.indices) {
                    performClick()
                    onPick?.invoke(items[idx])
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                pressedIndex = -1
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}