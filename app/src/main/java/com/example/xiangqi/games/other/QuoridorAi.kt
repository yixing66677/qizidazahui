package com.example.xiangqi.games.other

import kotlin.math.min

/**
 * 步步为营（Quoridor）AI v2：
 * - 迭代加深 Alpha-Beta + Zobrist 置换表 + 时间预算
 * - 真实步数 BFS 会把“对手棋子挡路 / 贴身直跳 / 绕跳”算进去，不再只看墙
 * - 叶节点先做一步杀/一步被杀的战术检测，避免地平线漏算
 * - 评估加入竞速节奏（谁先走）、最短路径条数（路线弹性）、机动性、剩余围栏价值
 * - 根节点全盘枚举所有合法墙位（不会漏掉关键封堵/预埋），排序后截断
 * - 深层内节点只枚举对手最短路径上的关键墙位，兼顾棋力与手机端响应速度
 */
object QuoridorAi {
    data class Move(
        val isWall: Boolean,
        val wallKind: Int = 0,
        val wr: Int = 0,
        val wc: Int = 0,
        val to: Int = -1
    )

    private const val N = 9
    private const val W = 8
    private const val CELLS = 81
    private const val WALLS = 64
    private const val INF = 999
    private const val WIN = 1_000_000
    private const val INF_SCORE = 2_000_000
    private const val PATH_CAP = 24
    private const val TT_SIZE = 1 shl 16
    private const val TT_MASK = TT_SIZE - 1
    private const val HISTORY_SIZE = 2048
    private val SIGNS = intArrayOf(1, -1)

    private val Z_TABLE: Triple<Array<LongArray>, Array<LongArray>, LongArray> = run {
        var s = 0x123456789ABCDEF1L
        fun nxt(): Long {
            s = s * 6364136223846793005L + 1442695040888963407L
            return s
        }
        val zp = Array(2) { LongArray(CELLS) { nxt() } }
        val zw = Array(2) { LongArray(WALLS) { nxt() } }
        val turn = LongArray(2) { nxt() }
        Triple(zp, zw, turn)
    }
    private val ZP = Z_TABLE.first
    private val ZW = Z_TABLE.second
    private val TURN_Z = Z_TABLE.third

    private class AbortSearch : RuntimeException(null, null, false, false)

    private class Action(val move: Move, val score: Int)

    private fun pack(dist: Int, paths: Int): Long =
        (dist.toLong() shl 32) or (paths.toLong() and 0xffffffffL)

    private fun distOf(info: Long): Int = (info ushr 32).toInt()
    private fun pathsOf(info: Long): Int = info.toInt()

    private class Search(
        pawnsIn: IntArray,
        hIn: BooleanArray,
        vIn: BooleanArray,
        wallsIn: IntArray,
        private val rootSide: Int,
        private val deadlineNs: Long
    ) {
        val pawns = pawnsIn.copyOf()
        val h = hIn.copyOf()
        val v = vIn.copyOf()
        val wallsLeft = wallsIn.copyOf()
        var hash = 0L
        private var nodes = 0

        private val queue = IntArray(CELLS)
        private val dSearch = IntArray(CELLS)
        private val waysSearch = IntArray(CELLS)
        private val dFrom = IntArray(CELLS)
        private val dTo = IntArray(CELLS)

        private var bfsTargetRow = 0
        private var bfsTail = 0
        private var bfsMin = INF
        private var bfsTotalWays = 0

        private val ttKey = LongArray(TT_SIZE)
        private val ttDepth = ByteArray(TT_SIZE)
        private val ttScore = IntArray(TT_SIZE)
        private val ttFlag = ByteArray(TT_SIZE)
        private val ttMove = IntArray(TT_SIZE) { -1 }
        private val killers = IntArray(32) { -1 }
        private val history = IntArray(HISTORY_SIZE)

        init {
            for (i in 0 until 2) hash = hash xor ZP[i][pawns[i]]
            for (i in 0 until WALLS) {
                if (h[i]) hash = hash xor ZW[0][i]
                if (v[i]) hash = hash xor ZW[1][i]
            }
        }

        private fun keyFor(turn: Int): Long {
            val wc = wallsLeft[0] * 16 + wallsLeft[1]
            return hash xor TURN_Z[turn - 1] xor (wc * -0x61c8864680b583ebL)
        }

        private fun encodeMove(m: Move): Int =
            if (m.isWall) 1000 + m.wallKind * WALLS + m.wr * W + m.wc else m.to

        fun applyAction(m: Move, side: Int) {
            val me = side - 1
            if (!m.isWall) {
                val old = pawns[me]
                hash = hash xor ZP[me][old] xor ZP[me][m.to]
                pawns[me] = m.to
            } else {
                val idx = m.wr * W + m.wc
                if (m.wallKind == QuoridorRules.H_KIND) h[idx] = true else v[idx] = true
                hash = hash xor ZW[m.wallKind][idx]
                wallsLeft[me]--
            }
        }

        fun undoAction(m: Move, side: Int, prevPawn: Int) {
            val me = side - 1
            if (!m.isWall) {
                val cur = pawns[me]
                hash = hash xor ZP[me][cur] xor ZP[me][prevPawn]
                pawns[me] = prevPawn
            } else {
                val idx = m.wr * W + m.wc
                if (m.wallKind == QuoridorRules.H_KIND) h[idx] = false else v[idx] = false
                hash = hash xor ZW[m.wallKind][idx]
                wallsLeft[me]++
            }
        }

        /** 只考虑围栏的几何最短步数（用于合法性：不能封死任一方）。 */
        private fun geomDist(start: Int, targetRow: Int): Int {
            if (start / N == targetRow) return 0
            val dist = dSearch
            dist.fill(-1)
            var head = 0
            var tail = 0
            dist[start] = 0
            queue[tail++] = start
            while (head < tail) {
                val cur = queue[head++]
                val r = cur / N
                val c = cur % N
                val nd = dist[cur] + 1
                for (d in 0 until 4) {
                    val dr = QuoridorRules.DR[d]
                    val dc = QuoridorRules.DC[d]
                    if (!QuoridorRules.canStep(r, c, dr, dc, h, v)) continue
                    val nr = r + dr
                    val nc = c + dc
                    val np = nr * N + nc
                    if (dist[np] >= 0) continue
                    if (nr == targetRow) return nd
                    dist[np] = nd
                    queue[tail++] = np
                }
            }
            return INF
        }

        private fun bfsRelax(np: Int, nr: Int, nd: Int, waysCur: Int) {
            if (nr == bfsTargetRow) {
                if (nd < bfsMin) {
                    bfsMin = nd
                    bfsTotalWays = waysCur
                } else if (nd == bfsMin) {
                    bfsTotalWays = min(PATH_CAP, bfsTotalWays + waysCur)
                }
                return
            }
            val old = dSearch[np]
            if (old < 0) {
                dSearch[np] = nd
                waysSearch[np] = waysCur
                queue[bfsTail++] = np
            } else if (old == nd) {
                waysSearch[np] = min(PATH_CAP, waysSearch[np] + waysCur)
            }
        }

        /**
         * 计算某方在“对手棋子原地不动”时的真实最短步数，并统计最短路径条数（封顶）。
         * 对手挡在正前方时按规则展开直跳/绕跳，因此贴身肉搏时的步数也准确。
         */
        private fun bfsInfo(start: Int, targetRow: Int, opp: Int): Long {
            if (start / N == targetRow) return pack(0, 1)
            val dist = dSearch
            val ways = waysSearch
            dist.fill(-1)
            ways.fill(0)
            var head = 0
            bfsTail = 0
            bfsTargetRow = targetRow
            bfsMin = INF
            bfsTotalWays = 0
            dist[start] = 0
            ways[start] = 1
            queue[bfsTail++] = start
            while (head < bfsTail) {
                val cur = queue[head++]
                val cd = dist[cur]
                if (cd >= bfsMin) break
                val r = cur / N
                val c = cur % N
                val nd = cd + 1
                val cw = ways[cur]
                for (d in 0 until 4) {
                    val dr = QuoridorRules.DR[d]
                    val dc = QuoridorRules.DC[d]
                    if (!QuoridorRules.canStep(r, c, dr, dc, h, v)) continue
                    val nr = r + dr
                    val nc = c + dc
                    val mid = nr * N + nc
                    if (mid != opp) {
                        bfsRelax(mid, nr, nd, cw)
                        continue
                    }
                    // 对手紧邻：直跳优先；被墙/边界挡住才允许绕到对手两侧斜跳
                    val jr = nr + dr
                    val jc = nc + dc
                    if (jr in 0 until N && jc in 0 until N &&
                        QuoridorRules.canStep(nr, nc, dr, dc, h, v)
                    ) {
                        bfsRelax(jr * N + jc, jr, nd, cw)
                    } else {
                        val pr = -dc
                        val pc = dr
                        for (sign in SIGNS) {
                            val sr = nr + pr * sign
                            val sc = nc + pc * sign
                            if (sr !in 0 until N || sc !in 0 until N) continue
                            if (!QuoridorRules.canStep(nr, nc, pr * sign, pc * sign, h, v)) continue
                            bfsRelax(sr * N + sc, sr, nd, cw)
                        }
                    }
                }
            }
            return if (bfsMin >= INF) pack(INF, 0) else pack(bfsMin, bfsTotalWays)
        }

        /** 对手贴身挡死时，评估回退到几何距离，避免把“暂时无子可走”误判成输棋。 */
        private fun ensureFiniteInfo(info: Long, start: Int, targetRow: Int): Long {
            if (distOf(info) < INF) return info
            val gd = geomDist(start, targetRow)
            return pack(gd, 1)
        }

        private fun bfsMap(start: Int, dist: IntArray) {
            dist.fill(-1)
            var head = 0
            var tail = 0
            dist[start] = 0
            queue[tail++] = start
            while (head < tail) {
                val cur = queue[head++]
                val r = cur / N
                val c = cur % N
                for (d in 0 until 4) {
                    val dr = QuoridorRules.DR[d]
                    val dc = QuoridorRules.DC[d]
                    if (!QuoridorRules.canStep(r, c, dr, dc, h, v)) continue
                    val np = (r + dr) * N + (c + dc)
                    if (dist[np] >= 0) continue
                    dist[np] = dist[cur] + 1
                    queue[tail++] = np
                }
            }
        }

        /** 多源 BFS：每个格子到目标行任意一列的最短距离。 */
        private fun distToRow(targetRow: Int, dist: IntArray) {
            dist.fill(-1)
            var head = 0
            var tail = 0
            val rowStart = targetRow * N
            for (c in 0 until N) {
                dist[rowStart + c] = 0
                queue[tail++] = rowStart + c
            }
            while (head < tail) {
                val cur = queue[head++]
                val r = cur / N
                val c = cur % N
                for (d in 0 until 4) {
                    val dr = QuoridorRules.DR[d]
                    val dc = QuoridorRules.DC[d]
                    if (!QuoridorRules.canStep(r, c, dr, dc, h, v)) continue
                    val np = (r + dr) * N + (c + dc)
                    if (dist[np] >= 0) continue
                    dist[np] = dist[cur] + 1
                    queue[tail++] = np
                }
            }
        }

        private fun addWallSlot(out: MutableList<Int>, seen: BooleanArray, kind: Int, wr: Int, wc: Int) {
            if (wr !in 0 until W || wc !in 0 until W) return
            val idx = wr * W + wc
            val code = kind * WALLS + idx
            if (!seen[code]) {
                seen[code] = true
                out.add(code)
            }
        }

        /**
         * 找出所有能挡住对手某条最短路径边的围栏格。
         * 比起全盘 128 个墙位，通常只剩 10~25 个真正有竞速价值的候选。
         */
        private fun shortestPathWallSlots(oppPawn: Int, oppTarget: Int): List<Int> {
            bfsMap(oppPawn, dFrom)
            distToRow(oppTarget, dTo)
            val opDist = dTo[oppPawn]
            if (opDist >= INF || opDist <= 0) return emptyList()
            val seen = BooleanArray(WALLS * 2)
            val out = ArrayList<Int>(24)
            for (u in 0 until CELLS) {
                val du = dFrom[u]
                if (du < 0) continue
                val dtu = dTo[u]
                if (dtu >= INF || du + dtu != opDist) continue
                val r = u / N
                val c = u % N
                for (d in 0 until 4) {
                    val dr = QuoridorRules.DR[d]
                    val dc = QuoridorRules.DC[d]
                    if (!QuoridorRules.canStep(r, c, dr, dc, h, v)) continue
                    val nr = r + dr
                    val nc = c + dc
                    val np = nr * N + nc
                    if (dTo[np] != dtu - 1 || dFrom[np] != du + 1) continue
                    if (nc == c) {
                        val boundary = if (nr == r + 1) r else r - 1
                        addWallSlot(out, seen, QuoridorRules.H_KIND, boundary, c)
                        addWallSlot(out, seen, QuoridorRules.H_KIND, boundary, c - 1)
                    } else {
                        val boundary = if (nc == c + 1) c else c - 1
                        addWallSlot(out, seen, QuoridorRules.V_KIND, r, boundary)
                        addWallSlot(out, seen, QuoridorRules.V_KIND, r - 1, boundary)
                    }
                }
            }
            return out
        }

        private fun evaluateInfo(perspective: Int, sideToMove: Int, myInfo: Long, opInfo: Long): Int {
            val myDist = distOf(myInfo)
            val opDist = distOf(opInfo)
            if (myDist == 0) return WIN - 1
            if (opDist == 0) return -WIN + 1
            if (myDist >= INF) return -WIN / 2
            if (opDist >= INF) return WIN / 2
            val me = perspective - 1
            val opp = 1 - me

            var sc = (opDist - myDist) * 140
            // 竞速节奏：步数接近时，谁先走决定谁能先到底线
            val margin = opDist - myDist
            if (margin in -2..2) {
                val winsRace = if (sideToMove == perspective) margin >= 0 else margin >= 1
                sc += if (winsRace) 170 else -170
            }
            if (myDist == 1) sc += 700
            if (myDist == 2) sc += 140
            if (opDist == 1) sc -= 1300
            if (opDist == 2) sc -= 240

            // 最短路线条数：路线越多越不怕被堵，对手路线越少越容易被封死
            sc += min(pathsOf(myInfo), 16) * 6 - min(pathsOf(opInfo), 16) * 8

            val myMob = QuoridorRules.pawnMoves(pawns[me], pawns[opp], h, v).size
            val opMob = QuoridorRules.pawnMoves(pawns[opp], pawns[me], h, v).size
            sc += (myMob - opMob) * 4
            // 保留围栏的潜在价值
            sc += (wallsLeft[me] - wallsLeft[opp]) * 12
            return sc
        }

        private fun evaluate(perspective: Int, sideToMove: Int): Int {
            val me = perspective - 1
            val opp = 1 - me
            val myTarget = QuoridorRules.targetRow(perspective)
            val opTarget = QuoridorRules.targetRow(3 - perspective)
            val myInfo = ensureFiniteInfo(bfsInfo(pawns[me], myTarget, pawns[opp]), pawns[me], myTarget)
            val opInfo = ensureFiniteInfo(bfsInfo(pawns[opp], opTarget, pawns[me]), pawns[opp], opTarget)
            return evaluateInfo(perspective, sideToMove, myInfo, opInfo)
        }

        private fun canWinNow(side: Int): Boolean {
            val me = side - 1
            val target = QuoridorRules.targetRow(side)
            if (pawns[me] / N == target) return true
            for (to in QuoridorRules.pawnMoves(pawns[me], pawns[1 - me], h, v)) {
                if (to / N == target) return true
            }
            return false
        }

        private fun addWallAction(
            side: Int, me: Int, opp: Int, myTarget: Int, opTarget: Int,
            kind: Int, wr: Int, wc: Int, out: MutableList<Action>
        ) {
            if (!QuoridorRules.isWallSlotFree(kind, wr, wc, h, v)) return
            val idx = wr * W + wc
            if (kind == QuoridorRules.H_KIND) h[idx] = true else v[idx] = true
            wallsLeft[me]--

            var myInfo = bfsInfo(pawns[me], myTarget, pawns[opp])
            var opInfo = bfsInfo(pawns[opp], opTarget, pawns[me])
            var legal = true
            if (distOf(myInfo) >= INF) {
                val gd = geomDist(pawns[me], myTarget)
                if (gd >= INF) legal = false else myInfo = pack(gd, 1)
            }
            if (legal && distOf(opInfo) >= INF) {
                val gd = geomDist(pawns[opp], opTarget)
                if (gd >= INF) legal = false else opInfo = pack(gd, 1)
            }
            val sc = if (legal) evaluateInfo(side, 3 - side, myInfo, opInfo) else 0

            wallsLeft[me]++
            if (kind == QuoridorRules.H_KIND) h[idx] = false else v[idx] = false
            if (legal) out.add(Action(Move(true, kind, wr, wc), sc))
        }

        fun generateActions(side: Int, limit: Int, broadWalls: Boolean = false): MutableList<Action> {
            val me = side - 1
            val opp = 1 - me
            val out = ArrayList<Action>(32)
            val myTarget = QuoridorRules.targetRow(side)
            val opTarget = QuoridorRules.targetRow(3 - side)
            val oppPawn = pawns[opp]
            val from = pawns[me]

            // 1) 走子
            val moves = QuoridorRules.pawnMoves(from, oppPawn, h, v)
            for (to in moves) {
                pawns[me] = to
                val sc = if (to / N == myTarget) {
                    WIN
                } else {
                    val myInfo = ensureFiniteInfo(bfsInfo(to, myTarget, oppPawn), to, myTarget)
                    val opInfo = ensureFiniteInfo(bfsInfo(oppPawn, opTarget, to), oppPawn, opTarget)
                    evaluateInfo(side, 3 - side, myInfo, opInfo)
                }
                pawns[me] = from
                out.add(Action(Move(false, to = to), sc))
            }

            // 2) 围栏
            if (wallsLeft[me] > 0) {
                if (broadWalls) {
                    // 根节点全盘枚举：不放过任何合法封堵/预埋墙位
                    for (kind in 0..1) for (wr in 0 until W) for (wc in 0 until W) {
                        addWallAction(side, me, opp, myTarget, opTarget, kind, wr, wc, out)
                    }
                } else {
                    // 深层只保留对手当前最短路径上的关键墙位
                    val slots = shortestPathWallSlots(oppPawn, opTarget)
                    for (code in slots) {
                        val kind = code / WALLS
                        val idx = code % WALLS
                        addWallAction(side, me, opp, myTarget, opTarget, kind, idx / W, idx % W, out)
                    }
                }
            }

            out.sortByDescending { it.score }
            if (out.size > limit) {
                val cut = ArrayList<Action>(limit)
                for (i in 0 until limit) cut.add(out[i])
                return cut
            }
            return out
        }

        private fun tick() {
            nodes++
            if ((nodes and 63) == 0 && System.nanoTime() >= deadlineNs) throw AbortSearch()
        }

        fun search(side: Int, depth: Int, alphaIn: Int, betaIn: Int, ply: Int = 0, ext: Int = 0): Int {
            if (QuoridorRules.hasWon(pawns, rootSide)) return WIN
            if (QuoridorRules.hasWon(pawns, 3 - rootSide)) return -WIN
            tick()
            if (depth <= 0) {
                // 一步杀 / 一步被杀检测，防止叶节点因深度截断而漏看临门一脚
                if (canWinNow(side)) return if (side == rootSide) WIN - 1 else -WIN + 1
                // 对手下一手就能进底线：不能让叶节点静态评估糊弄过去，强制延伸一手防守
                if (ext == 0 && canWinNow(3 - side)) return search(side, 1, alphaIn, betaIn, ply, 1)
                return evaluate(rootSide, side)
            }
            val opp = 3 - side

            var alpha = alphaIn
            var beta = betaIn
            val key = keyFor(side)
            val slot = ((key xor (key ushr 32)).toInt()) and TT_MASK
            var ttBest = -1
            if (ttFlag[slot] != 0.toByte() && ttKey[slot] == key) {
                ttBest = ttMove[slot]
                if (ttDepth[slot] >= depth) {
                    val ts = ttScore[slot]
                    when (ttFlag[slot].toInt()) {
                        1 -> return ts
                        2 -> if (ts >= beta) return ts
                        3 -> if (ts <= alpha) return ts
                    }
                }
            }

            val limit = when {
                depth >= 6 -> 8
                depth >= 4 -> 9
                depth == 3 -> 11
                depth == 2 -> 12
                else -> 15
            }
            val actions = generateActions(side, limit)
            if (actions.isEmpty()) return evaluate(rootSide, side)
            // 历史启发参与同层排序（排完再放 TT/杀手着法到最前）
            if (actions.size > 2) {
                actions.sortByDescending {
                    val code = encodeMove(it.move)
                    it.score + (if (code in history.indices) history[code] / 4 else 0)
                }
            }
            if (ttBest >= 0) {
                val idx = actions.indexOfFirst { encodeMove(it.move) == ttBest }
                if (idx > 0) {
                    val tmp = actions[0]
                    actions[0] = actions[idx]
                    actions[idx] = tmp
                }
            }
            val killer = if (ply < killers.size) killers[ply] else -1
            if (killer >= 0 && encodeMove(actions[0].move) != killer) {
                val idx = actions.indexOfFirst { encodeMove(it.move) == killer }
                if (idx > 1) {
                    val tmp = actions[1]
                    actions[1] = actions[idx]
                    actions[idx] = tmp
                }
            }

            val maximizing = side == rootSide
            var best = if (maximizing) -INF_SCORE else INF_SCORE
            var bestMoveEnc = encodeMove(actions[0].move)
            val origAlpha = alpha
            val origBeta = beta

            var firstMove = true
            for (act in actions) {
                val prevPawn = if (!act.move.isWall) pawns[side - 1] else -1
                applyAction(act.move, side)
                val sc = try {
                    if (firstMove) {
                        search(opp, depth - 1, alpha, beta, ply + 1, ext)
                    } else if (maximizing) {
                        // PVS：后续着法先用零窗口验证能否超过当前 alpha，再按需重搜
                        val v = search(opp, depth - 1, alpha, alpha + 1, ply + 1, ext)
                        if (v > alpha && v < beta) search(opp, depth - 1, alpha, beta, ply + 1, ext) else v
                    } else {
                        val v = search(opp, depth - 1, beta - 1, beta, ply + 1, ext)
                        if (v > alpha && v < beta) search(opp, depth - 1, alpha, beta, ply + 1, ext) else v
                    }
                } finally {
                    undoAction(act.move, side, prevPawn)
                }
                firstMove = false
                if (maximizing) {
                    if (sc > best) {
                        best = sc
                        bestMoveEnc = encodeMove(act.move)
                    }
                    if (sc > alpha) alpha = sc
                } else {
                    if (sc < best) {
                        best = sc
                        bestMoveEnc = encodeMove(act.move)
                    }
                    if (sc < beta) beta = sc
                }
                if (alpha >= beta) {
                    val hc = encodeMove(act.move)
                    if (ply < killers.size) killers[ply] = hc
                    if (hc in history.indices) history[hc] = min(12000, history[hc] + depth * depth * 4)
                    break
                }
            }

            val flag = when {
                best <= origAlpha -> 3 // UPPER
                best >= origBeta -> 2 // LOWER
                else -> 1 // EXACT
            }
            if (ttFlag[slot] == 0.toByte() || ttKey[slot] != key || ttDepth[slot].toInt() <= depth) {
                ttKey[slot] = key
                ttDepth[slot] = depth.coerceAtMost(127).toByte()
                ttScore[slot] = best
                ttFlag[slot] = flag.toByte()
                ttMove[slot] = bestMoveEnc
            }
            return best
        }

        fun canSearchMore(): Boolean = System.nanoTime() < deadlineNs
    }

    fun bestMove(
        pawnsIn: IntArray,
        wallsIn: IntArray,
        hIn: BooleanArray,
        vIn: BooleanArray,
        side: Int,
        level: Int,
        budgetMs: Long = 700L
    ): Move? {
        if (side !in 1..2 || pawnsIn.size < 2 || wallsIn.size < 2 ||
            hIn.size < WALLS || vIn.size < WALLS
        ) return null
        val myTarget = QuoridorRules.targetRow(side)
        // 能一步到终点就直接走，省去整个搜索
        val quick = QuoridorRules.pawnMoves(pawnsIn[side - 1], pawnsIn[3 - side - 1], hIn, vIn)
        quick.firstOrNull { it / N == myTarget }?.let { return Move(false, to = it) }

        val budget = budgetMs.coerceAtLeast(30L)
        val deadline = System.nanoTime() + budget * 1_000_000L
        val search = Search(pawnsIn, hIn, vIn, wallsIn, side, deadline)
        val lvl = level.coerceIn(0, 2)
        val rootLimit = when (lvl) {
            0 -> 10
            1 -> 28
            else -> 40
        }
        val rootActions = search.generateActions(side, rootLimit, broadWalls = true)
        if (rootActions.isEmpty()) return null

        val maxDepth = when (lvl) {
            0 -> 2
            1 -> 6
            else -> 10
        }
        var bestAction: Move = rootActions[0].move
        val ordering = rootActions
        val orderScores = IntArray(ordering.size) { ordering[it].score }
        try {
            for (d in 1..maxDepth) {
                var iterBest: Move? = null
                var iterBestScore = -INF_SCORE
                var aborted = false
                var alpha = -INF_SCORE
                val beta = INF_SCORE
                for (i in ordering.indices) {
                    val act = ordering[i]
                    if (d >= 2 && System.nanoTime() >= deadline) {
                        aborted = true
                        break
                    }
                    val me = side - 1
                    val prevPawn = search.pawns[me]
                    search.applyAction(act.move, side)
                    var sc = 0
                    try {
                        sc = search.search(3 - side, d - 1, alpha, beta, 1, 0)
                    } catch (e: AbortSearch) {
                        aborted = true
                    } finally {
                        search.undoAction(act.move, side, prevPawn)
                    }
                    if (aborted) break
                    orderScores[i] = sc
                    if (sc > iterBestScore) {
                        iterBestScore = sc
                        iterBest = act.move
                    }
                    if (sc > alpha) alpha = sc
                    if (alpha >= beta) break
                }
                if (aborted) break
                if (iterBest != null) bestAction = iterBest
                // 按本轮根节点分值重排，下一轮更早遇到好棋，提高截断效率
                val idxs = ordering.indices.sortedByDescending { orderScores[it] }
                val newActions = ArrayList<Action>(ordering.size)
                val newScores = IntArray(ordering.size)
                for (k in idxs.indices) {
                    val idx = idxs[k]
                    newActions.add(ordering[idx])
                    newScores[k] = orderScores[idx]
                }
                ordering.clear(); ordering.addAll(newActions)
                for (k in newScores.indices) orderScores[k] = newScores[k]
                if (iterBestScore >= WIN - 100) break
                if (!search.canSearchMore()) break
            }
        } catch (_: AbortSearch) {
            // 异常时保留已完成迭代的最佳着法
        }
        return bestAction
    }
}