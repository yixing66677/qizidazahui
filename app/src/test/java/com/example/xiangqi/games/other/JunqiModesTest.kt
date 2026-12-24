package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** 军棋三种模式（明棋 / 暗棋 / 翻棋）规则与 AI 回归测试。 */
class JunqiModesTest {

    @Test
    fun flipInitialStateHasAllFiftyPiecesOnNonCampPoints() {
        for (seed in 1..20) {
            val b = JunqiRules.flipInitialState(Random(seed))
            assertEquals(JunqiRules.N, b.size)
            var red = 0
            var black = 0
            for (i in b.indices) {
                val code = b[i]
                if (JunqiRules.isCamp(i)) {
                    assertEquals("行营开局必须为空", 0, code)
                }
                if (code != 0) {
                    if (code > 0) red++ else black++
                }
            }
            assertEquals("翻棋每方 25 子", 25, red)
            assertEquals("翻棋每方 25 子", 25, black)
            for (t in 1..12) {
                assertEquals(
                    "兵种 $t 全盘数量应为双方合计",
                    2 * JunqiRules.FULL_COUNTS[t],
                    b.count { abs(it) == t }
                )
            }
        }
        assertFalse(
            "不同随机种子应得到不同摆法",
            JunqiRules.flipInitialState(Random(1)).contentEquals(JunqiRules.flipInitialState(Random(2)))
        )
    }

    @Test
    fun setupValidationAndSwapRollback() {
        val b = JunqiRules.initialState(Random(42))
        assertNull(JunqiRules.setupConstraintError(b, 1))
        assertNull(JunqiRules.setupConstraintError(b, -1))

        // 军旗不在自己大本营：红方军旗放到红方底线非大本营点
        val badFlag = IntArray(JunqiRules.N)
        badFlag[JunqiRules.idx(11, 0)] = JunqiRules.FLAG
        assertTrue(
            "军旗不在己方大本营必须报错",
            JunqiRules.setupConstraintError(badFlag, 1)?.contains("军旗") == true
        )
        // 红方军旗放到黑方大本营也必须报错
        val enemyHqFlag = IntArray(JunqiRules.N)
        enemyHqFlag[JunqiRules.idx(0, 1)] = JunqiRules.FLAG
        assertNotNull("军旗不能摆在对方半场", JunqiRules.setupConstraintError(enemyHqFlag, 1))

        // 军旗与其他棋子交换 -> 非法并回滚
        val flagIdx = b.indexOfFirst { it == JunqiRules.FLAG }
        val nonHq = b.indices.first {
            JunqiRules.side(b[it]) == 1 && !JunqiRules.isHQ(it) &&
                abs(b[it]) != JunqiRules.FLAG && abs(b[it]) != JunqiRules.MINE && abs(b[it]) != JunqiRules.BOMB
        }
        val copy0 = b.copyOf()
        assertTrue(JunqiRules.swapSetup(b, 1, flagIdx, nonHq) != null)
        assertTrue("非法交换必须回滚", b.contentEquals(copy0))

        // 地雷换到最前排 -> 非法并回滚
        val mineIdx = b.indices.first { JunqiRules.side(b[it]) == 1 && abs(b[it]) == JunqiRules.MINE }
        val redFront = b.indices.first {
            JunqiRules.side(b[it]) == 1 && it / JunqiRules.COLS == 6 &&
                abs(b[it]) != JunqiRules.FLAG && abs(b[it]) != JunqiRules.MINE && abs(b[it]) != JunqiRules.BOMB
        }
        val copy1 = b.copyOf()
        assertTrue(JunqiRules.swapSetup(b, 1, mineIdx, redFront) != null)
        assertTrue(b.contentEquals(copy1))

        // 炸弹换到最前排 -> 非法并回滚
        val bombIdx = b.indices.first { JunqiRules.side(b[it]) == 1 && abs(b[it]) == JunqiRules.BOMB }
        val copy2 = b.copyOf()
        assertTrue(JunqiRules.swapSetup(b, 1, bombIdx, redFront) != null)
        assertTrue(b.contentEquals(copy2))

        // 合法交换：后方两枚普通作战棋子互换
        val normal = b.indices.filter {
            JunqiRules.side(b[it]) == 1 && it / JunqiRules.COLS >= 7 &&
                abs(b[it]) != JunqiRules.FLAG && abs(b[it]) != JunqiRules.MINE && abs(b[it]) != JunqiRules.BOMB
        }
        assertTrue(normal.size >= 2)
        val p = normal[0]; val q = normal[1]
        val beforeP = b[p]; val beforeQ = b[q]
        assertNull(JunqiRules.swapSetup(b, 1, p, q))
        assertEquals(beforeQ, b[p])
        assertEquals(beforeP, b[q])
        assertNull(JunqiRules.setupConstraintError(b, 1))
    }

    @Test
    fun centerRailConnectsHallwaysAndOnlyAtCenter() {
        assertTrue(JunqiRules.isRailEdge(5, 2, 6, 2))
        assertFalse(JunqiRules.isRailEdge(4, 2, 5, 2))
        assertFalse(JunqiRules.isRailEdge(5, 1, 6, 1))
        assertFalse(JunqiRules.isRailEdge(5, 3, 6, 3))
        assertTrue(JunqiRules.roadNeighbors(5, 2).contains(JunqiRules.idx(6, 2)))
        assertFalse(JunqiRules.roadNeighbors(5, 1).contains(JunqiRules.idx(6, 1)))

        // 工兵可经正中铁路跨过中线并拐弯进入下半场横向铁路
        val eng = IntArray(JunqiRules.N)
        eng[JunqiRules.idx(5, 2)] = JunqiRules.ENGINEER
        val em = JunqiRules.legalMoves(eng, 1)
        assertTrue(em.any { it.to == JunqiRules.idx(6, 2) })
        assertTrue("工兵应能沿正中铁路拐入第 6 行横向铁路", em.any { it.to == JunqiRules.idx(6, 4) })

        // 非工兵沿正中铁路直行只能走到 (6,2)，不能继续沿第 3 列下行，也不能拐弯
        val cmd = IntArray(JunqiRules.N)
        cmd[JunqiRules.idx(5, 2)] = JunqiRules.COMMANDER
        val cm = JunqiRules.legalMoves(cmd, 1)
        assertTrue(cm.any { it.to == JunqiRules.idx(6, 2) })
        assertFalse("正中列只有跨中线这一格铁路，不能继续直行", cm.any { it.to == JunqiRules.idx(7, 2) })
        assertFalse("非工兵不能沿铁路拐弯", cm.any { it.to == JunqiRules.idx(6, 4) })
    }

    @Test
    fun flipModeOnlyMovesShownPiecesAndProtectsHiddenCampsAndFlag() {
        val a = JunqiRules.idx(10, 1)
        val hidden = JunqiRules.idx(10, 2)
        val b = IntArray(JunqiRules.N)
        b[a] = JunqiRules.ENGINEER
        b[hidden] = -JunqiRules.PLATOON
        val shown = BooleanArray(JunqiRules.N)
        shown[a] = true
        // 背面的暗子不能移动
        val hiddenOwn = JunqiRules.idx(9, 0)
        b[hiddenOwn] = JunqiRules.PLATOON
        assertTrue("未翻开的己方暗子不可移动", JunqiRules.legalMoves(b, 1, shown, true).none { it.from == hiddenOwn })
        // 背面的暗子不能被攻击
        assertFalse(
            "翻棋暗子不能被攻击",
            JunqiRules.legalMoves(b, 1, shown, true).any { it.from == a && it.to == hidden }
        )
        // 翻开后可以攻击
        shown[hidden] = true
        assertTrue(
            "翻开的敌子可以攻击",
            JunqiRules.legalMoves(b, 1, shown, true).any { it.from == a && it.to == hidden }
        )
        // 翻开自己的暗子后可以移动
        shown[hiddenOwn] = true
        assertTrue(
            "翻开的己方明子可以移动",
            JunqiRules.legalMoves(b, 1, shown, true).any { it.from == hiddenOwn }
        )

        // 行营安全同样适用于翻棋
        val camp = JunqiRules.idx(9, 1)
        val bCamp = IntArray(JunqiRules.N)
        bCamp[JunqiRules.idx(10, 1)] = JunqiRules.COMMANDER
        bCamp[camp] = -JunqiRules.PLATOON
        val shownCamp = BooleanArray(JunqiRules.N)
        shownCamp[JunqiRules.idx(10, 1)] = true
        shownCamp[camp] = true
        assertFalse(
            "翻棋中行营内棋子也不可被攻击",
            JunqiRules.legalMoves(bCamp, 1, shownCamp, true).any { it.to == camp }
        )

        // 翻棋大本营是普通点：在己方大本营的明子可以走出；明棋/暗棋则不能
        val hq = JunqiRules.idx(11, 1)
        val bHq = IntArray(JunqiRules.N)
        bHq[hq] = JunqiRules.PLATOON
        val shownHq = BooleanArray(JunqiRules.N)
        shownHq[hq] = true
        assertTrue(
            "翻棋大本营棋子可以走出",
            JunqiRules.legalMoves(bHq, 1, shownHq, true).any { it.from == hq && it.to == JunqiRules.idx(10, 1) }
        )
        assertTrue(
            "明棋/暗棋大本营棋子不可移动",
            JunqiRules.legalMoves(bHq, 1).none { it.from == hq }
        )
    }

    @Test
    fun flipFlagIsProtectedUntilAllEnemyMinesAreCleared() {
        val from = JunqiRules.idx(10, 1)
        val flag = JunqiRules.idx(10, 2)
        val mine = JunqiRules.idx(0, 0)
        fun make(withMine: Boolean, flagShown: Boolean): Pair<IntArray, BooleanArray> {
            val b = IntArray(JunqiRules.N)
            b[from] = JunqiRules.PLATOON
            b[flag] = -JunqiRules.FLAG
            if (withMine) b[mine] = -JunqiRules.MINE
            val sh = BooleanArray(JunqiRules.N)
            sh[from] = true
            sh[flag] = flagShown
            if (withMine) sh[mine] = false // 地雷仍背面暗置也必须生效
            return b to sh
        }
        // 对方有地雷（哪怕暗置）：不能扛旗
        val (b1, sh1) = make(withMine = true, flagShown = true)
        assertFalse(
            "对方地雷未清完时不能攻击军旗",
            JunqiRules.legalMoves(b1, 1, sh1, true).any { it.to == flag }
        )
        val before = b1.copyOf()
        val bad = JunqiRules.applyMove(b1, JunqiRules.Move(from, flag), minesMustBeCleared = true)
        assertTrue(bad.illegal)
        assertTrue("非法扛旗不得改变棋盘", b1.contentEquals(before))

        // 未翻开的军旗不能被攻击，即使地雷已清完
        val (b2, sh2) = make(withMine = false, flagShown = false)
        assertFalse(
            "翻棋必须先翻开军旗才能扛旗",
            JunqiRules.legalMoves(b2, 1, sh2, true).any { it.to == flag }
        )

        // 地雷清完且军旗已翻开：任意明子可扛旗获胜
        val (b3, sh3) = make(withMine = false, flagShown = true)
        assertTrue(
            "地雷清完后可以扛旗",
            JunqiRules.legalMoves(b3, 1, sh3, true).any { it.to == flag }
        )
        val ok = JunqiRules.applyMove(b3, JunqiRules.Move(from, flag), minesMustBeCleared = true)
        assertTrue(ok.capturedFlag)
    }

    @Test
    fun flipModeOnlyFlagAndMineLeftHasNoMoveButStillCanFlipHidden() {
        val b = IntArray(JunqiRules.N)
        b[JunqiRules.idx(11, 1)] = JunqiRules.FLAG
        b[JunqiRules.idx(11, 3)] = JunqiRules.MINE
        val shown = BooleanArray(JunqiRules.N) { b[it] != 0 }
        assertTrue(JunqiRules.legalMoves(b, 1, shown, true).isEmpty())
        assertFalse(JunqiRules.hasHiddenPiece(b, shown))
        // 还有一枚暗子时，即使没有明子可走也仍然可以翻棋
        b[JunqiRules.idx(0, 0)] = -JunqiRules.PLATOON
        shown[JunqiRules.idx(0, 0)] = false
        assertTrue(JunqiRules.hasHiddenPiece(b, shown))
    }

    @Test
    fun railCannotJumpOverPiecesAndMineFlagStayStill() {
        // 司令在第 1 行横向铁路上：己方棋子挡路后不能再越过
        val b = IntArray(JunqiRules.N)
        b[JunqiRules.idx(1, 4)] = JunqiRules.COMMANDER
        b[JunqiRules.idx(1, 2)] = JunqiRules.PLATOON
        val moves = JunqiRules.legalMoves(b, 1)
        assertTrue(moves.any { it.from == JunqiRules.idx(1, 4) && it.to == JunqiRules.idx(1, 3) })
        assertFalse(moves.any { it.from == JunqiRules.idx(1, 4) && it.to == JunqiRules.idx(1, 1) })
        assertFalse(moves.any { it.from == JunqiRules.idx(1, 4) && it.to == JunqiRules.idx(1, 0) })

        // 敌方挡路时只能吃掉第一个，不能越过
        val b2 = IntArray(JunqiRules.N)
        b2[JunqiRules.idx(1, 4)] = JunqiRules.COMMANDER
        b2[JunqiRules.idx(1, 2)] = -JunqiRules.PLATOON
        val m2 = JunqiRules.legalMoves(b2, 1)
        assertTrue(m2.any { it.to == JunqiRules.idx(1, 2) })
        assertFalse(m2.any { it.to == JunqiRules.idx(1, 1) })
        assertFalse(m2.any { it.to == JunqiRules.idx(1, 0) })

        // 军旗与地雷在任何模式下都不能移动（即使翻棋里大本营是普通点）
        val b3 = IntArray(JunqiRules.N)
        b3[JunqiRules.idx(11, 1)] = JunqiRules.FLAG
        b3[JunqiRules.idx(11, 3)] = JunqiRules.MINE
        val sh3 = BooleanArray(JunqiRules.N) { b3[it] != 0 }
        assertTrue(JunqiRules.legalMoves(b3, 1).none { it.from == JunqiRules.idx(11, 1) || it.from == JunqiRules.idx(11, 3) })
        assertTrue(
            JunqiRules.legalMoves(b3, 1, sh3, flipMode = true)
                .none { it.from == JunqiRules.idx(11, 1) || it.from == JunqiRules.idx(11, 3) }
        )
    }

    @Test
    fun hiddenAiDoesNotPeekAtUnrevealedEnemyPieces() {
        val from = JunqiRules.idx(6, 0)
        val target = JunqiRules.idx(6, 1)
        fun bestWithHiddenEnemy(targetType: Int): JunqiRules.Move? {
            val b = IntArray(JunqiRules.N)
            b[from] = -JunqiRules.COMMANDER
            b[target] = targetType
            val known = BooleanArray(JunqiRules.N) // AI 尚未探明任何红子
            return JunqiHiddenAi.bestMove(b, -1, known, 300L)
        }
        val asFlag = bestWithHiddenEnemy(JunqiRules.FLAG)
        val asPlatoon = bestWithHiddenEnemy(JunqiRules.PLATOON)
        assertNotNull(asFlag)
        assertEquals("AI 对未探明敌子应一视同仁，不能偷看真实身份", asFlag, asPlatoon)

        // 已探明的军旗（亮旗或碰子亮明）应立即成为可执行目标
        val b2 = IntArray(JunqiRules.N)
        b2[JunqiRules.idx(10, 1)] = -JunqiRules.ENGINEER
        b2[JunqiRules.idx(11, 1)] = JunqiRules.FLAG
        val known2 = BooleanArray(JunqiRules.N)
        known2[JunqiRules.idx(11, 1)] = true
        val mv = JunqiHiddenAi.bestMove(b2, -1, known2, 300L)
        assertNotNull(mv)
        assertEquals(JunqiRules.idx(11, 1), mv!!.to)
    }

    @Test
    fun hiddenAndFlipAiFullBoardReturnLegalActionsWithinBudget() {
        val hiddenBoard = JunqiRules.initialState(Random(9))
        val known = BooleanArray(JunqiRules.N)
        val t0 = System.nanoTime()
        val mv = JunqiHiddenAi.bestMove(hiddenBoard, -1, known, 500L)
        val ms0 = (System.nanoTime() - t0) / 1_000_000L
        assertNotNull("满盘暗棋必须给出着法", mv)
        assertTrue("AI 着法必须合法", mv in JunqiRules.legalMoves(hiddenBoard, -1))
        assertTrue("暗棋思考不应超时太久，实际 ${ms0}ms", ms0 < 3000L)

        val flipBoard = JunqiRules.flipInitialState(Random(3))
        val shown = BooleanArray(JunqiRules.N)
        val t1 = System.nanoTime()
        val act = JunqiFlipAi.bestAction(flipBoard, shown, -1, Random(1))
        val ms1 = (System.nanoTime() - t1) / 1_000_000L
        assertNotNull("满盘翻棋必须给出动作", act)
        val a = act!!
        if (a is JunqiFlipAi.FlipAction.Move) {
            assertTrue(a.move in JunqiRules.legalMoves(flipBoard, -1, shown, flipMode = true))
        } else {
            val pos = (a as JunqiFlipAi.FlipAction.Flip).pos
            assertTrue("翻棋只能翻未翻开的棋子", flipBoard[pos] != 0 && !shown[pos])
        }
        assertTrue("翻棋思考不应超时太久，实际 ${ms1}ms", ms1 < 3000L)
    }

    @Test
    fun flipAiOnlyUsesShownPiecesAndCapturesWhenClearlyBetter() {
        // 没有任何己方明子时只能翻棋
        val b0 = IntArray(JunqiRules.N)
        b0[JunqiRules.idx(6, 0)] = -JunqiRules.PLATOON
        b0[JunqiRules.idx(6, 1)] = JunqiRules.PLATOON
        val act0 = JunqiFlipAi.bestAction(b0, BooleanArray(JunqiRules.N), -1, Random(1))
        assertTrue("没有明子可动时必须翻暗子", act0 is JunqiFlipAi.FlipAction.Flip)

        // 明子大吃小且收益明显时应选择吃子
        val b1 = IntArray(JunqiRules.N)
        b1[JunqiRules.idx(6, 0)] = JunqiRules.COMMANDER
        b1[JunqiRules.idx(6, 1)] = -JunqiRules.PLATOON
        b1[JunqiRules.idx(3, 3)] = -JunqiRules.ENGINEER
        val sh1 = BooleanArray(JunqiRules.N)
        sh1[JunqiRules.idx(6, 0)] = true
        sh1[JunqiRules.idx(6, 1)] = true
        val act1 = JunqiFlipAi.bestAction(b1, sh1, 1, Random(1))
        assertTrue(act1 is JunqiFlipAi.FlipAction.Move)
        assertEquals(JunqiRules.idx(6, 1), (act1 as JunqiFlipAi.FlipAction.Move).move.to)

        // 暗子真实身份变化不应影响翻棋 AI 的决策（只使用已翻开信息）
        fun actWithHiddenEnemy(type: Int): JunqiFlipAi.FlipAction? {
            val b = IntArray(JunqiRules.N)
            b[JunqiRules.idx(8, 0)] = JunqiRules.COMMANDER
            b[JunqiRules.idx(8, 1)] = -type // 背面暗置，位置与数量相同，仅身份不同
            val sh = BooleanArray(JunqiRules.N)
            sh[JunqiRules.idx(8, 0)] = true
            return JunqiFlipAi.bestAction(b, sh, 1, Random(7))
        }
        val a1 = actWithHiddenEnemy(JunqiRules.PLATOON)
        val a2 = actWithHiddenEnemy(JunqiRules.COMMANDER)
        assertNotNull(a1)
        assertEquals("翻棋 AI 不应读取暗子真实身份", a1, a2)
    }
}