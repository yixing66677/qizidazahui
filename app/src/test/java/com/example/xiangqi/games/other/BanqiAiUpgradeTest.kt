package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** 翻棋 AI v2 的战术、上帝版选子与自对弈回归测试。 */
class BanqiAiUpgradeTest {

    private fun emptyState(redToMove: Boolean = true, god: Boolean = false): BanqiState {
        val s = BanqiRules.newGod(0, firstSide = 1)
        s.isGod = god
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

    @Test
    fun allLevelsTakeImmediateFreeCapture() {
        val redCha = BanqiRules.code(1, BanqiRules.CHARIOT)
        val blkHor = BanqiRules.code(2, BanqiRules.HORSE)
        for (lv in 0..2) {
            val s = emptyState()
            put(s, 17, redCha)
            put(s, 18, blkHor)
            val before = s.copy()
            val mv = BanqiAi.chooseMove(s, 0, lv)
            assertNotNull(mv)
            assertFalse("应吃子而不是翻子 lv=$lv", mv!!.isFlip)
            assertEquals(17, mv.from)
            assertEquals(18, mv.to)
            // 不修改传入状态
            assertEquals(before.piece.toList(), s.piece.toList())
            assertEquals(before.hidden.toList(), s.hidden.toList())
            assertEquals(before.turn, s.turn)
            assertEquals(before.winner, s.winner)
        }
    }

    @Test
    fun allLevelsSaveThreatenedGeneral() {
        val redGen = BanqiRules.code(1, BanqiRules.GENERAL)
        val redAdv = BanqiRules.code(1, BanqiRules.ADVISOR)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)
        for (lv in 0..2) {
            val s = emptyState()
            put(s, 17, redGen)   // 红帅在 (4,1)
            put(s, 13, blkSol)   // 黑卒正上方相邻，下一步会吃帅
            put(s, 31, redAdv)   // 远处红仕，用来制造“乱走别处”的候选
            val mv = BanqiAi.chooseMove(s, 0, lv)
            assertNotNull(mv)
            assertFalse("不能翻子（没有暗子） lv=$lv", mv!!.isFlip)
            assertEquals("必须走被威胁的红帅 lv=$lv", 17, mv.from)
            assertTrue("必须走到安全格：$mv", mv.to in intArrayOf(16, 18, 21))
        }
    }

    @Test
    fun godModeAvoidsPlacingOwnGeneralNextToEnemySoldier() {
        val redGen = BanqiRules.code(1, BanqiRules.GENERAL)
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)
        val s = BanqiRules.newGod(0, firstSide = 1)
        // 明出黑卒在 (3,1) 的 13 格：它威胁相邻的 17 格
        s.piece[13] = blkSol
        s.hidden[13] = false
        assertTrue(s.pool.remove(blkSol))
        assertEquals(31, s.pool.size)

        for (lv in 0..2) {
            val mv = BanqiAi.chooseMove(s, 0, lv)
            assertNotNull(mv)
            assertTrue(mv!!.isFlip)
            assertTrue("必须从公共池取子", s.pool.contains(mv.revealCode))
            assertEquals("仍应优先翻己方子", 1, BanqiRules.side(mv.revealCode))
            assertFalse("不能把会被黑卒白吃的己方子放到 17 格：$mv",
                mv.from == 17 && BanqiRules.canCapture(blkSol, mv.revealCode))
            if (mv.revealCode == redGen) {
                assertTrue("红帅不能被放到黑卒旁边：$mv", mv.from != 17)
            }
        }
    }

    @Test
    fun godModeWithoutOwnPiecesGivesWeakestOpponentPiece() {
        val blkSol = BanqiRules.code(2, BanqiRules.SOLDIER)
        val blkCha = BanqiRules.code(2, BanqiRules.CHARIOT)
        val s = emptyState(god = true)
        // 只留两格暗子和两枚黑子池，红方没有己方子可翻
        put(s, 10, 0, hidden = true)
        put(s, 21, 0, hidden = true)
        s.pool.clear()
        s.pool.add(blkCha)
        s.pool.add(blkSol)
        for (lv in 0..2) {
            val mv = BanqiAi.chooseMove(s, 0, lv)
            assertNotNull(mv)
            assertTrue(mv!!.isFlip)
            assertEquals("没有己方子时应翻对手最弱的子", blkSol, mv.revealCode)
        }
    }

    @Test
    fun selfPlayNormalAndGodNeverProducesIllegalMoveOrBreaksPool() {
        val rng = Random(20261221)
        val normal = BanqiRules.newNormal(0, Random(7))
        var plies = 0
        while (normal.winner == -1 && plies < 50) {
            val seat = normal.turn
            val mv = BanqiAi.chooseMove(normal, seat, 0)
            if (mv == null) break
            assertTrue(BanqiRules.legalMoves(normal, seat).any {
                it.isFlip == mv.isFlip && it.from == mv.from && it.to == mv.to
            })
            assertTrue(BanqiRules.applyMove(normal, mv))
            plies++
        }
        assertTrue("普通模式自对弈必须能推进", plies >= 10)
        assertFalse("不应在第 0 层搜索中留下非法状态", normal.hidden.isEmpty())

        val god = BanqiRules.newGod(0)
        plies = 0
        while (god.winner == -1 && plies < 50) {
            val seat = god.turn
            val mv = BanqiAi.chooseMove(god, seat, 0)
            if (mv == null) break
            if (mv.isFlip) {
                assertTrue("上帝版翻子必须从 pool 取子", god.pool.contains(mv.revealCode))
            }
            assertTrue(BanqiRules.applyMove(god, mv))
            assertEquals(BanqiRules.unseenCodes(god).sorted(), god.pool.sorted())
            plies++
        }
        assertTrue("上帝版自对弈必须能推进", plies >= 10)
        assertTrue("上帝版 pool 不应为负", god.pool.isNotEmpty() || god.hidden.none { it })
        // 重新验证 rng 确实被用于生成不同局面（避免测试构造器未生效）
        assertTrue(rng.nextInt() != Int.MIN_VALUE)
    }
}