package com.example.xiangqi.games.backgammon

import kotlin.random.Random

data class BgMove(val from: Int, val to: Int, val die: Int)

/** 双陆棋（Backgammon）完整规则与 AI：双骰/豹子、进牢、吃子、回子、离盘、倍投骰子、Gammon/Backgammon 计分。 */
class BackgammonGame {

    companion object {
        const val HOME_OFF = 24
        const val BAR = -1
        const val MAX_CUBE = 64
    }

    var white = IntArray(24)
    var black = IntArray(24)
    var barW = 0
    var barB = 0
    var offW = 0
    var offB = 0
    var turn = 0 // 0 白（先手/玩家），1 黑
    var dice = ArrayList<Int>()
    var winner = 0 // 1 白胜，2 黑胜

    /** 倍投骰子：初始值 1；cubeOwner = -1 居中（双方可倾向加倍），0 白所有，1 黑所有。 */
    var cubeValue = 1
    var cubeOwner = -1
    var winByDrop = false

    fun reset() {
        white = IntArray(24); black = IntArray(24)
        white[0] = 2; white[11] = 5; white[16] = 3; white[18] = 5
        black[23] = 2; black[12] = 5; black[7] = 3; black[5] = 5
        barW = 0; barB = 0; offW = 0; offB = 0
        turn = 0; dice = ArrayList(); winner = 0
        cubeValue = 1; cubeOwner = -1; winByDrop = false
    }

    fun sideCount(side: Int, i: Int): Int = if (side == 0) white[i] else black[i]
    fun barOf(side: Int): Int = if (side == 0) barW else barB
    fun offOf(side: Int): Int = if (side == 0) offW else offB

    private fun add(side: Int, i: Int, d: Int) {
        if (side == 0) white[i] += d else black[i] += d
    }
    private fun addBar(side: Int, d: Int) { if (side == 0) barW += d else barB += d }
    private fun addOff(side: Int, d: Int) { if (side == 0) offW += d else offB += d }

    fun allInHome(side: Int): Boolean {
        if (barOf(side) > 0) return false
        return if (side == 0) (0..17).all { white[it] == 0 } else (6..23).all { black[it] == 0 }
    }

    private fun canLand(side: Int, dest: Int): Boolean = sideCount(1 - side, dest) <= 1

    private fun bearingOff(side: Int, s: Int, d: Int): Boolean {
        if (!allInHome(side)) return false
        return if (side == 0) {
            if (s + d <= 23) false
            else s + d == 24 || (18..23).none { it > s && white[it] > 0 }
        } else {
            if (s - d >= 0) false
            else s - d == -1 || (0..5).none { it < s && black[it] > 0 }
        }
    }

    /** 当前剩余骰子下的所有单步走法（不考虑“必须尽量用完骰子”的先后约束）。 */
    fun legalMoves(side: Int = turn): List<BgMove> {
        val out = ArrayList<BgMove>()
        val seen = HashSet<Int>()
        for (d in dice.distinct()) {
            val bar = barOf(side)
            if (bar > 0) {
                val dest = if (side == 0) d - 1 else 24 - d
                if (dest in 0..23 && canLand(side, dest)) {
                    val key = ((BAR + 1) shl 12) or (dest shl 4) or d
                    if (seen.add(key)) out.add(BgMove(BAR, dest, d))
                }
                continue
            }
            for (s in 0..23) {
                if (sideCount(side, s) == 0) continue
                if (bearingOff(side, s, d)) {
                    val key = (s shl 12) or (HOME_OFF shl 4) or d
                    if (seen.add(key)) out.add(BgMove(s, HOME_OFF, d))
                } else {
                    val dest = if (side == 0) s + d else s - d
                    if (dest in 0..23 && canLand(side, dest)) {
                        val key = (s shl 12) or (dest shl 4) or d
                        if (seen.add(key)) out.add(BgMove(s, dest, d))
                    }
                }
            }
        }
        return out
    }

    /** 递归计算从当前局面最多能连续走掉几枚骰子。 */
    private fun maxPlayableDepth(side: Int = turn): Int {
        val moves = legalMoves(side)
        if (moves.isEmpty()) return 0
        var best = 0
        for (m in moves) {
            val w = white.copyOf(); val b = black.copyOf()
            val bW = barW; val bB = barB; val oW = offW; val oB = offB
            val wn = winner
            val dcopy = ArrayList(dice)
            applyMoveFor(m, side)
            val v = 1 + maxPlayableDepth(side)
            white = w; black = b; barW = bW; barB = bB; offW = oW; offB = oB
            winner = wn; dice = dcopy
            if (v > best) best = v
        }
        return best
    }

    /**
     * 真正合法的本步走法：
     *  - 两枚骰子都能走时必须把两枚都走完（不能故意漏走）；
     *  - 只能走一枚且两枚数字不同，必须走较大的那枚；
     *  - 豹子能走几步走几步；
     *  - 剩余骰子没有任何合法走法时返回空列表，由上层结束回合、剩余骰子作废。
     */
    fun legalTurnMoves(side: Int = turn): List<BgMove> {
        val all = legalMoves(side)
        if (all.isEmpty()) return emptyList()
        val maxLen = maxPlayableDepth(side)
        if (maxLen <= 1 && dice.size >= 2 && dice.distinct().size > 1) {
            val hi = dice.max()
            val hiMoves = all.filter { it.die == hi }
            if (hiMoves.isNotEmpty()) return hiMoves
        }
        val res = ArrayList<BgMove>()
        val snap = saveState()
        for (m in all) {
            applyMoveFor(m, side)
            val rem = maxPlayableDepth(side)
            loadState(snap)
            if (1 + rem == maxLen) res.add(m)
        }
        return res
    }

    fun applyMove(m: BgMove) = applyMoveFor(m, turn)

    private fun applyMoveFor(m: BgMove, side: Int) {
        if (m.from == BAR) addBar(side, -1) else add(side, m.from, -1)
        if (m.to == HOME_OFF) {
            addOff(side, 1)
        } else {
            val opp = 1 - side
            if (sideCount(opp, m.to) == 1) {
                add(opp, m.to, -1)
                addBar(opp, 1)
            }
            add(side, m.to, 1)
        }
        dice.remove(m.die)
        if (offOf(side) >= 15) winner = if (side == 0) 1 else 2
    }

    fun rollDice(): List<Int> {
        val a = Random.nextInt(1, 7); val b = Random.nextInt(1, 7)
        dice = if (a == b) arrayListOf(a, a, a, a) else arrayListOf(a, b)
        return dice
    }

    fun switchTurn() { turn = 1 - turn; dice.clear() }

    // ---------- 倍投骰子 ----------
    fun canOfferDouble(side: Int): Boolean =
        winner == 0 && dice.isEmpty() && turn == side && cubeValue < MAX_CUBE &&
            (cubeOwner == -1 || cubeOwner == side)

    /** 接受加倍：倍投翻倍，骰子归接受方所有。 */
    fun acceptDouble(offeringSide: Int) {
        cubeValue = (cubeValue * 2).coerceAtMost(MAX_CUBE)
        cubeOwner = 1 - offeringSide
    }

    /** 放弃（drop）：提出方按当前倍投值直接获胜。 */
    fun declineDouble(offeringSide: Int) {
        winByDrop = true
        winner = offeringSide + 1
    }

    /** AI 是否主动提出加倍（局面明显领先且自己有资格加倍）。 */
    fun aiShouldDouble(side: Int): Boolean {
        if (!canOfferDouble(side)) return false
        val threshold = 260 + 80 * cubeValue
        return evaluate(side) >= threshold
    }

    /** AI 是否接受对方的加倍（落后不多就接，明显劣势就放弃）。 */
    fun aiShouldAcceptDouble(side: Int): Boolean {
        return evaluate(side) >= -(260 + 60 * cubeValue)
    }

    /** 最终输赢分数：普通 1×、Gammon 2×、Backgammon 3×，再乘倍投值；弃牌按当前倍投值。 */
    fun winPoints(): Int {
        if (winner == 0) return 0
        val w = winner - 1
        val loser = 1 - w
        if (winByDrop) return cubeValue
        if (offOf(loser) > 0) return cubeValue
        val backgammon = if (w == 0) {
            barB > 0 || (18..23).any { black[it] > 0 }
        } else {
            barW > 0 || (0..5).any { white[it] > 0 }
        }
        return cubeValue * (if (backgammon) 3 else 2)
    }

    /** 胜负类型说明：普通 / Gammon / Backgammon / 对方弃牌。 */
    fun winKindName(): String {
        if (winner == 0) return ""
        if (winByDrop) return "对方弃牌"
        val pts = winPoints()
        val mult = if (cubeValue > 0) pts / cubeValue else 1
        return when (mult) {
            3 -> "Backgammon（三倍）"
            2 -> "Gammon（双倍）"
            else -> "普通胜负（一倍）"
        }
    }

    fun saveState(): String {
        fun arr(a: IntArray) = a.joinToString(",")
        return "${arr(white)}|${arr(black)}|$barW,$barB|$offW,$offB|$turn|$winner|${dice.joinToString(",")}|$cubeValue,$cubeOwner,${if (winByDrop) 1 else 0}"
    }

    fun loadState(s: String): Boolean {
        return try {
            val p = s.split("|")
            if (p.size < 7) return false
            val nw = p[0].split(",").map { it.toInt() }.toIntArray()
            val nb = p[1].split(",").map { it.toInt() }.toIntArray()
            if (nw.size != 24 || nb.size != 24) return false
            // 基础合法性校验：数量不能为负、同一点不能黑白同占、每方棋子总数必须是 15、骰子最多 4 枚
            if (nw.any { it < 0 } || nb.any { it < 0 }) return false
            if ((0 until 24).any { nw[it] > 0 && nb[it] > 0 }) return false
            val b = p[2].split(","); val bw = b[0].toInt(); val bb = b[1].toInt()
            val o = p[3].split(","); val ow = o[0].toInt(); val ob = o[1].toInt()
            if (bw < 0 || bb < 0 || ow < 0 || ob < 0 || bw > 15 || bb > 15 || ow > 15 || ob > 15) return false
            if (nw.sum() + bw + ow != 15 || nb.sum() + bb + ob != 15) return false
            val nt = p[4].toInt(); val nwin = p[5].toInt()
            if (nt !in 0..1 || nwin !in 0..2) return false
            val nd = p[6].split(",").filter { it.isNotBlank() }.map { it.toInt() }.toCollection(ArrayList())
            if (nd.size > 4 || nd.any { it !in 1..6 }) return false
            var cv = 1; var co = -1; var wd = false
            if (p.size >= 8) {
                val c = p[7].split(",")
                if (c.size < 3) return false
                cv = c[0].toIntOrNull() ?: return false
                co = c[1].toIntOrNull() ?: return false
                val wdRaw = c[2].toIntOrNull() ?: return false
                if (wdRaw !in 0..1) return false
                wd = wdRaw == 1
            }
            if (cv !in 1..MAX_CUBE || (cv and (cv - 1)) != 0 || co !in -1..1) return false
            if (wd && nwin == 0) return false
            // 正常终局必须与离盘棋子数量一致；弃牌局不要求胜利方已离盘。防止损坏存档出现“赢了但没人离盘 / 全离盘却未结束”
            if (!wd) when (nwin) {
                1 -> if (ow != 15 || ob == 15) return false
                2 -> if (ob != 15 || ow == 15) return false
                else -> if (ow == 15 || ob == 15) return false
            } else if (offW > 15 || offB > 15) return false
            // 全部校验通过后再一次性替换
            white = nw; black = nb; barW = bw; barB = bb; offW = ow; offB = ob
            turn = nt; winner = nwin; dice = nd; cubeValue = cv; cubeOwner = co; winByDrop = wd
            true
        } catch (_: Exception) { false }
    }

    /** 静态评估：离盘数、总步数、暴露子被击中概率、据点/封锁、堆叠与出牢劣势。 */
    fun evaluate(side: Int): Int = positionScore(side, white, black, barW, barB, offW, offB)

    private fun positionScore(side: Int, w: IntArray, b: IntArray, bw: Int, bb: Int, ow: Int, ob: Int): Int {
        if (ow >= 15) return if (side == 0) 1_000_000 else -1_000_000
        if (ob >= 15) return if (side == 1) 1_000_000 else -1_000_000
        val ownBoard = if (side == 0) w else b
        val oppBoard = if (side == 0) b else w
        val ownBar = if (side == 0) bw else bb
        val oppBar = if (side == 0) bb else bw
        val ownOff = if (side == 0) ow else ob
        val oppOff = if (side == 0) ob else ow

        // 是否仍处于接触战：双方有棋子在牢里，或白棋仍有棋子落在黑棋后方。
        var minWhite = 99
        var maxBlack = -1
        for (i in 0..23) {
            if (w[i] > 0) minWhite = minOf(minWhite, i)
            if (b[i] > 0) maxBlack = maxOf(maxBlack, i)
        }
        val contact = bw > 0 || bb > 0 || minWhite < maxBlack

        var ownPip = ownBar * 25
        var oppPip = oppBar * 25
        var ownPoints = 0
        var oppPoints = 0
        var ownHomePoints = 0
        var oppHomePoints = 0
        var ownStackPenalty = 0
        var oppStackPenalty = 0
        var ownRisk = 0
        var oppRisk = 0
        val ownHome = if (side == 0) 18..23 else 0..5
        val oppHome = if (side == 0) 0..5 else 18..23

        for (i in 0..23) {
            val o = ownBoard[i]
            val p = oppBoard[i]
            if (side == 0) {
                ownPip += w[i] * (24 - i)
                oppPip += b[i] * (i + 1)
            } else {
                ownPip += b[i] * (i + 1)
                oppPip += w[i] * (24 - i)
            }
            if (o >= 2) {
                ownPoints++
                if (i in ownHome) ownHomePoints++
            }
            if (p >= 2) {
                oppPoints++
                if (i in oppHome) oppHomePoints++
            }
            if (o > 4) ownStackPenalty += (o - 4) * 6
            if (p > 4) oppStackPenalty += (p - 4) * 6
            if (contact && o == 1 && ownBar == 0) {
                // 暴露子风险：扣分与“被击中概率 × 被击中损失”成正比；深入对方家园的孤子更危险。
                val ways = hitWays(i, 1 - side, oppBoard, oppBar)
                ownRisk += ways * if (i in oppHome) 5 else 3
            }
            if (contact && p == 1 && oppBar == 0) {
                val ways = hitWays(i, side, ownBoard, ownBar)
                oppRisk += ways * if (i in ownHome) 5 else 3
            }
        }

        // 封锁/连续据点：自己家园连续 3 点以上形成封锁额外加分。
        fun longestBlock(board: IntArray, range: IntRange): Int {
            var bestRun = 0; var run = 0
            for (i in range) {
                if (board[i] >= 2) { run++; if (run > bestRun) bestRun = run } else run = 0
            }
            return bestRun
        }
        val ownBlock = longestBlock(ownBoard, ownHome)
        val oppBlock = longestBlock(oppBoard, oppHome)

        var score = (ownOff - oppOff) * 220 - (ownPip - oppPip) * 2
        score += (oppBar - ownBar) * 100
        score += (ownPoints - oppPoints) * 6
        score += (ownHomePoints - oppHomePoints) * 10
        if (ownBlock >= 3) score += (ownBlock - 2) * 16
        if (oppBlock >= 3) score -= (oppBlock - 2) * 16
        // 黄金点（5 点）与 4 点：双陆棋最关键的防守点，占住能显著提高对手进牢难度。
        val ownGolden = if (side == 0) 19 else 4
        val ownFour = if (side == 0) 20 else 3
        val oppGolden = if (side == 0) 4 else 19
        val oppFour = if (side == 0) 3 else 20
        if (ownBoard[ownGolden] >= 2) score += 24
        if (ownBoard[ownFour] >= 2) score += 12
        if (oppBoard[oppGolden] >= 2) score -= 18
        if (oppBoard[oppFour] >= 2) score -= 9
        // 对方牢里有子时，己方家园封锁点越多，对方越难进门；己方在牢里时看对方家园封锁。
        if (oppBar > 0) score += ownBlock * 12
        if (ownBar > 0) score -= oppBlock * 15
        score -= ownRisk
        score += oppRisk
        score -= ownStackPenalty
        score += oppStackPenalty
        // 已全部进入家园（没有棋子被卡外圈）时给予小幅领先奖励，便于收尾决策。
        val ownAllHome = ownBar == 0 && (if (side == 0) (0..17).all { w[it] == 0 } else (6..23).all { b[it] == 0 })
        val oppAllHome = oppBar == 0 && (if (side == 0) (6..23).all { b[it] == 0 } else (0..17).all { w[it] == 0 })
        if (ownAllHome) score += 48
        if (oppAllHome) score -= 48
        // 领先且对手尚未离盘时，靠近 Gammon 加一点压力分。
        if (ownOff >= 8 && oppOff == 0) score += 55
        if (oppOff >= 8 && ownOff == 0) score -= 55
        // 纯跑子阶段：没有接触时风险已为零，进一步强调离盘与 pip 速度。
        if (!contact) score += (ownOff - oppOff) * 25
        return score
    }

    /** 对方从棋盘与牢房出发，用一次掷骰击中 blot 的骰面组合数（满值 36）。 */
    private fun hitWays(blot: Int, bySide: Int, boardOfBySide: IntArray, barOfBySide: Int): Int {
        val diceHits = BooleanArray(7)
        if (barOfBySide > 0) {
            if (bySide == 0 && blot in 0..5) diceHits[blot + 1] = true
            if (bySide == 1 && blot in 18..23) diceHits[24 - blot] = true
        }
        for (j in 0..23) {
            if (boardOfBySide[j] == 0) continue
            val d = if (bySide == 0) blot - j else j - blot
            if (d in 1..6) diceHits[d] = true
        }
        val k = (1..6).count { diceHits[it] }
        if (k == 0) return 0
        return 36 - (6 - k) * (6 - k)
    }

    private fun orderAiMoves(side: Int, moves: List<BgMove>): List<BgMove> {
        val ownBoard = if (side == 0) white else black
        val oppBoard = if (side == 0) black else white
        val oppBar = if (side == 0) barB else barW
        return moves.sortedByDescending { m ->
            var sc = m.die
            if (m.to == HOME_OFF) sc += 2000
            else if (m.to in 0..23) {
                val oppAt = oppBoard[m.to]
                if (oppAt == 1) sc += 900            // 击中暴露子
                if (ownBoard[m.to] >= 1) sc += 300  // 落点成据点
                if (oppAt != 1 && ownBoard[m.to] == 0) {
                    val risk = hitWays(m.to, 1 - side, oppBoard, oppBar)
                    sc -= risk * 12                  // 落在对手火力下的风险
                }
            }
            if (m.from == BAR) sc += 700
            else if (m.from in 0..23 && ownBoard[m.from] == 1) {
                val escapeRisk = hitWays(m.from, 1 - side, oppBoard, oppBar)
                if (escapeRisk > 0) sc += escapeRisk * 10 // 逃离暴露子
            }
            sc
        }
    }

    private class BgSnap(
        val w: IntArray, val b: IntArray,
        val bw: Int, val bb: Int, val ow: Int, val ob: Int,
        val win: Int
    )

    private class BgRootCand(
        val first: BgMove,
        val finalState: BgSnap,
        val used: Int,
        val staticScore: Int
    )

    private class BgLeaf {
        var snap: BgSnap? = null
        var used: Int = -1
        var score: Int = Int.MIN_VALUE
    }

    private fun captureSnap(): BgSnap =
        BgSnap(white.copyOf(), black.copyOf(), barW, barB, offW, offB, winner)

    private fun restoreSnap(s: BgSnap) {
        white = s.w.copyOf(); black = s.b.copyOf()
        barW = s.bw; barB = s.bb; offW = s.ow; offB = s.ob; winner = s.win
    }

    private fun snapKey(s: BgSnap): String {
        val sb = StringBuilder(64)
        for (v in s.w) sb.append(v.toChar())
        for (v in s.b) sb.append(v.toChar())
        sb.append(s.bw.toChar()).append(s.bb.toChar())
            .append(s.ow.toChar()).append(s.ob.toChar()).append(s.win.toChar())
        return sb.toString()
    }

    /**
     * AI 选择当前最佳单步走法：
     *  1. 先枚举本回合所有合法掷骰使用顺序（强制用完骰子/只用大骰由 legalTurnMoves 约束根着法），
     *     找出每个首步对应的最佳回合结束局面；
     *  2. 再对这些候选终局做对手下一掷的期望应手搜索：枚举 21 种骰面组合
     *     （豹子权重 1、非豹子权重 2，合计 36），对手在每种骰面下选择其最优完整回合，
     *     用加权平均分选出真正让对手最难应对的首步；
     *  3. 搜索只操作副本上的状态并在 finally 中完整恢复，不污染真实棋局。
     */
    fun aiBestMove(side: Int): BgMove? {
        if (winner != 0 || dice.isEmpty()) return null
        val rootMoves = legalTurnMoves(side)
        if (rootMoves.isEmpty()) return null
        val orderedRoot = orderAiMoves(side, rootMoves)
        if (orderedRoot.size == 1) return orderedRoot[0]

        val initW = white.copyOf(); val initB = black.copyOf()
        val initBW = barW; val initBB = barB
        val initOW = offW; val initOB = offB
        val initWin = winner; val initDice = ArrayList(dice); val initTurn = turn
        var answer: BgMove? = null
        try {
            answer = chooseBestTurnMove(side, orderedRoot)
        } finally {
            white = initW; black = initB; barW = initBW; barB = initBB
            offW = initOW; offB = initOB; winner = initWin
            dice = initDice; turn = initTurn
        }
        return answer ?: orderedRoot[0]
    }

    private fun chooseBestTurnMove(side: Int, orderedRoot: List<BgMove>): BgMove? {
        val started = System.nanoTime()
        val phase1Deadline = started + 800_000_000L
        val nodeLimit1 = 16_000
        var nodes1 = 0
        val candidates = ArrayList<BgRootCand>(orderedRoot.size)

        fun recordLeaf(used: Int, best: BgLeaf) {
            val sc = when {
                winner != 0 -> if (winner - 1 == side) 1_000_000 else -1_000_000
                else -> evaluate(side)
            }
            if (used > best.used || (used == best.used && sc > best.score)) {
                best.used = used; best.score = sc; best.snap = captureSnap()
            }
        }

        fun dfsOwn(used: Int, best: BgLeaf) {
            if (nodes1 >= nodeLimit1) return
            if ((nodes1 and 63) == 0 && used > 1 && System.nanoTime() > phase1Deadline) return
            nodes1++
            if (winner != 0 || dice.isEmpty()) { recordLeaf(used, best); return }
            val moves = legalMoves(side)
            if (moves.isEmpty()) { recordLeaf(used, best); return }
            for (m in orderAiMoves(side, moves)) {
                if (nodes1 >= nodeLimit1) return
                if ((nodes1 and 63) == 0 && System.nanoTime() > phase1Deadline) return
                val sw = white.copyOf(); val sb = black.copyOf()
                val swb = barW; val sbb = barB; val swo = offW; val sbo = offB
                val swin = winner; val sd = ArrayList(dice)
                applyMoveFor(m, side)
                dfsOwn(used + 1, best)
                white = sw; black = sb; barW = swb; barB = sbb; offW = swo; offB = sbo
                winner = swin; dice = sd
            }
        }

        for (m in orderedRoot) {
            val best = BgLeaf()
            val sw = white.copyOf(); val sb = black.copyOf()
            val swb = barW; val sbb = barB; val swo = offW; val sbo = offB
            val swin = winner; val sd = ArrayList(dice)
            applyMoveFor(m, side)
            if (nodes1 < nodeLimit1 && System.nanoTime() <= phase1Deadline) dfsOwn(1, best)
            if (best.snap == null) {
                best.used = 1
                best.score = if (winner != 0) (if (winner - 1 == side) 1_000_000 else -1_000_000) else evaluate(side)
                best.snap = captureSnap()
            }
            white = sw; black = sb; barW = swb; barB = sbb; offW = swo; offB = sbo
            winner = swin; dice = sd
            candidates.add(BgRootCand(m, best.snap!!, best.used, best.score))
        }

        val cache = HashMap<String, Long>()
        val phase2Deadline = started + 2_200_000_000L
        var bestCand: BgRootCand? = null
        var bestVal = Long.MIN_VALUE
        for (c in candidates) {
            val key = snapKey(c.finalState)
            val exp = cache.getOrPut(key) {
                expectedAfterOpponent(side, c.finalState, phase2Deadline)
            }
            val cur = bestCand
            val better = cur == null || exp > bestVal ||
                (exp == bestVal && (c.staticScore > cur.staticScore ||
                    (c.staticScore == cur.staticScore && c.used > cur.used)))
            if (better) {
                bestVal = exp
                bestCand = c
            }
        }
        return bestCand?.first
    }

    /** 我方回合结束后，对手下一掷 21 种骰面组合的最优应手期望（我方视角）。 */
    private fun expectedAfterOpponent(side: Int, finalState: BgSnap, deadline: Long): Long {
        if (finalState.win != 0) {
            return if (finalState.win - 1 == side) 1_150_000L else -1_150_000L
        }
        restoreSnap(finalState)
        val standOur = evaluate(side).toLong()
        val opp = 1 - side

        fun oneRoll(a: Int, b: Int, isDouble: Boolean): Long {
            restoreSnap(finalState)
            dice = if (isDouble) arrayListOf(a, a, a, a) else arrayListOf(a, b)
            if (System.nanoTime() > deadline) return standOur
            val oppBest = opponentTurnBestScore(opp, 96, deadline)
            return -oppBest.toLong()
        }

        var sum = 0L
        for (d in 1..6) sum += oneRoll(d, d, true)
        for (a in 1..5) {
            for (b in a + 1..6) sum += 2L * oneRoll(a, b, false)
        }
        return sum / 36L
    }

    /**
     * 对手一回合的最优静态分（对手视角，越大代表对手越好）。
     * 用节点上限和截止时间控制耗时；不完整的分支不会计入有效终局，至少保留当前静态分。
     */
    private fun opponentTurnBestScore(opp: Int, nodeLimit: Int, deadline: Long): Int {
        val startMax = maxPlayableDepth(opp)
        val stand = evaluate(opp)
        if (startMax <= 0) return stand
        val rootMoves = legalMoves(opp)
        val largest = dice.maxOrNull() ?: 0
        val topDie = if (startMax <= 1 && dice.size >= 2 && dice.distinct().size > 1) {
            if (rootMoves.any { it.die == largest }) largest else -1
        } else -1

        var best = stand
        var nodes = 0
        var aborted = false

        fun dfs(used: Int) {
            if (aborted) return
            if (nodes >= nodeLimit) { aborted = true; return }
            if ((nodes and 15) == 0 && System.nanoTime() > deadline) { aborted = true; return }
            nodes++
            if (winner != 0) {
                val sc = evaluate(opp)
                if (sc > best) best = sc
                return
            }
            val moves = legalMoves(opp)
            if (moves.isEmpty()) {
                if (used >= startMax) {
                    val sc = evaluate(opp)
                    if (sc > best) best = sc
                }
                return
            }
            if (dice.isEmpty()) {
                val sc = evaluate(opp)
                if (sc > best) best = sc
                return
            }
            for (m in orderAiMoves(opp, moves)) {
                if (aborted) return
                if (used == 0 && topDie >= 1 && m.die != topDie) continue
                val sw = white.copyOf(); val sb = black.copyOf()
                val swb = barW; val sbb = barB; val swo = offW; val sbo = offB
                val swin = winner; val sd = ArrayList(dice)
                applyMoveFor(m, opp)
                dfs(used + 1)
                white = sw; black = sb; barW = swb; barB = sbb; offW = swo; offB = sbo
                winner = swin; dice = sd
            }
        }
        dfs(0)
        return best
    }
}