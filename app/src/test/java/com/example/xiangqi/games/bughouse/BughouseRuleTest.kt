package com.example.xiangqi.games.bughouse

import com.example.xiangqi.games.chess.ChessMove
import com.example.xiangqi.games.chess.ChessRule
import com.example.xiangqi.games.chess.ChessState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BughouseRuleTest {

    private fun emptyState(whiteToMove: Boolean): ChessState =
        ChessState(ChessRule.emptyBoard(), whiteToMove, mutableSetOf(), -1, -1)

    @Test
    fun partnerMappingIsOppositeColorsOnOtherBoard() {
        assertEquals(BughouseSeat.B_BLACK, BughouseSeat.A_WHITE.partner)
        assertEquals(BughouseSeat.B_WHITE, BughouseSeat.A_BLACK.partner)
        assertEquals(BughouseSeat.A_BLACK, BughouseSeat.B_WHITE.partner)
        assertEquals(BughouseSeat.A_WHITE, BughouseSeat.B_BLACK.partner)
    }

    @Test
    fun initialPositionHasTwentyNormalMovesAndNoDrops() {
        val board = BughouseBoard()
        val moves = BughouseRule.legalMoves(board)
        assertEquals(20, moves.size)
        assertTrue(moves.all { it is BughouseMove.Normal })
    }

    @Test
    fun capturedPieceGoesToPartnerBoardPocket() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(6, 4, 4, 4)))) // e2e4
        assertTrue(game.applyAiMove(0, BughouseMove.Normal(ChessMove(1, 3, 3, 3)))) // d7d5
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(4, 4, 3, 3)))) // exd5
        // 主盘白吃黑兵 → 传给搭档盘黑方（B_BLACK）口袋
        assertEquals(1, game.boards[1].pocket(false)['P'])
        assertEquals(0, game.boards[0].pocket(true)['P'] ?: 0)
        val tr = game.lastTransfer
        assertNotNull(tr)
        assertEquals(BughouseSeat.A_WHITE, tr!!.from)
        assertEquals(BughouseSeat.B_BLACK, tr.to)
        assertEquals('P', tr.piece)
    }

    @Test
    fun partnerCaptureGoesToHumanPocket() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_BLACK) // 主盘黑是玩家；搭档是 B_WHITE
        val s = emptyState(true)
        s.board[4][4] = 'R' // e4 白车（搭档）
        s.board[1][4] = 'n' // e7 黑马
        s.board[0][0] = 'k'
        s.board[7][7] = 'K'
        game.boards[1].state = s
        assertTrue(game.applyAiMove(1, BughouseMove.Normal(ChessMove(4, 4, 1, 4))))
        assertEquals(1, game.boards[0].pocket(false)['N'])
        assertEquals(BughouseSeat.B_WHITE, game.lastTransfer?.from)
        assertEquals(BughouseSeat.A_BLACK, game.lastTransfer?.to)
    }

    @Test
    fun dropPlacesPieceAndConsumesPocket() {
        val board = BughouseBoard(emptyState(false))
        board.state.board[7][4] = 'K'
        board.state.board[0][4] = 'k'
        board.addPocket(false, 'N')
        val moves = BughouseRule.legalMoves(board)
        val target = BughouseMove.Drop('N', 4, 4)
        assertTrue(moves.contains(target))
        assertNull(BughouseRule.applyMove(board, target))
        assertEquals('n', board.state.board[4][4])
        assertTrue(board.state.whiteToMove)
        assertEquals(0, board.pocket(false)['N'] ?: 0)
        assertEquals(target, board.lastMove)
    }

    @Test
    fun pawnCannotDropOnBackRanksButCanDropOnOthers() {
        val board = BughouseBoard(emptyState(true))
        board.addPocket(true, 'P')
        val drops = BughouseRule.legalMoves(board).filterIsInstance<BughouseMove.Drop>()
        assertTrue(drops.isNotEmpty())
        assertTrue(drops.none { it.row == 0 || it.row == 7 })
        assertTrue(drops.any { it.row == 1 && it.col == 0 })
        assertTrue(drops.any { it.row == 6 && it.col == 7 })
    }

    @Test
    fun dropMustResolveCheck() {
        val s = emptyState(true)
        s.board[7][4] = 'K' // e1 白王
        s.board[0][4] = 'r' // e8 黑车，直线将军
        val board = BughouseBoard(s)
        board.addPocket(true, 'Q')
        val drops = BughouseRule.legalMoves(board).filterIsInstance<BughouseMove.Drop>()
        assertTrue(drops.any { it.row == 6 && it.col == 4 }) // Q@e2 挡将
        assertFalse(drops.any { it.row == 5 && it.col == 3 }) // Q@d3 不挡 e 线，仍被将，非法
        val legal = drops.first { it.row == 6 && it.col == 4 }
        BughouseRule.applyMove(board, legal)
        assertFalse(ChessRule.inCheck(board.state, false))
    }

    @Test
    fun checkmateEndsMatchImmediately() {
        val s = emptyState(false) // 轮到黑方，且已被将死
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][6] = 'p' // g7
        s.board[1][7] = 'p' // h7
        s.board[0][0] = 'R' // a8 白车横线将
        s.board[1][5] = 'K' // f7 白王控制 g7/g8
        val board = BughouseBoard(s)
        val result = BughouseRule.boardResult(board)
        assertNotNull(result)
        assertTrue(result!!.winnerWhite)
        assertEquals(BughouseEndReason.CHECKMATE, result.reason)

        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        game.boards[0].state = s
        // 通过一次玩家可走的合法着法间接触发？直接调用 applyAiMove 不适用（轮不到 AI）；
        // 这里验证玩法层使用 boardResult 的判定条件已由 BughouseRule 覆盖。
        assertNull(game.matchResult)
    }

    @Test
    fun stalemateIsLossInBughouse() {
        val s = emptyState(false)
        s.board[0][7] = 'k' // h8 黑王
        s.board[2][6] = 'Q' // g6 白后控 h7/g7
        s.board[1][5] = 'K' // f7 白王控 g8/g7
        val result = BughouseRule.boardResult(BughouseBoard(s))
        assertNotNull(result)
        assertTrue(result!!.winnerWhite)
        assertEquals(BughouseEndReason.STALEMATE_LOSS, result.reason)
    }

    @Test
    fun engineFenAndParseRoundTripPockets() {
        val board = BughouseBoard()
        board.addPocket(true, 'Q')
        board.addPocket(true, 'P')
        board.addPocket(false, 'N')
        val fen = board.engineFen()
        assertTrue(fen.contains("[QPn]"))
        val parsed = BughouseBoard.parseFen(fen)
        assertNotNull(parsed)
        assertEquals(1, parsed!!.pocket(true)['Q'])
        assertEquals(1, parsed.pocket(true)['P'])
        assertEquals(1, parsed.pocket(false)['N'])
        assertEquals(board.state.whiteToMove, parsed.state.whiteToMove)
    }

    @Test
    fun undoRestoresBothBoardsAndPockets() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(6, 4, 4, 4))))
        assertTrue(game.applyAiMove(0, BughouseMove.Normal(ChessMove(1, 3, 3, 3))))
        // 玩家吃子后传给搭档盘黑口袋
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(4, 4, 3, 3))))
        assertEquals(1, game.boards[1].pocket(false)['P'])
        assertTrue(game.applyAiMove(0, BughouseMove.Normal(ChessMove(1, 4, 3, 4)))) // 黑方应手
        assertTrue(game.undoHuman())
        assertEquals(0, game.boards[1].pocket(false)['P'] ?: 0)
        assertEquals('p', game.boards[0].state.board[3][3]) // d5 回到黑兵
        assertEquals('P', game.boards[0].state.board[4][4]) // 白兵回到 e4
        assertTrue(game.isHumanTurn())
    }

    @Test
    fun uciParserHandlesNormalDropAndPromotion() {
        val normal = BughouseRule.parseUciMove("e2e4") as BughouseMove.Normal
        assertEquals(6, normal.move.fromRow)
        val promo = BughouseRule.parseUciMove("a7a8q") as BughouseMove.Normal
        assertEquals('Q', promo.move.promo)
        val drop = BughouseRule.parseUciMove("n@f3") as BughouseMove.Drop
        assertEquals('N', drop.type)
        assertEquals(5, drop.row)
        assertEquals(5, drop.col)
        assertNull(BughouseRule.parseUciMove("(none)"))
    }

    @Test
    fun matchEndsAsSoonAsHumanDeliversCheckmate() {
        val s = emptyState(true)
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][0] = 'R' // a7 白车控第 7 横线
        s.board[7][1] = 'R' // b1 白车准备进 b8 将
        s.board[7][0] = 'K' // a1 白王
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        game.boards[0].state = s
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(7, 1, 0, 1))))
        val r = game.matchResult
        assertNotNull(r)
        assertEquals(0, r!!.winnerTeam)
        assertEquals(BughouseSeat.A_WHITE, r.winningSeat)
        assertEquals(BughouseEndReason.CHECKMATE, r.reason)
        assertEquals(0, r.finishedBoard)
    }

    @Test
    fun saveAndLoadRestoresPocketsAndTurn() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_BLACK)
        assertTrue(game.applyAiMove(0, BughouseMove.Normal(ChessMove(6, 4, 4, 4)))) // 白 e2e4，轮到主盘黑方玩家
        game.boards[1].addPocket(false, 'R')
        val saved = game.saveState()
        val loaded = BughouseGame()
        assertTrue(loaded.loadState(saved))
        assertEquals(BughouseSeat.A_BLACK, loaded.humanSeat)
        assertEquals(1, loaded.boards[1].pocket(false)['R'])
        assertEquals(game.boards[0].engineFen(), loaded.boards[0].engineFen())
        assertTrue(loaded.isHumanTurn())
    }

    @Test
    fun fallbackAiReturnsLegalMoveAndPrefersCapture() {
        val s = emptyState(true)
        s.board[7][4] = 'K'
        s.board[0][0] = 'k'
        s.board[4][4] = 'R'
        s.board[1][4] = 'q' // 白车可直接吃黑后
        val board = BughouseBoard(s)
        val move = BughouseAi.chooseMove(board)
        assertNotNull(move)
        assertTrue(move in BughouseRule.legalMoves(board))
        assertTrue(move is BughouseMove.Normal && move.move.toRow == 1 && move.move.toCol == 4)
    }

    @Test
    fun promotedQueenCapturedTransfersAsQueenNotPawn() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        val s = emptyState(true)
        s.board[7][7] = 'K' // h1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][4] = 'P' // e7 白兵
        s.board[3][1] = 'b' // b5 黑象，准备斜线吃升变后的后
        game.boards[0].state = s
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(1, 4, 0, 4, 'Q'))))
        assertEquals('Q', game.boards[0].state.board[0][4])
        assertTrue(game.applyAiMove(0, BughouseMove.Normal(ChessMove(3, 1, 0, 4))))
        val tr = game.lastTransfer
        assertNotNull(tr)
        assertEquals('Q', tr!!.piece)
        assertEquals(BughouseSeat.B_WHITE, tr.to)
        assertEquals(1, game.boards[1].pocket(true)['Q'])
        assertEquals(0, game.boards[1].pocket(true)['P'] ?: 0)
    }

    @Test
    fun enPassantCaptureTransfersPawnToPartner() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        val s = ChessState(ChessRule.emptyBoard(), true, mutableSetOf(), 2, 3)
        s.board[7][0] = 'K' // a1
        s.board[0][7] = 'k' // h8
        s.board[3][4] = 'P' // e5 白兵
        s.board[3][3] = 'p' // d5 黑兵
        game.boards[0].state = s
        assertTrue(game.playHumanMove(BughouseMove.Normal(ChessMove(3, 4, 2, 3)))) // exd6 e.p.
        assertEquals(ChessRule.EMPTY, game.boards[0].state.board[3][3])
        assertEquals('P', game.boards[0].state.board[2][3])
        val tr = game.lastTransfer
        assertNotNull(tr)
        assertEquals('P', tr!!.piece)
        assertEquals(1, game.boards[1].pocket(false)['P'])
    }

    @Test
    fun pocketDropCanEscapeCheckmate() {
        val s = emptyState(false)
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][6] = 'p' // g7
        s.board[1][7] = 'p' // h7
        s.board[0][0] = 'R' // a8 白车横将
        s.board[1][5] = 'K' // f7 白王
        val board = BughouseBoard(s)
        assertNotNull(BughouseRule.boardResult(board)) // 没口袋时是被将死
        board.addPocket(false, 'N')
        assertTrue(BughouseRule.hasAnyLegalMove(board))
        val drop = BughouseMove.Drop('N', 0, 6) // Ng8 挡车
        assertTrue(drop in BughouseRule.legalMoves(board))
        assertNull(BughouseRule.boardResult(board)) // 有口袋可解围，不算将死
    }

    @Test
    fun dropCanDeliverCheckmate() {
        val s = emptyState(true)
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][6] = 'p' // g7
        s.board[1][7] = 'p' // h7
        s.board[1][5] = 'K' // f7 白王护住 g8
        val board = BughouseBoard(s)
        board.addPocket(true, 'Q')
        val drop = BughouseMove.Drop('Q', 0, 6) // Qg8#
        assertTrue(drop in BughouseRule.legalMoves(board))
        BughouseRule.applyMove(board, drop)
        val result = BughouseRule.boardResult(board)
        assertNotNull(result)
        assertTrue(result!!.winnerWhite)
        assertEquals(BughouseEndReason.CHECKMATE, result.reason)
    }

    @Test
    fun partnerBoardCheckmateWinsHumanTeam() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        val s = emptyState(false) // 轮到黑方（搭档 B_BLACK）走
        s.board[7][7] = 'K' // h1 白王
        s.board[6][6] = 'P' // g2
        s.board[6][7] = 'P' // h2
        s.board[6][5] = 'k' // f2 黑王控 g1
        s.board[5][0] = 'r' // a3 黑车
        game.boards[1].state = s
        assertTrue(game.applyAiMove(1, BughouseMove.Normal(ChessMove(5, 0, 7, 0)))) // Ra1#
        val r = game.matchResult
        assertNotNull(r)
        assertEquals(0, r!!.winnerTeam)
        assertEquals(BughouseSeat.B_BLACK, r.winningSeat)
        assertEquals(1, r.finishedBoard)
        assertEquals(BughouseEndReason.CHECKMATE, r.reason)
    }

    @Test
    fun fallbackAiFindsImmediateDropCheckmate() {
        val s = emptyState(true)
        s.board[0][7] = 'k'
        s.board[1][6] = 'p'
        s.board[1][7] = 'p'
        s.board[1][5] = 'K'
        val board = BughouseBoard(s)
        board.addPocket(true, 'Q')
        val legal = BughouseRule.legalMoves(board)
        val win = BughouseAi.findImmediateWin(board, legal)
        assertNotNull(win)
        assertTrue(win is BughouseMove.Drop && win.type == 'Q')
        val after = board.clone()
        BughouseRule.applyMove(after, win!!)
        val res = BughouseRule.boardResult(after)
        assertNotNull(res)
        assertTrue(res!!.winnerWhite)
        assertEquals(BughouseEndReason.CHECKMATE, res.reason)
    }

    @Test
    fun deadPositionIsDrawOnlyWhenNoMatingMaterialAndPocketsEmpty() {
        val game = BughouseGame()
        game.reset(BughouseSeat.A_WHITE)
        val bare = emptyState(true)
        bare.board[7][0] = 'K'
        bare.board[0][7] = 'k'
        game.boards[0].state = bare.clone()
        game.boards[1].state = bare.clone()
        assertTrue(game.isDeadPosition())

        val loaded = BughouseGame()
        assertTrue(loaded.loadState(game.saveState()))
        val r = loaded.matchResult
        assertNotNull(r)
        assertTrue(r!!.isDraw)
        assertEquals(-1, r.winnerTeam)
        assertNull(r.winningSeat)
        assertEquals(BughouseEndReason.DEAD_POSITION, r.reason)

        game.boards[1].addPocket(false, 'P')
        assertFalse(game.isDeadPosition())
    }

    @Test
    fun deadPositionKeepsOppositeSideMinorPiecesThatCanStillMate() {
        fun gameWithWhiteMinor(square: IntArray, type: Char) = BughouseGame().apply {
            reset(BughouseSeat.A_WHITE)
            val twoBareKings = emptyState(true)
            twoBareKings.board[7][4] = 'K'
            twoBareKings.board[0][4] = 'k'
            boards[1].state = twoBareKings.clone()
            val s = twoBareKings.clone()
            s.board[square[0]][square[1]] = type
            boards[0].state = s
        }

        // 双方各一个同色格象：互相无法将杀，判死局。
        val sameColorBishops = gameWithWhiteMinor(intArrayOf(7, 2), 'B') // c1 奇色格
        sameColorBishops.boards[0].state.board[0][1] = 'b' // b8 奇色格
        assertTrue(sameColorBishops.isDeadPosition())

        // 双方各一个异色格象：守方可用象挡在王的逃格上，不能判死局。
        val oppositeColorBishops = gameWithWhiteMinor(intArrayOf(7, 2), 'B') // c1 奇色格
        oppositeColorBishops.boards[0].state.board[0][2] = 'b' // c8 偶色格
        assertFalse(oppositeColorBishops.isDeadPosition())

        // 双马/马对象：存在配合将杀，保守不判和。
        val knights = gameWithWhiteMinor(intArrayOf(7, 1), 'N')
        knights.boards[0].state.board[0][1] = 'n'
        assertFalse(knights.isDeadPosition())

        val knightVsBishop = gameWithWhiteMinor(intArrayOf(7, 1), 'N')
        knightVsBishop.boards[0].state.board[0][2] = 'b'
        assertFalse(knightVsBishop.isDeadPosition())
    }

    @Test
    fun randomPlayMaintainsPieceConservationAndFenRoundTrip() {
        val rng = kotlin.random.Random(20261222)
        var checkedMoves = 0
        repeat(6) { seedIndex ->
            val game = BughouseGame()
            game.reset(emptySet())
            for (ply in 0 until 90) {
                if (game.matchResult != null) break

                // 双盘总子力守恒：棋盘 + 两个盘共四个俘虏区始终是 64 枚。
                val total = game.boards.sumOf { b ->
                    var count = b.whitePocket.values.sum() + b.blackPocket.values.sum()
                    for (r in 0..7) for (c in 0..7) {
                        if (!ChessRule.isEmpty(b.state.board[r][c])) count++
                    }
                    count
                }
                assertEquals("seed=$seedIndex ply=$ply 总子力必须守恒", 64, total)

                for (bi in 0..1) {
                    val b = game.boards[bi]
                    val legal = BughouseRule.legalMoves(b)
                    assertEquals(BughouseRule.hasAnyLegalMove(b), legal.isNotEmpty())
                    assertEquals(BughouseRule.boardResult(b) != null, legal.isEmpty())
                    val fen = b.engineFen()
                    val round = BughouseBoard.parseFen(fen)
                    assertNotNull(round)
                    assertEquals(fen, round!!.engineFen())
                    assertEquals(b.whitePocket, round.whitePocket)
                    assertEquals(b.blackPocket, round.blackPocket)
                }

                val movable = (0..1).filter { game.legalMoves(it).isNotEmpty() }
                if (movable.isEmpty()) break
                val boardIdx = movable[rng.nextInt(movable.size)]
                val legal = game.legalMoves(boardIdx)
                val move = legal[rng.nextInt(legal.size)]
                assertTrue("seed=$seedIndex ply=$ply 随机合法着法应能落子", game.applyAiMove(boardIdx, move))
                checkedMoves++
            }
        }
        assertTrue("随机对弈应实际执行足够多的落子，实际 $checkedMoves", checkedMoves >= 200)
    }

    @Test
    fun fenParserIgnoresCrazyhousePromotionMarkers() {
        val board = BughouseBoard.parseFen(
            "4k3/8/8/8/8/8/8/4K2Q~[PPp] w - - 0 1"
        )
        assertNotNull(board)
        assertEquals('Q', board!!.state.board[7][7])
        assertEquals(2, board.whitePocket['P'])
        assertEquals(1, board.blackPocket['P'])
        // 解析后再序列化不应残留 `~`。
        assertFalse(board.engineFen().contains('~'))
    }

    @Test
    fun aiSchedulerAlternatesCalmBoardsWithoutLosingUrgentPriority() {
        val calmS = emptyState(true)
        calmS.board[7][4] = 'K'
        calmS.board[0][4] = 'k'
        val calmBoard = BughouseBoard(calmS)
        val boards = arrayOf(calmBoard, calmBoard.clone())
        val aiTurns = booleanArrayOf(true, true)

        // 默认及未指定时保留旧行为：主盘底分高优先。
        assertEquals(
            0,
            BughouseAi.chooseMostUrgentAiBoard(boards, aiTurns, booleanArrayOf(false, false))
        )
        // 刚在 board0 走完 AI 后，普通局面改让 board1 优先，避免另一盘被饿死。
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                boards, aiTurns, booleanArrayOf(false, false), deprioritizeBoard = 0
            )
        )
        // 刚在 board1 走完 AI 后，下一轮优先回 board0。
        assertEquals(
            0,
            BughouseAi.chooseMostUrgentAiBoard(
                boards, aiTurns, booleanArrayOf(false, false), deprioritizeBoard = 1
            )
        )

        // 紧急分（一步杀 +1000）远大于 15 分公平扣分，故意延后也不应错过。
        val mateS = emptyState(true)
        mateS.board[0][7] = 'k'
        mateS.board[1][6] = 'p'
        mateS.board[1][7] = 'p'
        mateS.board[1][5] = 'K'
        val mateBoard = BughouseBoard(mateS)
        mateBoard.addPocket(true, 'Q')
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(calmBoard, mateBoard),
                aiTurns,
                booleanArrayOf(false, false),
                deprioritizeBoard = 1
            )
        )
    }

    @Test
    fun teamPlannerFindsTransferComboThatGivesPartnerDropMate() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[3][3] = 'P' // d5 白兵，可吃 e6 黑后
        s.board[2][4] = 'q' // e6 黑后
        s.board[0][7] = 'k' // h8 黑王
        val board = BughouseBoard(s)

        val ps = emptyState(false) // 搭档执黑，轮到黑走
        ps.board[6][2] = 'k' // c2 黑王
        ps.board[7][0] = 'K' // a1 白王
        ps.board[6][0] = 'P' // a2 白兵
        ps.board[6][1] = 'P' // b2 白兵
        val partner = BughouseBoard(ps)
        assertNull(BughouseAi.findImmediateWin(partner, BughouseRule.legalMoves(partner)))

        val expected = BughouseMove.Normal(ChessMove(3, 3, 2, 4)) // dxe6 吃后传给搭档
        val legal = BughouseRule.legalMoves(board)
        assertTrue(expected in legal)
        assertEquals(expected, BughouseAi.findPartnerComboWin(board, legal, partner))
        assertEquals(expected, BughouseAi.findTeamImmediateWin(board, legal, partner))

        // 验证搭档拿到黑后后确实能 Qb1#。
        val partnerAfter = partner.clone()
        partnerAfter.addPocket(false, 'Q')
        assertNotNull(BughouseAi.findImmediateWin(partnerAfter, BughouseRule.legalMoves(partnerAfter)))
    }

    @Test
    fun transferComboRejectedWhenOwnBoardAllowsOpponentMateInOne() {
        val s = emptyState(true)
        s.board[7][7] = 'K' // h1 白王
        s.board[6][6] = 'P' // g2
        s.board[6][7] = 'P' // h2
        s.board[6][5] = 'k' // f2 黑王
        s.board[5][0] = 'r' // a3 黑车，白走完后 Ra1#
        s.board[3][3] = 'P' // d5 白兵
        s.board[2][4] = 'q' // e6 黑后
        val board = BughouseBoard(s)

        val ps = emptyState(false)
        ps.board[6][2] = 'k'
        ps.board[7][0] = 'K'
        ps.board[6][0] = 'P'
        ps.board[6][1] = 'P'
        val partner = BughouseBoard(ps)
        val legal = BughouseRule.legalMoves(board)
        assertTrue(BughouseMove.Normal(ChessMove(3, 3, 2, 4)) in legal)
        // dxe6 虽然能传后给搭档空投杀，但白走完后黑车 Ra1# 会先结束整队，不能用。
        assertNull(BughouseAi.findPartnerComboWin(board, legal, partner))
    }

    @Test
    fun partnerRescueCaptureOverrideEngineQuietMove() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[3][4] = 'P' // e5 白兵
        s.board[2][3] = 'n' // d6 黑马，可被 exd6 吃
        val board = BughouseBoard(s)

        val ps = emptyState(false) // 搭档执黑，轮到黑走且被将军
        ps.board[0][7] = 'k' // h8 黑王
        ps.board[1][6] = 'p' // g7 黑兵，只剩 Kh7 一个应手
        ps.board[0][0] = 'R' // a8 白车横将
        ps.board[1][5] = 'K' // f7 白王
        val partner = BughouseBoard(ps)
        assertEquals(1, BughouseRule.legalMoves(partner).size)

        val rescue = BughouseMove.Normal(ChessMove(3, 4, 2, 3)) // exd6，送马给搭档
        val legal = BughouseRule.legalMoves(board)
        assertEquals(rescue, BughouseAi.findPartnerRescueCapture(board, legal, partner))

        val engineQuiet = BughouseMove.Normal(ChessMove(7, 0, 7, 1)) // Kb1，合法但没传子
        assertTrue(engineQuiet in legal)
        assertEquals(rescue, BughouseAi.refineEngineMove(board, legal, partner, engineQuiet))
        // 引擎自己走的就是解围吃子时不替换。
        assertEquals(rescue, BughouseAi.refineEngineMove(board, legal, partner, rescue))
        // MultiPV 候选里有救急吃子时，应用层优先从候选中选它；正常局面保持引擎顺序。
        assertEquals(
            rescue,
            BughouseAi.chooseFromEngineCandidates(board, legal, partner, listOf(engineQuiet, rescue))
        )
        assertEquals(
            engineQuiet,
            BughouseAi.chooseFromEngineCandidates(board, legal, partner, listOf(engineQuiet))
        )

        val safePartnerState = emptyState(false)
        safePartnerState.board[0][7] = 'k'
        safePartnerState.board[7][0] = 'K'
        val safePartner = BughouseBoard(safePartnerState)
        assertNull(BughouseAi.findPartnerRescueCapture(board, legal, safePartner))
        assertEquals(engineQuiet, BughouseAi.refineEngineMove(board, legal, safePartner, engineQuiet))
        assertEquals(
            engineQuiet,
            BughouseAi.chooseFromEngineCandidates(
                board, legal, safePartner, listOf(engineQuiet, rescue)
            )
        )
    }

    @Test
    fun fallbackChooseMovePrefersImmediateDropCheckmate() {
        val s = emptyState(true)
        s.board[0][7] = 'k'
        s.board[1][6] = 'p'
        s.board[1][7] = 'p'
        s.board[1][5] = 'K'
        val board = BughouseBoard(s)
        board.addPocket(true, 'Q')
        val legal = BughouseRule.legalMoves(board)
        val move = BughouseAi.chooseMove(board, legal)
        assertNotNull(move)
        assertTrue("move=$move", move is BughouseMove.Drop && move.type == 'Q')
    }

    @Test
    fun aiSchedulerPrioritizesTeamWinThenUrgentPartnerBoard() {
        val s0 = emptyState(true)
        s0.board[7][0] = 'K'
        s0.board[0][7] = 'k'
        val b0 = BughouseBoard(s0)

        // 搭档盘（board 1）我方 AI 有一步空投杀，即使主盘也轮到 AI，必须先走搭档盘。
        val mateState = emptyState(true)
        mateState.board[0][7] = 'k'
        mateState.board[1][6] = 'p'
        mateState.board[1][7] = 'p'
        mateState.board[1][5] = 'K'
        val mateBoard = BughouseBoard(mateState)
        mateBoard.addPocket(true, 'Q')
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(b0, mateBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, true)
            )
        )

        // 搭档盘我方被将军，虽无一步杀，也应先解围。
        val checkState = emptyState(false)
        checkState.board[0][7] = 'k'
        checkState.board[0][0] = 'R'
        checkState.board[7][0] = 'K'
        val checkBoard = BughouseBoard(checkState)
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(b0, checkBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, true)
            )
        )

        // 普通局面保持主盘优先，玩家落子后尽快得到应手。
        val calmState = emptyState(true)
        calmState.board[7][0] = 'K'
        calmState.board[0][7] = 'k'
        val calmBoard = BughouseBoard(calmState)
        assertEquals(
            0,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(b0, calmBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, true)
            )
        )
    }

    @Test
    fun engineCandidateAvoidsFeedingOpponentPartnerImmediateDropMate() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[0][3] = 'r' // d8 黑车
        s.board[3][3] = 'Q' // d5 白后，当前被黑车对准
        val board = BughouseBoard(s)

        // 对手搭档（另一盘执白）轮到走，拿到一枚白后即可空投杀。
        val ps = emptyState(true)
        ps.board[0][7] = 'k'
        ps.board[1][6] = 'p'
        ps.board[1][7] = 'p'
        ps.board[1][5] = 'K'
        val partnerBoard = BughouseBoard(ps)

        val quiet = BughouseMove.Normal(ChessMove(7, 0, 7, 1)) // Kb1，白后仍留在 d5
        val escape = BughouseMove.Normal(ChessMove(3, 3, 3, 0)) // Qa5，白后逃离黑车
        val legal = BughouseRule.legalMoves(board)
        assertTrue(quiet in legal)
        assertTrue(escape in legal)

        assertTrue(BughouseAi.opponentCanWinViaTransferAfter(board, quiet, partnerBoard))
        assertFalse(BughouseAi.opponentCanWinViaTransferAfter(board, escape, partnerBoard))
        assertEquals(
            escape,
            BughouseAi.chooseFromEngineCandidates(
                board, legal, partnerBoard, listOf(quiet, escape)
            )
        )
    }

    @Test
    fun partnerRescueHandlesUnavoidableMateThreatWithoutCheck() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[3][4] = 'P' // e5 白兵
        s.board[2][3] = 'n' // d6 黑马，可被 exd6 吃
        val board = BughouseBoard(s)

        // 搭档（黑）未被将军，但白车准备 Ra8#；黑方现有唯一走法 Kg8 也挡不住，
        // 只有拿到新棋子后空投到第 8 横线封住底线才能解围。
        val ps = emptyState(false)
        ps.board[0][7] = 'k' // h8 黑王
        ps.board[1][6] = 'p' // g7 黑兵，被白象堵住
        ps.board[7][0] = 'R' // a1 白车，威胁 Ra8#
        ps.board[2][6] = 'B' // g6 白象，控制 h7/f7
        ps.board[6][1] = 'K' // b2 白王
        val partner = BughouseBoard(ps)
        assertFalse(ChessRule.inCheck(partner.state, false))
        assertEquals(1, BughouseRule.legalMoves(partner).size)

        val rescue = BughouseMove.Normal(ChessMove(3, 4, 2, 3)) // exd6，送马给搭档空投挡底线
        val legal = BughouseRule.legalMoves(board)
        assertEquals(rescue, BughouseAi.findPartnerRescueCapture(board, legal, partner))

        val quiet = BughouseMove.Normal(ChessMove(7, 0, 7, 1)) // Kb1，不传子
        assertTrue(quiet in legal)
        assertEquals(rescue, BughouseAi.refineEngineMove(board, legal, partner, quiet))
        assertEquals(
            rescue,
            BughouseAi.chooseFromEngineCandidates(board, legal, partner, listOf(quiet, rescue))
        )
    }

    @Test
    fun fallbackAiTwoPlyAvoidsLosingRookForDefendedPawn() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[0][3] = 'r' // d8 黑车
        s.board[2][3] = 'p' // d6 黑兵，有黑车保护
        s.board[3][3] = 'R' // d5 白车
        val board = BughouseBoard(s)
        val badCapture = BughouseMove.Normal(ChessMove(3, 3, 2, 3)) // Rxd6，会被 Rxd6 吃回
        val legal = BughouseRule.legalMoves(board)
        assertTrue(badCapture in legal)

        val move = BughouseAi.chooseMove(board, legal)
        assertNotNull(move)
        assertTrue(move!! in legal)
        assertTrue("不应选择白送车的 Rxd6，实际=$move", move != badCapture)
    }

    @Test
    fun refineEngineMoveKeepsStrongerRescueOverWeakTransferCapture() {
        val s = emptyState(true)
        s.board[7][0] = 'K' // a1 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[3][4] = 'P' // e5 白兵
        s.board[2][3] = 'p' // d6 黑兵，可被 exd6 吃
        s.board[2][5] = 'n' // f6 黑马，可被 exf6 吃
        val board = BughouseBoard(s)

        // 搭档执黑且未被将军，但白方威胁 Nf7#；黑方现有走法都防不住。
        // 吃兵传给黑方一枚兵：虽然能形成合法空投（旧逻辑会误判为救急），
        // 但兵无法阻止 Nf7#；只有吃马传给黑方一枚马，黑方才能空投 e5 反将破解杀棋。
        val ps = emptyState(false)
        ps.board[0][7] = 'k' // h8 黑王
        ps.board[1][0] = 'p' // a7 黑兵，仅有的普通走法
        ps.board[1][4] = 'N' // e7 白马，控制 g8
        ps.board[1][7] = 'B' // h7 白象，堵住 h7 并控制 g8
        ps.board[2][6] = 'K' // g6 白王
        ps.board[3][6] = 'N' // g5 白马，威胁 Nf7#
        val partner = BughouseBoard(ps)
        assertFalse(ChessRule.inCheck(partner.state, false))

        val enginePawn = BughouseMove.Normal(ChessMove(3, 4, 2, 3)) // exd6，传兵
        val rescueKnight = BughouseMove.Normal(ChessMove(3, 4, 2, 5)) // exf6，传马
        val legal = BughouseRule.legalMoves(board)
        assertTrue(enginePawn in legal)
        assertTrue(rescueKnight in legal)

        assertEquals(rescueKnight, BughouseAi.findPartnerRescueCapture(board, legal, partner))
        assertEquals(rescueKnight, BughouseAi.refineEngineMove(board, legal, partner, enginePawn))
        assertEquals(rescueKnight, BughouseAi.refineEngineMove(board, legal, partner, rescueKnight))
        assertEquals(
            rescueKnight,
            BughouseAi.chooseFromEngineCandidates(
                board, legal, partner, listOf(enginePawn, rescueKnight)
            )
        )
        assertEquals(
            rescueKnight,
            BughouseAi.selectEngineMove(board, legal, partner, listOf(enginePawn))
        )
    }

    @Test
    fun engineCandidateSkipsImmediateOpponentMateEvenWhenIncomingEmpty() {
        val s = emptyState(true)
        s.board[7][7] = 'K' // h1 白王
        s.board[6][6] = 'P' // g2 白兵
        s.board[6][7] = 'P' // h2 白兵
        s.board[6][5] = 'k' // f2 黑王
        s.board[5][0] = 'r' // a3 黑车
        val board = BughouseBoard(s)

        // 另一盘黑方走，对手搭档（白）未轮到走，因此 incoming 为空；
        // 但当前盘走 g2-g3 后黑车 Ra1# 立刻结束整队，必须改选 h2-h3。
        val ps = emptyState(false)
        ps.board[0][7] = 'k'
        ps.board[7][0] = 'K'
        val partnerBoard = BughouseBoard(ps)

        val unsafe = BughouseMove.Normal(ChessMove(6, 6, 5, 6)) // g2-g3
        val safe = BughouseMove.Normal(ChessMove(6, 7, 5, 7)) // h2-h3
        val legal = BughouseRule.legalMoves(board)
        assertTrue(unsafe in legal)
        assertTrue(safe in legal)
        assertNull(BughouseAi.refineEngineMove(board, legal, partnerBoard, unsafe))
        assertEquals(
            safe,
            BughouseAi.chooseFromEngineCandidates(
                board, legal, partnerBoard, listOf(unsafe, safe)
            )
        )
        assertEquals(
            safe,
            BughouseAi.selectEngineMove(board, legal, partnerBoard, listOf(unsafe, safe))
        )
    }

    @Test
    fun fallbackChooseMovePrefersPartnerRescueCapture() {
        val s = emptyState(true)
        s.board[7][0] = 'K'
        s.board[0][7] = 'k'
        s.board[3][4] = 'P' // e5 白兵
        s.board[2][3] = 'n' // d6 黑马，可被 exd6 吃
        val board = BughouseBoard(s)

        val ps = emptyState(false)
        ps.board[0][7] = 'k'
        ps.board[1][6] = 'p'
        ps.board[0][0] = 'R'
        ps.board[1][5] = 'K'
        val partner = BughouseBoard(ps)

        val rescue = BughouseMove.Normal(ChessMove(3, 4, 2, 3)) // exd6，送马解围
        val legal = BughouseRule.legalMoves(board)
        assertEquals(rescue, BughouseAi.chooseMove(board, legal, partner))
    }

    @Test
    fun schedulerAlsoPrioritizesOpponentUrgencyAndKeepsPlayerTieBreak() {
        val calmS = emptyState(true)
        calmS.board[7][0] = 'K'
        calmS.board[0][7] = 'k'
        val calmBoard = BughouseBoard(calmS)

        val mateS = emptyState(true)
        mateS.board[0][7] = 'k'
        mateS.board[1][6] = 'p'
        mateS.board[1][7] = 'p'
        mateS.board[1][5] = 'K'
        val mateBoard = BughouseBoard(mateS)
        mateBoard.addPocket(true, 'Q')

        // 对手 AI（teamTurns=false）两盘同时轮到走时，也必须优先一步杀，而不是固定先走主盘。
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(calmBoard, mateBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, false)
            )
        )

        // 对手被将军同样应优先解围。
        val checkS = emptyState(false)
        checkS.board[0][7] = 'k'
        checkS.board[0][0] = 'R'
        checkS.board[7][0] = 'K'
        val checkBoard = BughouseBoard(checkS)
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(calmBoard, checkBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, false)
            )
        )

        // 对手两盘都能互相传子：board1 吃后送后给 board0，应优先走能完成配合的 board1。
        val captureS = emptyState(true)
        captureS.board[7][0] = 'K'
        captureS.board[3][3] = 'P'
        captureS.board[2][4] = 'q'
        captureS.board[0][7] = 'k'
        val captureBoard = BughouseBoard(captureS)
        val partnerS = emptyState(false)
        partnerS.board[6][2] = 'k'
        partnerS.board[7][0] = 'K'
        partnerS.board[6][0] = 'P'
        partnerS.board[6][1] = 'P'
        val partnerBoard = BughouseBoard(partnerS)
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(partnerBoard, captureBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, false)
            )
        )

        // 双方同时都有一手杀时，仍优先玩家所在队伍的 AI，避免把先后手优势让给对手。
        val opponentMate = mateBoard.clone()
        assertEquals(
            1,
            BughouseAi.chooseMostUrgentAiBoard(
                arrayOf(opponentMate, mateBoard),
                booleanArrayOf(true, true),
                booleanArrayOf(false, true)
            )
        )
    }

    @Test
    fun transferMateStillLosesEvenIfWeHaveCounterMateAfterReply() {
        val s = emptyState(true)
        s.board[7][0] = 'R' // a1 白车，之后可 Ra8#
        s.board[7][1] = 'Q' // b1 白后，会被黑马吃
        s.board[6][1] = 'K' // b2 白王
        s.board[2][6] = 'B' // g6 白象，控制 h7
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][6] = 'p' // g7 黑兵
        s.board[5][2] = 'n' // c3 黑马，可 Nxb1 吃后
        val board = BughouseBoard(s)

        // 对手搭档（白）轮走，拿到一枚白后即可 Qg8#。
        val ps = emptyState(true)
        ps.board[0][7] = 'k'
        ps.board[1][6] = 'p'
        ps.board[1][7] = 'p'
        ps.board[1][5] = 'K'
        val partner = BughouseBoard(ps)

        val quiet = BughouseMove.Normal(ChessMove(6, 1, 6, 2)) // Kb2-c2，白后仍留在 b1
        val legal = BughouseRule.legalMoves(board)
        assertTrue(quiet in legal)

        // 黑 Nxb1 后，白确实有 Ra8# 一步反杀；但对手搭档在自己的盘上马上能空投杀，
        // 不能把“我方下一手反杀”当作安全，双盘独立行棋下仍应判定为对手传子杀。
        assertTrue(BughouseAi.opponentCanWinViaTransferAfter(board, quiet, partner))
    }

    @Test
    fun engineSelectionNeverReplacesImmediateMateWithRescue() {
        val s = emptyState(true)
        s.board[1][5] = 'K' // f7 白王
        s.board[0][7] = 'k' // h8 黑王
        s.board[1][6] = 'p' // g7 黑兵
        s.board[1][7] = 'p' // h7 黑兵
        s.board[3][4] = 'P' // e5 白兵
        s.board[2][3] = 'r' // d6 黑车，可被 exd6 吃来救搭档
        val board = BughouseBoard(s)
        board.addPocket(true, 'Q')

        val ps = emptyState(false)
        ps.board[0][7] = 'k'
        ps.board[1][6] = 'p'
        ps.board[0][0] = 'R'
        ps.board[1][5] = 'K'
        val partner = BughouseBoard(ps)

        val winning = BughouseMove.Drop('Q', 0, 6) // Qg8#
        val rescue = BughouseMove.Normal(ChessMove(3, 4, 2, 3)) // exd6，送车解围
        val legal = BughouseRule.legalMoves(board)
        assertTrue(winning in legal)
        assertTrue(rescue in legal)

        assertEquals(
            winning,
            BughouseAi.selectEngineMove(board, legal, partner, listOf(rescue, winning))
        )
        assertEquals(
            winning,
            BughouseAi.selectEngineMove(board, legal, partner, listOf(winning, rescue))
        )
        assertEquals(
            winning,
            BughouseAi.chooseFromEngineCandidates(board, legal, partner, listOf(rescue, winning))
        )
        assertEquals(winning, BughouseAi.refineEngineMove(board, legal, partner, winning))
    }

    @Test
    fun eachSeatCanIndependentlyBeHumanOrComputerAndPersists() {
        val seats = setOf(BughouseSeat.B_WHITE, BughouseSeat.A_BLACK)
        val game = BughouseGame()
        game.reset(seats)
        assertEquals(seats, game.humanSeats)
        assertTrue(game.isHumanSeat(BughouseSeat.B_WHITE))
        assertTrue(game.isComputerSeat(BughouseSeat.A_WHITE))
        assertFalse(game.isHumanTurn(0))
        assertTrue(game.isAiTurn(0))
        assertTrue(game.isHumanTurn(1))
        assertFalse(game.isAiTurn(1))

        val whiteE4 = BughouseMove.Normal(ChessMove(6, 4, 4, 4))
        assertFalse(game.playHumanMove(0, whiteE4)) // 主盘白方是电脑
        assertTrue(game.applyAiMove(0, whiteE4))
        assertTrue(game.isHumanTurn(0)) // 轮到主盘黑方真人
        assertTrue(game.hasAnyHumanTurn())
        assertEquals(BughouseSeat.A_BLACK, game.sideToMove(0))

        assertTrue(game.playHumanMove(1, whiteE4)) // 副盘白方真人落子
        assertTrue(game.canUndoHuman())
        // 悔棋撤销最近一手真人落子（副盘白方），之前主盘电脑的应手保留。
        assertTrue(game.undoHuman())
        assertEquals(BughouseSeat.B_WHITE, game.sideToMove(1))
        assertEquals(BughouseSeat.A_BLACK, game.sideToMove(0))

        assertTrue(game.playHumanMove(1, whiteE4))
        val saved = game.saveState()
        val loaded = BughouseGame()
        assertTrue(loaded.loadState(saved))
        assertEquals(seats, loaded.humanSeats)
        assertTrue(loaded.isHumanTurn(0))
        assertTrue(loaded.isAiTurn(1))
    }

    @Test
    fun blackSeatOnPartnerBoardCanBeSoleHuman() {
        val game = BughouseGame()
        game.reset(setOf(BughouseSeat.B_BLACK))
        assertEquals(setOf(BughouseSeat.B_BLACK), game.humanSeats)
        assertTrue(game.isAiTurn(0))
        assertTrue(game.isAiTurn(1))
        assertFalse(game.hasAnyHumanTurn())

        val whiteE4 = BughouseMove.Normal(ChessMove(6, 4, 4, 4))
        assertTrue(game.applyAiMove(1, whiteE4))
        assertTrue(game.isHumanTurn(1))
        assertFalse(game.isHumanTurn(0))
        val blackE5 = BughouseMove.Normal(ChessMove(1, 4, 3, 4))
        assertTrue(game.playHumanMove(1, blackE5))
        assertEquals(BughouseSeat.B_WHITE, game.sideToMove(1))
        assertTrue(game.isAiTurn(1))
    }

    @Test
    fun allComputerAndAllHumanConfigurationsAreValid() {
        val game = BughouseGame()
        game.reset(emptySet())
        assertTrue(game.humanSeats.isEmpty())
        assertFalse(game.hasAnyHumanTurn())
        assertTrue(game.isAiTurn(0))
        assertTrue(game.isAiTurn(1))
        val whiteE4 = BughouseMove.Normal(ChessMove(6, 4, 4, 4))
        assertFalse(game.playHumanMove(0, whiteE4))
        assertTrue(game.applyAiMove(0, whiteE4))
        assertTrue(game.saveState().startsWith("H:|"))
        val loaded = BughouseGame()
        assertTrue(loaded.loadState(game.saveState()))
        assertTrue(loaded.humanSeats.isEmpty())
        assertTrue(loaded.isAiTurn(0))
        assertTrue(loaded.isAiTurn(1))

        val all = BughouseSeat.values().toSet()
        game.reset(all)
        assertEquals(all, game.humanSeats)
        assertTrue(game.isHumanTurn(0))
        assertTrue(game.isHumanTurn(1))
        assertTrue(game.playHumanMove(0, whiteE4))
        assertTrue(game.playHumanMove(1, whiteE4))
        assertFalse(game.isAiTurn(0)) // 主盘轮到黑方，也是真人
        assertFalse(game.isAiTurn(1))
    }

    @Test
    fun seatEncodingRoundTripsAndRejectsInvalidData() {
        val all = BughouseSeat.values().toSet()
        assertEquals("", BughouseSeat.encodeSeats(emptySet()))
        assertEquals(emptySet<BughouseSeat>(), BughouseSeat.decodeSeats(""))
        assertEquals(all, BughouseSeat.decodeSeats(BughouseSeat.encodeSeats(all)))
        assertEquals(
            setOf(BughouseSeat.B_BLACK, BughouseSeat.A_WHITE),
            BughouseSeat.decodeSeats("A_WHITE,B_BLACK")
        )
        assertNull(BughouseSeat.decodeSeats(null))
        assertNull(BughouseSeat.decodeSeats("A_WHITE,NOT_A_SEAT"))
        assertNull(BughouseSeat.decodeSeats("A_WHITE,,B_WHITE"))
    }

    @Test
    fun legacySingleSeatSaveFormatStillLoads() {
        val b0 = BughouseBoard()
        val b1 = BughouseBoard()
        val legacy = "A_BLACK|${b0.engineFen()}|${b1.engineFen()}"
        val game = BughouseGame()
        assertTrue(game.loadState(legacy))
        assertEquals(setOf(BughouseSeat.A_BLACK), game.humanSeats)
        assertEquals(BughouseSeat.A_BLACK, game.humanSeat)
        assertFalse(game.isHumanTurn(0)) // 初始白方走，A_BLACK 是黑方电脑
        assertTrue(game.isAiTurn(0))
        assertFalse(game.isHumanTurn(1)) // 副盘白方属于搭档电脑
    }

    @Test
    fun switchingSeatOwnershipMidgameKeepsBoardHistoryAndUndo() {
        val game = BughouseGame()
        game.reset(setOf(BughouseSeat.A_WHITE))
        val e4 = BughouseMove.Normal(ChessMove(6, 4, 4, 4))
        val d5 = BughouseMove.Normal(ChessMove(1, 3, 3, 3))
        val exd5 = BughouseMove.Normal(ChessMove(4, 4, 3, 3))
        assertTrue(game.playHumanMove(0, e4))
        assertTrue(game.applyAiMove(0, d5))
        assertTrue(game.playHumanMove(0, exd5))
        val fen0 = game.boards[0].engineFen()
        val fen1 = game.boards[1].engineFen()
        val log = game.moveLog.toList()
        val transfer = game.lastTransfer
        assertNotNull("吃子应传给搭档", transfer)
        assertEquals(BughouseSeat.B_BLACK, transfer!!.to)
        assertEquals(BughouseSeat.A_BLACK, game.sideToMove(0))

        // 真人 -> 电脑：只改控制权，棋盘、俘虏区、走子记录、悔棋历史都保留。
        game.updateHumanSeats(emptySet())
        assertEquals(emptySet<BughouseSeat>(), game.humanSeats)
        assertEquals(fen0, game.boards[0].engineFen())
        assertEquals(fen1, game.boards[1].engineFen())
        assertEquals(log, game.moveLog)
        assertEquals(transfer, game.lastTransfer)
        assertTrue(game.isAiTurn(0))
        assertFalse(game.isHumanTurn(0))
        assertTrue(game.canUndoHuman())
        assertTrue(game.saveState().startsWith("H:|"))

        // 电脑 -> 真人：当前轮到主盘黑方，切回真人后可以直接继续走棋。
        game.updateHumanSeats(setOf(BughouseSeat.A_BLACK))
        assertTrue(game.isHumanTurn(0))
        assertFalse(game.isAiTurn(0))
        val blackReply = game.legalMoves(0).firstOrNull { it is BughouseMove.Normal }
        assertNotNull(blackReply)
        assertTrue(game.playHumanMove(0, blackReply!!))
        assertTrue("切换座位后仍可悔棋", game.undoHuman())
        assertEquals(fen0, game.boards[0].engineFen())
        assertEquals(fen1, game.boards[1].engineFen())

        // 再切回旧的真人配置，存档应保存新座位并完整还原局面。
        game.updateHumanSeats(setOf(BughouseSeat.A_WHITE))
        assertEquals(setOf(BughouseSeat.A_WHITE), game.humanSeats)
        assertTrue(game.isAiTurn(0))
        val saved = game.saveState()
        val loaded = BughouseGame()
        assertTrue(loaded.loadState(saved))
        assertEquals(setOf(BughouseSeat.A_WHITE), loaded.humanSeats)
        assertEquals(fen0, loaded.boards[0].engineFen())
        assertEquals(fen1, loaded.boards[1].engineFen())
        assertTrue(loaded.isAiTurn(0))
    }
}