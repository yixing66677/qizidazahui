package com.example.xiangqi.games.popular

import com.example.xiangqi.i18n.I18n
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * 俄罗斯方块：10×20 经典棋盘。
 * 玩法与 Guideline 对齐的基础项：7-bag 随机（每 7 个一轮不重复）、下一个队列预览、暂存(Hold)、
 * 幽灵落点、锁定延迟、等级加速与连击计分；保留原有单/双/三/四行基础分与提示（AI 推荐落点）。
 */
class TetrisView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0)
    : View(context, attrs, defStyleAttr) {

    private val cols = 10
    private val rows = 20
    private val board = Array(rows) { IntArray(cols) }
    private var shape = ArrayList<Pair<Int, Int>>()
    private var pieceColor = 1
    private var currentType = 0
    private var px = 3
    private var py = 0

    var score = 0
        private set
    var lines = 0
        private set
    var level = 1
        private set
    var combo = 0
        private set
    var backToBack = false
        private set
    var bestScore = 0
        private set
    var gameOver = false
        private set
    var paused = false
        private set
    var running = true
    var onStatsChanged: (() -> Unit)? = null
    var autoPlay = false
        private set
    var onAutoChanged: ((Boolean) -> Unit)? = null

    private var hintPlan: TetrisAi.Plan? = null
    private var hintActive = false
    var onHintChanged: ((String?) -> Unit)? = null
    private var autoPlan: TetrisAi.Plan? = null
    private var autoRotationsLeft = 0
    private var autoSpinIndex = 0
    private var lastActionWasRotation = false
    private var autoExecuting = false
    private val hintStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFD54F"); style = Paint.Style.STROKE
    }
    private val hintFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#33FFD54F"); style = Paint.Style.FILL
    }

    private val baseShapes = listOf(
        listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1), // I
        listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1), // O
        listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1), // T
        listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1), // S
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1), // Z
        listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1), // J
        listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1)  // L
    )
    // 官方 Guideline 七种配色：I 青、O 黄、T 紫、S 绿、Z 红、J 蓝、L 橙
    private val colors = intArrayOf(
        0,
        Color.parseColor("#00E5FF"),
        Color.parseColor("#FFEB3B"),
        Color.parseColor("#B44BFF"),
        Color.parseColor("#4CD964"),
        Color.parseColor("#FF453A"),
        Color.parseColor("#2F6BFF"),
        Color.parseColor("#FF9500")
    )

    private val bagQueue = ArrayDeque<Int>()
    private var holdType = -1
    private var canHold = true

    private val bgPaint = Paint().apply { color = Color.parseColor("#0E1524") }
    private val boardBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#0A0F1A") }
    private val boardBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#334766"); style = Paint.Style.STROKE
    }
    private val gridPaint = Paint().apply { color = Color.parseColor("#1A2437"); style = Paint.Style.STROKE; strokeWidth = 1f }
    private val cellPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glossPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#8FA8CC"); textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val ghostStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ghostFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val panelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#151E30") }
    private val panelBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#2A3B56"); style = Paint.Style.STROKE
    }
    private val overlayPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#CC060B14") }

    private val density = resources.displayMetrics.density
    private fun d(v: Float): Float = v * density
    private var cellSize = 0f
    private var boardLeft = 0f
    private var boardTop = 0f

    private var lockEligibleSince = 0L
    private var lockResets = 0
    private val lockDelayMs = 500L

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            // 自动操作期间暂停重力下落，避免方块在旋转/平移计划执行到一半时被重力推下去，
            // 导致旋转踢墙结果和 AI 计划不一致。
            if (!running || paused || gameOver || autoPlay) return
            val now = System.currentTimeMillis()
            if (!collides(px, py + 1, shape)) {
                py++
                lastActionWasRotation = false
                lockEligibleSince = 0L
                invalidate()
                scheduleTick()
            } else {
                if (lockEligibleSince == 0L) lockEligibleSince = now
                if (now - lockEligibleSince >= lockDelayMs) {
                    lock()
                } else {
                    handler.postDelayed(this, 40L)
                }
            }
        }
    }

    private val autoRunnable = object : Runnable {
        override fun run() {
            if (!autoPlay) return
            if (!running || paused || gameOver) {
                stopAutoPlay()
                return
            }
            autoStep()
        }
    }

    init {
        bestScore = prefs().getInt("best", 0)
        reset()
    }

    private fun prefs() = context.getSharedPreferences("tetris_prefs", Context.MODE_PRIVATE)

    private fun scheduleTick() {
        handler.removeCallbacks(ticker)
        if (running && !paused && !gameOver && !autoPlay) handler.postDelayed(ticker, delayMs())
    }

    fun reset() {
        stopAutoPlay()
        handler.removeCallbacks(ticker)
        for (r in 0 until rows) for (c in 0 until cols) board[r][c] = 0
        score = 0; lines = 0; level = 1; combo = 0; backToBack = false
        gameOver = false; paused = false
        lastActionWasRotation = false
        autoSpinIndex = 0
        clearHintInternal()
        holdType = -1; canHold = true
        bagQueue.clear()
        refillBag()
        spawnFromBag()
        scheduleTick()
        onStatsChanged?.invoke()
        invalidate()
    }

    fun saveState(): String {
        val boardStr = board.joinToString("/") { row -> row.joinToString("") { it.toString() } }
        val shapeStr = shape.joinToString(";") { "${it.first},${it.second}" }
        val bagStr = bagQueue.joinToString(",")
        return listOf(
            boardStr, shapeStr, pieceColor.toString(), currentType.toString(), px.toString(), py.toString(),
            score.toString(), lines.toString(), level.toString(), combo.toString(), bestScore.toString(),
            if (gameOver) "1" else "0", if (paused) "1" else "0", holdType.toString(),
            if (canHold) "1" else "0", bagStr, if (backToBack) "1" else "0"
        ).joinToString("|")
    }

    fun loadState(s: String): Boolean {
        try {
            val p = s.split("|")
            if (p.size < 16) return false
            val rowsData = p[0].split("/")
            if (rowsData.size != rows) return false
            val newBoard = Array(rows) { IntArray(cols) }
            for (r in 0 until rows) {
                val line = rowsData[r]
                if (line.length != cols) return false
                for (c in 0 until cols) {
                    val v = line[c] - '0'
                    if (v !in 0..7) return false
                    newBoard[r][c] = v
                }
            }
            val newShape = ArrayList<Pair<Int, Int>>()
            if (p[1].isNotBlank()) {
                for (part in p[1].split(";")) {
                    val xy = part.split(",")
                    if (xy.size != 2) return false
                    val x = xy[0].toIntOrNull() ?: return false
                    val y = xy[1].toIntOrNull() ?: return false
                    if (x !in -2..cols + 2 || y !in -2..rows + 2) return false
                    newShape.add(x to y)
                }
            }
            val pc = p[2].toIntOrNull() ?: return false
            val ct = p[3].toIntOrNull() ?: return false
            val nx = p[4].toIntOrNull() ?: return false
            val ny = p[5].toIntOrNull() ?: return false
            val sc = p[6].toIntOrNull() ?: return false
            val ln = p[7].toIntOrNull() ?: return false
            val lv = p[8].toIntOrNull() ?: return false
            val cb = p[9].toIntOrNull() ?: return false
            val bs = p[10].toIntOrNull() ?: return false
            val ht = p[13].toIntOrNull() ?: return false
            if (pc !in 1..7 || ct !in 0..6 || nx !in -2..cols + 2 || ny !in -2..rows + 2) return false
            if (sc < 0 || ln < 0 || lv < 1 || cb < 0 || bs < 0) return false
            if (ht !in -1..6) return false
            val newBag = ArrayDeque<Int>()
            if (p[15].isNotBlank()) {
                for (part in p[15].split(",")) {
                    val v = part.toIntOrNull() ?: return false
                    if (v !in 0..6) return false
                    newBag.add(v)
                }
            }
            stopAutoPlay()
            clearHintInternal()
            for (r in 0 until rows) for (c in 0 until cols) board[r][c] = newBoard[r][c]
            shape = newShape
            pieceColor = pc; currentType = ct; px = nx; py = ny
            score = sc; lines = ln; level = lv; combo = cb; bestScore = bs
            backToBack = p.getOrNull(16) == "1"
            lastActionWasRotation = false
            autoSpinIndex = 0
            gameOver = p[11] == "1"; paused = p[12] == "1"
            holdType = ht; canHold = p[14] == "1"
            bagQueue.clear(); bagQueue.addAll(newBag)
            hintPlan = null
            lockEligibleSince = 0L
            lockResets = 0
            handler.removeCallbacks(ticker)
            running = true
            if (!paused && !gameOver) scheduleTick()
            onStatsChanged?.invoke()
            invalidate()
            return true
        } catch (_: Exception) {
            return false
        }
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

    /** 玩家主动暂停/继续。 */
    fun togglePause() {
        if (gameOver) return
        stopAutoPlay()
        paused = !paused
        if (paused) handler.removeCallbacks(ticker) else scheduleTick()
        onStatsChanged?.invoke()
        invalidate()
    }

    private fun refillBag() {
        val bag = (0..6).toMutableList()
        bag.shuffle(Random)
        bagQueue.addAll(bag)
    }

    private fun ensureQueue(n: Int) {
        while (bagQueue.size < n) refillBag()
    }

    private fun previewTypes(count: Int): List<Int> {
        ensureQueue(count)
        return bagQueue.take(count)
    }

    private fun delayMs(): Long = maxOf(80L, 540L - (level - 1) * 42L)

    private fun spawnFromBag() {
        ensureQueue(1)
        spawnType(bagQueue.removeFirst())
    }

    private fun spawnType(type: Int) {
        hintPlan = null
        autoPlan = null
        autoRotationsLeft = 0
        autoSpinIndex = 0
        lastActionWasRotation = false
        currentType = type
        shape = ArrayList(baseShapes[type])
        pieceColor = type + 1
        px = 3; py = 0
        lockEligibleSince = 0L
        lockResets = 0
        if (collides(px, py, shape)) {
            gameOver = true
            paused = false
            handler.removeCallbacks(ticker)
            if (score > bestScore) {
                bestScore = score
                prefs().edit().putInt("best", bestScore).apply()
            }
            onStatsChanged?.invoke()
            invalidate()
        }
    }

    private fun collides(nx: Int, ny: Int, coords: List<Pair<Int, Int>>): Boolean {
        for ((x, y) in coords) {
            val bx = nx + x; val by = ny + y
            if (bx !in 0 until cols || by >= rows) return true
            if (by >= 0 && board[by][bx] != 0) return true
        }
        return false
    }

    private fun resetLockDelayIfGrounded() {
        if (collides(px, py + 1, shape) && lockResets < 15) {
            lockEligibleSince = System.currentTimeMillis()
            lockResets++
        }
    }

    private fun lock() {
        val tSpin = currentType == 2 && lastActionWasRotation &&
            TetrisRules.isTSpinOnBoard(px, py, shape, board)
        for ((x, y) in shape) {
            val bx = px + x; val by = py + y
            if (by in 0 until rows && bx in 0 until cols) board[by][bx] = pieceColor
        }
        var cleared = 0
        val remaining = ArrayList<IntArray>()
        for (r in 0 until rows) {
            if ((0 until cols).all { board[r][it] != 0 }) {
                cleared++
            } else {
                remaining.add(board[r])
            }
        }
        if (cleared > 0) {
            val fresh = Array(rows) { IntArray(cols) }
            val offset = rows - remaining.size
            for (i in remaining.indices) fresh[offset + i] = remaining[i]
            for (r in 0 until rows) board[r] = fresh[r]
        }
        val perfectClear = cleared > 0 && TetrisRules.isPerfectClear(board)
        val outcome = TetrisRules.lockOutcome(
            cleared, tSpin, perfectClear, level, combo, backToBack
        )
        score += outcome.scoreGain
        combo = outcome.nextCombo
        backToBack = outcome.nextBackToBack
        if (cleared > 0) {
            lines += cleared
            level = 1 + lines / 10
        }
        if (score > bestScore) {
            bestScore = score
            prefs().edit().putInt("best", bestScore).apply()
        }
        lastActionWasRotation = false
        canHold = true
        spawnFromBag()
        if (hintActive) {
            if (gameOver) clearHintInternal() else refreshHintPlan()
        }
        scheduleTick()
        onStatsChanged?.invoke()
        invalidate()
    }

    fun moveLeft() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused) return
        if (!collides(px - 1, py, shape)) {
            px--; lastActionWasRotation = false
            resetLockDelayIfGrounded()
            if (hintActive) refreshHintPlan() else hintPlan = null
            invalidate()
        }
    }

    fun moveRight() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused) return
        if (!collides(px + 1, py, shape)) {
            px++; lastActionWasRotation = false
            resetLockDelayIfGrounded()
            if (hintActive) refreshHintPlan() else hintPlan = null
            invalidate()
        }
    }

    fun rotate() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused || currentType == 1) return
        val box = if (currentType == 0) 4 else 3
        val rotated = shape.map { (x, y) -> (box - 1 - y) to x }
        val kicks = listOf(0 to 0, -1 to 0, 1 to 0, -2 to 0, 2 to 0, 0 to -1)
        for ((kx, ky) in kicks) {
            if (!collides(px + kx, py + ky, rotated)) {
                px += kx; py += ky
                shape = ArrayList(rotated)
                lastActionWasRotation = true
                resetLockDelayIfGrounded()
                if (hintActive) refreshHintPlan() else hintPlan = null
                invalidate()
                return
            }
        }
    }

    fun softDrop() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused) return
        if (!collides(px, py + 1, shape)) {
            py++
            lastActionWasRotation = false
            score += 1
            lockEligibleSince = 0L
            onStatsChanged?.invoke()
            invalidate()
        } else {
            lock()
        }
    }

    fun hardDrop() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused) return
        var dist = 0
        while (!collides(px, py + 1, shape)) { py++; dist++ }
        if (dist > 0) {
            score += dist * 2
            lastActionWasRotation = false
        }
        lock()
    }

    /** 暂存当前方块，或把暂存方块换出来；每个方块锁定前只能暂存一次。 */
    fun hold() {
        if (!autoExecuting) stopAutoPlay()
        if (gameOver || paused || !canHold) return
        val cur = currentType
        if (holdType < 0) {
            holdType = cur
            spawnFromBag()
        } else {
            val swap = holdType
            holdType = cur
            spawnType(swap)
        }
        canHold = false
        if (hintActive) {
            if (gameOver) clearHintInternal() else refreshHintPlan()
        } else {
            hintPlan = null
        }
        invalidate()
    }

    fun isHintActive(): Boolean = hintActive

    private fun clearHintInternal() {
        val changed = hintActive || hintPlan != null
        hintActive = false
        hintPlan = null
        if (changed) {
            onHintChanged?.invoke(null)
            invalidate()
        }
    }

    /** 长驻提示模式下，按当前方块/位置重新计算并通知界面刷新气泡文字。 */
    private fun refreshHintPlan() {
        if (!hintActive) return
        if (gameOver || paused) {
            if (gameOver) clearHintInternal()
            return
        }
        val plan = TetrisAi.bestPlacement(
            board, shape, pieceColor, px, previewTypes(4), holdType, canHold,
            combo, backToBack, py
        )
        if (plan == null) {
            clearHintInternal()
            return
        }
        hintPlan = plan
        onHintChanged?.invoke(buildHintText(plan))
        invalidate()
    }

    fun cancelHint() {
        clearHintInternal()
    }

    /** 点击提示：未开启时开启长驻提示并返回文案，已开启时再次点击关闭并返回 null。 */
    fun toggleHint(): String? {
        if (hintActive) {
            clearHintInternal()
            return null
        }
        return hint()
    }

    /** 开启/刷新长驻提示，并返回文字提示；不自动替玩家操作。 */
    fun hint(): String {
        stopAutoPlay()
        if (gameOver) {
            clearHintInternal(); invalidate()
            return "游戏已结束，点「重开」再来一局"
        }
        if (paused) return "游戏已暂停，点「继续」后再使用提示"
        val plan = TetrisAi.bestPlacement(
            board, shape, pieceColor, px, previewTypes(4), holdType, canHold,
            combo, backToBack, py
        )
        if (plan == null) {
            clearHintInternal(); invalidate()
            return "当前局面找不到合法落点"
        }
        hintActive = true
        hintPlan = plan
        val text = buildHintText(plan)
        onHintChanged?.invoke(text)
        invalidate()
        return text
    }

    /** 当前是否有尚未执行/刷新的提示落点轮廓。 */
    fun hasPendingHint(): Boolean = hintPlan != null

    /** 当前长驻提示是否明确建议先使用暂存。 */
    fun isHintRecommendingHold(): Boolean =
        hintActive && !gameOver && canHold && hintPlan?.useHold == true

    /** 若已有待执行提示，返回按当前局面（如刚手动暂存换块后）重新拼接的提示文字。 */
    fun currentHintText(): String? {
        if (gameOver || paused) return null
        val plan = hintPlan ?: return null
        return buildHintText(plan)
    }

    private fun planEffectText(plan: TetrisAi.Plan): String {
        val clearText = if (plan.tSpin) {
            when (plan.linesCleared) {
                0 -> "T-spin 不消行"
                1 -> "T-spin 单消"
                2 -> "T-spin 双消"
                3 -> "T-spin 三消"
                else -> "T-spin 消 ${plan.linesCleared} 行"
            }
        } else {
            "预计消 ${plan.linesCleared} 行"
        }
        val pcText = if (plan.perfectClear) "，全清！" else ""
        val comboText = if (plan.linesCleared > 0 && combo > 0) "（连击 ${combo + 1}）" else ""
        return clearText + pcText + comboText
    }

    private fun buildHintText(plan: TetrisAi.Plan): String {
        if (plan.spinActions.isNotEmpty()) {
            val holdText = if (plan.useHold) {
                if (holdType < 0) "先点「暂存」存起当前块，" else "先点「暂存」换出方块，"
            } else {
                ""
            }
            val path = TetrisRules.describeSpinActions(plan.spinActions)
            return "提示：${holdText}T-spin 路线：$path；${planEffectText(plan)}，黄色轮廓为建议落点"
        }
        val parts = ArrayList<String>()
        if (plan.useHold) {
            parts.add(if (holdType < 0) "先点「暂存」存起当前块" else "先点「暂存」换出方块")
        }
        if (plan.rotateSteps > 0) parts.add("旋转 ${plan.rotateSteps} 次")
        val raw = TetrisAi.rawRotated(shape, pieceColor, plan.rotateSteps)
        val rawMinX = raw.minOfOrNull { it.first } ?: 0
        val curLeft = px + rawMinX
        val dx = plan.targetX - curLeft
        if (dx > 0) parts.add("向右 ${dx} 格") else if (dx < 0) parts.add("向左 ${-dx} 格")
        parts.add("直落到底")
        val moveText = if (parts.size == 1) "直落到底" else parts.joinToString("，")
        return "提示：$moveText；${planEffectText(plan)}，黄色轮廓为建议落点"
    }

    /** 开启 AI 自动操作：按 AI 计划逐步旋转、平移并自动落下，直到关闭或游戏结束。 */
    fun startAutoPlay(): Boolean {
        if (!running || paused || gameOver) return false
        if (autoPlay) return true
        clearHintInternal()
        autoPlay = true
        autoPlan = null
        autoRotationsLeft = 0
        autoSpinIndex = 0
        handler.removeCallbacks(ticker)
        onAutoChanged?.invoke(true)
        invalidate()
        scheduleAuto(70L)
        return true
    }

    fun stopAutoPlay() {
        if (!autoPlay) return
        autoPlay = false
        autoPlan = null
        autoRotationsLeft = 0
        autoSpinIndex = 0
        handler.removeCallbacks(autoRunnable)
        onAutoChanged?.invoke(false)
        // 退出自动操作后立即恢复普通重力节奏。
        scheduleTick()
        invalidate()
    }

    fun toggleAutoPlay(): Boolean {
        if (autoPlay) {
            stopAutoPlay()
            return false
        }
        return startAutoPlay()
    }

    private fun scheduleAuto(delay: Long = 55L) {
        handler.removeCallbacks(autoRunnable)
        if (autoPlay && running && !paused && !gameOver) handler.postDelayed(autoRunnable, delay)
    }

    private fun autoDropNow() {
        autoPlan = null
        autoRotationsLeft = 0
        autoSpinIndex = 0
        autoExecuting = true
        try {
            hardDrop()
        } finally {
            autoExecuting = false
        }
        autoPlan = null
        autoRotationsLeft = 0
        autoSpinIndex = 0
        if (gameOver) stopAutoPlay() else scheduleAuto(85L)
    }

    /** 自动执行 T-spin 路径中的非锁定下落，一次落多格；分数与逐格软降一致。 */
    private fun autoDropRows(count: Int): Boolean {
        var moved = 0
        while (moved < count && !collides(px, py + 1, shape)) {
            py++
            moved++
        }
        if (moved > 0) {
            lastActionWasRotation = false
            score += moved
            lockEligibleSince = 0L
            onStatsChanged?.invoke()
            invalidate()
        }
        return moved == count
    }

    private fun autoExecuteSpin(plan: TetrisAi.Plan) {
        if (autoSpinIndex >= plan.spinActions.size) {
            autoDropNow()
            return
        }
        val action = plan.spinActions[autoSpinIndex]
        var ok = true
        autoExecuting = true
        try {
            when {
                action == TetrisRules.SPIN_STEP_LEFT -> {
                    val oldPx = px
                    moveLeft()
                    ok = px != oldPx
                }
                action == TetrisRules.SPIN_STEP_RIGHT -> {
                    val oldPx = px
                    moveRight()
                    ok = px != oldPx
                }
                action == TetrisRules.SPIN_STEP_ROTATE -> {
                    val before = shape
                    rotate()
                    ok = shape !== before
                }
                action > 0 -> ok = autoDropRows(action)
                else -> ok = false
            }
        } finally {
            autoExecuting = false
        }
        if (!ok) {
            // 理论上不会发生（路径与落点枚举使用同一套碰撞/踢墙规则），异常时安全直落兜底。
            autoDropNow()
            return
        }
        autoSpinIndex++
        if (autoSpinIndex < plan.spinActions.size) {
            scheduleAuto()
            return
        }
        // 最后一步必须是旋转；直接锁定以保留“最后操作是旋转”的 T-spin 判定。
        autoExecuting = true
        try {
            if (collides(px, py + 1, shape)) lock() else hardDrop()
        } finally {
            autoExecuting = false
        }
        autoPlan = null
        autoSpinIndex = 0
        autoRotationsLeft = 0
        if (gameOver) stopAutoPlay() else scheduleAuto(85L)
    }

    private fun autoStep() {
        if (!autoPlay || !running || paused || gameOver) {
            if (autoPlay) stopAutoPlay()
            return
        }
        val plan0 = autoPlan ?: TetrisAi.bestPlacement(
            board, shape, pieceColor, px, previewTypes(4), holdType, canHold,
            combo, backToBack, py
        )
        if (plan0 == null) {
            stopAutoPlay()
            return
        }
        if (autoPlan == null && plan0.useHold) {
            val couldHold = canHold
            autoExecuting = true
            try {
                hold()
            } finally {
                autoExecuting = false
            }
            if (gameOver) {
                stopAutoPlay()
                return
            }
            if (!couldHold || canHold) {
                // 暂存没有成功执行，避免反复尝试：停在当前块由玩家接管或重开。
                stopAutoPlay()
                return
            }
            autoPlan = plan0.copy(useHold = false)
            autoRotationsLeft = plan0.rotateSteps
            autoSpinIndex = 0
            scheduleAuto(55L)
            return
        }
        val plan = autoPlan ?: plan0.also {
            autoPlan = it
            autoRotationsLeft = it.rotateSteps
            autoSpinIndex = 0
        }
        if (plan.spinActions.isNotEmpty()) {
            autoExecuteSpin(plan)
            return
        }
        if (autoRotationsLeft > 0) {
            val before = shape
            autoExecuting = true
            try {
                rotate()
            } finally {
                autoExecuting = false
            }
            if (shape === before) {
                // 极窄地形导致无法继续旋转：直接在当前位置落下，避免自动操作卡死。
                autoDropNow()
                return
            }
            autoRotationsLeft--
            scheduleAuto()
            return
        }
        val curLeft = px + (shape.minOfOrNull { it.first } ?: 0)
        when {
            curLeft < plan.targetX -> {
                val oldPx = px
                autoExecuting = true
                try {
                    moveRight()
                } finally {
                    autoExecuting = false
                }
                if (px == oldPx) autoDropNow() else scheduleAuto()
            }
            curLeft > plan.targetX -> {
                val oldPx = px
                autoExecuting = true
                try {
                    moveLeft()
                } finally {
                    autoExecuting = false
                }
                if (px == oldPx) autoDropNow() else scheduleAuto()
            }
            else -> autoDropNow()
        }
    }

    private var touchDownX = 0f
    private var touchDownY = 0f
    private var touchDragged = false
    private var touchStep = 0f

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (gameOver || paused) return true
        if (touchStep <= 0f) touchStep = d(26f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                touchDownX = event.x; touchDownY = event.y
                touchDragged = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - touchDownX
                val dy = event.y - touchDownY
                if (abs(dx) > touchStep && abs(dx) >= abs(dy)) {
                    val steps = (dx / touchStep).toInt()
                    repeat(abs(steps)) { if (steps > 0) moveRight() else moveLeft() }
                    touchDownX += steps * touchStep
                    touchDragged = true
                } else if (dy > touchStep && abs(dy) > abs(dx)) {
                    val steps = (dy / touchStep).toInt()
                    repeat(steps) { softDrop() }
                    touchDownY += steps * touchStep
                    touchDragged = true
                }
            }
            MotionEvent.ACTION_UP -> {
                if (!touchDragged && abs(event.x - touchDownX) < touchStep && abs(event.y - touchDownY) < touchStep) {
                    performClick()
                    rotate()
                }
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun computeLayout() {
        // 两侧暂存/预览栏收窄，把更多横向空间让给中间 10×20 主棋盘。
        val sideW = min(width * 0.17f, d(56f))
        cellSize = min((width - 2 * sideW - d(6f)) / cols, (height - d(8f)) / rows).coerceAtLeast(1f)
        boardLeft = (width - cellSize * cols) / 2f
        boardTop = (height - cellSize * rows) / 2f
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        computeLayout()
        val cell = cellSize
        val ox = boardLeft
        val oy = boardTop
        val boardW = cell * cols
        val boardH = cell * rows
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), bgPaint)

        // 棋盘外框（圆角深色底 + 亮边）
        val borderPad = d(2.5f)
        boardBgPaint.color = Color.parseColor("#334766")
        canvas.drawRoundRect(RectF(ox - borderPad, oy - borderPad, ox + boardW + borderPad, oy + boardH + borderPad),
            d(7f), d(7f), boardBgPaint)
        boardBgPaint.color = Color.parseColor("#0A0F1A")
        canvas.drawRoundRect(RectF(ox, oy, ox + boardW, oy + boardH), d(4f), d(4f), boardBgPaint)

        // 网格
        gridPaint.strokeWidth = d(0.8f)
        for (c in 0..cols) canvas.drawLine(ox + c * cell, oy, ox + c * cell, oy + boardH, gridPaint)
        for (r in 0..rows) canvas.drawLine(ox, oy + r * cell, ox + boardW, oy + r * cell, gridPaint)

        // 已固定方块
        for (r in 0 until rows) for (c in 0 until cols) {
            if (board[r][c] != 0) {
                drawBlock(canvas, ox + c * cell, oy + r * cell, cell, colors[board[r][c]])
            }
        }

        // 幽灵落点（半透明轮廓）
        if (!gameOver) {
            var ghostY = py
            while (!collides(px, ghostY + 1, shape)) ghostY++
            if (ghostY != py) {
                val col = colors[pieceColor]
                ghostFill.color = Color.argb(38, Color.red(col), Color.green(col), Color.blue(col))
                ghostStroke.color = Color.argb(150, Color.red(col), Color.green(col), Color.blue(col))
                ghostStroke.strokeWidth = (cell * 0.07f).coerceAtLeast(1.2f)
                val pad = cell * 0.12f
                for ((x, y) in shape) {
                    val bx = px + x; val by = ghostY + y
                    if (by in 0 until rows && bx in 0 until cols) {
                        val rc = RectF(ox + bx * cell + pad, oy + by * cell + pad,
                            ox + (bx + 1) * cell - pad, oy + (by + 1) * cell - pad)
                        canvas.drawRoundRect(rc, cell * 0.14f, cell * 0.14f, ghostFill)
                        canvas.drawRoundRect(rc, cell * 0.14f, cell * 0.14f, ghostStroke)
                    }
                }
            }
        }

        // AI 提示落点
        val plan = hintPlan
        if (plan != null && !gameOver && !paused) {
            val pad = cell * 0.08f
            hintStrokePaint.strokeWidth = cell * 0.10f
            for ((x, y) in plan.shape) {
                val bx = plan.targetX + x; val by = plan.targetY + y
                if (by in 0 until rows && bx in 0 until cols) {
                    val l = ox + bx * cell; val t = oy + by * cell
                    val rect = RectF(l + pad, t + pad, l + cell - pad, t + cell - pad)
                    canvas.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, hintFillPaint)
                    canvas.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, hintStrokePaint)
                }
            }
        }

        // 当前下落方块
        if (!gameOver) {
            for ((x, y) in shape) {
                val bx = px + x; val by = py + y
                if (by in 0 until rows && bx in 0 until cols) {
                    drawBlock(canvas, ox + bx * cell, oy + by * cell, cell, colors[pieceColor])
                }
            }
        }

        // 左右侧栏：暂存 / 下一个预览
        drawSidePanels(canvas, ox, oy, boardW, boardH)

        if (paused) {
            canvas.drawRoundRect(RectF(ox, oy, ox + boardW, oy + boardH), d(4f), d(4f), overlayPaint)
            textPaint.textSize = cell * 1.15f
            canvas.drawText(I18n.tr(context, "已暂停"), ox + boardW / 2f, oy + boardH / 2f - cell * 0.3f, textPaint)
            textPaint.textSize = cell * 0.62f
            textPaint.color = Color.parseColor("#B8C8E0")
            canvas.drawText(I18n.tr(context, "点「继续」恢复"), ox + boardW / 2f, oy + boardH / 2f + cell * 0.7f, textPaint)
            textPaint.color = Color.WHITE
        }
        if (gameOver) {
            canvas.drawRoundRect(RectF(ox, oy, ox + boardW, oy + boardH), d(4f), d(4f), overlayPaint)
            textPaint.textSize = cell * 1.05f
            canvas.drawText(I18n.tr(context, "游戏结束"), ox + boardW / 2f, oy + boardH / 2f - cell * 0.35f, textPaint)
            textPaint.textSize = cell * 0.62f
            textPaint.color = Color.parseColor("#FFD54F")
            canvas.drawText(I18n.tr(context, "得分 $score · 最高 $bestScore"), ox + boardW / 2f, oy + boardH / 2f + cell * 0.55f, textPaint)
            textPaint.textSize = cell * 0.52f
            textPaint.color = Color.parseColor("#B8C8E0")
            canvas.drawText(I18n.tr(context, "点「重开」再来一局"), ox + boardW / 2f, oy + boardH / 2f + cell * 1.35f, textPaint)
            textPaint.color = Color.WHITE
        }
    }

    private fun drawSidePanels(canvas: Canvas, ox: Float, oy: Float, boardW: Float, boardH: Float) {
        val sideSpace = ox
        if (sideSpace < d(30f)) return
        val panelW = min(sideSpace - d(4f), d(52f)).coerceAtLeast(d(28f))
        val panelH = min(panelW * 0.82f, boardH * 0.20f)
        val leftCx = ox / 2f
        val rightCx = ox + boardW + sideSpace / 2f
        labelPaint.textSize = (panelW * 0.22f).coerceIn(d(8f), d(11f))
        val labelH = panelW * 0.30f

        // 左侧：HOLD
        val leftTop = oy + d(2f)
        canvas.drawText(I18n.tr(context, "暂存"), leftCx, leftTop + labelH * 0.72f, labelPaint)
        val lBox = RectF(leftCx - panelW / 2f, leftTop + labelH, leftCx + panelW / 2f, leftTop + labelH + panelH)
        canvas.drawRoundRect(lBox, d(6f), d(6f), panelBgPaint)
        panelBorderPaint.strokeWidth = d(1.2f)
        canvas.drawRoundRect(lBox, d(6f), d(6f), panelBorderPaint)
        if (holdType >= 0) {
            drawPreviewPiece(canvas, lBox, holdType, dimmed = !canHold)
        } else {
            labelPaint.textSize = panelW * 0.28f
            canvas.drawText(I18n.tr(context, "空"), lBox.centerX(), lBox.centerY() + panelW * 0.08f, labelPaint)
        }

        // 右侧：NEXT 3 个
        val nextTypes = previewTypes(3)
        var top = oy + d(2f)
        canvas.drawText(I18n.tr(context, "下一个"), rightCx, top + labelH * 0.72f, labelPaint)
        top += labelH
        val gap = d(4f)
        val availForNext = (oy + boardH - top - gap * 2).coerceAtLeast(d(48f))
        val nBoxH = min(panelH, availForNext / 3f).coerceAtLeast(d(16f))
        labelPaint.textSize = (panelW * 0.22f).coerceIn(d(8f), d(11f))
        for ((i, t) in nextTypes.withIndex()) {
            val box = RectF(rightCx - panelW / 2f, top + i * (nBoxH + gap),
                rightCx + panelW / 2f, top + i * (nBoxH + gap) + nBoxH)
            canvas.drawRoundRect(box, d(6f), d(6f), panelBgPaint)
            canvas.drawRoundRect(box, d(6f), d(6f), panelBorderPaint)
            drawPreviewPiece(canvas, box, t, dimmed = false)
        }
        // 等级标识放在左栏下方，利用留白
        val infoTop = leftTop + labelH + panelH + d(10f)
        if (infoTop < oy + boardH - d(24f)) {
            labelPaint.textSize = d(9f)
            canvas.drawText(I18n.tr(context, "等级"), leftCx, infoTop, labelPaint)
            textPaint.textSize = d(17f)
            canvas.drawText(level.toString(), leftCx, infoTop + d(19f), textPaint)
        }
    }

    private fun drawPreviewPiece(canvas: Canvas, box: RectF, type: Int, dimmed: Boolean) {
        val coords = baseShapes[type]
        val minX = coords.minOf { it.first }; val maxX = coords.maxOf { it.first }
        val minY = coords.minOf { it.second }; val maxY = coords.maxOf { it.second }
        val wCells = maxX - minX + 1; val hCells = maxY - minY + 1
        val mini = min(box.width() * 0.76f / wCells, box.height() * 0.76f / hCells)
        val contentLeft = box.centerX() - wCells * mini / 2f
        val contentTop = box.centerY() - hCells * mini / 2f
        for ((x, y) in coords) {
            val l = contentLeft + (x - minX) * mini
            val t = contentTop + (y - minY) * mini
            drawBlock(canvas, l, t, mini, colors[type + 1], alpha = if (dimmed) 110 else 255)
        }
    }

    private fun drawBlock(canvas: Canvas, left: Float, top: Float, cell: Float, color: Int, alpha: Int = 255) {
        val pad = cell * 0.055f
        val rect = RectF(left + pad, top + pad, left + cell - pad, top + cell - pad)
        val radius = cell * 0.14f
        cellPaint.color = Color.argb(alpha, Color.red(color), Color.green(color), Color.blue(color))
        canvas.drawRoundRect(rect, radius, radius, cellPaint)
        // 顶部高光
        glossPaint.color = Color.argb((alpha * 0.34f).toInt(), 255, 255, 255)
        val gloss = RectF(rect.left + cell * 0.12f, rect.top + cell * 0.10f,
            rect.right - cell * 0.12f, rect.top + cell * 0.32f)
        canvas.drawRoundRect(gloss, radius * 0.6f, radius * 0.6f, glossPaint)
        // 外描边增强立体感
        glossPaint.color = Color.argb((alpha * 0.55f).toInt(),
            (Color.red(color) * 0.55f).roundToInt(),
            (Color.green(color) * 0.55f).roundToInt(),
            (Color.blue(color) * 0.55f).roundToInt())
        glossPaint.style = Paint.Style.STROKE
        glossPaint.strokeWidth = (cell * 0.06f).coerceAtLeast(1f)
        canvas.drawRoundRect(rect, radius, radius, glossPaint)
        glossPaint.style = Paint.Style.FILL
    }
}