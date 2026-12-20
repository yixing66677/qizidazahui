package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 翻棋规则、上帝版剩余池与 AI 合法性单测。 */
class BanqiRulesTest {

    private fun emptyState(redToMove: Boolean = true): BanqiState {
        val s = BanqiRules.newGod(0)
        s.isGod = false
        s.hidden.fill(false)
        s.piece.fill(0)
        s.pool.clear()
        s.sideOf[0] = 1
        s.sideOf[1] = 2
        s.turn = if (redToMove) 0 else 1
        s.quietPlies = 0
        s.winner = -1
        return s
    }

    private fun put(s: BanqiState, cell: Int, code: Int, hidden: Boolean = false) {
        s.piece[cell] = code
        s.hidden[cell] = hidden
    }

    private fun hasMove(moves: List<BanqiMove>, from: Int, to: Int): Boolean =
        moves.any { !it.isFlip && it.from == from && it.to == to }

    @Test
    fun normalDealHas32HiddenBalancedPieces() {
        val s = BanqiRules.newNormal(0, Random(7))
        assertEquals(32, s.hidden.count { it })
        assertEquals(32, s.piece.count { it > 0 })
        assertEquals(16, s.piece.count { BanqiRules.side(it) == 1 })
        assertEquals(16, s.piece.count { BanqiRules.side(it) == 2 })
        assertTrue(s.sideOf.all { it == 0 })
        assertEquals(32, BanqiRules.unseenCodes(s).size)
        val moves = BanqiRules.legalMoves(s, 0)
        assertEquals(32, moves.size)
        assertTrue(moves.all { it.isFlip })
    }

    @Test
    fun firstFlipDecidesSidesAndTurn() {
        val s = BanqiRules.newNormal(0, Random(11))
        val code = s.piece[5]
        assertTrue(BanqiRules.applyMove(s, BanqiMove(5, isFlip = true)))
        assertFalse(s.hidden[5])
        assertEquals(code, s.piece[5])
        val sd = BanqiRules.side(code)
        assertEquals(sd, s.sideOf[0])
        assertEquals(3 - sd, s.sideOf[1])
        assertEquals(1, s.turn)
        assertEquals(31, BanqiRules.unseenCodes(s).size)
    }

    @Test
    fun rankRulesMatchStandardBanqi() {
        val redGen = BanqiRules.code(1, BanqiRules.GENERAL)
        val redAdv = BanqiRules.code(1, BanqiRules.ADVISOR)
        val redEle = BanqiRules.code(1, BanqiRules.ELEPHANT)
        val redCha = BanqiRules.code(1, BanqiRules.CHARIOT)
        val redHor = BanqiRules.code(1, BanqiRules.HORSE)
        val redCan = BanqiRules.code(1, BanqiRules.CANNON)
        val redSol = BanqiRules.code(1, BanqiRules.SOLDIER)
        val blkGen = BanqiRules.code(2, BanqiRules.GENERAL)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)

        assertTrue(BanqiRules.canCapture(redGen, blkGen))     // 同级可互吃
        assertFalse(BanqiRules.canCapture(redGen, blkSol))    // 帅/将不能吃兵/卒
        assertTrue(BanqiRules.canCapture(redSol, blkGen))     // 兵/卒可吃帅/将
        assertTrue(BanqiRules.canCapture(redSol, blkSol))     // 兵/卒可吃兵/卒
        assertFalse(BanqiRules.canCapture(redSol, redCan))    // 兵不能吃炮
        assertFalse(BanqiRules.canCapture(redSol, BanqiRules.code(2, BanqiRules.HORSE)))
        assertTrue(BanqiRules.canCapture(redAdv, BanqiRules.code(2, BanqiRules.CANNON)))
        assertFalse(BanqiRules.canCapture(redAdv, redGen))
        assertTrue(BanqiRules.canCapture(redEle, BanqiRules.code(2, BanqiRules.ELEPHANT)))
        assertFalse(BanqiRules.canCapture(redCha, BanqiRules.code(2, BanqiRules.ADVISOR))) // 仕/士大于车
        assertTrue(BanqiRules.canCapture(redAdv, BanqiRules.code(2, BanqiRules.CHARIOT)))
        assertFalse(BanqiRules.canCapture(redHor, redCha))
        assertTrue(BanqiRules.canCapture(redHor, BanqiRules.code(2, BanqiRules.CANNON)))
        assertFalse(BanqiRules.canCapture(redCan, blkSol))    // 炮不能相邻直接吃
        assertFalse(BanqiRules.canCapture(redCha, redSol))    // 不能吃己方
    }

    @Test
    fun normalPiecesMoveOneOrthogonalStepOnly() {
        val s = emptyState()
        val redCha = BanqiRules.code(1, BanqiRules.CHARIOT)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)
        val center = 4 * 4 + 1
        put(s, center, redCha)
        put(s, center - 4, blkSol) // 正上方相邻黑卒
        put(s, center + 1, 0, hidden = true) // 正右方暗子挡路
        val moves = BanqiRules.legalMoves(s, 0).filter { !it.isFlip }
        assertTrue(hasMove(moves, center, center - 4)) // 吃相邻黑卒
        assertFalse(hasMove(moves, center, center + 1)) // 暗子不可吃、阻挡
        assertTrue(hasMove(moves, center, center + 4))
        assertTrue(hasMove(moves, center, center - 1))
        assertEquals(3, moves.count { it.from == center })
        // 不能斜走、不能走远
        assertFalse(hasMove(moves, center, center - 5))
        assertFalse(hasMove(moves, center, center + 8))
    }

    @Test
    fun cannonCapturesOnlyByJumpingExactlyOneScreen() {
        val s = emptyState()
        val redCan = BanqiRules.code(1, BanqiRules.CANNON)
        val blkGen = BanqiRules.code(2, BanqiRules.GENERAL)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)
        val redSol = BanqiRules.code(1, BanqiRules.SOLDIER)
        put(s, 0, redCan)          // r0c0 红炮
        put(s, 1, redSol, hidden = true) // 暗子炮架
        put(s, 3, blkGen)          // 隔暗子炮架吃第 3 列黑将
        val moves = BanqiRules.legalMoves(s, 0).filter { !it.isFlip }
        assertTrue(hasMove(moves, 0, 3))   // 隔一子跳吃，无视等级

        // 相邻敌人不能直接吃
        val s2 = emptyState()
        put(s2, 0, redCan)
        put(s2, 1, blkSol)
        val m2 = BanqiRules.legalMoves(s2, 0).filter { !it.isFlip }
        assertFalse(hasMove(m2, 0, 1))
        assertTrue(m2.none { it.from == 0 && it.to == 1 })

        // 炮架后第一枚是暗子：不能吃，也不能越过它继续打后面的子
        val s3 = emptyState()
        put(s3, 0, redCan)
        put(s3, 1, redSol)
        put(s3, 2, blkSol, hidden = true)
        put(s3, 3, blkGen)
        val m3 = BanqiRules.legalMoves(s3, 0).filter { !it.isFlip }
        assertFalse(hasMove(m3, 0, 2))
        assertFalse(hasMove(m3, 0, 3))

        // 炮架后直接是空格再后面是敌人：可以吃
        val s4 = emptyState()
        put(s4, 0, redCan)
        put(s4, 1, redSol)
        put(s4, 3, blkGen)
        val m4 = BanqiRules.legalMoves(s4, 0).filter { !it.isFlip }
        assertTrue(hasMove(m4, 0, 3))
    }

    @Test
    fun godModeRevealsFromSharedPoolAndRemovesPiece() {
        val s = BanqiRules.newGod(0)
        assertEquals(32, s.hidden.count { it })
        assertEquals(32, s.pool.size)
        assertEquals(16, s.pool.count { BanqiRules.side(it) == 1 })
        val redGen = BanqiRules.code(1, BanqiRules.GENERAL)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)

        assertFalse(BanqiRules.applyMove(s, BanqiMove(5, isFlip = true, revealCode = 0)))
        assertTrue(BanqiRules.applyMove(s, BanqiMove(5, isFlip = true, revealCode = redGen)))
        assertFalse(s.hidden[5])
        assertEquals(redGen, s.piece[5])
        assertEquals(31, s.pool.size)
        assertFalse(s.pool.contains(redGen))
        assertEquals(1, s.sideOf[0])
        assertEquals(2, s.sideOf[1])
        assertEquals(1, s.turn)
        assertEquals(31, BanqiRules.unseenCodes(s).size)

        // 用过的棋子不能再选
        val before = s.copy()
        assertFalse(BanqiRules.applyMove(s, BanqiMove(6, isFlip = true, revealCode = redGen)))
        assertTrue(s.hidden[6])
        assertEquals(31, s.pool.size)
        assertEquals(before.piece[6], s.piece[6])

        // 对手翻子也从同一个池取走
        assertTrue(BanqiRules.applyMove(s, BanqiMove(6, isFlip = true, revealCode = blkSol)))
        assertEquals(blkSol, s.piece[6])
        assertEquals(30, s.pool.size)
        assertEquals(4, s.pool.count { it == blkSol }) // 黑卒原有 5 枚，用掉 1 枚后剩 4 枚
        assertEquals(2, s.sideOf[1])
        assertEquals(0, s.turn)
        assertEquals(BanqiRules.unseenCodes(s).sorted(), s.pool.sorted())
    }

    @Test
    fun captureRecordsOnSidesAndWinsWhenOpponentWipedOut() {
        val s = emptyState()
        val redCha = BanqiRules.code(1, BanqiRules.CHARIOT)
        val blkHor = BanqiRules.code(2, BanqiRules.HORSE)
        put(s, 0, redCha)
        put(s, 1, blkHor)
        assertTrue(BanqiRules.applyMove(s, BanqiMove(0, 1)))
        assertEquals(0, s.piece[0])
        assertEquals(redCha, s.piece[1])
        assertEquals(listOf(blkHor), s.capturedBlack)
        assertTrue(s.capturedRed.isEmpty())
        assertEquals(0, s.quietPlies)
        assertEquals(0, s.winner) // 黑方无子可动/被吃光，红胜
    }

    @Test
    fun quietPliesDrawAt120() {
        val s = emptyState()
        put(s, 0, BanqiRules.code(1, BanqiRules.SOLDIER))
        put(s, 31, BanqiRules.code(2, BanqiRules.SOLDIER))
        s.quietPlies = 118
        assertTrue(BanqiRules.applyMove(s, BanqiMove(0, 4)))
        assertEquals(119, s.quietPlies)
        assertEquals(1, s.turn)
        assertEquals(-1, s.winner)
        assertTrue(BanqiRules.applyMove(s, BanqiMove(31, 27)))
        assertEquals(120, s.quietPlies)
        assertEquals(2, s.winner)
    }

    @Test
    fun copySnapshotRestoresGodPoolAndBoard() {
        val s = BanqiRules.newGod(0)
        val redCha = BanqiRules.code(1, BanqiRules.CHARIOT)
        assertTrue(BanqiRules.applyMove(s, BanqiMove(10, isFlip = true, revealCode = redCha)))
        val snap = s.copy()
        assertTrue(BanqiRules.applyMove(s, BanqiMove(11, isFlip = true, revealCode = BanqiRules.code(2, BanqiRules.SOLDIER))))
        assertTrue(s.pool.size == 30)
        assertEquals(31, snap.pool.size)
        assertTrue(snap.hidden[11])
        assertEquals(1, snap.turn)
        assertEquals(2, snap.sideOf[1]) // 首翻红子后对手自动执黑
        assertEquals(redCha, snap.piece[10])
    }

    @Test
    fun aiReturnsLegalMovesInNormalModeWithoutPeekingAtHiddenLayout() {
        val s = BanqiRules.newNormal(0, Random(2026))
        assertTrue(BanqiRules.applyMove(s, BanqiMove(9, isFlip = true)))
        // 把暗格里的真实棋子重新打乱成另一个同样公开信息的局面
        val s2 = s.copy()
        val hiddenCells = (0 until BanqiRules.CELLS).filter { s2.hidden[it] }
        val hiddenCodes = hiddenCells.map { s2.piece[it] }
        hiddenCodes.shuffled(Random(99)).forEachIndexed { i, code -> s2.piece[hiddenCells[i]] = code }

        for (lv in 0..2) {
            val mv = BanqiAi.chooseMove(s, 1, lv)
            assertNotNull(mv)
            assertTrue(BanqiRules.legalMoves(s, 1).any { it.isFlip == mv!!.isFlip && it.from == mv.from && it.to == mv.to })
            val mv2 = BanqiAi.chooseMove(s2, 1, lv)
            assertEquals(mv, mv2)
        }
        val mv = BanqiAi.chooseMove(s, 1, 1)!!
        val after = s.copy()
        assertTrue(BanqiRules.applyMove(after, mv))
        assertEquals(0, after.turn)
    }

    @Test
    fun aiGodModeFlipTakesPieceFromPool() {
        // 电脑先手（座位 1）：上帝版首翻自选，从池中移走
        val s = BanqiRules.newGod(1)
        val first = BanqiAi.chooseMove(s, 1, 1)
        assertNotNull(first)
        assertTrue(first!!.isFlip)
        assertTrue(s.pool.contains(first.revealCode))
        assertTrue(BanqiRules.applyMove(s, first))
        assertEquals(31, s.pool.size)
        assertEquals(1, s.sideOf[1])
        assertEquals(2, s.sideOf[0])
        assertEquals(0, s.turn)

        // 人类（黑方）翻黑将，AI（红方）接着行动
        val human = BanqiMove(0, isFlip = true, revealCode = BanqiRules.code(2, BanqiRules.GENERAL))
        assertTrue(BanqiRules.applyMove(s, human))
        assertEquals(30, s.pool.size)
        assertEquals(1, s.turn)
        val aiMove = BanqiAi.chooseMove(s, 1, 2)
        assertNotNull(aiMove)
        val beforePool = s.pool.toList()
        if (aiMove!!.isFlip) {
            assertTrue(beforePool.contains(aiMove.revealCode))
            assertEquals(1, BanqiRules.side(aiMove.revealCode)) // 选己方剩余棋子
        }
        assertTrue(BanqiRules.applyMove(s, aiMove))
        assertEquals(if (aiMove.isFlip) 29 else 30, s.pool.size)
        assertEquals(BanqiRules.unseenCodes(s).sorted(), s.pool.sorted())
    }

    @Test
    fun aiMidgameStaysResponsive() {
        val s = BanqiRules.newNormal(0, Random(5))
        val rng = Random(42)
        repeat(18) {
            if (s.winner == -1) {
                val moves = BanqiRules.legalMoves(s, s.turn)
                if (moves.isNotEmpty()) BanqiRules.applyMove(s, moves[rng.nextInt(moves.size)])
            }
        }
        val t0 = System.nanoTime()
        val mv = BanqiAi.chooseMove(s, s.turn, 2)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertNotNull(mv)
        println("Banqi AI lv2 midgame: ${ms}ms, legal=${BanqiRules.legalMoves(s, s.turn).size}, hidden=${s.hidden.count { it }}")
        assertTrue("AI 计算过慢: ${ms}ms", ms < 5000)
    }

    @Test
    fun fixedRedOrBlackFirstPresetsSidesAndSurvivesFlip() {
        // 红先：先手座位执红，另一座位执黑，首翻不再改色
        val redFirst = BanqiRules.newNormal(0, Random(3), firstSide = 1)
        assertEquals(1, redFirst.sideOf[0])
        assertEquals(2, redFirst.sideOf[1])
        val blackTile = (0 until BanqiRules.CELLS).first { BanqiRules.side(redFirst.piece[it]) == 2 }
        val before = redFirst.copy()
        assertTrue(BanqiRules.applyMove(redFirst, BanqiMove(blackTile, isFlip = true)))
        assertEquals(1, redFirst.sideOf[0])
        assertEquals(2, redFirst.sideOf[1])
        assertEquals(1, redFirst.turn)
        assertEquals(2, before.sideOf[1])

        // 黑先：座位 1 先走并执黑（双人/电脑先手场景）
        val blackFirst = BanqiRules.newGod(1, firstSide = 2)
        assertEquals(2, blackFirst.sideOf[1])
        assertEquals(1, blackFirst.sideOf[0])
        assertEquals(1, blackFirst.turn)
        val mv = BanqiAi.chooseMove(blackFirst, 1, 1)
        assertNotNull(mv)
        assertTrue(BanqiRules.applyMove(blackFirst, mv!!))
        assertEquals(2, blackFirst.sideOf[1])
        assertEquals(0, blackFirst.turn)
        assertEquals(31, blackFirst.pool.size)

        // 固定执色且首翻无子可动时，仍按预设颜色正常切换回合
        val pvp = BanqiRules.newNormal(0, Random(9), firstSide = 2)
        assertTrue(BanqiRules.applyMove(pvp, BanqiMove(0, isFlip = true)))
        assertEquals(2, pvp.sideOf[0])
        assertEquals(1, pvp.sideOf[1])
        assertEquals(1, pvp.turn)
    }
}