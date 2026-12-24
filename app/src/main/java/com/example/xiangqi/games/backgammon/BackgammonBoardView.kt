package com.example.xiangqi.games.backgammon

import com.example.xiangqi.i18n.I18n
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.max
import kotlin.math.min

/** 双陆棋棋盘 View：两排各 12 个点（0~11 在上排，12~23 在下排），含棋子、骰子、高亮。 */
class BackgammonBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var game: BackgammonGame? = null
    var selected: Int? = null
    var targets: Set<Int> = emptySet()
    var onPointTap: ((Int) -> Unit)? = null
    /** 180° 翻转棋盘显示（玩家执黑时视角朝上）。 */
    var flipped: Boolean = false

    private val density = resources.displayMetrics.density
    private val scaledDensity = resources.displayMetrics.scaledDensity
    private fun d(v: Float): Float = v * density

    private val bgPaint = Paint().apply { color = Color.parseColor("#E7C586") }
    private val borderPaint = Paint().apply {
        color = Color.parseColor("#5D4037"); style = Paint.Style.STROKE; strokeWidth = d(1.8f)
    }
    private val whitePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FAFAFA") }
    private val blackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#212121") }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#757575"); style = Paint.Style.STROKE; strokeWidth = d(1f)
    }
    private val whitePointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#D7B27A") }
    private val blackPointPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#8B5A2B") }
    private val highPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66FFD54F") }
    private val diceBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CCF5E7C8") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#3E2723"); textAlign = Paint.Align.CENTER
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFEFE3C2"); textAlign = Paint.Align.CENTER; isFakeBoldText = true
    }
    private val diceRect = RectF()
    private val path = Path()

    private var boardLeft = 0f
    private var boardTop = 0f
    private var cellW = 0f
    private var boardH = 0f
    private var checkerR = 0f
    private var checkerStep = 0f

    /**
     * 依据 View 实际尺寸 + 屏幕密度计算棋盘几何：保持棋盘宽高比、水平/垂直居中，棋子/边框/文字全部按 dp/sp 缩放。
     * 旧实现硬编码 80px/10px/26px，横屏高分屏上棋子小得几乎看不见，棋盘还会被拉伸变形。
     */
    private fun metrics() {
        val padX = d(8f)
        val padY = d(4f)
        textPaint.textSize = 12f * scaledDensity
        labelPaint.textSize = 12f * scaledDensity
        // 提示文字区域高度跟随系统字体缩放，避免大字体时顶部文字被裁
        val labelH = (labelPaint.textSize * 1.35f).coerceAtLeast(d(18f))
        val availW = (width - 2 * padX).coerceAtLeast(1f)
        val availH = (height - 2 * padY - labelH * 2).coerceAtLeast(1f)
        val aspect = 1.72f
        // 横屏寸土寸金：棋盘整体收 6%，四周留出更舒服的呼吸边距
        val boardW = min(availW, availH * aspect) * 0.94f
        cellW = boardW / 12f
        boardH = boardW / aspect
        boardLeft = (width - boardW) / 2f
        boardTop = padY + labelH + (availH - boardH) / 2f
        checkerStep = min(cellW * 0.50f, (boardH / 2f * 0.72f) / 5f).coerceAtLeast(d(3f))
        checkerR = min(cellW * 0.34f, checkerStep * 0.54f).coerceAtLeast(d(3f))
        borderPaint.strokeWidth = d(1.8f)
        ringPaint.strokeWidth = d(1f)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        metrics()
        val g = game ?: return
        val boardW = cellW * 12f
        canvas.drawRect(boardLeft, boardTop, boardLeft + boardW, boardTop + boardH, bgPaint)
        canvas.drawRect(boardLeft, boardTop, boardLeft + boardW, boardTop + boardH, borderPaint)
        val half = boardH / 2f
        for (i in 0..11) {
            val x = boardLeft + i * cellW
            // 上排 point 0..11，三角尖朝下
            path.reset()
            path.moveTo(x, boardTop); path.lineTo(x + cellW, boardTop); path.lineTo(x + cellW / 2, boardTop + half * 0.85f); path.close()
            canvas.drawPath(path, if (i % 2 == 0) whitePointPaint else blackPointPaint)
            // 下排 point 12..23，尖端朝上
            path.reset()
            path.moveTo(x, boardTop + boardH); path.lineTo(x + cellW, boardTop + boardH); path.lineTo(x + cellW / 2, boardTop + boardH - half * 0.85f); path.close()
            canvas.drawPath(path, if (i % 2 == 0) blackPointPaint else whitePointPaint)
        }
        // 中栏
        canvas.drawLine(boardLeft, boardTop + half, boardLeft + boardW, boardTop + half, borderPaint)
        // 选中/目标高亮
        val sel = selected
        if (sel != null && sel >= 0 && sel < 24) drawHighlight(canvas, sel)
        for (t in targets) if (t in 0..23) drawHighlight(canvas, t)
        // 棋子：先映射显示坐标（翻转时 180° 旋转），避免视角颠倒；根据该点棋子数量动态压缩步距。
        for (i in 0..23) {
            val w = g.white[i]; val b = g.black[i]
            val cnt = max(w, b)
            if (cnt <= 0) continue
            val di = displayIndex(i)
            val col = di % 12
            val topRow = di < 12
            val cx = boardLeft + col * cellW + cellW / 2
            val baseY = if (topRow) boardTop + checkerR + d(2f) else boardTop + boardH - checkerR - d(2f)
            val dir = if (topRow) 1f else -1f
            val step = checkerStep * min(1f, 5f / cnt.toFloat())
            for (k in 0 until w) drawChecker(canvas, cx, baseY + dir * (k * step), true)
            for (k in 0 until b) drawChecker(canvas, cx, baseY + dir * (k * step), false)
        }
        // 骰子（中栏带底色，避免与三角形混在一起看不清）
        val diceText = if (g.dice.isEmpty()) "—" else g.dice.joinToString(" ")
        val fullDice = I18n.tr(context, "骰子: $diceText")
        val tw = textPaint.measureText(fullDice)
        diceRect.set(
            width / 2f - tw / 2f - d(7f), boardTop + half - d(11f),
            width / 2f + tw / 2f + d(7f), boardTop + half + d(11f)
        )
        canvas.drawRoundRect(diceRect, d(5f), d(5f), diceBgPaint)
        canvas.drawText(fullDice, width / 2f, boardTop + half + textPaint.textSize * 0.36f, textPaint)
        // 顶部：离盘/牢房提示；底部：黑方离盘/牢房提示
        val padY = d(4f)
        val labelH = (labelPaint.textSize * 1.35f).coerceAtLeast(d(18f))
        val topY = padY + labelH / 2f + labelPaint.textSize * 0.35f
        val bottomY = height - padY - labelH / 2f + labelPaint.textSize * 0.35f
        canvas.drawText(I18n.tr(context, "白离 ${g.offW}"), d(40f), topY, labelPaint)
        canvas.drawText(I18n.tr(context, "白牢 ${g.barW}"), width / 2f, topY, labelPaint)
        canvas.drawText(I18n.tr(context, "黑牢 ${g.barB}"), width / 2f, bottomY, labelPaint)
        canvas.drawText(I18n.tr(context, "黑离 ${g.offB}"), width - d(40f), bottomY, labelPaint)
    }

    private fun displayIndex(i: Int): Int = if (flipped) 23 - i else i

    private fun drawHighlight(canvas: Canvas, i: Int) {
        val di = displayIndex(i)
        val col = di % 12
        val x = boardLeft + col * cellW
        if (di < 12) canvas.drawRect(x, boardTop, x + cellW, boardTop + boardH / 2, highPaint)
        else canvas.drawRect(x, boardTop + boardH / 2, x + cellW, boardTop + boardH, highPaint)
    }

    private fun drawChecker(canvas: Canvas, cx: Float, cy: Float, isWhite: Boolean) {
        canvas.drawCircle(cx, cy, checkerR, if (isWhite) whitePaint else blackPaint)
        if (isWhite) canvas.drawCircle(cx, cy, checkerR, ringPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_DOWN) {
            metrics()
            val y = event.y
            val boardW = cellW * 12f
            // 顶部/底部牢房区域都可以点选牢房（翻转视角后也顺手）
            if ((y < boardTop || y > boardTop + boardH) && event.x in boardLeft..(boardLeft + boardW)) {
                onPointTap?.invoke(-1); return true
            }
            // 右侧离盘区（点棋盘右边空白）
            if (event.x > boardLeft + boardW) { onPointTap?.invoke(24); return true }
            if (y in boardTop..(boardTop + boardH)) {
                val col = ((event.x - boardLeft) / cellW).toInt()
                if (col in 0..11) {
                    val top = y < boardTop + boardH / 2f
                    val raw = if (top) col else 12 + col
                    onPointTap?.invoke(if (flipped) 23 - raw else raw)
                    performClick()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean { super.performClick(); return true }
}