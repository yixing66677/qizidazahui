package com.example.xiangqi.games.popular

import com.example.xiangqi.games.connect6.Connect6GameManager
import com.example.xiangqi.games.connect6.Connect6Hint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 本轮新增提示功能的纯逻辑单测：扫雷、21 点、2048、俄罗斯方块、贪吃蛇。 */
class HintFeatureTest {

    // ---------------- 扫雷提示 ----------------
    private fun revealedGame(pattern: List<String>, mines: Int, reveal: List<Pair<Int, Int>>): MinesweeperGame {
        val rows = pattern.size
        val cols = pattern[0].length
        val g = MinesweeperGame(cols, rows, mines)
        g.loadLayoutForTest(pattern)
        for ((r, c) in reveal) g.revealed[r][c] = true
        return g
    }

    @Test fun minesweeperFirstClickCenterSafe() {
        val g = MinesweeperGame(5, 5, 3)
        val rec = MinesweeperHint.recommend(g)
        assertNotNull(rec)
        assertEquals(MinesweeperHint.Kind.SAFE, rec!!.kind)
        assertEquals(2, rec.r); assertEquals(2, rec.c)
        assertTrue(rec.message.contains("首点必安全"))
    }

    @Test fun minesweeperSubsetInferenceFindsSafeCells() {
        // 3x3，1 颗雷在 (0,0)。已翻开除 (0,0),(2,0),(2,1),(2,2) 之外的格子。
        // (0,1) 的线索只邻接未翻开的 (0,0) => 必雷；再从相邻线索扣除它 => 底部三格必安全。
        val pattern = listOf("*..", "...", "...")
        val reveal = listOf(0 to 1, 0 to 2, 1 to 0, 1 to 1, 1 to 2)
        val g = revealedGame(pattern, 1, reveal)
        val rec = MinesweeperHint.recommend(g)
        assertNotNull(rec)
        assertEquals(MinesweeperHint.Kind.SAFE, rec!!.kind)
        assertEquals(2, rec.r)
        assertTrue(rec.c in 0..2)
        assertFalse(g.mine[rec.r][rec.c])
        assertTrue(rec.message.contains("一定安全"))
    }

    @Test fun minesweeperFindsDefiniteMineWhenNoSafeLeft() {
        val pattern = listOf("*..", "...", "...")
        val reveal = listOf(0 to 1, 0 to 2, 1 to 0, 1 to 1, 1 to 2, 2 to 0, 2 to 1, 2 to 2)
        val g = revealedGame(pattern, 1, reveal)
        val rec = MinesweeperHint.recommend(g)
        assertNotNull(rec)
        assertEquals(MinesweeperHint.Kind.MINE, rec!!.kind)
        assertEquals(0, rec.r); assertEquals(0, rec.c)
        assertTrue(rec.message.contains("一定是雷"))
    }

    @Test fun minesweeperGuessMarkedAsGuess() {
        val pattern = listOf("*..", "...", "..*")
        val g = revealedGame(pattern, 2, listOf(1 to 1))
        val rec = MinesweeperHint.recommend(g)
        assertNotNull(rec)
        assertEquals(MinesweeperHint.Kind.GUESS, rec!!.kind)
        assertTrue(rec.message.contains("推测"))
        assertTrue(rec.r != 1 || rec.c != 1)
    }

    @Test fun minesweeperUnconstrainedGuessUsesGlobalMineDensity() {
        // 10x10 只埋 1 颗雷，中央翻开是 0（没有任何局部约束）：未约束格的风险应按 1/99≈1% 估算，而不是 50%
        val pattern = List(10) { r -> if (r == 0) "*........." else ".........." }
        val g = revealedGame(pattern, 1, listOf(5 to 5))
        val rec = MinesweeperHint.recommend(g)
        assertNotNull(rec)
        assertEquals(MinesweeperHint.Kind.GUESS, rec!!.kind)
        assertTrue(rec.message.contains("约 1%"))
    }

    // ---------------- 21 点策略 ----------------
    private fun card(rankIndex: Int, suit: Int = 0): Int = rankIndex * 4 + suit
    private val ace = card(0); private val two = card(1); private val three = card(2)
    private val four = card(3); private val five = card(4); private val six = card(5)
    private val seven = card(6); private val eight = card(7); private val nine = card(8)
    private val ten = card(9); private val dealerFive = card(4); private val dealerSix = card(5)
    private val dealerNine = card(8); private val dealerTen = card(9)

    @Test fun blackjackSoftHardTotals() {
        assertEquals(21 to true, BlackjackStrategy.handInfo(listOf(ace, ten)))
        assertEquals(12 to true, BlackjackStrategy.handInfo(listOf(ace, ace)))
        assertEquals(16 to false, BlackjackStrategy.handInfo(listOf(ten, six)))
        assertEquals(20 to false, BlackjackStrategy.handInfo(listOf(ten, ten)))
        assertEquals(11, BlackjackStrategy.dealerUpValue(ace))
        assertEquals(10, BlackjackStrategy.dealerUpValue(dealerTen))
    }

    @Test fun blackjackBasicStrategySoftTotals() {
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ace, eight), dealerSix))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ace, seven), dealerFive))
        assertEquals(BlackjackStrategy.Action.HIT, BlackjackStrategy.recommend(listOf(ace, seven), dealerNine))
        assertEquals(BlackjackStrategy.Action.HIT, BlackjackStrategy.recommend(listOf(ace, six), dealerSix))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ace, eight), dealerTen))
    }

    @Test fun blackjackBasicStrategyHardTotals() {
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ten, six), dealerSix))
        assertEquals(BlackjackStrategy.Action.HIT, BlackjackStrategy.recommend(listOf(ten, six), dealerTen))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ten, two), four))
        assertEquals(BlackjackStrategy.Action.HIT, BlackjackStrategy.recommend(listOf(ten, two), three))
        assertEquals(BlackjackStrategy.Action.HIT, BlackjackStrategy.recommend(listOf(six, five), dealerNine))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ten, ace), dealerNine))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ten, seven), dealerTen))
        assertEquals(BlackjackStrategy.Action.STAND, BlackjackStrategy.recommend(listOf(ten, seven, ace), dealerTen))
        assertTrue(BlackjackStrategy.explain(listOf(ten, six), dealerTen).contains("要牌"))
        assertTrue(BlackjackStrategy.explain(listOf(ten, six), dealerSix).contains("停牌"))
    }

    // ---------------- 2048 提示 ----------------
    private fun board(vararg rows: IntArray): Array<IntArray> = Array(4) { i ->
        if (i < rows.size) rows[i].copyOf() else IntArray(4)
    }

    @Test fun game2048SlideMergesEachTileOnce() {
        val g = board(intArrayOf(2, 2, 4, 4))
        val left = Game2048Ai.slide(g, 0)
        assertNotNull(left)
        assertEquals(listOf(4, 8, 0, 0), left!!.grid[0].toList())
        assertEquals(12, left.gain)
        val right = Game2048Ai.slide(g, 2)
        assertEquals(listOf(0, 0, 4, 8), right!!.grid[0].toList())
        val twice = board(intArrayOf(2, 2, 2, 0))
        assertEquals(listOf(4, 2, 0, 0), Game2048Ai.slide(twice, 0)!!.grid[0].toList())
        assertEquals(4, Game2048Ai.slide(twice, 0)!!.gain)
        assertNull(Game2048Ai.slide(board(intArrayOf(0, 0, 0, 0)), 0))
        assertNull(Game2048Ai.slide(board(intArrayOf(2, 4, 8, 16)), 0))
    }

    @Test fun game2048BestDirectionLegalAndNoMutation() {
        val g = board(intArrayOf(2, 2, 0, 0))
        val copy = Array(4) { g[it].copyOf() }
        val dir = Game2048Ai.bestDirection(g)
        assertTrue(dir in 0..3)
        assertNotNull(Game2048Ai.slide(g, dir))
        for (r in 0..3) assertTrue(copy[r].contentEquals(g[r]))
        val full = board(
            intArrayOf(2, 4, 8, 16),
            intArrayOf(16, 8, 4, 2),
            intArrayOf(2, 4, 8, 16),
            intArrayOf(16, 8, 4, 2)
        )
        assertEquals(-1, Game2048Ai.bestDirection(full))
    }

    @Test fun game2048BestDirectionFindsImmediateMerge() {
        val g = board(
            intArrayOf(0, 2, 0, 0),
            intArrayOf(0, 2, 0, 0),
            intArrayOf(0, 2, 0, 0),
            intArrayOf(0, 2, 0, 0)
        )
        val dir = Game2048Ai.bestDirection(g)
        // 四张 2 纵向叠着，上下滑动都能立刻合并；应优先选择能合并的方向
        assertTrue(dir == 1 || dir == 3)
    }

    // ---------------- 俄罗斯方块提示 ----------------
    private val iShape = listOf(0 to 1, 1 to 1, 2 to 1, 3 to 1)
    private val oShape = listOf(1 to 0, 2 to 0, 1 to 1, 2 to 1)
    private val tShape = listOf(1 to 0, 0 to 1, 1 to 1, 2 to 1)

    @Test fun tetrisRotationMatchesClockwiseAndKeepsInput() {
        val before = iShape.toList()
        val vertical = TetrisAi.rotatedShape(iShape, 1, 1)
        assertEquals(before, iShape)
        assertTrue(vertical.all { it.first == 0 })
        assertEquals(setOf(0, 1, 2, 3), vertical.map { it.second }.toSet())
        val o = TetrisAi.rotatedShape(oShape, 2, 1)
        assertEquals(setOf(0 to 0, 1 to 0, 0 to 1, 1 to 1), o.toSet())
    }

    @Test fun tetrisEmptyBoardDropsToBottom() {
        val b = Array(20) { IntArray(10) }
        val plan = TetrisAi.bestPlacement(b, iShape, 1)
        assertNotNull(plan)
        assertEquals(19, plan!!.targetY)
        assertEquals(0, plan.linesCleared)
        assertTrue(plan.targetX in 0..6)
        for ((x, y) in plan.shape) assertEquals(0, b[plan.targetY + y][plan.targetX + x])
    }

    @Test fun tetrisPrefersLineClear() {
        val b = Array(20) { IntArray(10) }
        for (c in 0..5) b[19][c] = 1
        val plan = TetrisAi.bestPlacement(b, iShape, 1)
        assertNotNull(plan)
        assertEquals(1, plan!!.linesCleared)
        assertEquals(0, plan.rotateSteps)
        assertEquals(6, plan.targetX)
        assertEquals(19, plan.targetY)
    }

    @Test fun tetrisPlacementNeverOverlapsBoardAndStaysInBounds() {
        val b = Array(20) { IntArray(10) }
        b[19][0] = 1; b[19][1] = 1; b[18][4] = 1; b[17][7] = 1; b[19][9] = 1
        for (shape in listOf(iShape, oShape, tShape)) {
            val plan = TetrisAi.bestPlacement(b, shape, 1)
            assertNotNull(plan)
            for ((x, y) in plan!!.shape) {
                val bx = plan.targetX + x; val by = plan.targetY + y
                assertTrue(bx in 0..9); assertTrue(by in 0..19)
                assertEquals("落点不能压在已有方块上", 0, b[by][bx])
            }
            // 再往下移动一格应当出界或碰撞
            var blockedBelow = false
            for ((x, y) in plan.shape) {
                val bx = plan.targetX + x; val by = plan.targetY + y + 1
                if (by >= 20 || (by in 0..19 && bx in 0..9 && b[by][bx] != 0)) blockedBelow = true
            }
            assertTrue(blockedBelow)
        }
    }

    // ---------------- 贪吃蛇提示 ----------------
    @Test fun snakeHintPrefersFoodAheadWhenSafe() {
        val snake = listOf(5 to 5, 4 to 5, 3 to 5)
        val rec = SnakeHint.recommend(10, 10, snake, 1, 0, 8 to 5)
        assertNotNull(rec)
        assertEquals(1, rec!!.dx); assertEquals(0, rec.dy)
        assertTrue(rec.message.contains("右"))
    }

    @Test fun snakeHintAvoidsWallAndOppositeDirection() {
        val snake = listOf(9 to 5, 8 to 5, 7 to 5)
        val rec = SnakeHint.recommend(10, 10, snake, 1, 0, 9 to 9)
        assertNotNull(rec)
        // 右侧是墙，左侧是反向，向下离食物最近
        assertEquals(0, rec!!.dx); assertEquals(1, rec.dy)

        val corner = listOf(0 to 0, 0 to 1, 0 to 2)
        val rec2 = SnakeHint.recommend(10, 10, corner, 0, -1, 5 to 5)
        assertNotNull(rec2)
        assertEquals(1, rec2!!.dx); assertEquals(0, rec2.dy)
    }

    @Test fun snakeHintAvoidsOwnBodyAndReportsNoSafeMove() {
        // 蛇头 (1,0) 朝右，正前方 (2,0) 是身体且不是尾巴；上方/下方越界，反向被禁
        val trapped = listOf(1 to 0, 1 to 1, 2 to 1, 2 to 0)
        val rec = SnakeHint.recommend(3, 2, trapped, 1, 0, 0 to 1)
        // (2,0) 是蛇尾：非进食时会腾出，所以允许走尾格
        assertNotNull(rec)
        assertEquals(1, rec!!.dx); assertEquals(0, rec.dy)

        // 填满整张 2x2 棋盘：没有可走方向
        val full = listOf(0 to 0, 0 to 1, 1 to 1, 1 to 0)
        assertNull(SnakeHint.recommend(2, 2, full, 1, 0, -1 to -1))
    }

    @Test fun snakeHintChoosesEatingWhenFoodAdjacent() {
        // 右侧是食物但同时也被更长的身体围住，只有吃食物这一格能活
        val snake = listOf(4 to 4, 3 to 4, 2 to 4, 2 to 5, 2 to 6, 3 to 6, 4 to 6, 4 to 5)
        val rec = SnakeHint.recommend(6, 8, snake, 1, 0, 5 to 4)
        assertNotNull(rec)
        assertEquals(1, rec!!.dx); assertEquals(0, rec.dy)
    }

    @Test fun snakePlanGoesStraightToAppleAheadWithoutJitter() {
        val snake = listOf(6 to 12, 5 to 12, 4 to 12)
        val food = 10 to 12
        val path = SnakeHint.plan(18, 24, snake, 1, 0, food, 15)
        // 苹果在同一行正前方且安全：应直接标出直线 4 格到苹果，而不是绕到上下/左右。
        assertEquals(listOf(7 to 12, 8 to 12, 9 to 12, 10 to 12), path)

        // 模拟走一步后重新规划，剩余路线应是原路线的后缀，不应改道抖动。
        val afterStep = listOf(7 to 12, 6 to 12, 5 to 12)
        val next = SnakeHint.plan(18, 24, afterStep, 1, 0, food, 15)
        assertEquals(listOf(8 to 12, 9 to 12, 10 to 12), next)
    }

    @Test fun snakePlanShowsFifteenConsecutiveSafeCells() {
        var snake = listOf(6 to 12, 5 to 12, 4 to 12)
        var food = 17 to 0
        var dirX = 1
        var dirY = 0
        val first = SnakeHint.plan(18, 24, snake, dirX, dirY, food, 15)
        assertEquals("远离苹果时应一次展示 15 格", 15, first.size)
        var path = first
        // 连续跟着提示走 6 步，每一步重新规划，校验路线全部可执行且不会左右来回抖。
        repeat(6) {
            val head = snake.first()
            var prev = head
            for (cell in path) {
                val stepX = cell.first - prev.first
                val stepY = cell.second - prev.second
                assertTrue("相邻两步必须只走一格：$prev -> $cell", kotlin.math.abs(stepX) + kotlin.math.abs(stepY) == 1)
                assertFalse("不能反向", SnakeRules.isOpposite(dirX, dirY, stepX, stepY))
                assertTrue("不能越界", cell.first in 0 until 18 && cell.second in 0 until 24)
                assertFalse("不能撞到非尾蛇身", snake.dropLast(1).contains(cell))
                prev = cell
            }
            val stepCell = path.first()
            val sdx = stepCell.first - head.first
            val sdy = stepCell.second - head.second
            val eats = stepCell == food
            snake = listOf(stepCell) + if (eats) snake else snake.dropLast(1)
            dirX = sdx; dirY = sdy
            if (eats) food = 0 to 0
            path = SnakeHint.plan(18, 24, snake, dirX, dirY, food, 15)
            assertTrue("提示路线不应为空", path.isNotEmpty())
            assertTrue("提示最多 15 格", path.size <= 15)
        }
        assertEquals("接下来仍是 15 格指导", 15, path.size)
    }

    // ---------------- 六子棋提示 ----------------
    @Test fun connect6HintSanitizesAndKeepsTwoStones() {
        val g = Connect6GameManager()
        // 开局第一手只需一子
        assertEquals(listOf(3 to 3), Connect6Hint.sanitize(listOf(3 to 3, 4 to 4), g))
        g.play(3, 3)
        assertTrue(g.turn == Connect6GameManager.WHITE)
        assertEquals(2, g.remaining)
        // 过滤已占用、越界和重复坐标，并按两子截断
        val out = Connect6Hint.sanitize(listOf(3 to 3, 4 to 4, 19 to 0, 4 to 4, 5 to 5, 6 to 6), g)
        assertEquals(listOf(4 to 4, 5 to 5), out)
        assertTrue(Connect6Hint.describe(out).contains("(5,5)"))
        assertEquals(emptyList<Pair<Int, Int>>(), Connect6Hint.sanitize(null, g))
        assertEquals(emptyList<Pair<Int, Int>>(), Connect6Hint.sanitize(listOf(3 to 3, 19 to 0), g))
    }
}