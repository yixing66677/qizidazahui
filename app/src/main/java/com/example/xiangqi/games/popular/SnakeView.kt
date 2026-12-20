package com.example.xiangqi.games.popular

import com.example.xiangqi.i18n.I18n
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.min
import kotlin.random.Random

/** 贪吃蛇游戏画布：18×24 网格，支持方向键与滑动。 */
class SnakeView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0)
    : View(context, attrs, defStyleAttr) {

    private val cols = 18
    private val rows = 24
    private val snake = ArrayDeque<Pair<Int, Int>>()
    private var dx = 1
    private var dy = 0
    private var nextDx = 1
    private var nextDy = 0
    private var food = 10 to 10
    var score = 0
        private set
    var gameOver = false
        private set
    var running = true
    var onScoreChanged: (() -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!running) return
            tick()
            // 游戏结束后停止计时循环，避免每 240ms 空转耗电
            if (running && !gameOver) handler.postDelayed(this, 240L)
        }
    }
    private var downX = 0f
    private var downY = 0f
    private var hasHint = false
    private var hintDx = 0
    private var hintDy = 0
    private val hintFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44FFB300"); style = Paint.Style.FILL
    }
    private val hintStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFB300"); style = Paint.Style.STROKE
    }

    private val bgDarkPaint = Paint().apply { color = Color.parseColor("#0D2317") }
    private val checkerPaint = Paint().apply { color = Color.parseColor("#132C1D") }
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2C4E36"); style = Paint.Style.STROKE
    }
    private val wallPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#5D4037") }
    private val wallEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#BCAAA4"); style = Paint.Style.STROKE
    }
    private val boardEdgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFB74D"); style = Paint.Style.STROKE
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#66000000") }
    private val scrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#99000000") }
    private val headPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#7BE38C") }
    private val bodyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2EA04C") }
    private val eyePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val pupilPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#102417") }
    private val foodPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#F4511E") }
    private val foodGlowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#40FF7043") }
    private val foodShinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CCFFFFFF") }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; textSize = 42f; isFakeBoldText = true
    }
    private val subTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFE0B2"); textAlign = Paint.Align.CENTER; textSize = 30f
    }
    private val density = resources.displayMetrics.density
    private fun dp(v: Float): Float = v * density

    init {
        reset()
    }

    private fun scheduleTick() {
        handler.removeCallbacks(ticker)
        if (running && !gameOver) handler.postDelayed(ticker, 240L)
    }

    fun reset() {
        snake.clear()
        snake.add(6 to 12); snake.add(5 to 12); snake.add(4 to 12)
        dx = 1; dy = 0; nextDx = 1; nextDy = 0
        score = 0; gameOver = false
        hasHint = false
        placeFood()
        scheduleTick()
        onScoreChanged?.invoke()
        invalidate()
    }

    fun saveState(): String {
        val body = snake.joinToString(";") { "${it.first},${it.second}" }
        return listOf(
            body, dx.toString(), dy.toString(), nextDx.toString(), nextDy.toString(),
            food.first.toString(), food.second.toString(), score.toString(), if (gameOver) "1" else "0"
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        val p = s.split("|")
        if (p.size < 9) return false
        val parts = if (p[0].isBlank()) emptyList() else p[0].split(";")
        val cells = ArrayList<Pair<Int, Int>>()
        for (part in parts) {
            val xy = part.split(",")
            if (xy.size != 2) return false
            val x = xy[0].toIntOrNull() ?: return false
            val y = xy[1].toIntOrNull() ?: return false
            if (x !in 0 until cols || y !in 0 until rows) return false
            cells.add(x to y)
        }
        if (cells.isEmpty()) return false
        val vals = IntArray(6) { p[it + 1].toIntOrNull() ?: return false }
        val fx = p[5].toIntOrNull() ?: return false
        val fy = p[6].toIntOrNull() ?: return false
        val sc = p[7].toIntOrNull() ?: return false
        if (sc < 0) return false
        snake.clear()
        snake.addAll(cells)
        dx = vals[0]; dy = vals[1]; nextDx = vals[2]; nextDy = vals[3]
        food = fx to fy
        score = sc
        gameOver = p[8] == "1"
        hasHint = false
        handler.removeCallbacks(ticker)
        running = true
        if (!gameOver) scheduleTick()
        onScoreChanged?.invoke()
        invalidate()
        return true
    }

    fun resume() {
        if (!running) {
            running = true
            scheduleTick()
        }
    }

    fun pause() {
        running = false
        handler.removeCallbacks(ticker)
    }

    fun turn(ndx: Int, ndy: Int) {
        if (gameOver) return
        // 只拒绝与“当前实际行进方向”相反的转向，避免同一 tick 内连续按键把方向改回撞到身体
        if (SnakeRules.isOpposite(dx, dy, ndx, ndy)) return
        nextDx = ndx; nextDy = ndy
        if (hasHint) { hasHint = false; invalidate() }
    }

    private fun clearHint() {
        if (hasHint) { hasHint = false; invalidate() }
    }

    private fun inside(x: Int, y: Int): Boolean = x in 0 until cols && y in 0 until rows

    /** 给出下一步推荐方向，并在棋盘上标出建议的下一格；不自动改变蛇的移动。 */
    fun hint(): String {
        if (gameOver) {
            clearHint()
            return "游戏已结束，点「重开」再来一局"
        }
        val rec = SnakeHint.recommend(cols, rows, snake.toList(), dx, dy, food)
        if (rec == null) {
            clearHint()
            return if (food.first < 0) "棋盘已被占满，没有可提示的方向"
            else "提示：所有方向都会立刻撞墙或撞到自己，已无安全方向，建议重开"
        }
        hintDx = rec.dx; hintDy = rec.dy; hasHint = true
        invalidate()
        return rec.message
    }

    private fun placeFood() {
        val free = ArrayList<Pair<Int, Int>>()
        for (x in 0 until cols) for (y in 0 until rows) if (!snake.contains(x to y)) free.add(x to y)
        if (free.isEmpty()) { food = -1 to -1; gameOver = true; return }
        food = free.random(Random.Default)
    }

    private fun tick() {
        if (gameOver) return
        dx = nextDx; dy = nextDy
        val head = snake.first()
        val nx = head.first + dx; val ny = head.second + dy
        if (nx !in 0 until cols || ny !in 0 until rows ||
            snake.toList().dropLast(1).contains(nx to ny)) {
            gameOver = true; hasHint = false; invalidate(); return
        }
        snake.addFirst(nx to ny)
        if (nx == food.first && ny == food.second) {
            score++
            onScoreChanged?.invoke()
            placeFood()
        } else {
            snake.removeLast()
        }
        // 提示开启期间随蛇的移动实时刷新推荐的下一格，直到玩家自己转向或重开
        if (hasHint) {
            val rec = SnakeHint.recommend(cols, rows, snake.toList(), dx, dy, food)
            if (rec != null) { hintDx = rec.dx; hintDy = rec.dy } else hasHint = false
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        // 只把真正的可玩区域画成绿色棋盘，棋盘外保持透明露出木纹桌面，并在四周画出厚木框：
        // 这样上下左右边界一眼可见，不会再出现“看着还在绿色区域里却突然撞死”的问题。
        val pad = dp(10f)
        val cell = min((width - pad * 2f) / cols, (height - pad * 2f) / rows).coerceAtLeast(1f)
        val boardW = cell * cols
        val boardH = cell * rows
        val ox = (width - boardW) / 2f
        val oy = (height - boardH) / 2f
        val wall = maxOf(dp(4f), cell * 0.16f)
        val r = wall * 1.1f

        // 棋盘投影 + 木质围框
        val shadow = RectF(ox - wall + dp(1.5f), oy - wall + dp(2.5f),
            ox + boardW + wall + dp(1.5f), oy + boardH + wall + dp(2.5f))
        canvas.drawRoundRect(shadow, r, r, shadowPaint)
        val outer = RectF(ox - wall, oy - wall, ox + boardW + wall, oy + boardH + wall)
        canvas.drawRoundRect(outer, r, r, wallPaint)
        wallEdgePaint.strokeWidth = dp(1.5f)
        val edgeInset = dp(1.5f)
        canvas.drawRoundRect(RectF(outer.left + edgeInset, outer.top + edgeInset,
            outer.right - edgeInset, outer.bottom - edgeInset), r - edgeInset, r - edgeInset, wallEdgePaint)

        // 可玩区域：两种深绿相间的棋盘格 + 清晰网格线
        val board = RectF(ox, oy, ox + boardW, oy + boardH)
        canvas.drawRect(board, bgDarkPaint)
        for (x in 0 until cols) {
            for (y in 0 until rows) {
                if ((x + y) % 2 == 0) {
                    canvas.drawRect(ox + x * cell, oy + y * cell,
                        ox + (x + 1) * cell, oy + (y + 1) * cell, checkerPaint)
                }
            }
        }
        gridPaint.strokeWidth = maxOf(dp(0.8f), cell * 0.035f)
        for (x in 0..cols) canvas.drawLine(ox + x * cell, oy, ox + x * cell, oy + boardH, gridPaint)
        for (y in 0..rows) canvas.drawLine(ox, oy + y * cell, ox + boardW, oy + y * cell, gridPaint)
        boardEdgePaint.strokeWidth = dp(1.8f)
        canvas.drawRect(board, boardEdgePaint)

        if (food.first >= 0) {
            val fx = ox + (food.first + 0.5f) * cell
            val fy = oy + (food.second + 0.5f) * cell
            canvas.drawCircle(fx, fy, cell * 0.46f, foodGlowPaint)
            canvas.drawCircle(fx, fy, cell * 0.33f, foodPaint)
            canvas.drawCircle(fx - cell * 0.1f, fy - cell * 0.1f, cell * 0.075f, foodShinePaint)
        }
        snake.forEachIndexed { i, (x, y) ->
            val left = ox + x * cell + cell * 0.08f; val top = oy + y * cell + cell * 0.08f
            val right = ox + (x + 1) * cell - cell * 0.08f; val bottom = oy + (y + 1) * cell - cell * 0.08f
            canvas.drawRoundRect(RectF(left, top, right, bottom), cell * 0.24f, cell * 0.24f, if (i == 0) headPaint else bodyPaint)
        }
        // 蛇头画一对随行进方向转动的小眼睛
        if (snake.isNotEmpty() && cell >= dp(9f)) {
            val (hx, hy) = snake.first()
            val cx = ox + (hx + 0.5f) * cell
            val cy = oy + (hy + 0.5f) * cell
            val px = -dy.toFloat()
            val py = dx.toFloat()
            val eyeOffForward = cell * 0.17f
            val eyeOffSide = cell * 0.2f
            val eyeR = cell * 0.105f
            val pupilR = cell * 0.055f
            for (sign in listOf(-1f, 1f)) {
                val ex = cx + dx * eyeOffForward + px * eyeOffSide * sign
                val ey = cy + dy * eyeOffForward + py * eyeOffSide * sign
                canvas.drawCircle(ex, ey, eyeR, eyePaint)
                canvas.drawCircle(ex + dx * eyeR * 0.25f, ey + dy * eyeR * 0.25f, pupilR, pupilPaint)
            }
        }
        if (hasHint && !gameOver) {
            val head = snake.first()
            val tx = head.first + hintDx; val ty = head.second + hintDy
            if (inside(tx, ty)) {
                val l = ox + tx * cell + cell * 0.08f; val t = oy + ty * cell + cell * 0.08f
                val r2 = ox + (tx + 1) * cell - cell * 0.08f; val b = oy + (ty + 1) * cell - cell * 0.08f
                val rect = RectF(l, t, r2, b)
                hintStrokePaint.strokeWidth = cell * 0.12f
                canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, hintFillPaint)
                canvas.drawRoundRect(rect, cell * 0.2f, cell * 0.2f, hintStrokePaint)
            }
        }
        if (gameOver) {
            canvas.drawRect(board, scrimPaint)
            textPaint.textSize = cell * 1.35f
            val cx = board.centerX()
            val cy = board.centerY()
            canvas.drawText(I18n.tr(context, "游戏结束"), cx, cy - cell * 0.25f, textPaint)
            subTextPaint.textSize = cell * 0.62f
            canvas.drawText(I18n.tr(context, "点「重开」再来一局"), cx, cy + cell * 1.15f, subTextPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; downY = event.y }
            MotionEvent.ACTION_UP -> {
                val ddx = event.x - downX; val ddy = event.y - downY
                val threshold = maxOf(dp(20f), min(width, height) * 0.035f)
                if (kotlin.math.abs(ddx) > threshold || kotlin.math.abs(ddy) > threshold) {
                    if (kotlin.math.abs(ddx) > kotlin.math.abs(ddy)) turn(if (ddx > 0) 1 else -1, 0)
                    else turn(0, if (ddy > 0) 1 else -1)
                }
            }
        }
        return true
    }
}