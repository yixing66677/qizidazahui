package com.example.xiangqi.games.popular

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * 可缩放/拖动的扫雷棋盘：
 * - 单指拖动平移；双指捏合缩放（围绕双指焦点）
 * - 单击翻开、长按插旗；坐标换算和当前缩放/平移保持一致
 * - 小棋盘默认整盘适配居中；超大自定义棋盘默认放大到可读大小并居中，可缩小看全貌或放大细看
 */
class MinesweeperBoardView @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    var onCellTap: ((Int, Int) -> Unit)? = null
    var onCellLongPress: ((Int, Int) -> Unit)? = null
    /** true 时单击等同插旗（长按也仍可插旗）。 */
    var flagMode: Boolean = false

    private var cols = 9
    private var rows = 9
    private var mine = Array(9) { BooleanArray(9) }
    private var revealed = Array(9) { BooleanArray(9) }
    private var flagged = Array(9) { BooleanArray(9) }
    private var wrongFlags = Array(9) { BooleanArray(9) }
    private var explodedR = -1
    private var explodedC = -1
    private var hintR = -1
    private var hintC = -1

    private val density = resources.displayMetrics.density
    private fun d(v: Float): Float = v * density

    private var viewW = 0f
    private var viewH = 0f
    private var baseCell = 0f
    private var baseW = 0f
    private var baseH = 0f
    private var scale = 1f
    private var minScale = 1f
    private var maxScale = 2.5f
    private var offX = 0f
    private var offY = 0f
    private var layoutReady = false

    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#808080") }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bevelLightPaint = Paint().apply { color = Color.parseColor("#FFFFFF") }
    private val bevelDarkPaint = Paint().apply { color = Color.parseColor("#6E6E6E") }
    private val gridLinePaint = Paint().apply {
        color = Color.parseColor("#909090"); style = Paint.Style.STROKE
    }
    private val numberPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    private val iconStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bombPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#111111") }
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E0E0E0") }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF6D00"); style = Paint.Style.STROKE
    }
    private val flagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#E00000") }
    private val polePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111111"); style = Paint.Style.STROKE; strokeCap = Paint.Cap.SQUARE
    }
    private val rect = RectF()
    private val flagPath = Path()

    fun setBoard(
        cols: Int, rows: Int,
        mine: Array<BooleanArray>, revealed: Array<BooleanArray>, flagged: Array<BooleanArray>,
        resetView: Boolean,
        explodedR: Int = -1,
        explodedC: Int = -1,
        wrongFlags: Array<BooleanArray> = Array(rows) { BooleanArray(cols) }
    ) {
        val dimsChanged = this.cols != cols || this.rows != rows
        this.cols = cols
        this.rows = rows
        this.mine = mine
        this.revealed = revealed
        this.flagged = flagged
        this.wrongFlags = wrongFlags
        this.explodedR = explodedR
        this.explodedC = explodedC
        if (resetView || dimsChanged) {
            if (viewW > 0f && viewH > 0f) {
                setupBase()
                resetTransform()
            } else {
                layoutReady = false
            }
        }
        invalidate()
    }

    fun resetView() {
        if (viewW <= 0f || viewH <= 0f) return
        setupBase()
        resetTransform()
        invalidate()
    }

    fun clearHint() {
        hintR = -1; hintC = -1
        invalidate()
    }

    /** 高亮提示格；如果它在当前视野外，平移棋盘把它带到视野中央（不改变缩放）。 */
    fun showHint(r: Int, c: Int) {
        hintR = r; hintC = c
        if (layoutReady && r in 0 until rows && c in 0 until cols) {
            val cellPx = baseCell * scale
            val cx = offX + (c + 0.5f) * cellPx
            val cy = offY + (r + 0.5f) * cellPx
            offX += viewW / 2f - cx
            offY += viewH / 2f - cy
            clampTransform()
        }
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = w.toFloat()
        viewH = h.toFloat()
        if (viewW > 0f && viewH > 0f) {
            setupBase()
            resetTransform()
        }
    }

    private fun setupBase() {
        if (viewW <= 0f || viewH <= 0f || cols <= 0 || rows <= 0) return
        val pad = d(6f)
        val availW = (viewW - 2 * pad).coerceAtLeast(1f)
        val availH = (viewH - 2 * pad).coerceAtLeast(1f)
        baseCell = min(availW / cols, availH / rows).coerceAtLeast(1f)
        baseW = baseCell * cols
        baseH = baseCell * rows
        minScale = 1f
        // 最大放大到一格约 52dp，保证任何尺寸的棋盘都能放大到方便点按
        maxScale = max(2.5f, d(52f) / baseCell)
        layoutReady = true
    }

    private fun initialScale(): Float {
        val readableCell = d(22f)
        return if (baseCell >= readableCell) 1f
        else (readableCell / baseCell).coerceIn(1f, maxScale)
    }

    private fun resetTransform() {
        if (!layoutReady) return
        scale = initialScale()
        offX = (viewW - baseW * scale) / 2f
        offY = (viewH - baseH * scale) / 2f
        clampTransform()
    }

    private fun clampTransform() {
        val sw = baseW * scale
        val sh = baseH * scale
        offX = if (sw <= viewW) (viewW - sw) / 2f else offX.coerceIn(viewW - sw, 0f)
        offY = if (sh <= viewH) (viewH - sh) / 2f else offY.coerceIn(viewH - sh, 0f)
    }

    private fun cellAt(x: Float, y: Float): Pair<Int, Int>? {
        if (!layoutReady) return null
        val cellPx = baseCell * scale
        if (cellPx <= 0f) return null
        val c = floor((x - offX) / cellPx).toInt()
        val r = floor((y - offY) / cellPx).toInt()
        return if (r in 0 until rows && c in 0 until cols) r to c else null
    }

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        private var lastFocusX = 0f
        private var lastFocusY = 0f

        override fun onScaleBegin(detector: ScaleGestureDetector): Boolean {
            lastFocusX = detector.focusX
            lastFocusY = detector.focusY
            return layoutReady
        }

        override fun onScale(detector: ScaleGestureDetector): Boolean {
            if (!layoutReady) return false
            val old = scale
            val newScale = (old * detector.scaleFactor).coerceIn(minScale, maxScale)
            val ratio = newScale / old
            // 双指整体移动先平移，再围绕双指焦点缩放
            offX += detector.focusX - lastFocusX
            offY += detector.focusY - lastFocusY
            offX = detector.focusX - (detector.focusX - offX) * ratio
            offY = detector.focusY - (detector.focusY - offY) * ratio
            scale = newScale
            lastFocusX = detector.focusX
            lastFocusY = detector.focusY
            clampTransform()
            invalidate()
            return true
        }
    })

    /** 本次按下到抬起期间是否出现过双指或拖动；用于屏蔽缩放/拖动结束时的误点击。 */
    private var gestureHadMultiTouch = false
    private var gestureHadScroll = false

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true

        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, distanceX: Float, distanceY: Float): Boolean {
            if (!layoutReady || e2.pointerCount > 1 || scaleDetector.isInProgress) return false
            gestureHadScroll = true
            offX -= distanceX
            offY -= distanceY
            clampTransform()
            invalidate()
            return true
        }

        override fun onSingleTapUp(e: MotionEvent): Boolean {
            if (!layoutReady || scaleDetector.isInProgress || gestureHadMultiTouch || gestureHadScroll) return false
            val cell = cellAt(e.x, e.y) ?: return false
            performClick()
            if (flagMode) onCellLongPress?.invoke(cell.first, cell.second)
            else onCellTap?.invoke(cell.first, cell.second)
            return true
        }

        override fun onLongPress(e: MotionEvent) {
            if (!layoutReady || scaleDetector.isInProgress || gestureHadMultiTouch || gestureHadScroll) return
            val cell = cellAt(e.x, e.y) ?: return
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onCellLongPress?.invoke(cell.first, cell.second)
        }
    })

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                gestureHadMultiTouch = false
                gestureHadScroll = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> gestureHadMultiTouch = true
        }
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            // 先让手势识别器处理抬起事件，再清状态；这样双指松开时不会被误判为单击
            gestureHadMultiTouch = false
            gestureHadScroll = false
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun mineCount(r: Int, c: Int): Int {
        var n = 0
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (nr in 0 until rows && nc in 0 until cols && mine[nr][nc]) n++
        }
        return n
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!layoutReady) return
        val cellPx = baseCell * scale
        if (cellPx <= 0f) return
        val boardR = offX + baseW * scale
        val boardB = offY + baseH * scale
        canvas.drawRect(offX, offY, boardR, boardB, boardBgPaint)

        val startC = max(0, floor((-offX) / cellPx).toInt() - 1)
        val endC = min(cols - 1, floor((width - offX) / cellPx).toInt() + 1)
        val startR = max(0, floor((-offY) / cellPx).toInt() - 1)
        val endR = min(rows - 1, floor((height - offY) / cellPx).toInt() + 1)
        if (startC > endC || startR > endR) return

        // 经典 Windows 扫雷：平铺正方形格、未翻开是凸起灰块、翻开是平面灰底。
        val bevel = (cellPx * 0.10f).coerceIn(d(1f), d(3.2f))
        numberPaint.textSize = (cellPx * 0.66f).coerceAtLeast(d(4f))
        val showText = cellPx >= d(7f)
        val showIcon = cellPx >= d(5f)

        for (r in startR..endR) {
            for (c in startC..endC) {
                val l = offX + c * cellPx
                val t = offY + r * cellPx
                val rr = offX + (c + 1) * cellPx
                val bb = offY + (r + 1) * cellPx
                rect.set(l, t, rr, bb)
                val rev = revealed[r][c]
                val flaggedHere = !rev && flagged[r][c]
                val wrongHere = flaggedHere && r < wrongFlags.size && c < wrongFlags[r].size && wrongFlags[r][c]
                if (rev && mine[r][c]) {
                    val exploded = r == explodedR && c == explodedC
                    cellPaint.color = if (exploded) Color.parseColor("#FF0000") else Color.parseColor("#C0C0C0")
                    canvas.drawRect(l, t, rr, bb, cellPaint)
                    if (!exploded) {
                        gridLinePaint.strokeWidth = 1f
                        canvas.drawRect(l + 0.5f, t + 0.5f, rr - 0.5f, bb - 0.5f, gridLinePaint)
                    }
                    if (showIcon) drawBomb(canvas, rect, cellPx)
                } else if (rev) {
                    cellPaint.color = Color.parseColor("#C0C0C0")
                    canvas.drawRect(l, t, rr, bb, cellPaint)
                    gridLinePaint.strokeWidth = 1f
                    canvas.drawRect(l + 0.5f, t + 0.5f, rr - 0.5f, bb - 0.5f, gridLinePaint)
                    val cnt = mineCount(r, c)
                    if (cnt > 0 && showText) {
                        numberPaint.color = numberColor(cnt)
                        val baseY = rect.centerY() - (numberPaint.descent() + numberPaint.ascent()) / 2f
                        canvas.drawText(cnt.toString(), rect.centerX(), baseY, numberPaint)
                    }
                } else {
                    // 凸起按钮：左上亮边 + 右下暗边
                    cellPaint.color = Color.parseColor("#C0C0C0")
                    canvas.drawRect(l, t, rr, bb, cellPaint)
                    canvas.drawRect(l, t, rr, t + bevel, bevelLightPaint)
                    canvas.drawRect(l, t, l + bevel, bb, bevelLightPaint)
                    canvas.drawRect(l, bb - bevel, rr, bb, bevelDarkPaint)
                    canvas.drawRect(rr - bevel, t, rr, bb, bevelDarkPaint)
                    if (flaggedHere && showIcon) {
                        if (wrongHere) drawWrongFlag(canvas, rect, cellPx) else drawFlag(canvas, rect, cellPx)
                    }
                }
                if (r == hintR && c == hintC) {
                    hintPaint.strokeWidth = (cellPx * 0.10f).coerceIn(d(2.5f), d(6f))
                    val inset = hintPaint.strokeWidth / 2f
                    rect.inset(inset, inset)
                    canvas.drawRect(rect, hintPaint)
                }
            }
        }
    }

    /** 经典 Windows 扫雷数字配色：蓝1、绿2、红3、深蓝4、栗5、青6、黑7、灰8。 */
    private fun numberColor(cnt: Int): Int = when (cnt) {
        1 -> Color.parseColor("#0000FF")
        2 -> Color.parseColor("#008000")
        3 -> Color.parseColor("#FF0000")
        4 -> Color.parseColor("#000080")
        5 -> Color.parseColor("#800000")
        6 -> Color.parseColor("#008080")
        7 -> Color.parseColor("#000000")
        else -> Color.parseColor("#808080")
    }

    private fun drawBomb(canvas: Canvas, r: RectF, cellPx: Float) {
        val cx = r.centerX(); val cy = r.centerY()
        val rad = cellPx * 0.23f
        // 地雷尖刺
        iconStroke.color = Color.parseColor("#111111")
        iconStroke.strokeWidth = (cellPx * 0.065f).coerceAtLeast(1.5f)
        for (k in 0 until 4) {
            val ang = k * Math.PI / 4.0
            val dx = (kotlin.math.cos(ang) * rad * 1.48f).toFloat()
            val dy = (kotlin.math.sin(ang) * rad * 1.48f).toFloat()
            canvas.drawLine(cx - dx, cy - dy, cx + dx, cy + dy, iconStroke)
        }
        canvas.drawCircle(cx, cy, rad, bombPaint)
        // 左上高光
        canvas.drawCircle(cx - rad * 0.32f, cy - rad * 0.32f, rad * 0.18f, highlightPaint)
    }

    private fun drawFlag(canvas: Canvas, r: RectF, cellPx: Float) {
        val cx = r.centerX(); val cy = r.centerY()
        val poleX = cx - cellPx * 0.08f
        val top = cy - cellPx * 0.30f
        val bottom = cy + cellPx * 0.25f
        val sw = (cellPx * 0.085f).coerceAtLeast(1.5f)
        polePaint.strokeWidth = sw
        canvas.drawLine(poleX, top, poleX, bottom, polePaint)
        canvas.drawLine(poleX - cellPx * 0.22f, bottom, poleX + cellPx * 0.20f, bottom, polePaint)
        flagPath.reset()
        flagPath.moveTo(poleX, top)
        flagPath.lineTo(poleX + cellPx * 0.34f, top + cellPx * 0.15f)
        flagPath.lineTo(poleX, top + cellPx * 0.30f)
        flagPath.close()
        canvas.drawPath(flagPath, flagPaint)
    }

    private fun drawWrongFlag(canvas: Canvas, r: RectF, cellPx: Float) {
        // 错旗：显示这里其实有雷，并画红叉
        drawBomb(canvas, r, cellPx)
        val cx = r.centerX(); val cy = r.centerY()
        iconStroke.color = Color.parseColor("#FF1744")
        iconStroke.strokeWidth = (cellPx * 0.10f).coerceAtLeast(2f)
        val dd = cellPx * 0.24f
        canvas.drawLine(cx - dd, cy - dd, cx + dd, cy + dd, iconStroke)
        canvas.drawLine(cx + dd, cy - dd, cx - dd, cy + dd, iconStroke)
    }
}