package com.example.xiangqi.games.other

/** 步步为营 Quoridor：9×9 棋盘、10 面围栏、走子/跳子/绕跳、放墙不封死双方路径。 */
object QuoridorRules {
    const val N = 9
    const val W = 8
    const val INF = 999

    const val H_KIND = 0
    const val V_KIND = 1

    val DR = intArrayOf(-1, 1, 0, 0)
    val DC = intArrayOf(0, 0, -1, 1)

    fun initialPawns(): IntArray = intArrayOf(8 * N + 4, 4)
    fun initialWallsLeft(): IntArray = intArrayOf(10, 10)
    fun targetRow(side: Int): Int = if (side == 1) 0 else N - 1
    fun hasWon(pawns: IntArray, side: Int): Boolean = pawns[side - 1] / N == targetRow(side)

    private fun inBounds(r: Int, c: Int) = r in 0 until N && c in 0 until N

    /** 横墙槽 h[wr,wc] 同时挡住第 wr/wr+1 行之间第 wc、wc+1 两列；竖墙槽同理挡两行。 */
    private fun blockedVertical(r: Int, c: Int, h: BooleanArray): Boolean {
        if (c <= 7 && h[r * W + c]) return true
        if (c >= 1 && h[r * W + (c - 1)]) return true
        return false
    }

    private fun blockedHorizontal(r: Int, c: Int, v: BooleanArray): Boolean {
        if (r <= 7 && v[r * W + c]) return true
        if (r >= 1 && v[(r - 1) * W + c]) return true
        return false
    }

    /** 从 (r,c) 朝四个基本方向之一走一格是否没有越界/挡墙。 */
    fun canStep(r: Int, c: Int, dr: Int, dc: Int, h: BooleanArray, v: BooleanArray): Boolean {
        val nr = r + dr; val nc = c + dc
        if (!inBounds(nr, nc)) return false
        return when {
            dr == 1 -> !blockedVertical(r, c, h)
            dr == -1 -> !blockedVertical(r - 1, c, h)
            dc == 1 -> !blockedHorizontal(r, c, v)
            dc == -1 -> !blockedHorizontal(r, c - 1, v)
            else -> false
        }
    }

    /** 轮到某方时，棋子的全部合法走法（含直跳与绕对手斜跳）。 */
    fun pawnMoves(pos: Int, opp: Int, h: BooleanArray, v: BooleanArray): List<Int> {
        val r = pos / N; val c = pos % N
        val out = ArrayList<Int>(8)
        for (d in 0 until 4) {
            val dr = DR[d]; val dc = DC[d]
            if (!canStep(r, c, dr, dc, h, v)) continue
            val nr = r + dr; val nc = c + dc
            val mid = nr * N + nc
            if (mid != opp) {
                out.add(mid)
                continue
            }
            // 对面紧邻：先看正后方直跳；被墙/边界挡住时可绕到对手两侧斜跳
            val jr = nr + dr; val jc = nc + dc
            if (inBounds(jr, jc) && canStep(nr, nc, dr, dc, h, v)) {
                out.add(jr * N + jc)
            } else {
                val pr = -dc; val pc = dr // 垂直方向
                for (sign in intArrayOf(1, -1)) {
                    val sr = nr + pr * sign; val sc = nc + pc * sign // 对手身侧的目标格
                    if (!inBounds(sr, sc)) continue
                    // 对手与目标格之间若有围栏，则不能斜跳到那一侧
                    if (!canStep(nr, nc, pr * sign, pc * sign, h, v)) continue
                    val t = sr * N + sc
                    if (t != opp && t != pos) out.add(t)
                }
            }
        }
        return out
    }

    /** 某方棋子到其目标底线的最短步数（BFS，墙用 h/v 数组，索引 r*8+c）。 */
    fun bfsDist(start: Int, targetRow: Int, h: BooleanArray, v: BooleanArray): Int {
        val sr = start / N; val sc = start % N
        if (sr == targetRow) return 0
        val dist = IntArray(N * N) { -1 }
        val q = IntArray(N * N)
        var head = 0; var tail = 0
        dist[start] = 0; q[tail++] = start
        while (head < tail) {
            val cur = q[head++]
            val r = cur / N; val c = cur % N
            for (d in 0 until 4) {
                val dr = DR[d]; val dc = DC[d]
                if (!canStep(r, c, dr, dc, h, v)) continue
                val np = (r + dr) * N + (c + dc)
                if (dist[np] >= 0) continue
                dist[np] = dist[cur] + 1
                if (r + dr == targetRow) return dist[np]
                q[tail++] = np
            }
        }
        return INF
    }

    private fun pathsOk(pawns: IntArray, h: BooleanArray, v: BooleanArray): Boolean =
        bfsDist(pawns[0], 0, h, v) < INF && bfsDist(pawns[1], N - 1, h, v) < INF

    /**
     * 墙位本身是否为空且不与平行邻位重叠。
     * 一面横墙占满 wc、wc+1 两列之间的边界，因此同排相邻槽位 (wr, wc±1) 会重叠；
     * 竖墙占满 wr、wr+1 两行之间的边界，同列相邻槽位 (wr±1, wc) 会重叠；
     * 同槽位的横竖墙会在中心交叉，也要排除。
     */
    fun isWallSlotFree(kind: Int, wr: Int, wc: Int, h: BooleanArray, v: BooleanArray): Boolean {
        if (wr !in 0 until W || wc !in 0 until W) return false
        val idx = wr * W + wc
        if (h[idx] || v[idx]) return false
        return if (kind == H_KIND) {
            (wc == 0 || !h[idx - 1]) && (wc == W - 1 || !h[idx + 1])
        } else {
            (wr == 0 || !v[idx - W]) && (wr == W - 1 || !v[idx + W])
        }
    }

    /** 指定类型/位置的围栏是否可放（有空余、不重叠不交叉、不封死任一方）。 */
    fun canPlaceWall(
        kind: Int, wr: Int, wc: Int, pawns: IntArray, h: BooleanArray, v: BooleanArray,
        wallsLeft: IntArray, side: Int
    ): Boolean {
        if (side !in 1..2 || wallsLeft[side - 1] <= 0) return false
        if (!isWallSlotFree(kind, wr, wc, h, v)) return false
        val idx = wr * W + wc
        return if (kind == H_KIND) {
            h[idx] = true
            val ok = pathsOk(pawns, h, v)
            h[idx] = false
            ok
        } else {
            v[idx] = true
            val ok = pathsOk(pawns, h, v)
            v[idx] = false
            ok
        }
    }

    fun applyWall(kind: Int, wr: Int, wc: Int, h: BooleanArray, v: BooleanArray) {
        if (kind == H_KIND) h[wr * W + wc] = true else v[wr * W + wc] = true
    }

    fun removeWall(kind: Int, wr: Int, wc: Int, h: BooleanArray, v: BooleanArray) {
        if (kind == H_KIND) h[wr * W + wc] = false else v[wr * W + wc] = false
    }

    /** 全盘围栏布局是否合法：不允许同槽位横竖交叉、平行相邻槽位重叠。 */
    fun isWallLayoutValid(h: BooleanArray, v: BooleanArray): Boolean {
        for (r in 0 until W) for (c in 0 until W) {
            val idx = r * W + c
            if (h[idx] && v[idx]) return false
            if (h[idx] && c + 1 < W && h[idx + 1]) return false
            if (v[idx] && r + 1 < W && v[idx + W]) return false
        }
        return true
    }

    /** 存档解析后的完整对局状态。 */
    data class SavedState(
        val pawns: IntArray,
        val wallsLeft: IntArray,
        val turn: Int,
        val over: Boolean,
        val winner: Int,
        val wallHorizontal: Boolean,
        val hWalls: BooleanArray,
        val vWalls: BooleanArray
    )

    /**
     * 解析并完整校验存档。任何字段残缺、字符非法、围栏重叠/交叉、
     * 围栏数量与剩余数不一致、终局与棋子位置矛盾、或某方无路可走，都返回 null。
     */
    fun decodeState(raw: String?): SavedState? {
        if (raw == null) return null
        val p = raw.split("|")
        if (p.size != 8) return null
        val pnList = p[0].split(",").map { it.toIntOrNull() ?: return null }
        val wlList = p[1].split(",").map { it.toIntOrNull() ?: return null }
        if (pnList.size != 2 || pnList.any { it !in 0 until N * N } || pnList[0] == pnList[1]) return null
        if (wlList.size != 2 || wlList.any { it !in 0..10 }) return null
        val turn = when (p[2]) { "1" -> 1; "2" -> 2; else -> return null }
        if (p[3] != "0" && p[3] != "1") return null
        val over = p[3] == "1"
        val winner = p[4].toIntOrNull() ?: return null
        val wallHorizontal = when (p[5]) { "1" -> true; "0" -> false; else -> return null }
        val hs = p[6]; val vs = p[7]
        if (hs.length != W * W || vs.length != W * W) return null
        val h = BooleanArray(W * W); val v = BooleanArray(W * W)
        for (i in 0 until W * W) {
            val hc = hs[i]; val vc = vs[i]
            if (hc != '0' && hc != '1') return null
            if (vc != '0' && vc != '1') return null
            h[i] = hc == '1'; v[i] = vc == '1'
        }
        if (!isWallLayoutValid(h, v)) return null
        val placed = h.count { it } + v.count { it }
        if (placed != (10 - wlList[0]) + (10 - wlList[1])) return null
        val pawns = pnList.toIntArray()
        val wallsLeft = wlList.toIntArray()
        val w1 = hasWon(pawns, 1); val w2 = hasWon(pawns, 2)
        if (over) {
            if (winner !in 1..2) return null
            if (winner == 1 && (!w1 || w2)) return null
            if (winner == 2 && (!w2 || w1)) return null
        } else {
            if (winner != 0 || w1 || w2) return null
        }
        if (!pathsOk(pawns, h, v)) return null
        return SavedState(pawns, wallsLeft, turn, over, winner, wallHorizontal, h, v)
    }
}

private object QuoridorAiLegacy {
    data class Move(
        val to: Int = -1,
        val wallKind: Int = -1,
        val wr: Int = -1, val wc: Int = -1
    ) {
        val isWall: Boolean get() = wallKind >= 0
    }

    private const val WIN = 100_000
    private const val BIG = 1_000_000

    private class Abort : RuntimeException(null, null, false, false)

    /** 每次搜索独立的局面上下文，避免提示与电脑同时思考时共用同一份可变棋盘。 */
    private class Search(
        pawnsIn: IntArray, wallsIn: IntArray, hIn: BooleanArray, vIn: BooleanArray,
        val rootSide: Int, deadlineNs: Long
    ) {
        val h = hIn.copyOf()
        val v = vIn.copyOf()
        val pawns = pawnsIn.copyOf()
        val wallsLeft = wallsIn.copyOf()
        val deadline = deadlineNs
        var nodes = 0

        fun tick() {
            nodes++
            if ((nodes and 127) == 0 && System.nanoTime() > deadline) throw Abort()
        }

        fun evalFor(side: Int): Int {
            val me = side - 1; val op = 1 - me
            val myDist = QuoridorRules.bfsDist(pawns[me], QuoridorRules.targetRow(side), h, v)
            val opDist = QuoridorRules.bfsDist(pawns[op], QuoridorRules.targetRow(3 - side), h, v)
            if (myDist == 0) return WIN - 1
            if (opDist == 0) return -(WIN - 1)
            val myMob = QuoridorRules.pawnMoves(pawns[me], pawns[op], h, v).size
            val opMob = QuoridorRules.pawnMoves(pawns[op], pawns[me], h, v).size
            var sc = (opDist - myDist) * 100 + (wallsLeft[me] - wallsLeft[op]) * 4 + (myMob - opMob) * 2
            // 临门一脚的紧迫度：对手离底线只差一步而我方还远时，必须优先围堵
            if (myDist == 1 && opDist > 1) sc += 1500
            if (opDist == 1 && myDist > 1) sc -= 1500
            return sc
        }

        fun generateActions(side: Int, limit: Int): List<Move> {
            tick()
            val me = side - 1; val op = 1 - me
            val scored = ArrayList<Pair<Move, Int>>()
            val savedPos = pawns[me]
            for (to in QuoridorRules.pawnMoves(pawns[me], pawns[op], h, v)) {
                pawns[me] = to
                val sc = evalFor(side)
                pawns[me] = savedPos
                scored.add(Move(to = to) to sc)
            }
            if (wallsLeft[me] > 0) {
                for (kind in 0..1) for (wr in 0 until 8) for (wc in 0 until 8) {
                    val idx = wr * 8 + wc
                    if (!QuoridorRules.isWallSlotFree(kind, wr, wc, h, v)) continue
                    if (kind == 0) h[idx] = true else v[idx] = true
                    val ok = QuoridorRules.bfsDist(pawns[0], 0, h, v) < QuoridorRules.INF &&
                        QuoridorRules.bfsDist(pawns[1], 8, h, v) < QuoridorRules.INF
                    val sc = if (ok) evalFor(side) else Int.MIN_VALUE
                    if (kind == 0) h[idx] = false else v[idx] = false
                    if (ok) scored.add(Move(wallKind = kind, wr = wr, wc = wc) to sc)
                }
            }
            scored.sortByDescending { it.second }
            return scored.take(limit.coerceAtLeast(1)).map { it.first }
        }

        fun search(turn: Int, depth: Int, alpha0: Int, beta0: Int): Int {
            tick()
            if (QuoridorRules.hasWon(pawns, 1)) return if (rootSide == 1) WIN else -WIN
            if (QuoridorRules.hasWon(pawns, 2)) return if (rootSide == 2) WIN else -WIN
            if (depth <= 0) return evalFor(rootSide)
            val actions = generateActions(turn, if (depth >= 3) 9 else 20)
            if (actions.isEmpty()) return evalFor(rootSide)
            var alpha = alpha0; var beta = beta0
            if (turn == rootSide) {
                var best = -BIG
                for (a in actions) {
                    val sc = applyRecurseUndo(a, turn, alpha, beta, depth)
                    if (sc > best) best = sc
                    if (best > alpha) alpha = best
                    if (alpha >= beta) break
                }
                return best
            } else {
                var best = BIG
                for (a in actions) {
                    val sc = applyRecurseUndo(a, turn, alpha, beta, depth)
                    if (sc < best) best = sc
                    if (best < beta) beta = best
                    if (alpha >= beta) break
                }
                return best
            }
        }

        private fun applyRecurseUndo(a: Move, turn: Int, alpha: Int, beta: Int, depth: Int): Int {
            val savedPawn = pawns[turn - 1]
            val savedWalls = wallsLeft[turn - 1]
            if (a.isWall) {
                QuoridorRules.applyWall(a.wallKind, a.wr, a.wc, h, v)
                wallsLeft[turn - 1]--
            } else pawns[turn - 1] = a.to
            val sc = search(3 - turn, depth - 1, alpha, beta)
            if (a.isWall) {
                QuoridorRules.removeWall(a.wallKind, a.wr, a.wc, h, v)
                wallsLeft[turn - 1] = savedWalls
            } else pawns[turn - 1] = savedPawn
            return sc
        }
    }

    fun bestMove(
        pawnsIn: IntArray, wallsIn: IntArray, hIn: BooleanArray, vIn: BooleanArray,
        side: Int, level: Int, budgetMs: Long = 700L
    ): Move? {
        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(60L) * 1_000_000L
        val ctx = Search(pawnsIn, wallsIn, hIn, vIn, side, deadline)
        val maxDepth = when (level) { 0 -> 1; 2 -> 3; else -> 2 }
        var best: Move? = null
        var bestScore = -BIG
        try {
            for (d in 1..maxDepth) {
                val rootActions = ctx.generateActions(side, when (level) { 0 -> 8; 2 -> 24; else -> 16 })
                var iterBest: Move? = null
                var iterScore = -BIG
                var alpha = -BIG
                for (a in rootActions) {
                    if (d > 1 && System.nanoTime() > deadline) throw Abort()
                    val savedPawn = ctx.pawns[side - 1]
                    val savedWalls = ctx.wallsLeft[side - 1]
                    if (a.isWall) {
                        QuoridorRules.applyWall(a.wallKind, a.wr, a.wc, ctx.h, ctx.v)
                        ctx.wallsLeft[side - 1]--
                    } else ctx.pawns[side - 1] = a.to
                    val sc = if (QuoridorRules.hasWon(ctx.pawns, side)) WIN else ctx.search(3 - side, d - 1, alpha, BIG)
                    if (a.isWall) {
                        QuoridorRules.removeWall(a.wallKind, a.wr, a.wc, ctx.h, ctx.v)
                        ctx.wallsLeft[side - 1] = savedWalls
                    } else ctx.pawns[side - 1] = savedPawn
                    if (sc > iterScore) { iterScore = sc; iterBest = a }
                    if (sc > alpha) alpha = sc
                }
                if (iterBest != null) { best = iterBest; bestScore = iterScore }
                if (bestScore >= WIN - 100) break
                if (System.nanoTime() > deadline) break
            }
        } catch (_: Abort) {
            // 保留上一层完整搜索结果
        }
        if (best == null) {
            val fallbackCtx = Search(pawnsIn, wallsIn, hIn, vIn, side, System.nanoTime() + 200_000_000L)
            best = fallbackCtx.generateActions(side, 1).firstOrNull()
        }
        return best
    }
}