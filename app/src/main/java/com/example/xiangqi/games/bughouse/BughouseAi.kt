package com.example.xiangqi.games.bughouse

import com.example.xiangqi.games.chess.ChessRule

/**
 * Bughouse 应用层团队 AI：Fairy-Stockfish 只按单盘 crazyhouse 搜索，看不到搭档盘，
 * 因此这里专门补引擎做不到的跨盘工作：
 *  - 一步将死/困毙（含空投）；
 *  - 吃子传给搭档后，搭档立刻能用新空投完成将死/困毙（传子杀棋）；
 *  - 搭档被将军、合法应手很少且没有可空投棋子时，优先吃子送子让其空投解围；
 *  - 引擎不可用时的保底选着。
 *
 * 所有“对手无棋可走”的判断都必须使用 [BughouseRule.hasAnyLegalMove]，
 * 因为 Bughouse 的俘虏区空投也算合法着法。
 */
object BughouseAi {

    private const val RESCUE_NONE = 0
    private const val RESCUE_CHECK = 1
    private const val RESCUE_MATE_THREAT = 2

    /**
     * 双盘 AI 调度：当两盘同时轮到 AI 时，决定先算哪一盘。
     *
     * 优先级：
     *  1. 当前盘有一步杀（整场立即结束）；双方都有一手杀时优先我方队伍；
     *  2. 能传子给搭档，且搭档盘已轮到走（传完即可下一步杀）；
     *  3. 当前盘被将军（先解围）；应手很少时略加权；
     *  4. 其余保持主盘优先，保证玩家落子后尽快得到应手。
     *
     * 对手 AI 同样需要检测一步杀/传子配合/将军，否则两盘同时轮到对手时会因为
     * 固定先走主盘而错过立即结束比赛的机会；`teamTurns` 仅用于双方都有紧急着法时
     * 优先考虑玩家所在队伍。
     *
     * @param deprioritizeBoard 上一手刚走完的电脑棋盘（-1 表示无）。只在普通局面扣 15 分，
     *   避免一盘全是电脑时永远以主盘 20>10 的底分把另一盘的 AI 饿死；不影响一步杀/救急等紧急分。
     */
    fun chooseMostUrgentAiBoard(
        boards: Array<BughouseBoard>,
        aiTurns: BooleanArray,
        teamTurns: BooleanArray,
        deprioritizeBoard: Int = -1
    ): Int {
        var best = -1
        var bestScore = Int.MIN_VALUE
        for (i in boards.indices) {
            if (!aiTurns[i]) continue
            val board = boards[i]
            val legal = BughouseRule.legalMoves(board)
            if (legal.isEmpty()) continue
            val ownTeam = teamTurns.getOrElse(i) { false }
            val partnerReady = aiTurns.getOrElse(1 - i) { false } ||
                teamTurns.getOrElse(1 - i) { false }
            var score = if (i == 0) 20 else 10
            if (i == deprioritizeBoard) score -= 15
            when {
                findImmediateWin(board, legal) != null ->
                    score += if (ownTeam) 2000 else 1000
                partnerReady && findPartnerComboWin(board, legal, boards[1 - i]) != null ->
                    score += if (ownTeam) 500 else 400
                ChessRule.inCheck(board.state, board.state.whiteToMove) -> {
                    score += 100
                    if (legal.size <= 4) score += 20
                }
            }
            if (score > bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    fun chooseMove(
        board: BughouseBoard,
        legal: List<BughouseMove> = BughouseRule.legalMoves(board),
        partnerBoard: BughouseBoard? = null
    ): BughouseMove? {
        if (legal.isEmpty()) return null
        // 保底 AI 也维持团队最高优先级：当前盘/传子一步杀 > 搭档救急 > 静态两层评估。
        findTeamImmediateWin(board, legal, partnerBoard)?.let { return it }
        if (partnerBoard != null) {
            findPartnerRescueCapture(board, legal, partnerBoard)?.let { return it }
        }
        val partnerWhite = !board.state.whiteToMove
        val partnerDanger = if (partnerBoard != null) {
            partnerDangerScore(partnerBoard, partnerWhite)
        } else 0
        val scored = legal.map { it to scoreMove(board, it, partnerBoard, partnerDanger) }
            .sortedByDescending { it.second }
        // 在静态评分靠前的几手里做简单两层评估：先排除会立刻送整队输的着法，
        // 再扣掉对手下一步能吃到的大子，尽量做到“不白送子、不送杀”。
        val incoming = if (partnerBoard != null) {
            incomingWinningTypes(partnerBoard, board.state.whiteToMove)
        } else emptySet()
        val candidates = scored.take(8)
        var best: BughouseMove? = null
        var bestValue = Int.MIN_VALUE
        for ((move, rootScore) in candidates) {
            if (allowsOpponentTeamWin(board, move, partnerBoard, incoming)) continue
            val value = fallbackTwoPlyValue(board, move, rootScore)
            if (value > bestValue) {
                bestValue = value
                best = move
            }
        }
        if (best != null) return best
        // 前 8 手全都会送杀时，继续在剩余着法里找一个安全的，而不是明知会输仍硬走。
        for ((move, _) in scored.drop(candidates.size)) {
            if (allowsOpponentTeamWin(board, move, partnerBoard, incoming)) continue
            return move
        }
        // 所有候选都无法避免立刻丢分时，仍返回静态首选，保证总有一手可走。
        return candidates.firstOrNull()?.first
    }

    /**
     * 查找一步立即将死或困毙对手的着法（包括空投）。
     * 引擎单盘搜索看不到搭档盘，但当前棋盘的即时杀棋对 Bughouse 同样是绝对优先。
     */
    fun findImmediateWin(board: BughouseBoard, legal: List<BughouseMove>): BughouseMove? {
        for (move in legal) {
            if (isImmediateWin(board, move)) return move
        }
        return null
    }

    /** 单盘着法是否直接以将死/困毙结束当前盘（空投杀也算）。 */
    private fun isImmediateWin(board: BughouseBoard, move: BughouseMove): Boolean {
        val moverWhite = board.state.whiteToMove
        val after = board.clone()
        BughouseRule.applyMove(after, move)
        val result = BughouseRule.boardResult(after) ?: return false
        return result.winnerWhite == moverWhite
    }

    /**
     * 团队一步杀：先看当前盘自己能否一步结束，再看“吃子传给搭档，让搭档立刻一步结束”。
     */
    fun findTeamImmediateWin(
        board: BughouseBoard,
        legal: List<BughouseMove> = BughouseRule.legalMoves(board),
        partnerBoard: BughouseBoard? = null
    ): BughouseMove? {
        findImmediateWin(board, legal)?.let { return it }
        if (partnerBoard != null) {
            findPartnerComboWin(board, legal, partnerBoard)?.let { return it }
        }
        return null
    }

    /**
     * 传子杀棋：当前盘吃子后把棋子送进搭档口袋；如果搭档正好轮到走，并且这枚新棋子
     * 让搭档出现一步将死/困毙（通常是空投杀），优先选择这步。
     *
     * 若当前盘走完后对手能立刻一步杀我，则不算有效配合（整队会在搭档出手前输掉）。
     */
    fun findPartnerComboWin(
        board: BughouseBoard,
        legal: List<BughouseMove> = BughouseRule.legalMoves(board),
        partnerBoard: BughouseBoard
    ): BughouseMove? {
        val white = board.state.whiteToMove
        val partnerWhite = !white
        if (partnerBoard.state.whiteToMove != partnerWhite) return null
        // 搭档原本就有一手杀，不需要靠这步传子制造 combo。
        if (findImmediateWin(partnerBoard, BughouseRule.legalMoves(partnerBoard)) != null) return null

        var best: BughouseMove? = null
        var bestScore = Int.MIN_VALUE
        val partnerDanger = partnerDangerScore(partnerBoard, partnerWhite)
        for (move in legal) {
            val captured = captureTypeOf(board, move) ?: continue
            val afterBoard = board.clone()
            BughouseRule.applyMove(afterBoard, move)
            if (BughouseRule.boardResult(afterBoard) != null) continue
            // 搭档原本已有同类型俘虏时，再传一枚不会产生新的空投落点。
            if ((partnerBoard.pocket(partnerWhite)[captured] ?: 0) > 0) continue
            val partnerAfter = partnerBoard.clone()
            partnerAfter.addPocket(partnerWhite, captured)
            if (!hasImmediateDropWin(partnerAfter, captured)) continue
            if (opponentCanWinImmediately(afterBoard)) continue
            val score = scoreMove(board, move, partnerBoard, partnerDanger)
            if (score > bestScore) {
                bestScore = score
                best = move
            }
        }
        return best
    }

    /**
     * 在 Fairy 给出的前几个候选着法中做 Bughouse 重排：
     *  - 搭档处于救急局面时，优先挑选其中能传子让搭档获得合法空投解围的一手；
     *  - 其他情况保持引擎原始顺序，避免用应用层粗糙评估覆盖引擎棋力。
     */
    fun chooseFromEngineCandidates(
        board: BughouseBoard,
        legal: List<BughouseMove>,
        partnerBoard: BughouseBoard?,
        candidates: List<BughouseMove>
    ): BughouseMove? {
        if (candidates.isEmpty()) return null
        val valid = candidates.filter { it in legal }
        if (valid.isEmpty()) return null
        // 一手将死/困毙绝对优先，不能被搭档救急逻辑覆盖。
        valid.firstOrNull { isImmediateWin(board, it) }?.let { return it }
        if (partnerBoard != null) {
            val mode = rescueMode(board, partnerBoard)
            if (mode != RESCUE_NONE) {
                val partnerWhite = !board.state.whiteToMove
                var basic: BughouseMove? = null
                for (candidate in valid) {
                    val strength = rescueStrength(board, candidate, partnerBoard, partnerWhite, mode)
                    if (strength >= 2) return candidate
                    if (strength == 1 && basic == null) basic = candidate
                }
                if (basic != null) return basic
            }
        }
        // 引擎看不到另一盘：如果某一手会让对手当前盘一步杀，或让对手吃子传给搭档后
        // 立刻空投杀，只要还有安全候选就排在前面。即使 incoming 为空，
        // 也必须过滤对手当前盘的一步杀，避免把 MultiPV 里后面的安全候选浪费掉。
        if (partnerBoard != null) {
            val incoming = incomingWinningTypes(partnerBoard, board.state.whiteToMove)
            val safe = valid.firstOrNull {
                !allowsOpponentTeamWin(board, it, partnerBoard, incoming)
            }
            if (safe != null) return safe
        }
        return valid.first()
    }

    /**
     * Activity 使用的组合入口：一次决策只计算一次救急模式和 incoming 传子杀类型，
     * 把“候选择优、跨盘安全过滤、救急纠偏”合并完成，避免重复做昂贵的搭档盘搜索。
     * 返回 null 表示没有安全的引擎候选，由调用方退回 [chooseMove] 保底。
     */
    fun selectEngineMove(
        board: BughouseBoard,
        legal: List<BughouseMove>,
        partnerBoard: BughouseBoard?,
        candidates: List<BughouseMove>
    ): BughouseMove? {
        val valid = candidates.filter { it in legal }
        if (valid.isEmpty()) return null
        // 候选里有一步将死/困毙时直接落子结束对局，救急/安全过滤都必须让位。
        valid.firstOrNull { isImmediateWin(board, it) }?.let { return it }
        if (partnerBoard == null) return valid.first()
        val mode = rescueMode(board, partnerBoard)
        val partnerWhite = !board.state.whiteToMove
        val incomingLazy = lazy { incomingWinningTypes(partnerBoard, board.state.whiteToMove) }

        // 1. 候选里的救急着法：强救急优先，否则先记住第一个基础救急。
        var basic: BughouseMove? = null
        if (mode != RESCUE_NONE) {
            for (candidate in valid) {
                val strength = rescueStrength(board, candidate, partnerBoard, partnerWhite, mode)
                if (strength >= 2) return candidate
                if (strength == 1 && basic == null) basic = candidate
            }
        }
        // 2. 全量合法着法里的最佳救急，用于补足 MultiPV 没覆盖到或强度更高的救急吃子。
        val bestRescue = if (mode != RESCUE_NONE) {
            findPartnerRescueCaptureWithMode(board, legal, partnerBoard, mode)
        } else null
        if (basic != null) {
            if (bestRescue != null &&
                rescueStrength(board, bestRescue, partnerBoard, partnerWhite, mode) > 1
            ) {
                return bestRescue
            }
            return basic
        }
        // 3. 按引擎顺序挑第一个不会立刻送整队输的候选；全量救急更强时替换。
        val safe = valid.firstOrNull {
            !allowsOpponentTeamWin(board, it, partnerBoard, incomingLazy.value)
        }
        if (safe != null) {
            if (bestRescue != null) {
                val safeStrength = rescueStrength(board, safe, partnerBoard, partnerWhite, mode)
                val rescueStrength = rescueStrength(board, bestRescue, partnerBoard, partnerWhite, mode)
                if (rescueStrength > safeStrength) return bestRescue
            }
            return safe
        }
        // 4. 引擎候选全都会送杀：有安全救急就救急，否则交给保底 AI。
        return bestRescue
    }

    /**
     * 搭档救急：搭档正被将军、当前轮到搭档走，合法应手很少且缺空投资源时，
     * 找一步吃子传给搭档，让搭档立刻多出一个合法空投挡将/解将。
     */
    fun findPartnerRescueCapture(
        board: BughouseBoard,
        legal: List<BughouseMove> = BughouseRule.legalMoves(board),
        partnerBoard: BughouseBoard
    ): BughouseMove? {
        val mode = rescueMode(board, partnerBoard)
        if (mode == RESCUE_NONE) return null
        return findPartnerRescueCaptureWithMode(board, legal, partnerBoard, mode)
    }

    private fun findPartnerRescueCaptureWithMode(
        board: BughouseBoard,
        legal: List<BughouseMove>,
        partnerBoard: BughouseBoard,
        mode: Int
    ): BughouseMove? {
        val partnerWhite = !board.state.whiteToMove
        val partnerDanger = partnerDangerScore(partnerBoard, partnerWhite)
        var best: BughouseMove? = null
        var bestScore = Int.MIN_VALUE
        var bestStrength = 0
        for (move in legal) {
            val strength = rescueStrength(board, move, partnerBoard, partnerWhite, mode)
            if (strength == 0) continue
            val score = scoreMove(board, move, partnerBoard, partnerDanger)
            if (strength > bestStrength || (strength == bestStrength && score > bestScore)) {
                bestStrength = strength
                bestScore = score
                best = move
            }
        }
        return best
    }

    /**
     * 判断是否需要当前盘传子救搭档，并返回救急类型：
     *  - [RESCUE_CHECK]：搭档正被将军、应手很少且缺空投资源；
     *  - [RESCUE_MATE_THREAT]：搭档未被将军，但对手下一手有一步杀，且搭档现有走法全都防不住。
     */
    private fun rescueMode(
        board: BughouseBoard,
        partnerBoard: BughouseBoard
    ): Int {
        val white = board.state.whiteToMove
        val partnerWhite = !white
        if (partnerBoard.state.whiteToMove != partnerWhite) return RESCUE_NONE
        // 自己也被将军时先顾当前盘，不为了救搭档而乱换引擎的应将着法。
        if (ChessRule.inCheck(board.state, white)) return RESCUE_NONE
        val partnerMoves = BughouseRule.legalMoves(partnerBoard)
        if (partnerMoves.isEmpty()) return RESCUE_NONE
        // 搭档自己已有一步杀，不需要当前盘强行换着法救援。
        if (findImmediateWin(partnerBoard, partnerMoves) != null) return RESCUE_NONE
        if (ChessRule.inCheck(partnerBoard.state, partnerWhite)) {
            val hasDrop = partnerMoves.any { it is BughouseMove.Drop }
            // 没有空投资源时放宽到 6 个应手；已有一手空投时只在应手极少（<=2）时介入。
            return if ((!hasDrop && partnerMoves.size <= 6) || (hasDrop && partnerMoves.size <= 2)) {
                RESCUE_CHECK
            } else {
                RESCUE_NONE
            }
        }
        return if (partnerFacesUnavoidableMateThreat(partnerBoard, partnerWhite, partnerMoves)) {
            RESCUE_MATE_THREAT
        } else {
            RESCUE_NONE
        }
    }

    /** 搭档现有全部走法都无法阻止对手下一手一步杀。 */
    private fun partnerFacesUnavoidableMateThreat(
        partnerBoard: BughouseBoard,
        partnerWhite: Boolean,
        partnerMoves: List<BughouseMove>
    ): Boolean {
        if (!opponentHasImmediateWinIfTurn(partnerBoard, partnerWhite)) return false
        for (move in partnerMoves) {
            val after = partnerBoard.clone()
            BughouseRule.applyMove(after, move)
            val result = BughouseRule.boardResult(after)
            if (result != null) {
                if (result.winnerWhite == partnerWhite) return false // 搭档自己能一步杀/困毙对手
                continue
            }
            if (!opponentHasImmediateWinIfTurn(after, partnerWhite)) return false
        }
        return true
    }

    /** 假设改由对手行棋，对手是否有一步杀。 */
    private fun opponentHasImmediateWinIfTurn(board: BughouseBoard, sideWhite: Boolean): Boolean {
        val probe = board.clone()
        if (probe.state.whiteToMove == sideWhite) {
            probe.state.whiteToMove = !sideWhite
            // 换边后上一手留下的吃过路兵目标属于原来的行棋方，必须清掉避免虚假的应将/杀棋。
            probe.state.epRow = -1
            probe.state.epCol = -1
        }
        val moves = BughouseRule.legalMoves(probe)
        if (moves.isEmpty()) return false
        return findImmediateWin(probe, moves) != null
    }

    /**
     * 评估一手棋对搭档的救急强度：
     *  - 0：不是有效救急；
     *  - 1：新增空投能解当前将军；
     *  - 2：新增空投不仅能解围，还能让搭档避开对手的下一步一步杀。
     */
    private fun rescueStrength(
        board: BughouseBoard,
        move: BughouseMove,
        partnerBoard: BughouseBoard,
        partnerWhite: Boolean,
        mode: Int
    ): Int {
        val captured = captureTypeOf(board, move) ?: return 0
        if ((partnerBoard.pocket(partnerWhite)[captured] ?: 0) > 0) return 0
        val partnerAfter = partnerBoard.clone()
        partnerAfter.addPocket(partnerWhite, captured)
        val strength = when (mode) {
            RESCUE_CHECK -> when {
                !hasLegalDrop(partnerAfter, partnerWhite, captured) -> 0
                hasPieceDropAvoidingOpponentMate(partnerAfter, partnerWhite, captured) -> 2
                else -> 1
            }
            RESCUE_MATE_THREAT -> if (
                hasPieceDropAvoidingOpponentMate(partnerAfter, partnerWhite, captured)
            ) 2 else 0
            else -> 0
        }
        if (strength == 0) return 0
        val afterBoard = board.clone()
        BughouseRule.applyMove(afterBoard, move)
        if (BughouseRule.boardResult(afterBoard) != null) return 0
        if (opponentCanWinImmediately(afterBoard)) return 0
        return strength
    }

    /**
     * 判断走完 [move] 后，是否会把整队立刻送给对手：
     * 1. 对手在当前盘一步杀；
     * 2. 对手吃掉当前盘的某枚棋子传给其搭档，而搭档拿到这枚新棋子后能在另一盘立刻空投将死/困毙我方。
     *
     * 第 2 点是 Fairy 单盘搜索看不到的跨盘盲区。
     */
    fun opponentCanWinViaTransferAfter(
        board: BughouseBoard,
        move: BughouseMove,
        partnerBoard: BughouseBoard
    ): Boolean {
        val moverWhite = board.state.whiteToMove
        if (partnerBoard.state.whiteToMove != moverWhite) return false
        return opponentCanWinViaTransferAfter(
            board, move, partnerBoard, incomingWinningTypes(partnerBoard, moverWhite)
        )
    }

    private fun opponentCanWinViaTransferAfter(
        board: BughouseBoard,
        move: BughouseMove,
        partnerBoard: BughouseBoard,
        incoming: Set<Char>
    ): Boolean {
        if (incoming.isEmpty()) return false
        val moverWhite = board.state.whiteToMove
        val after = board.clone()
        BughouseRule.applyMove(after, move)
        val result = BughouseRule.boardResult(after)
        if (result != null) return result.winnerWhite != moverWhite
        val replies = BughouseRule.legalMoves(after)
        for (reply in replies) {
            val captured = captureTypeOf(after, reply) ?: continue
            if (captured !in incoming) continue
            val afterReply = after.clone()
            BughouseRule.applyMove(afterReply, reply)
            val replyResult = BughouseRule.boardResult(afterReply)
            if (replyResult != null) {
                if (replyResult.winnerWhite != moverWhite) return true
                continue
            }
            // 双盘独立行棋：对方吃子传给搭档后，搭档在自己的盘上就能立刻空投杀；
            // 我方当前盘即使随后有一手反杀，也不能假设对方搭档会等我方落子，因此仍判为失分。
            return true
        }
        return false
    }

    private fun allowsOpponentTeamWin(
        board: BughouseBoard,
        move: BughouseMove,
        partnerBoard: BughouseBoard?,
        incoming: Set<Char>
    ): Boolean {
        val moverWhite = board.state.whiteToMove
        val after = board.clone()
        BughouseRule.applyMove(after, move)
        val result = BughouseRule.boardResult(after)
        if (result != null) return result.winnerWhite != moverWhite
        if (opponentCanWinImmediately(after)) return true
        if (partnerBoard == null || incoming.isEmpty()) return false
        return opponentCanWinViaTransferAfter(board, move, partnerBoard, incoming)
    }

    /** 搭档（另一盘轮到走的一方）拿到哪些新棋子类型后，会出现一步空投杀。 */
    private fun incomingWinningTypes(
        partnerBoard: BughouseBoard,
        sideWhite: Boolean
    ): Set<Char> {
        if (partnerBoard.state.whiteToMove != sideWhite) return emptySet()
        val pocket = partnerBoard.pocket(sideWhite)
        val out = LinkedHashSet<Char>()
        for (type in BughouseBoard.PIECE_ORDER) {
            // 已有同类型俘虏时，再传一枚不会创造新的空投杀法。
            if ((pocket[type] ?: 0) > 0) continue
            val after = partnerBoard.clone()
            after.addPocket(sideWhite, type)
            if (hasImmediateDropWin(after, type)) out.add(type)
        }
        return out
    }

    /**
     * 引擎选着后的应用层纠偏：
     *  - 若引擎着法会让整队立刻输，优先换成安全救急吃子；没有安全救急则交给 Activity 退回保底；
     *  - 若搭档处于救急局面，比较引擎着法与全量合法着法中的最佳救急强度：
     *    引擎着法救急更强或同级（例如本身就是强救急吃子）则保留，否则换成更强的救急吃子；
     *  - 其他正常局面完全保留引擎着法，保证 Fairy 的单盘棋力不被削弱。
     */
    fun refineEngineMove(
        board: BughouseBoard,
        legal: List<BughouseMove>,
        partnerBoard: BughouseBoard?,
        engineMove: BughouseMove
    ): BughouseMove? {
        if (engineMove !in legal) return null
        // 引擎着法本身就是一手杀时绝不能为了“救搭档”把它替换掉。
        if (isImmediateWin(board, engineMove)) return engineMove
        if (partnerBoard == null) return engineMove
        val mode = rescueMode(board, partnerBoard)
        val rescue = if (mode != RESCUE_NONE) {
            findPartnerRescueCaptureWithMode(board, legal, partnerBoard, mode)
        } else null
        val incoming = incomingWinningTypes(partnerBoard, board.state.whiteToMove)
        if (allowsOpponentTeamWin(board, engineMove, partnerBoard, incoming)) {
            // 引擎着法会立刻送掉整队：有安全救急就优先救急，否则让 Activity 退回保底 AI。
            return rescue
        }
        if (rescue == null) return engineMove
        val partnerWhite = !board.state.whiteToMove
        val engineStrength = rescueStrength(board, engineMove, partnerBoard, partnerWhite, mode)
        val rescueStrength = rescueStrength(board, rescue, partnerBoard, partnerWhite, mode)
        // 同级时保留引擎选着；只有全量着法里存在更强的救急（例如强救急 2 优于基础救急 1）才替换。
        return if (engineStrength >= rescueStrength) engineMove else rescue
    }

    private fun opponentCanWinImmediately(board: BughouseBoard): Boolean {
        val moves = BughouseRule.legalMoves(board)
        if (moves.isEmpty()) return false
        return findImmediateWin(board, moves) != null
    }

    /** 搭档口袋里新增一枚 [type] 后，是否出现一个合法空投落点（需要同时能解当前将军）。 */
    private fun hasLegalDrop(board: BughouseBoard, white: Boolean, type: Char): Boolean {
        if (board.state.whiteToMove != white) return false
        if ((board.pocket(white)[type] ?: 0) <= 0) return false
        val s = board.state
        for (r in 0..7) {
            for (c in 0..7) {
                if (!ChessRule.isEmpty(s.board[r][c])) continue
                if (type == 'P' && (r == 0 || r == 7)) continue
                val copy = s.clone()
                copy.board[r][c] = if (white) type else type.lowercaseChar()
                if (!ChessRule.inCheck(copy, white)) return true
            }
        }
        return false
    }

    /**
     * 搭档拿到新棋子 [type] 后，是否存在一个合法空投落点，能让搭档避开对手的下一步一步杀。
     * 搭档原本的所有普通走法已确认都防不住，所以这里只检查新棋子带来的空投选择。
     */
    private fun hasPieceDropAvoidingOpponentMate(
        board: BughouseBoard,
        sideWhite: Boolean,
        type: Char
    ): Boolean {
        if (board.state.whiteToMove != sideWhite) return false
        val t = type.uppercaseChar()
        if ((board.pocket(sideWhite)[t] ?: 0) <= 0) return false
        val s = board.state
        for (r in 0..7) {
            for (c in 0..7) {
                if (!ChessRule.isEmpty(s.board[r][c])) continue
                if (t == 'P' && (r == 0 || r == 7)) continue
                val after = board.clone()
                BughouseRule.applyMove(after, BughouseMove.Drop(t, r, c))
                if (ChessRule.inCheck(after.state, sideWhite)) continue
                val result = BughouseRule.boardResult(after)
                if (result != null) {
                    if (result.winnerWhite == sideWhite) return true
                    continue
                }
                if (!opponentHasImmediateWinIfTurn(after, sideWhite)) return true
            }
        }
        return false
    }

    /** 搭档拿到 [type] 后，是否存在一步空投直接将死/困毙对手。 */
    private fun hasImmediateDropWin(board: BughouseBoard, type: Char): Boolean {
        val white = board.state.whiteToMove
        val t = type.uppercaseChar()
        if ((board.pocket(white)[t] ?: 0) <= 0) return false
        val s = board.state
        for (r in 0..7) {
            for (c in 0..7) {
                if (!ChessRule.isEmpty(s.board[r][c])) continue
                if (t == 'P' && (r == 0 || r == 7)) continue
                val after = board.clone()
                BughouseRule.applyMove(after, BughouseMove.Drop(t, r, c))
                if (ChessRule.inCheck(after.state, white)) continue
                val result = BughouseRule.boardResult(after) ?: continue
                if (result.winnerWhite == white) return true
            }
        }
        return false
    }

    private fun captureTypeOf(board: BughouseBoard, move: BughouseMove): Char? =
        when (move) {
            is BughouseMove.Drop -> null
            is BughouseMove.Normal -> {
                val m = move.move
                val s = board.state
                val moving = s.board[m.fromRow][m.fromCol]
                val target = s.board[m.toRow][m.toCol]
                when {
                    !ChessRule.isEmpty(target) && ChessRule.isWhite(target) != s.whiteToMove ->
                        ChessRule.typeOf(target)
                    ChessRule.typeOf(moving) == 'P' && m.fromCol != m.toCol -> 'P'
                    else -> null
                }
            }
        }

    private fun partnerDangerScore(partnerBoard: BughouseBoard, partnerWhite: Boolean): Int {
        var danger = 0
        if (ChessRule.inCheck(partnerBoard.state, partnerWhite)) danger += 60
        val pocket = partnerBoard.pocket(partnerWhite)
        if (BughouseBoard.PIECE_ORDER.none { (pocket[it] ?: 0) > 0 }) danger += 15
        var material = 0
        for (r in 0..7) {
            for (c in 0..7) {
                val p = partnerBoard.state.board[r][c]
                if (ChessRule.isEmpty(p)) continue
                val value = pieceValue(ChessRule.typeOf(p))
                if (ChessRule.isWhite(p)) material += value else material -= value
            }
        }
        val diff = if (partnerWhite) material else -material
        if (diff < 0) danger += ((-diff) / 300).coerceAtMost(30)
        return danger
    }

    private fun scoreMove(
        board: BughouseBoard,
        move: BughouseMove,
        partnerBoard: BughouseBoard?,
        partnerDanger: Int = 0
    ): Int {
        val s = board.state
        val white = s.whiteToMove
        return when (move) {
            is BughouseMove.Normal -> {
                val m = move.move
                val moving = s.board[m.fromRow][m.fromCol]
                val target = s.board[m.toRow][m.toCol]
                var score = 0
                val capturedType = when {
                    !ChessRule.isEmpty(target) && ChessRule.isWhite(target) != white ->
                        ChessRule.typeOf(target)
                    ChessRule.typeOf(moving) == 'P' && m.fromCol != m.toCol -> 'P' // 吃过路兵
                    else -> null
                }
                if (capturedType != null) {
                    score += pieceValue(capturedType) * 12
                    // 吃子会立刻传给搭档：搭档越危险/越缺子，这枚棋子价值越高。
                    if (partnerBoard != null) {
                        val partnerWhite = !white
                        if (ChessRule.inCheck(partnerBoard.state, partnerWhite)) {
                            score += if (partnerBoard.state.whiteToMove == partnerWhite) 120 else 55
                        }
                        if (partnerBoard.state.whiteToMove == partnerWhite) {
                            score += (partnerDanger * 2).coerceAtMost(180)
                            score += pieceValue(capturedType) / 5
                        } else {
                            score += (partnerDanger / 2).coerceAtMost(60)
                        }
                    }
                }
                val after = s.clone()
                ChessRule.applyMove(after, m)
                val afterBoard = BughouseBoard(
                    after,
                    LinkedHashMap(board.whitePocket),
                    LinkedHashMap(board.blackPocket)
                )
                if (ChessRule.inCheck(after, !white)) score += 42
                if (!BughouseRule.hasAnyLegalMove(afterBoard)) {
                    score += if (ChessRule.inCheck(after, !white)) 100000 else 40000
                }
                // 不把高价值棋子白送：落点被攻击且没有足够补偿时扣分。
                if (ChessRule.isAttacked(after, m.toRow, m.toCol, !white)) {
                    score -= pieceValue(ChessRule.typeOf(moving)) / 3
                }
                if (ChessRule.typeOf(moving) == 'K' && kotlin.math.abs(m.toCol - m.fromCol) == 2) {
                    score += 35 // 易位
                }
                if (m.promo != ChessRule.EMPTY && m.promo != ' ') {
                    score += pieceValue(m.promo) - pieceValue('P')
                }
                // 中心控制的小加分；兵向前推进的小加分。
                score += centerBonus(m.toRow, m.toCol) + advanceBonus(moving, m.fromRow, m.toRow, white)
                score
            }
            is BughouseMove.Drop -> {
                val afterBoard = board.clone()
                BughouseRule.applyMove(afterBoard, move)
                val after = afterBoard.state
                var score = 12
                if (ChessRule.inCheck(after, !white)) score += 36
                if (!BughouseRule.hasAnyLegalMove(afterBoard)) {
                    score += if (ChessRule.inCheck(after, !white)) 100000 else 40000
                }
                score += centerBonus(move.row, move.col)
                score += when (move.type) {
                    'Q' -> 16
                    'R' -> 12
                    'N' -> 9
                    'B' -> 8
                    'P' -> 6
                    else -> 0
                }
                if (move.type == 'P') {
                    // 白兵离底线越近越接近升变；黑兵相反。
                    val advance = if (white) 7 - move.row else move.row
                    score += advance * 3
                }
                score
            }
        }
    }

    private fun fallbackTwoPlyValue(
        board: BughouseBoard,
        move: BughouseMove,
        rootScore: Int
    ): Int {
        val moverWhite = board.state.whiteToMove
        val after = board.clone()
        BughouseRule.applyMove(after, move)
        val result = BughouseRule.boardResult(after)
        if (result != null) {
            return if (result.winnerWhite == moverWhite) 1_000_000 else Int.MIN_VALUE / 4
        }
        val replies = BughouseRule.legalMoves(after)
        if (replies.isEmpty()) return 1_000_000
        var oppBestCapture = 0
        for (reply in replies) {
            val captured = captureTypeOf(after, reply) ?: continue
            val swing = pieceValue(captured) * 12
            if (swing > oppBestCapture) oppBestCapture = swing
        }
        return rootScore - oppBestCapture
    }

    private fun pieceValue(type: Char): Int = when (type.uppercaseChar()) {
        'Q' -> 900
        'R' -> 500
        'B' -> 330
        'N' -> 320
        'P' -> 100
        else -> 0
    }

    private fun centerBonus(row: Int, col: Int): Int {
        val dr = kotlin.math.abs(row - 3.5)
        val dc = kotlin.math.abs(col - 3.5)
        return (7.0 - dr - dc).toInt().coerceAtLeast(0) * 2
    }

    private fun advanceBonus(piece: Char, fromRow: Int, toRow: Int, white: Boolean): Int {
        if (ChessRule.typeOf(piece) != 'P') return 0
        return if (white) (fromRow - toRow) * 4 else (toRow - fromRow) * 4
    }
}