package com.example.xiangqi.games.popular

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 俄罗斯方块 / 贪吃蛇强化 AI 与自动操作逻辑测试。 */
class PopularAiAutoTest {

    private val tetrisShapes = listOf(
        listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1),
        listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1),
        listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1),
        listOf(1 to 0, 2 to 0, 0 to 1, 1 to 1),
        listOf(0 to 0, 1 to 0, 1 to 1, 2 to 1),
        listOf(0 to 0, 0 to 1, 1 to 1, 2 to 1),
        listOf(2 to 0, 0 to 1, 1 to 1, 2 to 1)
    )

    private fun clearLines(board: Array<IntArray>): Int {
        var cleared = 0
        val keep = ArrayList<IntArray>()
        for (r in 0 until 20) {
            if ((0 until 10).all { board[r][it] != 0 }) cleared++ else keep.add(board[r])
        }
        if (cleared > 0) {
            val fresh = Array(20) { IntArray(10) }
            val offset = 20 - keep.size
            for (i in keep.indices) fresh[offset + i] = keep[i]
            for (r in 0 until 20) board[r] = fresh[r]
        }
        return cleared
    }

    private data class TetrisSimResult(
        val placed: Int,
        val lines: Int,
        val score: Int,
        val fallbacks: Int,
        val holds: Int,
        val alive: Boolean,
        val tSpins: Int,
        val perfectClears: Int,
        val b2bClears: Int
    )

    private fun tetrisCollides(board: Array<IntArray>, nx: Int, ny: Int, shape: List<Pair<Int, Int>>): Boolean {
        for ((x, y) in shape) {
            val bx = nx + x
            val by = ny + y
            if (bx !in 0 until 10 || by >= 20) return true
            if (by >= 0 && board[by][bx] != 0) return true
        }
        return false
    }

    /** 按 TetrisView 的真实操作步骤（顺时针旋转+踢墙、左右平移、直落、计分）模拟一局。 */
    private fun simulateTetrisExact(seed: Long, piecesCount: Int): TetrisSimResult {
        val rnd = Random(seed)
        val board = Array(20) { IntArray(10) }
        val bag = ArrayDeque<Int>()
        fun refill() {
            val pieces = (0..6).toMutableList()
            pieces.shuffle(rnd)
            bag.addAll(pieces)
        }
        fun ensure(n: Int) { while (bag.size < n) refill() }
        val kicks = listOf(0 to 0, -1 to 0, 1 to 0, -2 to 0, 2 to 0, 0 to -1)

        var totalLines = 0
        var score = 0
        var level = 1
        var combo = 0
        var backToBack = false
        var fallbacks = 0
        var holds = 0
        var tSpins = 0
        var perfectClears = 0
        var b2bClears = 0
        var holdType = -1
        var canHold = true
        var placed = 0
        var alive = true
        for (i in 0 until piecesCount) {
            ensure(4)
            var type = bag.removeFirst()
            ensure(4)
            val upcoming = bag.take(4)
            val plan = TetrisAi.bestPlacement(
                board, tetrisShapes[type], type + 1, 3, upcoming, holdType, canHold,
                combo, backToBack
            )
            if (plan == null) {
                alive = false
                break
            }
            if (plan.useHold) {
                if (!canHold) {
                    alive = false
                    break
                }
                holds++
                if (holdType < 0) {
                    holdType = type
                    ensure(1)
                    type = bag.removeFirst()
                } else {
                    val swapped = holdType
                    holdType = type
                    type = swapped
                }
                canHold = false
            }
            var shape = tetrisShapes[type].toMutableList()
            var px = 3
            var py = 0
            if (tetrisCollides(board, px, py, shape)) {
                alive = false
                break
            }
            var failed = false
            var tSpin = false
            if (plan.spinActions.isNotEmpty()) {
                if (type != 2 || !plan.tSpin) {
                    alive = false
                    break
                }
                for (act in plan.spinActions) {
                    when {
                        act == TetrisRules.SPIN_STEP_LEFT -> {
                            if (!tetrisCollides(board, px - 1, py, shape)) px-- else { failed = true; break }
                        }
                        act == TetrisRules.SPIN_STEP_RIGHT -> {
                            if (!tetrisCollides(board, px + 1, py, shape)) px++ else { failed = true; break }
                        }
                        act == TetrisRules.SPIN_STEP_ROTATE -> {
                            val box = 3
                            val rotated = shape.map { (x, y) -> (box - 1 - y) to x }
                            var rotatedOk = false
                            for ((kx, ky) in kicks) {
                                if (!tetrisCollides(board, px + kx, py + ky, rotated)) {
                                    px += kx; py += ky
                                    shape = rotated.toMutableList()
                                    rotatedOk = true
                                    break
                                }
                            }
                            if (!rotatedOk) { failed = true; break }
                        }
                        act > 0 -> {
                            var moved = 0
                            while (moved < act && !tetrisCollides(board, px, py + 1, shape)) {
                                py++; moved++
                            }
                            if (moved != act) { failed = true; break }
                            score += moved
                        }
                        else -> { failed = true; break }
                    }
                }
                if (failed) {
                    fallbacks++
                    alive = false
                    break
                }
                if (!failed) {
                    // 与 View 自动执行后的落点/形状一致性检查
                    val minX = shape.minOf { it.first }
                    val minY = shape.minOf { it.second }
                    val norm = shape.map { (x, y) -> (x - minX) to (y - minY) }
                        .sortedWith(compareBy({ it.first }, { it.second }))
                    val planNorm = plan.shape.sortedWith(compareBy({ it.first }, { it.second }))
                    if (norm != planNorm || px + minX != plan.targetX || py + minY != plan.targetY ||
                        !tetrisCollides(board, px, py + 1, shape)
                    ) {
                        alive = false
                        break
                    }
                    tSpin = TetrisRules.isTSpinOnBoard(px, py, shape, board)
                    if (!tSpin) { alive = false; break }
                }
            } else {
                val rotated = TetrisAi.rotatedShape(tetrisShapes[type], type + 1, plan.rotateSteps)
                if (rotated != plan.shape) {
                    // 若实际执行块与计划块不一致（Hold 换块后最容易出这种错），直接判失败。
                    alive = false
                    break
                }
                var rotationsLeft = plan.rotateSteps
                while (rotationsLeft > 0) {
                    val box = if (type == 0) 4 else 3
                    val rotated = shape.map { (x, y) -> (box - 1 - y) to x }
                    var rotatedOk = false
                    for ((kx, ky) in kicks) {
                        if (!tetrisCollides(board, px + kx, py + ky, rotated)) {
                            px += kx; py += ky
                            shape = rotated.toMutableList()
                            rotatedOk = true
                            break
                        }
                    }
                    if (!rotatedOk) { failed = true; break }
                    rotationsLeft--
                }
                if (!failed) {
                    var curLeft = px + shape.minOf { it.first }
                    var guard = 0
                    while (curLeft < plan.targetX && guard++ < 20) {
                        if (tetrisCollides(board, px + 1, py, shape)) { failed = true; break }
                        px++; curLeft++
                    }
                    while (!failed && curLeft > plan.targetX && guard++ < 40) {
                        if (tetrisCollides(board, px - 1, py, shape)) { failed = true; break }
                        px--; curLeft--
                    }
                    if (curLeft != plan.targetX) failed = true
                }
            }
            if (failed) fallbacks++
            var dist = 0
            if (plan.spinActions.isEmpty()) {
                while (!tetrisCollides(board, px, py + 1, shape)) { py++; dist++ }
                score += dist * 2
            }
            for ((x, y) in shape) {
                val bx = px + x
                val by = py + y
                if (by in 0 until 20 && bx in 0 until 10) board[by][bx] = type + 1
            }
            val cleared = clearLines(board)
            val perfect = cleared > 0 && board.all { row -> row.all { it == 0 } }
            val b2bBefore = backToBack
            val outcome = TetrisRules.lockOutcome(cleared, tSpin, perfect, level, combo, backToBack)
            score += outcome.scoreGain
            combo = outcome.nextCombo
            backToBack = outcome.nextBackToBack
            if (outcome.tSpin) tSpins++
            if (outcome.perfectClear) perfectClears++
            if (outcome.difficult && b2bBefore) b2bClears++
            if (cleared > 0) {
                totalLines += cleared
                level = 1 + totalLines / 10
            }
            canHold = true
            placed++
        }
        return TetrisSimResult(
            placed, totalLines, score, fallbacks, holds, alive,
            tSpins, perfectClears, b2bClears
        )
    }

    @Test
    fun tetrisAutoPlayWithPreviewQueueSurvivesAndClearsLines() {
        val start = System.currentTimeMillis()
        val results = ArrayList<TetrisSimResult>()
        for (seed in 1L..6L) {
            val r = simulateTetrisExact(seed, 600)
            results.add(r)
            println("TetrisAI exact seed=$seed pieces=600 -> placed=${r.placed}, lines=${r.lines}, score=${r.score}, holds=${r.holds}, tspins=${r.tSpins}, pc=${r.perfectClears}, b2b=${r.b2bClears}, fallbacks=${r.fallbacks}, alive=${r.alive}")
        }
        val r = results.first()
        assertTrue("按真实操作执行应能撑过 600 块，实际 $results", results.all { it.alive && it.placed == 600 })
        assertTrue("AI 应能稳定消行（600 块至少消 220 行），实际 $results", results.all { it.lines >= 220 })
        assertTrue("执行计划不应频繁回退，实际 $results", results.all { it.fallbacks == 0 })
        assertTrue("AI 应实际使用暂存功能，实际 $results", results.sumOf { it.holds } > 0)
        assertTrue("AI 应实际走出 T-spin，实际 $results", results.sumOf { it.tSpins } > 0)
        assertTrue("AI 应实际走出全清，实际 $results", results.sumOf { it.perfectClears } > 0)
        assertTrue("最低分也应远超旧版 3 万分，实际 $results", results.minOf { it.score } >= 300000)
        val cost = System.currentTimeMillis() - start
        assertTrue("600 步搜索应保持流畅，实际 ${cost}ms", cost < 30000L)
    }

    @Test
    fun tetrisPreviewQueuePlanIsLegalAndKeepsPreviewSearchWithinBudget() {
        val rnd = Random(7)
        val board = Array(20) { IntArray(10) }
        // 构造一个中盘局面
        for (r in 14..19) {
            for (c in 0 until 10) {
                if (rnd.nextInt(100) < 62) board[r][c] = 1
            }
        }
        for (r in 0..19) if ((0 until 10).all { board[r][it] != 0 }) board[r].fill(0)
        val start = System.currentTimeMillis()
        var count = 0
        for (i in 0 until 12) {
            val type = i % 7
            val upcoming = listOf((i + 1) % 7, (i + 2) % 7, (i + 3) % 7, (i + 4) % 7)
            val plan = TetrisAi.bestPlacement(board, tetrisShapes[type], type + 1, 3, upcoming)
            assertNotNull(plan)
            plan!!
            assertTrue(plan.targetX in 0 until 10)
            assertTrue(plan.targetY in 0 until 20)
            for ((x, y) in plan.shape) {
                val bx = plan.targetX + x; val by = plan.targetY + y
                assertTrue(bx in 0 until 10 && by in 0 until 20)
                assertTrue("落点不能压在已有方块上", board[by][bx] == 0)
            }
            count++
        }
        val cost = System.currentTimeMillis() - start
        println("TetrisAI 12 midgame plans cost=${cost}ms (${if (count > 0) cost / count else 0L}ms/plan)")
        assertTrue("12 次预览搜索应快速返回，实际 ${cost}ms", cost < 8000L)
    }

    @Test
    fun tetrisThreePreviewFallbackKeepsHoldComparisonLegal() {
        val board = Array(20) { IntArray(10) }
        for (r in 15..19) for (c in 0 until 10) if ((r + c) % 3 == 0) board[r][c] = 1
        // 兼容只传 3 个预览的旧调用：暂存为空时内部会按相同深度重算不暂存路线。
        val plan = TetrisAi.bestPlacement(board, tetrisShapes[2], 3, 3, listOf(0, 2, 5), -1, true)
        assertNotNull(plan)
        plan!!
        assertTrue(plan.targetX in 0 until 10)
        assertTrue(plan.targetY in 0 until 20)
        for ((x, y) in plan.shape) {
            val bx = plan.targetX + x; val by = plan.targetY + y
            assertTrue(bx in 0 until 10 && by in 0 until 20)
            assertTrue("落点不能压在已有方块上", board[by][bx] == 0)
        }
    }

    private fun normalizeForCompare(shape: List<Pair<Int, Int>>): List<Pair<Int, Int>> {
        val minX = shape.minOf { it.first }
        val minY = shape.minOf { it.second }
        return shape.map { (x, y) -> (x - minX) to (y - minY) }
            .sortedWith(compareBy({ it.first }, { it.second }))
    }

    @Test
    fun tetrisAiFindsReachableTSpinDoubleWithExecutablePath() {
        // 经典 T-spin Double 槽位：第 18 行空 4~6 列，第 19 行只空第 5 列，左上角 (4,17) 有屋檐。
        val board = Array(20) { IntArray(10) }
        for (x in 0 until 10) {
            if (x !in 4..6) board[18][x] = 1
            if (x != 5) board[19][x] = 1
        }
        board[17][4] = 1
        val plan = TetrisAi.bestPlacement(board, tetrisShapes[2], 3, 3, emptyList(), -1, false)
        assertNotNull(plan)
        plan!!
        assertTrue("应识别并优先选择可执行的 T-spin 路线：$plan", plan.tSpin)
        assertTrue("T-spin 方案必须带可执行旋转路径：$plan", plan.spinActions.isNotEmpty())
        assertEquals(2, plan.linesCleared)
        assertEquals(4, plan.targetX)
        assertEquals(18, plan.targetY)
        assertEquals(
            "向右 1 格，下落 15 格，旋转 1 次，下落 2 格，旋转 1 次",
            TetrisRules.describeSpinActions(plan.spinActions)
        )

        // 按 View 的真实规则从出生点逐步重放动作路径，验证路径确实可执行且最后为 3 角 T-spin。
        val kicks = listOf(0 to 0, -1 to 0, 1 to 0, -2 to 0, 2 to 0, 0 to -1)
        var shape = tetrisShapes[2].toMutableList()
        var px = 3
        var py = 0
        for (act in plan.spinActions) {
            when {
                act == TetrisRules.SPIN_STEP_LEFT -> {
                    assertFalse(tetrisCollides(board, px - 1, py, shape))
                    px--
                }
                act == TetrisRules.SPIN_STEP_RIGHT -> {
                    assertFalse(tetrisCollides(board, px + 1, py, shape))
                    px++
                }
                act == TetrisRules.SPIN_STEP_ROTATE -> {
                    val rotated = shape.map { (x, y) -> (2 - y) to x }
                    var moved = false
                    for ((kx, ky) in kicks) {
                        if (!tetrisCollides(board, px + kx, py + ky, rotated)) {
                            px += kx; py += ky
                            shape = rotated.toMutableList()
                            moved = true
                            break
                        }
                    }
                    assertTrue("路径中的旋转必须合法", moved)
                }
                act > 0 -> {
                    repeat(act) {
                        assertFalse(tetrisCollides(board, px, py + 1, shape))
                        py++
                    }
                }
            }
        }
        assertEquals(px + shape.minOf { it.first }, plan.targetX)
        assertEquals(py + shape.minOf { it.second }, plan.targetY)
        assertEquals(normalizeForCompare(shape), normalizeForCompare(plan.shape))
        assertTrue("动作结束时必须已卡住", tetrisCollides(board, px, py + 1, shape))
        assertTrue("重放落点必须满足 3 角 T-spin", TetrisRules.isTSpinOnBoard(px, py, shape, board))

        // 消除两行后为 T-spin Double；若上一手已是难消行则叠加 B2B 1.5 倍。
        for ((x, y) in shape) board[py + y][px + x] = 3
        assertEquals(2, clearLines(board))
        val noB2b = TetrisRules.lockOutcome(2, true, false, 1, 0, false)
        val withB2b = TetrisRules.lockOutcome(2, true, false, 1, 0, true)
        assertEquals(1200, noB2b.scoreGain)
        assertEquals(1800, withB2b.scoreGain)
    }

    @Test
    fun tetrisAiDoesNotUseSpawnSpinPathForAlreadyDroppedTPiece() {
        val board = Array(20) { IntArray(10) }
        for (x in 0 until 10) {
            if (x !in 4..6) board[18][x] = 1
            if (x != 5) board[19][x] = 1
        }
        board[17][4] = 1
        // 玩家已经把 T 块软降过（py=5），此时不能再给从第 0 行出发的 T-spin 动作路径。
        val plan = TetrisAi.bestPlacement(board, tetrisShapes[2], 3, 3, emptyList(), -1, false, 0, false, 5)
        assertNotNull(plan)
        plan!!
        assertTrue("非出生点不应返回 T-spin 动作路径：$plan", plan.spinActions.isEmpty())
        assertFalse(plan.tSpin)
    }

    private data class SnakeStep(val snake: List<Pair<Int, Int>>, val dx: Int, val dy: Int, val food: Pair<Int, Int>)

    private fun snakeSimulate(seed: Int, targetLen: Int, maxSteps: Int): Triple<Int, Int, Boolean> {
        val cols = 18
        val rows = 24
        val rnd = Random(seed.toLong())
        var snake = listOf(6 to 12, 5 to 12, 4 to 12)
        var dx = 1
        var dy = 0
        fun placeFood(): Pair<Int, Int> {
            val occ = snake.toHashSet()
            val free = ArrayList<Pair<Int, Int>>()
            for (x in 0 until cols) for (y in 0 until rows) if (!occ.contains(x to y)) free.add(x to y)
            return free[rnd.nextInt(free.size)]
        }
        var food = placeFood()
        var steps = 0
        var alive = true
        while (steps < maxSteps && snake.size < targetLen) {
            val rec = SnakeHint.recommend(cols, rows, snake, dx, dy, food)
            if (rec == null) { alive = false; break }
            dx = rec.dx; dy = rec.dy
            val head = snake.first()
            val nx = head.first + dx
            val ny = head.second + dy
            if (nx !in 0 until cols || ny !in 0 until rows || snake.dropLast(1).contains(nx to ny)) {
                alive = false
                println("Snake dead seed=$seed len=${snake.size} steps=$steps head=${snake.first()} dir=($dx,$dy) food=$food snake=$snake")
                break
            }
            snake = listOf(nx to ny) + snake
            if (nx == food.first && ny == food.second) {
                if (snake.size < cols * rows) food = placeFood()
            } else {
                snake = snake.dropLast(1)
            }
            steps++
        }
        if (steps >= maxSteps && snake.size < targetLen) {
            println("Snake stalled seed=$seed len=${snake.size} steps=$steps head=${snake.first()} dir=($dx,$dy) food=$food")
        }
        return Triple(snake.size, steps, alive)
    }

    @Test
    fun snakeAiAutoPlayGrowsLongAcrossSeeds() {
        val start = System.currentTimeMillis()
        val results = ArrayList<String>()
        for (seed in 1..30) {
            val (len, steps, alive) = snakeSimulate(seed, targetLen = 432, maxSteps = 100000)
            results.add("seed=$seed len=$len steps=$steps alive=$alive")
            assertTrue("贪吃蛇 AI 应能安全成长，实际 $results", len >= 432)
            assertTrue("贪吃蛇 AI 不应在中途撞死，实际 $results", alive)
        }
        val cost = System.currentTimeMillis() - start
        println("SnakeAI simulation ${results.joinToString()} cost=${cost}ms")
        assertTrue("贪吃蛇满盘模拟应在合理耗时内完成，实际 ${cost}ms", cost < 30000L)
    }
}