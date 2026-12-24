package com.example.xiangqi.games.popular

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

import com.example.xiangqi.i18n.I18n

/**
 * 贪吃蛇方向键：四臂连体十字，中心由对角线分成四个方向区域。
 * 支持按住不抬手直接滑向另一个方向，进入新区域立即切换并回调。
 */
class SnakeDpadView(
    context: Context,
    private val onDirection: (dx: Int, dy: Int) -> Unit
) : View(context) {

    private val density = resources.displayMetrics.density
    private val cornerRadius = 7f * density
    private val borderWidth = 1.2f * density
    private val seamWidth = 1.3f * density

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val activeOverlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(82, 8, 44, 85)
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    private val plusPath = Path()
    private val activePath = Path()
    private val arrowPath = Path()

    private var activeDx = 0
    private var activeDy = 0
    private var activePointerId = MotionEvent.INVALID_POINTER_ID

    init {
        isClickable = true
        contentDescription = I18n.tr(context, "贪吃蛇方向键，按住并滑动可切换方向")
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val inset = borderWidth + 0.5f * density
        val left = inset
        val top = inset
        val right = w - inset
        val bottom = h - inset
        val cw = (right - left) / 3f
        val ch = (bottom - top) / 3f
        val x1 = left + cw
        val x2 = left + cw * 2f
        val y1 = top + ch
        val y2 = top + ch * 2f
        val cx = (left + right) / 2f
        val cy = (top + bottom) / 2f

        buildPlusPath(left, top, right, bottom, x1, x2, y1, y2)

        fillPaint.shader = LinearGradient(
            left, top, left, bottom,
            Color.parseColor("#5FB0F5"), Color.parseColor("#1565C0"), Shader.TileMode.CLAMP
        )
        canvas.save()
        canvas.clipPath(plusPath)
        canvas.drawPaint(fillPaint)
        if (activeDx != 0 || activeDy != 0) {
            buildActivePath(left, top, right, bottom, x1, x2, y1, y2, cx, cy)
            canvas.drawPath(activePath, activeOverlayPaint)
        }
        // 中心四条斜缝，把中间区域分给上下左右四个方向
        linePaint.color = Color.parseColor("#0D47A1")
        linePaint.strokeWidth = seamWidth
        canvas.drawLine(x1, y1, cx, cy, linePaint)
        canvas.drawLine(x2, y1, cx, cy, linePaint)
        canvas.drawLine(x2, y2, cx, cy, linePaint)
        canvas.drawLine(x1, y2, cx, cy, linePaint)
        canvas.restore()

        // 外轮廓
        linePaint.color = Color.parseColor("#0D47A1")
        linePaint.strokeWidth = borderWidth
        canvas.drawPath(plusPath, linePaint)

        // 四个白色箭头
        val arm = minOf(cw, ch)
        val arrowHalf = arm * 0.24f
        val arrowLen = arm * 0.38f
        drawVerticalArrow(canvas, cx, (top + y1) / 2f, arrowHalf, arrowLen, pointingDown = false)
        drawVerticalArrow(canvas, cx, (y2 + bottom) / 2f, arrowHalf, arrowLen, pointingDown = true)
        drawHorizontalArrow(canvas, (left + x1) / 2f, cy, arrowHalf, arrowLen, pointingRight = false)
        drawHorizontalArrow(canvas, (x2 + right) / 2f, cy, arrowHalf, arrowLen, pointingRight = true)
    }

    private fun buildPlusPath(
        left: Float, top: Float, right: Float, bottom: Float,
        x1: Float, x2: Float, y1: Float, y2: Float
    ) {
        val pts = floatArrayOf(
            x1, top,
            x2, top,
            x2, y1,
            right, y1,
            right, y2,
            x2, y2,
            x2, bottom,
            x1, bottom,
            x1, y2,
            left, y2,
            left, y1,
            x1, y1
        )
        buildRoundedPolygon(plusPath, pts, cornerRadius)
    }

    private fun buildRoundedPolygon(path: Path, pts: FloatArray, radius: Float) {
        path.reset()
        val n = pts.size / 2
        val ix = FloatArray(n)
        val iy = FloatArray(n)
        val ox = FloatArray(n)
        val oy = FloatArray(n)
        for (i in 0 until n) {
            val curX = pts[i * 2]
            val curY = pts[i * 2 + 1]
            val prev = (i + n - 1) % n
            val next = (i + 1) % n
            val px = pts[prev * 2]
            val py = pts[prev * 2 + 1]
            val nx = pts[next * 2]
            val ny = pts[next * 2 + 1]
            val pinX = px - curX
            val pinY = py - curY
            val pinLen = kotlin.math.hypot(pinX.toDouble(), pinY.toDouble()).toFloat().coerceAtLeast(0.001f)
            val poutX = nx - curX
            val poutY = ny - curY
            val poutLen = kotlin.math.hypot(poutX.toDouble(), poutY.toDouble()).toFloat().coerceAtLeast(0.001f)
            // 只给十字外轮廓圆角；四个内凹拐角保持锐角，避免出现额外凸起
            val cross = pinX * poutY - pinY * poutX
            val cornerR = if (cross > 0f) 0f else radius
            val rIn = minOf(cornerR, pinLen / 2f)
            val rOut = minOf(cornerR, poutLen / 2f)
            ix[i] = curX + pinX / pinLen * rIn
            iy[i] = curY + pinY / pinLen * rIn
            ox[i] = curX + poutX / poutLen * rOut
            oy[i] = curY + poutY / poutLen * rOut
        }
        path.moveTo(ox[0], oy[0])
        for (i in 1 until n) {
            path.lineTo(ix[i], iy[i])
            path.quadTo(pts[i * 2], pts[i * 2 + 1], ox[i], oy[i])
        }
        path.lineTo(ix[0], iy[0])
        path.quadTo(pts[0], pts[1], ox[0], oy[0])
        path.close()
    }

    private fun buildActivePath(
        left: Float, top: Float, right: Float, bottom: Float,
        x1: Float, x2: Float, y1: Float, y2: Float,
        cx: Float, cy: Float
    ) {
        activePath.reset()
        when {
            activeDx == 0 && activeDy < 0 -> {
                activePath.moveTo(x1, top)
                activePath.lineTo(x2, top)
                activePath.lineTo(x2, y1)
                activePath.lineTo(cx, cy)
                activePath.lineTo(x1, y1)
            }
            activeDx == 0 && activeDy > 0 -> {
                activePath.moveTo(x1, y2)
                activePath.lineTo(cx, cy)
                activePath.lineTo(x2, y2)
                activePath.lineTo(x2, bottom)
                activePath.lineTo(x1, bottom)
            }
            activeDx < 0 && activeDy == 0 -> {
                activePath.moveTo(left, y1)
                activePath.lineTo(x1, y1)
                activePath.lineTo(cx, cy)
                activePath.lineTo(x1, y2)
                activePath.lineTo(left, y2)
            }
            activeDx > 0 && activeDy == 0 -> {
                activePath.moveTo(x2, y1)
                activePath.lineTo(right, y1)
                activePath.lineTo(right, y2)
                activePath.lineTo(x2, y2)
                activePath.lineTo(cx, cy)
            }
        }
        activePath.close()
    }

    private fun drawVerticalArrow(
        canvas: Canvas, cx: Float, cy: Float,
        halfW: Float, len: Float, pointingDown: Boolean
    ) {
        arrowPath.reset()
        val half = len / 2f
        if (pointingDown) {
            arrowPath.moveTo(cx, cy + half)
            arrowPath.lineTo(cx - halfW, cy - half)
            arrowPath.lineTo(cx + halfW, cy - half)
        } else {
            arrowPath.moveTo(cx, cy - half)
            arrowPath.lineTo(cx + halfW, cy + half)
            arrowPath.lineTo(cx - halfW, cy + half)
        }
        arrowPath.close()
        canvas.drawPath(arrowPath, arrowPaint)
    }

    private fun drawHorizontalArrow(
        canvas: Canvas, cx: Float, cy: Float,
        halfH: Float, len: Float, pointingRight: Boolean
    ) {
        arrowPath.reset()
        val half = len / 2f
        if (pointingRight) {
            arrowPath.moveTo(cx + half, cy)
            arrowPath.lineTo(cx - half, cy - halfH)
            arrowPath.lineTo(cx - half, cy + halfH)
        } else {
            arrowPath.moveTo(cx - half, cy)
            arrowPath.lineTo(cx + half, cy + halfH)
            arrowPath.lineTo(cx + half, cy - halfH)
        }
        arrowPath.close()
        canvas.drawPath(arrowPath, arrowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                parent?.requestDisallowInterceptTouchEvent(true)
                updateDirection(event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx >= 0) updateDirection(event.getX(idx), event.getY(idx))
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (event.getPointerId(event.actionIndex) == activePointerId) {
                    activePointerId = MotionEvent.INVALID_POINTER_ID
                    clearActive()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                clearActive()
                performClick()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                clearActive()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun clearActive() {
        if (activeDx != 0 || activeDy != 0) {
            activeDx = 0
            activeDy = 0
            invalidate()
        }
    }

    private fun updateDirection(x: Float, y: Float) {
        if (width <= 0 || height <= 0) return
        val dx = x - width / 2f
        val dy = y - height / 2f
        val ndx: Int
        val ndy: Int
        if (abs(dx) > abs(dy)) {
            ndx = if (dx >= 0f) 1 else -1
            ndy = 0
        } else {
            ndx = 0
            ndy = if (dy >= 0f) 1 else -1
        }
        if (ndx != activeDx || ndy != activeDy) {
            activeDx = ndx
            activeDy = ndy
            invalidate()
            onDirection(ndx, ndy)
        }
    }
}