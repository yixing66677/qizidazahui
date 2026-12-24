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
    var paused = false
        private set
    var running = true
    var autoPlay = false
        private set
    companion object {
        /** 自动操作每批最多推进的步数，以及单批占用主线程的时间上限。 */
        private const val AUTO_STEPS_PER_BURST = 24
        private const val AUTO_STEP_DELAY_MS = 35L
        private const val AUTO_BURST_BUDGET_MS = 8L
        /** 提示开启后一次显示的后续指导格数。 */
        private const val HINT_PATH_STEPS = 15
    }
    var onScoreChanged: (() -> Unit)? = null
    var onAutoChanged: ((Boolean) -> Unit)? = null
    var onPausedChanged: ((Boolean) -> Unit)? = null
    var onHintChanged: ((Boolean) -> Unit)? = null

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (!running || paused) return
            val autoBurst = autoPlay
            val burst = if (autoBurst) AUTO_STEPS_PER_BURST else 1
            // 低端机单步计算偏慢时，按时间片提前结束本批，保证长按退出/暂停和画面刷新不被卡住。
            val deadlineNs = if (autoBurst) System.nanoTime() + AUTO_BURST_BUDGET_MS * 1_000_000L else 0L
            for (i in 0 until burst) {
                if (!running || paused || gameOver) break
                if (autoBurst && !autoPlay) break
                tick()
                if (autoBurst && (!autoPlay || System.nanoTime() >= deadlineNs)) break
            }
            // 游戏结束或暂停后停止计时循环，避免空转耗电
            if (running && !paused && !gameOver) handler.postDelayed(this, tickDelay())
        }
    }
    private var downX = 0f
    private var downY = 0f
    private var hintActive = false
    private var hintPath: List<Pair<Int, Int>> = emptyList()
    private val hintFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#44FFB300"); style = Paint.Style.FILL
    }
    private val hintStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFB300"); style = Paint.Style.STROKE
    }
    private val hintNumPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#5D2A00"); textAlign = Paint.Align.CENTER
        isFakeBoldText = true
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

    private fun tickDelay(): Long = if (autoPlay) AUTO_STEP_DELAY_MS else 240L

    private fun scheduleTick() {
        handler.removeCallbacks(ticker)
        if (running && !paused && !gameOver) handler.postDelayed(ticker, tickDelay())
    }

    fun reset() {
        stopAutoPlay()
        snake.clear()
        snake.add(6 to 12); snake.add(5 to 12); snake.add(4 to 12)
        dx = 1; dy = 0; nextDx = 1; nextDy = 0
        score = 0; gameOver = false; paused = false
        setHintActive(false)
        placeFood()
        scheduleTick()
        onScoreChanged?.invoke()
        onPausedChanged?.invoke(false)
        invalidate()
    }

    fun saveState(): String {
        val body = snake.joinToString(";") { "${it.first},${it.second}" }
        return listOf(
            body, dx.toString(), dy.toString(), nextDx.toString(), nextDy.toString(),
            food.first.toString(), food.second.toString(), score.toString(), if (gameOver) "1" else "0",
            if (paused) "1" else "0"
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
        stopAutoPlay()
        dx = vals[0]; dy = vals[1]; nextDx = vals[2]; nextDy = vals[3]
        food = fx to fy
        score = sc
        gameOver = p[8] == "1"
        paused = p.getOrNull(9) == "1"
        setHintActive(false)
        handler.removeCallbacks(ticker)
        running = true
        if (!paused && !gameOver) scheduleTick()
        onScoreChanged?.invoke()
        onPausedChanged?.invoke(paused)
        invalidate()
        return true
    }

    fun resume() {
        if (!running) {
            running = true
            if (!paused) scheduleTick()
        }
    }

    fun pause() {
        stopAutoPlay()
        running = false
        handler.removeCallbacks(ticker)
    }

    /** 玩家主动暂停/继续：暂停时冻结移动与 AI 自动操作，并保留棋盘状态。 */
    fun togglePause() {
        if (gameOver) return
        stopAutoPlay()
        paused = !paused
        if (paused) handler.removeCallbacks(ticker) else scheduleTick()
        onPausedChanged?.invoke(paused)
        invalidate()
    }

    fun turn(ndx: Int, ndy: Int) {
        if (gameOver || paused) return
        if (autoPlay) stopAutoPlay()
        // 只拒绝与“当前实际行进方向”相反的转向，避免同一 tick 内连续按键把方向改回撞到身体
        if (SnakeRules.isOpposite(dx, dy, ndx, ndy)) return
        nextDx = ndx; nextDy = ndy
        // 长驻提示不因手动转向而关闭；下一拍移动后会按新方向重新规划路线。
        invalidate()
    }

    /** 开启 AI 自动操作：每个 tick 由 AI 重新计算安全方向并控制蛇前进。 */
    fun startAutoPlay(): Boolean {
        if (gameOver || paused || !running) return false
        val rec = SnakeHint.recommend(cols, rows, snake.toList(), dx, dy, food) ?: return false
        autoPlay = true
        setHintActive(false)
        nextDx = rec.dx; nextDy = rec.dy
        onAutoChanged?.invoke(true)
        invalidate()
        scheduleTick()
        return true
    }

    fun stopAutoPlay() {
        if (!autoPlay) return
        autoPlay = false
        onAutoChanged?.invoke(false)
        invalidate()
    }

    fun toggleAutoPlay(): Boolean {
        if (autoPlay) {
            stopAutoPlay()
            return false
        }
        return startAutoPlay()
    }

    fun isHintActive(): Boolean = hintActive

    private fun setHintActive(active: Boolean) {
        if (hintActive == active && (active || hintPath.isEmpty())) return
        hintActive = active
        if (!active) hintPath = emptyList()
        onHintChanged?.invoke(active)
        invalidate()
    }

    private fun inside(x: Int, y: Int): Boolean = x in 0 until cols && y in 0 until rows

    private fun refreshHintPath() {
        if (!hintActive) return
        if (gameOver) {
            setHintActive(false)
            return
        }
        val path = SnakeHint.plan(cols, rows, snake.toList(), dx, dy, food, HINT_PATH_STEPS)
        if (path.isEmpty()) {
            setHintActive(false)
        } else {
            hintPath = path
            invalidate()
        }
    }

    private fun buildHintMessage(path: List<Pair<Int, Int>>): String {
        val eats = path.isNotEmpty() && path.last() == food
        return if (eats) {
            "提示：沿黄色格子走 ${path.size} 步可吃到苹果，再点「取消提示」收起"
        } else {
            "提示：已标出接下来 ${path.size} 格安全路线，再点「取消提示」收起"
        }
    }

    /**
     * 点击提示按钮：未开启时计算并开启“长驻显示接下来最多 15 格路线”，已开启时再次点击关闭。
     * 返回需要短暂提示的文案；取消提示时返回 null。
     */
    fun toggleHint(): String? {
        if (hintActive) {
            setHintActive(false)
            return null
        }
        stopAutoPlay()
        if (gameOver) return "游戏已结束，点「重开」再来一局"
        if (paused) return "游戏已暂停，点「继续」后再使用提示"
        val path = SnakeHint.plan(cols, rows, snake.toList(), dx, dy, food, HINT_PATH_STEPS)
        if (path.isEmpty()) {
            return if (food.first < 0) "棋盘已被占满，没有可提示的方向"
            else "提示：所有方向都会立刻撞墙或撞到自己，已无安全方向，建议重开"
        }
        hintPath = path
        hintActive = true
        onHintChanged?.invoke(true)
        invalidate()
        return buildHintMessage(path)
    }

    private fun placeFood() {
        val free = ArrayList<Pair<Int, Int>>()
        for (x in 0 until cols) for (y in 0 until rows) if (!snake.contains(x to y)) free.add(x to y)
        if (free.isEmpty()) { food = -1 to -1; gameOver = true; return }
        food = free.random(Random.Default)
    }

    private fun tick() {
        if (gameOver) return
        if (autoPlay) {
            val rec = SnakeHint.recommend(cols, rows, snake.toList(), dx, dy, food)
            if (rec == null) {
                stopAutoPlay()
            } else {
                nextDx = rec.dx; nextDy = rec.dy
            }
        }
        dx = nextDx; dy = nextDy
        val head = snake.first()
        val nx = head.first + dx; val ny = head.second + dy
        if (nx !in 0 until cols || ny !in 0 until rows ||
            snake.toList().dropLast(1).contains(nx to ny)) {
            gameOver = true; setHintActive(false); stopAutoPlay(); invalidate(); return
        }
        snake.addFirst(nx to ny)
        if (nx == food.first && ny == food.second) {
            score++
            onScoreChanged?.invoke()
            placeFood()
            if (gameOver) stopAutoPlay()
        } else {
            snake.removeLast()
        }
        // 提示开启期间随蛇的移动实时重新规划，始终展示接下来最多 15 格的可执行路线。
        if (gameOver) setHintActive(false) else refreshHintPath()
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
        if (hintActive && !gameOver && hintPath.isNotEmpty()) {
            hintStrokePaint.strokeWidth = maxOf(dp(1.2f), cell * 0.075f)
            hintNumPaint.textSize = cell * 0.42f
            val fm = hintNumPaint.fontMetrics
            hintPath.forEachIndexed { index, (hx, hy) ->
                if (!inside(hx, hy)) return@forEachIndexed
                val inset = cell * if (index == 0) 0.05f else 0.10f
                val l = ox + hx * cell + inset; val t = oy + hy * cell + inset
                val r2 = ox + (hx + 1) * cell - inset; val b = oy + (hy + 1) * cell - inset
                val rect = RectF(l, t, r2, b)
                canvas.drawRoundRect(rect, cell * 0.18f, cell * 0.18f, hintFillPaint)
                canvas.drawRoundRect(rect, cell * 0.18f, cell * 0.18f, hintStrokePaint)
                val cx = ox + (hx + 0.5f) * cell
                val cy = oy + (hy + 0.5f) * cell
                val baseline = cy - (fm.ascent + fm.descent) / 2f
                canvas.drawText((index + 1).toString(), cx, baseline, hintNumPaint)
            }
        }
        if (gameOver || paused) {
            canvas.drawRect(board, scrimPaint)
            textPaint.textSize = cell * 1.35f
            val cx = board.centerX()
            val cy = board.centerY()
            if (gameOver) {
                canvas.drawText(I18n.tr(context, "游戏结束"), cx, cy - cell * 0.25f, textPaint)
                subTextPaint.textSize = cell * 0.62f
                canvas.drawText(I18n.tr(context, "点「重开」再来一局"), cx, cy + cell * 1.15f, subTextPaint)
            } else {
                canvas.drawText(I18n.tr(context, "已暂停"), cx, cy - cell * 0.25f, textPaint)
                subTextPaint.textSize = cell * 0.62f
                canvas.drawText(I18n.tr(context, "点「继续」恢复"), cx, cy + cell * 1.15f, subTextPaint)
            }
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