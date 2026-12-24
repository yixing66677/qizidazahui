package com.example.xiangqi

import com.example.xiangqi.games.backgammon.BackgammonGame
import com.example.xiangqi.games.chess.ChessResult
import com.example.xiangqi.games.chess.ChessRule
import com.example.xiangqi.games.draughts.DraughtsGameManager
import com.example.xiangqi.games.draughts.DraughtsVariant
import com.example.xiangqi.games.go.GoGameManager
import com.example.xiangqi.games.popular.DDZBot
import com.example.xiangqi.games.popular.DDZMode
import com.example.xiangqi.games.popular.DDZRules
import com.example.xiangqi.games.popular.DDZType
import com.example.xiangqi.games.popular.DouDiZhuGame
import com.example.xiangqi.games.popular.MahjongGame
import com.example.xiangqi.games.gomoku.GomokuGameManager
import com.example.xiangqi.games.gomoku.GomokuRule
import com.example.xiangqi.games.other.AeroplaneRules
import com.example.xiangqi.games.other.JieqiRules
import com.example.xiangqi.games.other.JunqiRules
import com.example.xiangqi.games.shogi.ShogiGameManager
import com.example.xiangqi.games.shogi.ShogiMove
import com.example.xiangqi.games.shogi.ShogiResult
import com.example.xiangqi.games.shogi.ShogiRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 纯 JVM 规则回归测试：不涉及 Android 设备/测试包。 */
class RuleRegressionTest {

    @Test
    fun shogiSfenUsesPrefixPlusAndRoundTrips() {
        val sfen = "4k4/9/9/9/9/9/9/4+P4/4K4 b - 1"
        val s = ShogiRule.parseFen(sfen)
        assertEquals('P', s.board[7][4])
        assertTrue((7 to 4) in s.promoted)
        assertEquals(sfen, ShogiRule.toFen(s))
    }

    @Test
    fun shogiSfenHandTwoDigitRoundTrips() {
        val sfen = "4k4/9/9/9/9/9/9/9/4K4 b 2P 1"
        val s = ShogiRule.parseFen(sfen)
        assertEquals(2, s.hands(true)['P'])
        assertEquals(sfen, ShogiRule.toFen(s))
    }

    @Test
    fun shogiPawnDropMateIsIllegal() {
        // 后手王(0,0)，先手金(1,2)、先手王(2,1)，先手手里有兵。
        // 兵打 (1,0) 将直接成死局（打步诘），必须被判为非法。
        val s = ShogiRule.parseFen("k8/2G6/1K7/9/9/9/9/9/9 b P 1")
        val legal = ShogiRule.legalMoves(s, true)
        val suicidalDrop = legal.any { it.drop == ShogiRule.PAWN && it.toRow == 1 && it.toCol == 0 }
        assertFalse("打步诘不应出现在合法着法中", suicidalDrop)
        assertTrue("其他合法的兵打入应仍然存在", legal.any { it.drop == ShogiRule.PAWN })
    }

    @Test
    fun renjuFiveTakesPrecedenceOverOverline() {
        val b = Array(15) { CharArray(15) { GomokuRule.EMPTY } }
        // 横向放 4 子，(7,7) 落下后恰好成五
        for (c in 3..6) b[7][c] = GomokuRule.BLACK
        // 纵向放 5 子，(7,7) 落下后变成六连（长连）
        for (r in listOf(5, 6, 8, 9, 10)) b[r][7] = GomokuRule.BLACK
        b[7][7] = GomokuRule.BLACK
        assertNull("同时成五和长连时应按五连胜处理", GomokuRule.renjuForbiddenReason(b, 7, 7))
        assertTrue(GomokuRule.checkWin(b, 7, 7, GomokuRule.RULE_RENJU))
    }

    private fun frisianBoard(vararg stones: Triple<Int, Int, Int>, n: Int = 10): String {
        val b = Array(n) { IntArray(n) }
        for ((r, c, v) in stones) b[r][c] = v
        return b.joinToString("/") { row -> row.joinToString(",") }
    }

    @Test
    fun frisianThreeStepKingRestrictionBlocksFourthSimpleMove() {
        // side0 王在 (8,8)，side0 兵在 (6,0)；王已经连续走了 3 步非吃子移动。
        val b = frisianBoard(Triple(8, 8, 2), Triple(6, 0, 1))
        val g = DraughtsGameManager(DraughtsVariant.FRISIAN)
        assertTrue(g.loadState("$b|0|0,0|88,3,-1,0"))
        val moves = g.legalMoves()
        assertTrue("受限王不能再走简单步", moves.none { it.fr == 8 && it.fc == 8 })
        assertTrue("兵仍然可以正常走", moves.any { it.fr == 6 && it.fc == 0 })
    }

    @Test
    fun frisianRestrictedKingWithNoOtherMoveHasNoLegalMove() {
        // 兵在 (9,9) 被王挡住去路；王已连续走 3 步，不能再简单移动。
        val b = frisianBoard(Triple(8, 8, 2), Triple(9, 9, 1))
        val g = DraughtsGameManager(DraughtsVariant.FRISIAN)
        assertTrue(g.loadState("$b|0|0,0|88,3,-1,0"))
        assertTrue(g.legalMoves().isEmpty())
    }

    @Test
    fun russianManPromotesMidCaptureAndContinuesAsKing() {
        val b = frisianBoard(Triple(2, 0, 1), Triple(1, 1, 3), Triple(1, 3, 3), n = 8)
        val g = DraughtsGameManager(DraughtsVariant.RUSSIAN)
        assertTrue(g.loadState("$b|0|0,0|0,0"))
        val caps = g.legalMoves()
        assertTrue(caps.isNotEmpty())
        // 兵从 (2,0) 吃 (1,1) 到达底线 (0,2) 升王，再继续吃 (1,3) 并飞落到更远处，整步应保留 promotedMid。
        val multi = caps.firstOrNull {
            it.fr == 2 && it.fc == 0 && it.captures.size == 2 && it.captures[0] == (1 to 1) && it.captures[1] == (1 to 3) && it.promotedMid
        }
        assertTrue("俄罗斯跳棋兵到达底线后应升王继续连吃", multi != null)
    }

    @Test
    fun draughtsMultiCaptureKeepsOriginalOriginAndUpdatesBoard() {
        // 国际跳棋：黑兵(6,0) 连吃 (5,1) 和 (3,3)，最终落在 (2,4)
        val b = frisianBoard(Triple(6, 0, 1), Triple(5, 1, 3), Triple(3, 3, 3))
        val g = DraughtsGameManager(DraughtsVariant.INTERNATIONAL)
        assertTrue(g.loadState("$b|0|0,0|-1,0,-1,0"))
        val caps = g.legalMoves()
        val multi = caps.firstOrNull {
            it.fr == 6 && it.fc == 0 && it.tr == 2 && it.tc == 4 && it.captures.size == 2
        }
        assertTrue("连吃着法的起点必须是原始起跳子，而不是中间落点", multi != null)
        assertTrue(g.play(multi!!))
        assertEquals(0, g.board[6][0])
        assertEquals(1, g.board[2][4])
        assertEquals(0, g.board[5][1])
        assertEquals(0, g.board[3][3])
        assertEquals(1, g.side)
    }

    @Test
    fun goPositionalSuperkoForbidsRecreatingEarlierBoardEvenAfterPasses() {
        val rows = listOf(
            "O O      ",
            "XOX      ",
            " X       ",
            "         ",
            "         ",
            "         ",
            "         ",
            "         ",
            "         "
        ).joinToString("/")
        val g = GoGameManager()
        assertTrue(g.loadState("X|$rows||-|0,0,12,12,9|"))
        // 黑提掉白(1,1)：白只剩一路，形成劫
        assertTrue(g.play(0, 1))
        // 双方各停一手，简单劫点已被清空，但盘面历史仍然保留
        g.pass(); g.pass()
        // 白立即回提会精确复现黑提子前的盘面，位置超级劫必须禁止
        assertFalse(g.canPlay(1, 1))
        assertFalse(g.play(1, 1))
    }

    @Test
    fun killerKingMustStopImmediatelyBehindCapturedKing() {
        val b = frisianBoard(Triple(9, 9, 2), Triple(5, 5, 4))
        val g = DraughtsGameManager(DraughtsVariant.KILLER)
        assertTrue(g.loadState("$b|0|0,0|-1,0,-1,0"))
        val caps = g.legalMoves()
        assertTrue(caps.isNotEmpty())
        assertTrue("Killer 规则吃王后只能停在紧后一格", caps.all { it.tr == 4 && it.tc == 4 })
    }

    @Test
    fun backgammonOnlyHigherDieMustBeUsedWhenOnlyOnePlayable() {
        val g = BackgammonGame()
        g.white.fill(0); g.black.fill(0)
        g.white[5] = 1
        g.black[7] = 2          // 2 点被堵
        g.dice = arrayListOf(2, 5) // 5 点可走
        val moves = g.legalTurnMoves(0)
        assertTrue(moves.isNotEmpty())
        assertTrue("只有大点 5 可走时必须走 5", moves.all { it.die == 5 })
    }

    @Test
    fun backgammonWhenOnlySmallerDiePlayableMustUseIt() {
        val g = BackgammonGame()
        g.white.fill(0); g.black.fill(0)
        g.white[5] = 1
        g.black[10] = 2         // 5 点被堵
        g.dice = arrayListOf(2, 5) // 2 点可走
        val moves = g.legalTurnMoves(0)
        assertTrue(moves.isNotEmpty())
        assertTrue("大点不可走时仍须走可走的小点 2", moves.all { it.die == 2 })
    }

    @Test
    fun gomokuLoadMismatchedRuleDoesNotMutateCurrentGame() {
        val g = GomokuGameManager()
        g.reset(15, GomokuRule.RULE_FREE)
        assertTrue(g.play(7, 7))
        val before = g.saveState()
        assertFalse(g.loadState(before, GomokuRule.RULE_RENJU))
        assertEquals(before, g.saveState())
    }

    @Test
    fun shogiPromotionAllowedWhenLeavingPromotionZone() {
        // 先手银将位于升变区（row2），向 row3 走出升变区时，官方规则仍允许选择升变。
        val s = ShogiRule.parseFen("4k4/9/4S4/9/9/9/9/9/4K4 b - 1")
        val moves = ShogiRule.legalMoves(s, true).filter { it.fromRow == 2 && it.fromCol == 4 && it.toRow == 3 && it.toCol == 3 }
        assertTrue("走出升变区应同时存在不升变与升变两种着法", moves.any { !it.promo } && moves.any { it.promo })
        // 从 row3 走到 row4，起终点都不在升变区，不能升变。
        val s2 = ShogiRule.parseFen("4k4/9/9/4S4/9/9/9/9/4K4 b - 1")
        val out = ShogiRule.legalMoves(s2, true).filter { it.fromRow == 3 && it.fromCol == 4 && it.toRow == 4 && it.toCol == 3 }
        assertTrue(out.isNotEmpty() && out.none { it.promo })
    }

    private fun jieqiState(): JieqiRules.State {
        val origin = JieqiRules.buildOrigin()
        val b = IntArray(JieqiRules.N)
        val rev = BooleanArray(JieqiRules.N)
        // 双方将帅明置
        b[0 * 9 + 4] = 11; rev[0 * 9 + 4] = true
        b[9 * 9 + 4] = 1; rev[9 * 9 + 4] = true
        return JieqiRules.State(b, rev, origin)
    }

    @Test
    fun jieqiHiddenPieceMovesByOriginalSquareType() {
        // 红方在“车原位”(9,0)放一枚暗兵：第一步必须按原位车走，而不是按真实兵种走。
        val s = jieqiState()
        s.board[9 * 9 + 0] = 7
        val targets = JieqiRules.pieceTargets(s, 9 * 9 + 0)
        assertTrue("暗车位的兵应能横走一格", targets.contains(9 * 9 + 1))
        assertTrue("暗车位的兵应能沿直线走到 (7,0)", targets.contains(7 * 9 + 0))
        // 翻开后按真实兵种走：红兵只能向前一步
        s.revealed[9 * 9 + 0] = true
        val after = JieqiRules.pieceTargets(s, 9 * 9 + 0)
        assertEquals(listOf(8 * 9 + 0), after)
    }

    @Test
    fun jieqiRevealedAdvisorAndElephantCanLeaveHome() {
        val s = jieqiState()
        // 翻开后的红仕在 (7,4) 可出九宫到 (6,3)
        s.board[7 * 9 + 4] = 6; s.revealed[7 * 9 + 4] = true
        assertTrue(JieqiRules.pieceTargets(s, 7 * 9 + 4).contains(6 * 9 + 3))
        // 未翻开的暗仕只能留在九宫
        s.board[7 * 9 + 5] = 6; s.revealed[7 * 9 + 5] = false
        assertTrue(JieqiRules.pieceTargets(s, 7 * 9 + 5).none { it / 9 < 7 })
        // 翻开后的红相在 (5,3) 可过河飞到 (3,1)（象眼在 (4,2)）
        s.board[5 * 9 + 3] = 5; s.revealed[5 * 9 + 3] = true
        assertTrue(JieqiRules.pieceTargets(s, 5 * 9 + 3).contains(3 * 9 + 1))
        // 塞象眼后不能飞
        s.board[4 * 9 + 2] = 7; s.revealed[4 * 9 + 2] = true
        assertTrue(JieqiRules.pieceTargets(s, 5 * 9 + 3).none { it == 3 * 9 + 1 })
    }

    @Test
    fun jieqiHorseLegBlockAndKingsFacing() {
        val s = jieqiState()
        // 暗马位于原位(9,1)，蹩马腿 (8,1) 放子后不能走 (7,2)
        s.board[9 * 9 + 1] = 4 // 暗马
        s.board[8 * 9 + 1] = 7; s.revealed[8 * 9 + 1] = true // 红兵蹩腿
        assertTrue(JieqiRules.pieceTargets(s, 9 * 9 + 1).none { it == 7 * 9 + 2 })
        // 移开蹩腿子后可以走
        s.board[8 * 9 + 1] = 0
        assertTrue(JieqiRules.pieceTargets(s, 9 * 9 + 1).contains(7 * 9 + 2))
        // 将帅照面：互相被将军，且红帅可以“飞将”吃黑将
        assertTrue(JieqiRules.inCheck(s, 1) && JieqiRules.inCheck(s, 2))
        assertTrue(JieqiRules.legalMoves(s, 1).any { it.first == 9 * 9 + 4 && it.second == 4 })
    }

    @Test
    fun junqiInitialSetupFollowsOfficialConstraints() {
        val b = JunqiRules.initialState(kotlin.random.Random(42))
        var red = 0; var black = 0
        for ((i, code) in b.withIndex()) {
            if (code == 0) {
                assertTrue("只有行营开局可以为空，点 $i 不能为空", JunqiRules.isCamp(i))
            } else {
                if (code > 0) red++ else black++
            }
        }
        assertEquals(25, red); assertEquals(25, black)
        for (side in intArrayOf(1, -1)) {
            val own = b.filter { JunqiRules.side(it) == side }.map { kotlin.math.abs(it) }
            assertEquals(25, own.size)
            assertEquals(1, own.count { it == JunqiRules.FLAG })
            assertEquals(1, own.count { it == JunqiRules.COMMANDER })
            assertEquals(1, own.count { it == JunqiRules.ARMY })
            assertEquals(2, own.count { it == JunqiRules.DIVISION })
            assertEquals(2, own.count { it == JunqiRules.BRIGADE })
            assertEquals(2, own.count { it == JunqiRules.REGIMENT })
            assertEquals(2, own.count { it == JunqiRules.BATTALION })
            assertEquals(2, own.count { it == JunqiRules.BOMB })
            assertEquals(3, own.count { it == JunqiRules.COMPANY })
            assertEquals(3, own.count { it == JunqiRules.PLATOON })
            assertEquals(3, own.count { it == JunqiRules.ENGINEER })
            assertEquals(3, own.count { it == JunqiRules.MINE })
            val back = if (side == 1) 11 else 0
            val second = if (side == 1) 10 else 1
            val front = if (side == 1) 6 else 5
            val flagIdx = b.indexOfFirst { it == side * JunqiRules.FLAG }
            assertTrue("军旗必须在大本营", JunqiRules.isHQ(flagIdx))
            for (i in b.indices) {
                val type = kotlin.math.abs(b[i])
                if (JunqiRules.side(b[i]) != side) continue
                val r = i / JunqiRules.COLS
                if (type == JunqiRules.MINE) assertTrue("地雷只能在最后两排", r == back || r == second)
                if (type == JunqiRules.BOMB) assertTrue("炸弹不能放最前排", r != front)
            }
        }
    }

    @Test
    fun junqiRailMovementStraightVsEngineerTurning() {
        // 工兵在铁路角点 (1,0)：可以拐弯到达 (3,4)
        val b1 = IntArray(JunqiRules.N)
        b1[JunqiRules.idx(1, 0)] = JunqiRules.ENGINEER
        b1[JunqiRules.idx(8, 4)] = -JunqiRules.FLAG
        val engMoves = JunqiRules.legalMoves(b1, 1)
        assertTrue("工兵应能在铁路拐弯到达 (3,4)", engMoves.any { it.from == JunqiRules.idx(1, 0) && it.to == JunqiRules.idx(3, 4) })
        // 司令在铁路角点：只能直线，不能拐弯到 (3,4)
        val b2 = IntArray(JunqiRules.N)
        b2[JunqiRules.idx(1, 0)] = JunqiRules.COMMANDER
        b2[JunqiRules.idx(8, 4)] = -JunqiRules.FLAG
        val cmdMoves = JunqiRules.legalMoves(b2, 1)
        assertTrue("司令沿铁路可直走 (1,4)", cmdMoves.any { it.to == JunqiRules.idx(1, 4) })
        assertTrue("司令沿铁路可直走 (4,0)", cmdMoves.any { it.to == JunqiRules.idx(4, 0) })
        assertTrue("司令不能沿铁路拐弯到 (3,4)", cmdMoves.none { it.to == JunqiRules.idx(3, 4) })
    }

    @Test
    fun junqiCampIsSafeAndOnlyOneStep() {
        val b = IntArray(JunqiRules.N)
        b[JunqiRules.idx(2, 1)] = JunqiRules.COMMANDER // 行营里的红司令
        b[JunqiRules.idx(11, 1)] = JunqiRules.FLAG
        b[JunqiRules.idx(8, 4)] = -JunqiRules.FLAG
        val moves = JunqiRules.legalMoves(b, 1)
        assertTrue("行营内棋子只能走相邻公路一步", moves.none { it.to == JunqiRules.idx(1, 4) })
        assertTrue("行营可走到相邻铁路点(1,1)", moves.any { it.to == JunqiRules.idx(1, 1) })
        // 敌方在行营里时不可被攻击：黑兵在红方行营(2,1)，红司令在(1,1)相邻
        val b2 = IntArray(JunqiRules.N)
        b2[JunqiRules.idx(1, 1)] = JunqiRules.COMMANDER
        b2[JunqiRules.idx(2, 1)] = -JunqiRules.PLATOON
        b2[JunqiRules.idx(11, 1)] = JunqiRules.FLAG
        b2[JunqiRules.idx(8, 4)] = -JunqiRules.FLAG
        val m2 = JunqiRules.legalMoves(b2, 1)
        assertTrue("不能攻击行营中的棋子", m2.none { it.to == JunqiRules.idx(2, 1) })
    }

    @Test
    fun junqiCombatResolutionFollowsOfficialTable() {
        fun battle(att: Int, def: Int): Triple<IntArray, Boolean, Int> {
            val b = IntArray(JunqiRules.N)
            b[JunqiRules.idx(10, 0)] = att
            b[JunqiRules.idx(10, 1)] = def
            val res = JunqiRules.applyMove(b, JunqiRules.Move(JunqiRules.idx(10, 0), JunqiRules.idx(10, 1)))
            return Triple(b, res.capturedFlag, b[JunqiRules.idx(10, 1)])
        }
        // 大子吃小子
        val first = battle(JunqiRules.COMMANDER, -JunqiRules.PLATOON)
        assertEquals(JunqiRules.COMMANDER, first.third); assertFalse(first.second)
        // 同级同归于尽
        var b = battle(JunqiRules.PLATOON, -JunqiRules.PLATOON).first
        assertEquals(0, b[JunqiRules.idx(10, 0)]); assertEquals(0, b[JunqiRules.idx(10, 1)])
        // 工兵排雷存活并占位
        b = battle(JunqiRules.ENGINEER, -JunqiRules.MINE).first
        assertEquals(JunqiRules.ENGINEER, b[JunqiRules.idx(10, 1)])
        // 其他棋子碰雷阵亡，地雷留在原地
        b = battle(JunqiRules.COMMANDER, -JunqiRules.MINE).first
        assertEquals(0, b[JunqiRules.idx(10, 0)]); assertEquals(-JunqiRules.MINE, b[JunqiRules.idx(10, 1)])
        // 炸弹撞地雷同归于尽
        b = battle(JunqiRules.BOMB, -JunqiRules.MINE).first
        assertEquals(0, b[JunqiRules.idx(10, 0)]); assertEquals(0, b[JunqiRules.idx(10, 1)])
        // 炸弹撞普通棋子同归于尽
        b = battle(JunqiRules.BOMB, -JunqiRules.COMMANDER).first
        assertEquals(0, b[JunqiRules.idx(10, 0)]); assertEquals(0, b[JunqiRules.idx(10, 1)])
        // 任意棋子扛旗立即获胜
        val bf = IntArray(JunqiRules.N)
        bf[JunqiRules.idx(10, 0)] = JunqiRules.PLATOON
        bf[JunqiRules.idx(10, 1)] = -JunqiRules.FLAG
        val fr = JunqiRules.applyMove(bf, JunqiRules.Move(JunqiRules.idx(10, 0), JunqiRules.idx(10, 1)))
        assertTrue(fr.capturedFlag)
        // 大本营中的棋子不可移动；工兵/地雷不可移动
        val bh = IntArray(JunqiRules.N)
        bh[JunqiRules.idx(11, 1)] = JunqiRules.COMMANDER
        assertTrue("大本营棋子不可移动", JunqiRules.legalMoves(bh, 1).none { it.from == JunqiRules.idx(11, 1) })
    }

    @Test
    fun englishDraughtsMenCannotCaptureBackward() {
        // side0 白兵在 (4,2)，后方 (5,3) 有黑兵且 (6,4) 为空：官方西洋跳棋兵只能向前吃，不能向后吃。
        val b = frisianBoard(Triple(4, 2, 1), Triple(5, 3, 3), n = 8)
        val g = DraughtsGameManager(DraughtsVariant.ENGLISH)
        assertTrue(g.loadState("$b|0|0,0|-1,0,-1,0"))
        val moves = g.legalMoves()
        assertTrue("不能出现向后吃的着法", moves.none { it.fr == 4 && it.fc == 2 && it.tr == 6 && it.tc == 4 })
        assertTrue("应允许简单向前走", moves.any { it.fr == 4 && it.fc == 2 && it.tr == 3 && it.tc == 1 })
    }

    private fun planeBoard(): Array<IntArray> = Array(2) { IntArray(4) { AeroplaneRules.HANGAR } }

    @Test
    fun aeroplaneLegacyTwoPlayerUsesClassicRules() {
        var p = planeBoard()
        assertNull(AeroplaneRules.resolve(p, 0, 0, 5))
        assertTrue(AeroplaneRules.resolve(p, 0, 0, 6)!!.newPos == 0)
        // 己方颜色格 1,5,… 跳 4 格：相对 2 掷 3 到 5 → 9
        p = planeBoard(); p[0][0] = 2
        val jump = AeroplaneRules.resolve(p, 0, 0, 3)!!
        assertEquals(9, jump.newPos); assertTrue(jump.jumped)
        // 虚线捷径：13 掷 4 到 17 → 29 → 同色再跳到 33
        p = planeBoard(); p[0][0] = 13
        val sc = AeroplaneRules.resolve(p, 0, 0, 4)!!
        assertEquals(33, sc.newPos); assertTrue(sc.shortcut); assertTrue(sc.jumped)
        // 入口 49 不跳；终点 56 恰好到达，超出弹回
        p = planeBoard(); p[0][0] = 49
        assertEquals(50, AeroplaneRules.resolve(p, 0, 0, 1)!!.newPos)
        p = planeBoard(); p[0][0] = 55
        val exact = AeroplaneRules.resolve(p, 0, 0, 1)!!
        assertEquals(AeroplaneRules.GOAL, exact.newPos); assertTrue(exact.finished)
        p = planeBoard(); p[0][0] = 55
        assertEquals(54, AeroplaneRules.resolve(p, 0, 0, 3)!!.newPos)
    }

    @Test
    fun renjuFakeThreeDoesNotCountAsDoubleThree() {
        // 黑新着 (7,8)：横向 c5,c7,c8 只有补 c6 才能成活四，但 c6 同时形成横/竖两个四（四四禁手）→ 横向是假三；
        // 斜向 (5,10),(6,9),(7,8) 是真正活三。最终只有一个真三，不应判三三。
        val fake = Array(15) { CharArray(15) { GomokuRule.EMPTY } }
        for (c in listOf(5, 7, 8)) fake[7][c] = GomokuRule.BLACK
        for (r in 4..6) fake[r][6] = GomokuRule.BLACK
        fake[5][10] = GomokuRule.BLACK; fake[6][9] = GomokuRule.BLACK; fake[7][8] = GomokuRule.BLACK
        assertNull("假三 + 真三不应判三三", GomokuRule.renjuForbiddenReason(fake, 7, 8))

        // 去掉竖线阻挡后，横向补 c6 合法成二活四，横向与斜向都是真三 → 应判三三。
        val real = Array(15) { CharArray(15) { GomokuRule.EMPTY } }
        for (c in listOf(5, 7, 8)) real[7][c] = GomokuRule.BLACK
        real[5][10] = GomokuRule.BLACK; real[6][9] = GomokuRule.BLACK; real[7][8] = GomokuRule.BLACK
        assertEquals("三三", GomokuRule.renjuForbiddenReason(real, 7, 8))
    }

    @Test
    fun chessFenClocksAndHalfmoveReset() {
        val s = ChessRule.initial()
        assertEquals(ChessRule.START_FEN, ChessRule.toFen(s))
        ChessRule.applyMove(s, ChessRule.uciToMove("g1f3"))
        assertEquals(1, s.halfmoveClock); assertEquals(1, s.fullmoveNumber)
        ChessRule.applyMove(s, ChessRule.uciToMove("g8f6"))
        assertEquals(2, s.halfmoveClock); assertEquals(2, s.fullmoveNumber)
        ChessRule.applyMove(s, ChessRule.uciToMove("e2e4"))
        assertEquals(0, s.halfmoveClock); assertEquals(2, s.fullmoveNumber)
        ChessRule.applyMove(s, ChessRule.uciToMove("d7d5"))
        assertEquals(0, s.halfmoveClock); assertEquals(3, s.fullmoveNumber)
        assertEquals(s.halfmoveClock, ChessRule.parseFen(ChessRule.toFen(s)).halfmoveClock)
        assertEquals(3, ChessRule.parseFen(ChessRule.toFen(s)).fullmoveNumber)
        // 吃子也清零半回合钟
        val c = ChessRule.parseFen("4k3/8/8/8/8/8/8/4K1Rr w - - 7 20")
        ChessRule.applyMove(c, ChessRule.uciToMove("g1h1"))
        assertEquals(0, c.halfmoveClock); assertEquals(20, c.fullmoveNumber)
    }

    @Test
    fun chessInsufficientMaterialAndFiftyMove() {
        fun res(fen: String) = ChessRule.result(ChessRule.parseFen(fen))
        assertTrue(res("8/8/8/4k3/8/8/8/4K3 w - - 0 1") is ChessResult.InsufficientMaterial)
        assertTrue(res("8/8/8/4k3/8/8/8/4KB2 w - - 0 1") is ChessResult.InsufficientMaterial)
        assertTrue(res("8/8/8/4k3/8/8/8/4K1N1 w - - 0 1") is ChessResult.InsufficientMaterial)
        // 双方各一象且同色格：死局
        assertTrue(res("2b5/8/8/4k3/8/8/8/4KB2 w - - 0 1") is ChessResult.InsufficientMaterial)
        // 双方各一象异色格：可将死，判继续
        assertEquals(ChessResult.Playing, res("3b4/8/8/4k3/8/8/8/4KB2 w - - 0 1"))
        // 王马对王马仍可能将死，不判子力不足
        assertEquals(ChessResult.Playing, res("1n6/8/8/4k3/8/8/8/4K1N1 w - - 0 1"))
        // 五十步：100 半回合判和，99 继续
        assertTrue(res("8/8/8/4k3/8/8/8/4K1R1 w - - 100 60") is ChessResult.FiftyMove)
        assertEquals(ChessResult.Playing, res("8/8/8/4k3/8/8/8/4K1R1 w - - 99 60"))
        // 将死优先于五十步
        val mated = res("7k/6Q1/6K1/8/8/8/8/8 b - - 100 60")
        assertTrue(mated is ChessResult.Checkmate && mated.whiteWins)
    }

    @Test
    fun chessThreefoldRepetition() {
        val s = ChessRule.initial()
        val prior = ArrayList<String>()
        val cycle = listOf("g1f3", "g8f6", "f3g1", "f6g8")
        repeat(2) {
            for (u in cycle) {
                prior.add(ChessRule.positionKey(s))
                ChessRule.applyMove(s, ChessRule.uciToMove(u))
            }
        }
        // 初始局面已出现两次于 prior，加上当前为第三次
        assertTrue(ChessRule.result(s, prior) is ChessResult.ThreefoldRepetition)
        // 只出现两次不判和
        assertFalse(ChessRule.result(s, prior.dropLast(4)) is ChessResult.ThreefoldRepetition)
    }

    @Test
    fun xiangqiNaturalLimitSixtyRoundsNoCapture() {
        val g = ChessGameManager()
        g.reset(false)
        // 红马 b0↔c2，黑马 b9↔c7 往返 30 个循环 = 120 半回合无吃子
        repeat(30) { round ->
            assertTrue(g.playMove(Move(9, 1, 7, 2)))
            assertTrue(g.playMove(Move(0, 1, 2, 2)))
            assertTrue(g.playMove(Move(7, 2, 9, 1)))
            assertTrue(g.playMove(Move(2, 2, 0, 1)))
            if (round == 24) {
                assertEquals(100, g.noCapturePlies())
                assertEquals(20, g.naturalLimitRemaining())
            }
        }
        assertEquals(120, g.noCapturePlies())
        assertEquals(0, g.naturalLimitRemaining())
        assertEquals(GameResult.Draw, g.evaluateResult())
        assertEquals("60 回合自然限着", g.drawReasonText())
    }

    @Test
    fun xiangqiNaturalLimitWarningThresholds() {
        assertNull(ChessGameManager.nextNaturalWarningThreshold(21, emptySet()))
        assertEquals(20, ChessGameManager.nextNaturalWarningThreshold(20, emptySet())!!)
        assertEquals(20, ChessGameManager.nextNaturalWarningThreshold(19, emptySet())!!)
        assertNull(ChessGameManager.nextNaturalWarningThreshold(19, setOf(20)))
        assertEquals(10, ChessGameManager.nextNaturalWarningThreshold(8, setOf(20))!!)
        assertEquals(5, ChessGameManager.nextNaturalWarningThreshold(4, setOf(20, 10))!!)
        assertNull(ChessGameManager.nextNaturalWarningThreshold(4, setOf(20, 10, 5)))
        assertEquals(3, ChessGameManager.nextNaturalWarningThreshold(3, setOf(20, 10, 5))!!)
        assertEquals(2, ChessGameManager.nextNaturalWarningThreshold(2, setOf(20, 10, 5, 3))!!)
        assertEquals(1, ChessGameManager.nextNaturalWarningThreshold(1, setOf(20, 10, 5, 3, 2))!!)
        assertNull(ChessGameManager.nextNaturalWarningThreshold(1, setOf(20, 10, 5, 3, 2, 1)))
    }

    @Test
    fun xiangqiPerpetualCheckLoses() {
        val b = com.example.xiangqi.ChessRule.emptyBoard()
        b[0][4] = 'k'; b[9][5] = 'K'; b[2][3] = 'R'
        val g = ChessGameManager()
        g.reset(false)
        g.setPosition(b, Side.RED)
        val cycle = listOf(
            Move(2, 3, 2, 4), Move(0, 4, 0, 3),
            Move(2, 4, 2, 3), Move(0, 3, 0, 4)
        )
        repeat(2) { for (m in cycle) assertTrue(g.playMove(m)) }
        val r = g.evaluateResult()
        assertTrue("单方连续将军应判长将负", r is GameResult.PerpetualViolation)
        r as GameResult.PerpetualViolation
        assertEquals(Side.BLACK, r.winner)
        assertEquals("长将", r.kind)
    }

    @Test
    fun xiangqiPerpetualCheckWarnsAtSecondCycle() {
        val b = com.example.xiangqi.ChessRule.emptyBoard()
        b[0][4] = 'k'; b[9][5] = 'K'; b[2][3] = 'R'
        val g = ChessGameManager()
        g.reset(false)
        g.setPosition(b, Side.RED)
        val cycle = listOf(
            Move(2, 3, 2, 4), Move(0, 4, 0, 3),
            Move(2, 4, 2, 3), Move(0, 3, 0, 4)
        )
        for (m in cycle) assertTrue(g.playMove(m))
        assertEquals(2, g.currentOccurrence())
        assertEquals(GameResult.Playing, g.evaluateResult())
        val w = g.perpetualWarning()
        assertTrue("第二次重复时应给长将预警", w != null)
        assertEquals("长将", w!!.kind)
        assertEquals(Side.RED, w.violator)
        // 再循环一次仍应正常判负
        for (m in cycle) assertTrue(g.playMove(m))
        val r = g.evaluateResult()
        assertTrue("第三次重复应判长将负", r is GameResult.PerpetualViolation)
        r as GameResult.PerpetualViolation
        assertEquals(Side.BLACK, r.winner)
        assertNull("终局时不再返回预警", g.perpetualWarning())
    }

    @Test
    fun xiangqiPerpetualChaseWarnsAtSecondCycle() {
        val b = com.example.xiangqi.ChessRule.emptyBoard()
        b[0][3] = 'k'; b[9][5] = 'K'; b[2][7] = 'n'; b[2][5] = 'R'
        val g = ChessGameManager()
        g.reset(false)
        g.setPosition(b, Side.RED)
        val cycle = listOf(
            Move(2, 5, 2, 6), Move(0, 3, 0, 4),
            Move(2, 6, 2, 5), Move(0, 4, 0, 3)
        )
        for (m in cycle) assertTrue(g.playMove(m))
        assertEquals(2, g.currentOccurrence())
        assertEquals(GameResult.Playing, g.evaluateResult())
        val w = g.perpetualWarning()
        assertTrue("第二次重复时应给长捉预警", w != null)
        assertEquals("长捉", w!!.kind)
        assertEquals(Side.RED, w.violator)
        for (m in cycle) assertTrue(g.playMove(m))
        val r = g.evaluateResult()
        assertTrue("第三次重复应判长捉负", r is GameResult.PerpetualViolation)
        r as GameResult.PerpetualViolation
        assertEquals(Side.BLACK, r.winner)
        assertEquals("长捉", r.kind)
    }

    @Test
    fun shogiFourfoldRepetitionIsSennichite() {
        val mgr = ShogiGameManager()
        val st = ShogiRule.parseFen("4k4/9/9/9/9/9/9/9/4K4 b - 1")
        mgr.setPosition(st, true)
        val cycle = listOf(
            ShogiMove(8, 4, 7, 4), ShogiMove(0, 4, 1, 4),
            ShogiMove(7, 4, 8, 4), ShogiMove(1, 4, 0, 4)
        )
        repeat(2) { for (m in cycle) assertTrue(mgr.play(m)) }
        assertEquals(ShogiResult.Playing, mgr.result()) // 第 3 次出现，尚未千日手
        for (m in cycle) assertTrue(mgr.play(m))
        val r = mgr.result()
        assertTrue("第 4 次出现应判千日手", r is ShogiResult.Sennichite)
        assertNull((r as ShogiResult.Sennichite).winner)
    }

    @Test
    fun goInvalidLoadDoesNotMutateCurrentGame() {
        val g = GoGameManager()
        g.reset(9)
        assertTrue(g.play(4, 4))
        val before = g.saveState()
        assertFalse(g.loadState("b|badboard|-| - |0,0,8,8,9"))
        assertEquals(before, g.saveState())
    }

    @Test
    fun douDizhuDecksAndDealsForAllModes() {
        val two = DDZRules.newDeck(DDZMode.TWO_PLAYER)
        assertEquals(46, two.size)
        assertTrue(two.none { it == 3 || it == 4 })
        assertEquals(4, two.count { it == 5 }); assertEquals(4, two.count { it == 15 })
        assertEquals(1, two.count { it == 16 }); assertEquals(1, two.count { it == 17 })

        val four = DDZRules.newDeck(DDZMode.FOUR_PLAYER)
        assertEquals(108, four.size)
        assertEquals(8, four.count { it == 3 }); assertEquals(8, four.count { it == 15 })
        assertEquals(2, four.count { it == 16 }); assertEquals(2, four.count { it == 17 })

        val g = DouDiZhuGame(); g.mode = DDZMode.TWO_PLAYER; g.deal()
        assertEquals(17, g.hands[0].size); assertEquals(17, g.hands[1].size)
        assertTrue(g.hands[2].isEmpty()); assertTrue(g.hands[3].isEmpty())
        assertEquals(3, g.bottom.size); assertEquals(17, g.initialHands[1].size)

        g.mode = DDZMode.FOUR_PLAYER; g.deal()
        for (i in 0..3) assertEquals(25, g.hands[i].size)
        assertEquals(8, g.bottom.size)
        for (i in 0..3) assertEquals(25, g.initialHands[i].size)

        g.mode = DDZMode.CLASSIC; g.deal()
        for (i in 0..2) assertEquals(17, g.hands[i].size)
        assertTrue(g.hands[3].isEmpty())
        assertEquals(3, g.bottom.size)
    }

    @Test
    fun douDizhuFourPlayerCombosAndBombOrder() {
        val four = DDZMode.FOUR_PLAYER
        assertEquals(DDZType.TRIPLE_PAIR, DDZRules.analyze(listOf(3, 3, 3, 4, 4), four)?.type)
        assertNull("四人斗地主不能三带一", DDZRules.analyze(listOf(3, 3, 3, 4), four))
        assertNull("四人斗地主没有四带二", DDZRules.analyze(listOf(7, 7, 7, 7, 3, 4), four))

        val bomb4 = DDZRules.analyze(listOf(5, 5, 5, 5), four)!!
        val bomb4High = DDZRules.analyze(listOf(12, 12, 12, 12), four)!!
        val bomb5Low = DDZRules.analyze(listOf(3, 3, 3, 3, 3), four)!!
        assertEquals(DDZType.BOMB, bomb4.type)
        assertTrue(DDZRules.beats(bomb4High, bomb4, four))
        assertTrue("5 张炸弹压 4 张炸弹", DDZRules.beats(bomb5Low, bomb4High, four))
        assertFalse(DDZRules.beats(bomb4High, bomb5Low, four))

        val rocket = DDZRules.analyze(listOf(16, 16, 17, 17), four)!!
        val bomb8 = DDZRules.analyze(List(8) { 15 }, four)!!
        assertEquals(DDZType.ROCKET, rocket.type)
        assertTrue(DDZRules.beats(rocket, bomb8, four))
        assertFalse(DDZRules.beats(bomb8, rocket, four))

        assertEquals("两小王可作对子", DDZType.PAIR, DDZRules.analyze(listOf(16, 16), four)?.type)
        assertNull("一小一大不能当普通对子", DDZRules.analyze(listOf(16, 17), four))
        assertEquals(DDZType.AIRPLANE_PAIR,
            DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 5, 5, 6, 6), four)?.type)
        assertNull("四人飞机不能带单张", DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 9, 10), four))

        // 经典三人规则保持原样
        assertEquals(DDZType.TRIPLE_SINGLE, DDZRules.analyze(listOf(3, 3, 3, 4))?.type)
        assertEquals(DDZType.ROCKET, DDZRules.analyze(listOf(16, 17))?.type)
        assertEquals(DDZType.FOUR_TWO_SINGLE, DDZRules.analyze(listOf(7, 7, 7, 7, 3, 4))?.type)
    }

    @Test
    fun douDizhuPassResetDependsOnPlayerCount() {
        // 四人局要其余三家都不出才回到最后出牌者
        val g = DouDiZhuGame(); g.mode = DDZMode.FOUR_PLAYER; g.deal(); g.assignLandlord(0)
        val c0 = g.hands[0].min()
        assertTrue(g.play(0, listOf(c0)))
        assertEquals(1, g.current)
        assertTrue(g.pass(1)); assertEquals(2, g.current); assertTrue(g.lastCards != null)
        assertTrue(g.pass(2)); assertEquals(3, g.current); assertTrue(g.lastCards != null)
        assertTrue(g.pass(3)); assertEquals(0, g.current); assertNull(g.lastCards)

        // 二人局对手一家不出就立即回到最后出牌者
        val g2 = DouDiZhuGame(); g2.mode = DDZMode.TWO_PLAYER; g2.deal(); g2.assignLandlord(0)
        val c = g2.hands[0].min()
        assertTrue(g2.play(0, listOf(c)))
        assertEquals(1, g2.current)
        assertTrue(g2.pass(1)); assertEquals(0, g2.current); assertNull(g2.lastCards)

        // 本地 AI 在四人规则下给出的领出牌型必须合法
        val g3 = DouDiZhuGame(); g3.mode = DDZMode.FOUR_PLAYER; g3.deal()
        val lead = DDZBot.chooseLead(g3.hands[0], DDZMode.FOUR_PLAYER)
        assertTrue(lead != null && DDZRules.analyze(lead, DDZMode.FOUR_PLAYER) != null)
    }

    @Test
    fun mahjongAiWinTakesPriorityOverHumanPong() {
        val g = MahjongGame()
        g.phase = 1
        g.current = 1
        // 电脑B（座位2）听 4条（tile=10）：123万 456万 789万 + 99条 + 10条10条，摸/荣 10条成刻子
        g.hands[2].clear()
        g.hands[2].addAll(listOf(0, 1, 2, 3, 4, 5, 6, 7, 8, 9, 9, 10, 10))
        // 人类有对子 10条，本来可以碰，但 AI 荣和优先级更高
        g.hands[0].clear()
        g.hands[0].addAll(listOf(10, 10, 20, 21, 22, 23, 24, 25, 26, 27, 27, 28, 28))
        g.hands[1].clear()
        g.hands[1].addAll(listOf(10, 11, 12, 13, 14, 15, 16, 17, 18, 19, 19, 20, 20))
        g.aiDiscard(1, 10)
        assertEquals(2, g.phase)
        assertEquals(2, g.winner)
        assertFalse("AI 能荣和时不应进入人类碰杠询问", g.awaitHumanClaim)
        // 飞机带对翅的翅膀不能把同一点数四张拆成两对
        assertEquals(DDZType.AIRPLANE_PAIR, DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 5, 5, 6, 6), DDZMode.CLASSIC)?.type)
        assertNull("3334445555 不能拆成 333444+55+55", DDZRules.analyze(listOf(3, 3, 3, 4, 4, 4, 5, 5, 5, 5), DDZMode.CLASSIC))
    }
}