package com.example.xiangqi.games.malaysian

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min

/** Main Chator 棋盘 View：8×8 深浅格、中式棋子文字、待升变兵标记、选中/可走/上一步高亮。 */
class MalaysianBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var board: Array<IntArray> = emptyArray()
    var selected: Pair<Int, Int>? = null
    var targets: Set<Pair<Int, Int>> = emptySet()
    var lastMove: MMove? = null
    var onSquareTap: ((row: Int, col: Int) -> Unit)? = null

    private var cell = 0f
    private var ox = 0f
    private var oy = 0f

    private val lightPaint = Paint().apply { color = Color.parseColor("#F2D9A6") }
    private val darkPaint = Paint().apply { color = Color.parseColor("#B58863") }
    private val selPaint = Paint().apply { color = Color.parseColor("#88FFD54F") }
    private val targetPaint = Paint().apply { color = Color.parseColor("#8034A853") }
    private val lastPaint = Paint().apply { color = Color.parseColor("#55EF5350") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5D4037"); style = Paint.Style.STROKE; strokeWidth = 1.5f
    }
    private val pieceBgW = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFF8E1") }
    private val pieceBgB = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#263238") }
    private val pieceRingW = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8D6E63"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val pieceRingB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#B0BEC5"); style = Paint.Style.STROKE; strokeWidth = 2f
    }
    private val textW = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3E2723"); textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val textB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFF"); textAlign = Paint.Align.CENTER; typeface = android.graphics.Typeface.DEFAULT_BOLD
    }
    private val pendingW = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#D84315"); style = Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val pendingB = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB74D"); style = Paint.Style.STROKE; strokeWidth = 2.5f
    }
    private val coordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#664A3A"); textSize = 20f
    }

    private fun setupMetrics() {
        val total = min(width, height).toFloat()
        cell = total / 8f
        ox = (width - total) / 2f
        oy = (height - total) / 2f
    }

    private fun pieceLabel(type: Int): String = when (type) {
        MalaysianRules.KING -> "王"
        MalaysianRules.QUEEN -> "后"
        MalaysianRules.BISHOP -> "象"
        MalaysianRules.KNIGHT -> "马"
        MalaysianRules.ROOK -> "车"
        MalaysianRules.PAWN -> "兵"
        MalaysianRules.PENDING -> "升"
        else -> ""
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        setupMetrics()
        if (cell <= 0f) return
        canvas.drawRect(ox, oy, ox + cell * 8, oy + cell * 8, lightPaint)
        val lm = lastMove
        for (r in 0..7) for (c in 0..7) {
            val left = ox + c * cell; val top = oy + r * cell
            if ((r + c) % 2 == 1) canvas.drawRect(left, top, left + cell, top + cell, darkPaint)
            if (selected == (r to c)) canvas.drawRect(left, top, left + cell, top + cell, selPaint)
            if (targets.contains(r to c)) canvas.drawCircle(left + cell / 2, top + cell / 2, cell * 0.20f, targetPaint)
            if (lm != null && ((lm.fr == r && lm.fc == c) || (lm.tr == r && lm.tc == c))) canvas.drawRect(left, top, left + cell, top + cell, lastPaint)
            canvas.drawRect(left, top, left + cell, top + cell, gridPaint)
        }
        // 中央两条大对角线上标出升变目标点（小圆点提示）
        for (c in 0..7) {
            for (targetPair in arrayOf(MalaysianRules.PROMO_ROW_WHITE[c] to c, MalaysianRules.PROMO_ROW_BLACK[c] to c)) {
                val cx = ox + (targetPair.second + 0.5f) * cell
                val cy = oy + (targetPair.first + 0.5f) * cell
                canvas.drawCircle(cx, cy, cell * 0.05f, coordPaint)
            }
        }
        for (r in 0..7) for (c in 0..7) {
            val p = board[r][c]
            if (p == 0) continue
            val side = if (p > 0) 0 else 1
            val tp = if (p < 0) -p else p
            val cx = ox + (c + 0.5f) * cell; val cy = oy + (r + 0.5f) * cell
            val rad = cell * 0.38f
            if (side == 0) {
                canvas.drawCircle(cx, cy, rad, pieceBgW)
                canvas.drawCircle(cx, cy, rad, pieceRingW)
            } else {
                canvas.drawCircle(cx, cy, rad, pieceBgB)
                canvas.drawCircle(cx, cy, rad, pieceRingB)
            }
            val label = pieceLabel(tp)
            val paint = if (side == 0) textW else textB
            paint.textSize = rad * 1.15f
            val fm = paint.fontMetrics
            val baseline = cy - (fm.ascent + fm.descent) / 2f
            canvas.drawText(label, cx, baseline, paint)
            if (tp == MalaysianRules.PENDING) {
                canvas.drawCircle(cx, cy, rad * 0.86f, if (side == 0) pendingW else pendingB)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            setupMetrics()
            if (cell > 0f) {
                val c = ((event.x - ox) / cell).toInt()
                val r = ((event.y - oy) / cell).toInt()
                if (r in 0..7 && c in 0..7) {
                    onSquareTap?.invoke(r, c)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}