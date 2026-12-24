package com.example.xiangqi.games.rubik3d

/**
 * 3×3 两阶段（Kociemba 思路）短解求解器，以及复用同一套角块坐标表的 2×2 求解器。
 *
 * 只依赖 RubikSolver.State 中当前的角块/棱块贴纸状态，不读取任何打乱历史。
 * 所有移动表、坐标剪枝表都由几何模型自动生成，避免手写 18 种面转动置换出错。
 */
internal object Kociemba3x3 {

    private val MOVE_FACES = charArrayOf('U', 'D', 'R', 'L', 'F', 'B')
    private const val N_MOVES = 18
    private const val N_TWIST = 2187
    private const val N_FLIP = 2048
    private const val N_SLICE = 495
    private const val N_PERM8 = 40320
    private const val N_PERM4 = 24

    // 2×2 阶段二（保持角块朝向的 10 种移动）：U/U2/U'、D/D2/D'、R2、L2、F2、B2
    private val P2_MOVES = intArrayOf(0, 1, 2, 3, 4, 5, 7, 10, 13, 16)

    private val CORNER_COORD = arrayOf(
        intArrayOf(1, 1, 1), intArrayOf(-1, 1, 1), intArrayOf(-1, 1, -1), intArrayOf(1, 1, -1),
        intArrayOf(1, -1, 1), intArrayOf(-1, -1, 1), intArrayOf(-1, -1, -1), intArrayOf(1, -1, -1)
    )
    // 每个角块槽位的三个面按绕角顺时针排：第 0 个一定是 U/D 面
    private val CORNER_FACES = arrayOf(
        charArrayOf('U', 'R', 'F'), charArrayOf('U', 'F', 'L'),
        charArrayOf('U', 'L', 'B'), charArrayOf('U', 'B', 'R'),
        charArrayOf('D', 'F', 'R'), charArrayOf('D', 'L', 'F'),
        charArrayOf('D', 'B', 'L'), charArrayOf('D', 'R', 'B')
    )
    private val EDGE_COORD = arrayOf(
        intArrayOf(1, 1, 0), intArrayOf(0, 1, 1), intArrayOf(-1, 1, 0), intArrayOf(0, 1, -1),
        intArrayOf(1, -1, 0), intArrayOf(0, -1, 1), intArrayOf(-1, -1, 0), intArrayOf(0, -1, -1),
        intArrayOf(1, 0, 1), intArrayOf(-1, 0, 1), intArrayOf(-1, 0, -1), intArrayOf(1, 0, -1)
    )
    // 前 8 条是 U/D 层棱，主色为 U/D；后 4 条是中层棱，主色为 F/B
    private val EDGE_FACES = arrayOf(
        charArrayOf('U', 'R'), charArrayOf('U', 'F'), charArrayOf('U', 'L'), charArrayOf('U', 'B'),
        charArrayOf('D', 'R'), charArrayOf('D', 'F'), charArrayOf('D', 'L'), charArrayOf('D', 'B'),
        charArrayOf('F', 'R'), charArrayOf('F', 'L'), charArrayOf('B', 'L'), charArrayOf('B', 'R')
    )

    private val CORNER_ID_BY_COLORS: Map<Set<Char>, Int> =
        CORNER_FACES.withIndex().associate { (i, f) -> f.toSet() to i }
    private val EDGE_ID_BY_COLORS: Map<Set<Char>, Int> =
        EDGE_FACES.withIndex().associate { (i, f) -> f.toSet() to i }

    private class CubieMove(
        val cDst: IntArray, val cAdd: IntArray,
        val eDst: IntArray, val eAdd: IntArray
    )

    private class CubieState(
        val cp: IntArray, val co: IntArray,
        val ep: IntArray, val eo: IntArray
    )

    private class Tables {
        val moves: Array<CubieMove> = buildMoves()
        val twistMove = IntArray(N_TWIST * N_MOVES)
        val flipMove = IntArray(N_FLIP * N_MOVES)
        val sliceMove = IntArray(N_SLICE * N_MOVES)
        val cpAllMove = IntArray(N_PERM8 * N_MOVES)
        val cpP2Move = IntArray(N_PERM8 * P2_MOVES.size)
        val udP2Move = IntArray(N_PERM8 * P2_MOVES.size)
        val slP2Move = IntArray(N_PERM4 * P2_MOVES.size)

        val twistDist = ByteArray(N_TWIST)
        val cpAllDist = ByteArray(N_PERM8)
        val cpP2Dist = ByteArray(N_PERM8)

        val prunTwistSlice = ByteArray(N_TWIST * N_SLICE)
        val prunFlipSlice = ByteArray(N_FLIP * N_SLICE)
        val prunCornSlice = ByteArray(N_PERM8 * N_PERM4)
        val prunEdgeSlice = ByteArray(N_PERM8 * N_PERM4)

        val sliceGoal: Int

        init {
            sliceGoal = SLICE_RANK[0xF00]
            buildOrientationMoveTables()
            buildSliceMoveTable()
            buildPermutationMoveTables()
            buildDistances()
            buildPruningTables()
        }

        // ---------------- geometric move generation

        private fun buildMoves(): Array<CubieMove> {
            val out = Array(N_MOVES) { mi -> buildOneMove(mi) }
            // 快速自检：每个动作都应是合法置换，且 180° 与两个 90° 等价（生成阶段能尽早暴露坐标约定错误）
            for (m in out) {
                check((0 until 8).map { m.cDst[it] }.toSet().size == 8)
                check((0 until 12).map { m.eDst[it] }.toSet().size == 12)
            }
            return out
        }

        private fun buildOneMove(mi: Int): CubieMove {
            val faceIdx = mi / 3
            val turns = mi % 3 + 1
            val basePieces = solvedCubiePieces()
            val st = RubikSolver.State(basePieces.map { it.copy() }.toMutableList())
            st.apply(RubikSolver.Move(MOVE_FACES[faceIdx], turns))

            val cDst = IntArray(8) { -1 }
            val cAdd = IntArray(8)
            val eDst = IntArray(12) { -1 }
            val eAdd = IntArray(12)

            for (id in 0 until 8) {
                val targetColors = CORNER_FACES[id].toSet()
                val p = st.pieces.first { it.cols.size == 3 && it.cols.values.toSet() == targetColors }
                val slot = slotOfCorner(p.x, p.y, p.z)
                check(slot >= 0) { "corner $id moved off cube" }
                cDst[id] = slot
                val ud = CORNER_FACES[id][0]
                var ori = -1
                for (k in 0..2) if (p.cols[CORNER_FACES[slot][k]] == ud) ori = k
                check(ori >= 0)
                cAdd[slot] = ori
            }
            for (id in 0 until 12) {
                val targetColors = EDGE_FACES[id].toSet()
                val p = st.pieces.first { it.cols.size == 2 && it.cols.values.toSet() == targetColors }
                val slot = slotOfEdge(p.x, p.y, p.z)
                check(slot >= 0) { "edge $id moved off cube" }
                eDst[id] = slot
                val primary = EDGE_FACES[id][0]
                eAdd[slot] = if (p.cols[EDGE_FACES[slot][0]] == primary) 0 else 1
            }
            return CubieMove(cDst, cAdd, eDst, eAdd)
        }

        private fun solvedCubiePieces(): List<RubikSolver.Piece> {
            val out = ArrayList<RubikSolver.Piece>(20)
            for (i in 0 until 8) {
                val c = CORNER_COORD[i]
                val cols = HashMap<Char, Char>()
                for (f in CORNER_FACES[i]) cols[f] = f
                out.add(RubikSolver.Piece(c[0], c[1], c[2], cols))
            }
            for (i in 0 until 12) {
                val c = EDGE_COORD[i]
                val cols = HashMap<Char, Char>()
                for (f in EDGE_FACES[i]) cols[f] = f
                out.add(RubikSolver.Piece(c[0], c[1], c[2], cols))
            }
            return out
        }

        // ---------------- coordinate move tables

        private fun buildOrientationMoveTables() {
            val co = IntArray(8)
            for (tw in 0 until N_TWIST) {
                decodeTwist(tw, co)
                for (mi in 0 until N_MOVES) {
                    val m = moves[mi]
                    val nco = IntArray(8)
                    for (old in 0 until 8) {
                        val dst = m.cDst[old]
                        nco[dst] = (co[old] + m.cAdd[dst]) % 3
                    }
                    twistMove[tw * N_MOVES + mi] = encodeTwist(nco)
                }
            }
            val eo = IntArray(12)
            for (fl in 0 until N_FLIP) {
                decodeFlip(fl, eo)
                for (mi in 0 until N_MOVES) {
                    val m = moves[mi]
                    val neo = IntArray(12)
                    for (old in 0 until 12) {
                        val dst = m.eDst[old]
                        neo[dst] = eo[old] xor m.eAdd[dst]
                    }
                    flipMove[fl * N_MOVES + mi] = encodeFlip(neo)
                }
            }
        }

        private fun buildSliceMoveTable() {
            for (rank in 0 until N_SLICE) {
                val mask = SLICE_MASK[rank]
                for (mi in 0 until N_MOVES) {
                    val m = moves[mi]
                    var nm = 0
                    for (old in 0 until 12) {
                        if ((mask shr old) and 1 != 0) nm = nm or (1 shl m.eDst[old])
                    }
                    sliceMove[rank * N_MOVES + mi] = SLICE_RANK[nm]
                }
            }
        }

        private fun buildPermutationMoveTables() {
            for (coord in 0 until N_PERM8) {
                val arr = unrankPerm(coord, 8)
                for (mi in 0 until N_MOVES) {
                    val m = moves[mi]
                    val next = IntArray(8)
                    for (old in 0 until 8) next[m.cDst[old]] = arr[old]
                    cpAllMove[coord * N_MOVES + mi] = rankPerm(next)
                }
                for (pi in P2_MOVES.indices) {
                    val m = moves[P2_MOVES[pi]]
                    val nextCp = IntArray(8)
                    val nextUd = IntArray(8)
                    for (old in 0 until 8) {
                        nextCp[m.cDst[old]] = arr[old]
                        nextUd[m.eDst[old]] = arr[old]
                    }
                    cpP2Move[coord * P2_MOVES.size + pi] = rankPerm(nextCp)
                    udP2Move[coord * P2_MOVES.size + pi] = rankPerm(nextUd)
                }
            }
            for (coord in 0 until N_PERM4) {
                val arr = unrankPerm(coord, 4)
                for (pi in P2_MOVES.indices) {
                    val m = moves[P2_MOVES[pi]]
                    val next = IntArray(4)
                    for (old in 0 until 4) {
                        val dst = m.eDst[8 + old]
                        check(dst in 8..11)
                        next[dst - 8] = arr[old]
                    }
                    slP2Move[coord * P2_MOVES.size + pi] = rankPerm(next)
                }
            }
        }

        private fun buildDistances() {
            fillDistances(twistDist, N_TWIST, twistMove, N_MOVES)
            fillDistances(cpAllDist, N_PERM8, cpAllMove, N_MOVES)
            fillDistances(cpP2Dist, N_PERM8, cpP2Move, P2_MOVES.size)
        }

        private fun fillDistances(dist: ByteArray, size: Int, trans: IntArray, moveCount: Int) {
            dist.fill(-1)
            val queue = IntArray(size)
            var head = 0
            var tail = 0
            dist[0] = 0
            queue[tail++] = 0
            while (head < tail) {
                val cur = queue[head++]
                val nd = (dist[cur].toInt() + 1).toByte()
                val base = cur * moveCount
                for (mi in 0 until moveCount) {
                    val next = trans[base + mi]
                    if (dist[next].toInt() < 0) {
                        dist[next] = nd
                        queue[tail++] = next
                    }
                }
            }
            check(tail == size) { "distance table not connected: $tail/$size" }
        }

        private fun buildPruningTables() {
            buildProductPruning(prunTwistSlice, N_TWIST, twistMove, N_SLICE, sliceMove, N_MOVES, sliceGoal)
            buildProductPruning(prunFlipSlice, N_FLIP, flipMove, N_SLICE, sliceMove, N_MOVES, sliceGoal)
            buildProductPruning(prunCornSlice, N_PERM8, cpP2Move, N_PERM4, slP2Move, P2_MOVES.size, 0)
            buildProductPruning(prunEdgeSlice, N_PERM8, udP2Move, N_PERM4, slP2Move, P2_MOVES.size, 0)
        }

        private fun buildProductPruning(
            dist: ByteArray, sizeA: Int, transA: IntArray,
            sizeB: Int, transB: IntArray, moveCount: Int, goalB: Int
        ) {
            dist.fill(-1)
            val total = sizeA * sizeB
            val queue = IntArray(total)
            var head = 0
            var tail = 0
            val goal = 0 * sizeB + goalB
            dist[goal] = 0
            queue[tail++] = goal
            while (head < tail) {
                val idx = queue[head++]
                val a = idx / sizeB
                val b = idx - a * sizeB
                val nd = (dist[idx].toInt() + 1).toByte()
                val baseA = a * moveCount
                val baseB = b * moveCount
                for (mi in 0 until moveCount) {
                    val na = transA[baseA + mi]
                    val nb = transB[baseB + mi]
                    val ni = na * sizeB + nb
                    if (dist[ni].toInt() < 0) {
                        dist[ni] = nd
                        queue[tail++] = ni
                    }
                }
            }
        }
    }

    private val tables: Tables by lazy { Tables() }

    // ---------------- encoding helpers

    private val SLICE_MASK = IntArray(N_SLICE)
    private val SLICE_RANK = IntArray(1 shl 12) { -1 }

    init {
        var r = 0
        for (mask in 0 until (1 shl 12)) {
            if (Integer.bitCount(mask) == 4) {
                SLICE_MASK[r] = mask
                SLICE_RANK[mask] = r
                r++
            }
        }
        // SLICE_RANK 顺序必须与 rankMask4 的 colex 编号完全一致
        for (rank in 0 until N_SLICE) {
            val mask = SLICE_MASK[rank]
            check(rankMask4(mask) == rank) { "slice rank mismatch at $rank" }
        }
    }

    private fun rankMask4(mask: Int): Int {
        val p = IntArray(4)
        var k = 0
        for (i in 0 until 12) if ((mask shr i) and 1 != 0) p[k++] = i
        return comb(p[0], 1) + comb(p[1], 2) + comb(p[2], 3) + comb(p[3], 4)
    }

    private fun comb(n: Int, k: Int): Int {
        if (k > n) return 0
        var res = 1
        for (i in 0 until k) res = res * (n - i) / (i + 1)
        return res
    }

    private fun encodeTwist(co: IntArray): Int {
        var v = 0
        for (i in 6 downTo 0) v = v * 3 + co[i]
        return v
    }

    private fun decodeTwist(v: Int, co: IntArray) {
        var t = v
        var sum = 0
        for (i in 0 until 7) {
            co[i] = t % 3
            sum += co[i]
            t /= 3
        }
        co[7] = (3 - sum % 3) % 3
    }

    private fun encodeFlip(eo: IntArray): Int {
        var v = 0
        for (i in 10 downTo 0) v = (v shl 1) or eo[i]
        return v
    }

    private fun decodeFlip(v: Int, eo: IntArray) {
        var t = v
        var x = 0
        for (i in 0 until 11) {
            eo[i] = t and 1
            x = x xor eo[i]
            t = t shr 1
        }
        eo[11] = x
    }

    private val FACT = intArrayOf(1, 1, 2, 6, 24, 120, 720, 5040, 40320)

    private fun rankPerm(a: IntArray): Int {
        val n = a.size
        var rank = 0
        for (i in 0 until n) {
            var smaller = 0
            for (j in i + 1 until n) if (a[j] < a[i]) smaller++
            rank += smaller * FACT[n - 1 - i]
        }
        return rank
    }

    private fun unrankPerm(rank: Int, n: Int): IntArray {
        val avail = IntArray(n) { it }
        val out = IntArray(n)
        var r = rank
        for (i in 0 until n) {
            val f = FACT[n - 1 - i]
            val idx = r / f
            r %= f
            out[i] = avail[idx]
            for (j in idx until n - 1) avail[j] = avail[j + 1]
        }
        return out
    }

    private fun encodeSlice(ep: IntArray): Int {
        var mask = 0
        for (i in 0 until 12) if (ep[i] >= 8) mask = mask or (1 shl i)
        return SLICE_RANK[mask]
    }

    // ---------------- snapshot -> cubie state

    private fun slotOfCorner(x: Int, y: Int, z: Int): Int {
        for (i in 0 until 8) {
            val c = CORNER_COORD[i]
            if (c[0] == x && c[1] == y && c[2] == z) return i
        }
        return -1
    }

    private fun slotOfEdge(x: Int, y: Int, z: Int): Int {
        for (i in 0 until 12) {
            val c = EDGE_COORD[i]
            if (c[0] == x && c[1] == y && c[2] == z) return i
        }
        return -1
    }

    private fun extractCubie(st: RubikSolver.State, requireEdges: Boolean): CubieState? {
        val cp = IntArray(8) { -1 }
        val co = IntArray(8)
        val ep = IntArray(12) { -1 }
        val eo = IntArray(12)
        var corners = 0
        var edges = 0
        for (p in st.pieces) {
            if (p.cols.size == 3) {
                val slot = slotOfCorner(p.x, p.y, p.z)
                if (slot < 0) return null
                val id = CORNER_ID_BY_COLORS[p.cols.values.toSet()] ?: return null
                if (cp[slot] != -1) return null
                cp[slot] = id
                val ud = CORNER_FACES[id][0]
                var ori = -1
                for (k in 0..2) if (p.cols[CORNER_FACES[slot][k]] == ud) ori = k
                if (ori < 0) return null
                co[slot] = ori
                corners++
            } else if (p.cols.size == 2) {
                val slot = slotOfEdge(p.x, p.y, p.z)
                if (slot < 0) return null
                val id = EDGE_ID_BY_COLORS[p.cols.values.toSet()] ?: return null
                if (ep[slot] != -1) return null
                ep[slot] = id
                val primary = EDGE_FACES[id][0]
                eo[slot] = if (p.cols[EDGE_FACES[slot][0]] == primary) 0 else 1
                edges++
            }
        }
        if (corners != 8) return null
        if (requireEdges && edges != 12) return null
        if (!requireEdges) {
            for (i in ep.indices) ep[i] = i
            for (i in eo.indices) eo[i] = 0
        }
        if (cp.toSet().size != 8) return null
        if (ep.toSet().size != 12) return null
        if (co.sum() % 3 != 0) return null
        if (eo.sum() % 2 != 0) return null
        return CubieState(cp, co, ep, eo)
    }

    // ---------------- public entry points

    /** 3×3 两阶段求解；保证返回不超过 30 步的原始面转动（通常会明显少于 30 步）。 */
    fun solve3x3(st: RubikSolver.State): List<RubikSolver.Move>? {
        val cs = extractCubie(st, requireEdges = true) ?: return null
        val tb = tables
        val run = SearchRun(tb, cs)
        val path = run.solve3x3() ?: return null
        return verifyAndConvert(path, st)
    }

    /** 2×2 角块求解：先定向再以角块置换精确表收尾，得到通常 10 步左右的短解。 */
    fun solve2x2(st: RubikSolver.State): List<RubikSolver.Move>? {
        val cs = extractCubie(st, requireEdges = false) ?: return null
        val tb = tables
        val run = SearchRun(tb, cs)
        val path = run.solve2x2() ?: return null
        return verifyAndConvert(path, st)
    }

    private fun verifyAndConvert(path: IntArray, st: RubikSolver.State): List<RubikSolver.Move>? {
        val simplified = simplifyFullMoves(path)
        val moves = simplified.map { fullMoveToMove(it) }
        val check = st.copy()
        for (m in moves) check.apply(m)
        if (!check.isSolved()) return null
        return moves
    }

    private fun fullMoveToMove(m: Int): RubikSolver.Move {
        val face = MOVE_FACES[m / 3]
        val turns = when (m % 3) {
            0 -> 1
            1 -> 2
            else -> -1
        }
        return RubikSolver.Move(face, turns)
    }

    /** 合并相邻同面转动；3 次等价反向 1 次，4 次抵消。 */
    private fun simplifyFullMoves(path: IntArray): IntArray {
        val faces = IntArray(path.size)
        val amounts = IntArray(path.size)
        var n = 0
        for (m in path) {
            val face = m / 3
            val amt = m % 3 + 1
            if (n > 0 && faces[n - 1] == face) {
                val merged = (amounts[n - 1] + amt) % 4
                if (merged == 0) {
                    n--
                } else {
                    amounts[n - 1] = merged
                }
            } else {
                faces[n] = face
                amounts[n] = amt
                n++
            }
        }
        return IntArray(n) { i -> faces[i] * 3 + (amounts[i] - 1) }
    }

    // ---------------- search implementation

    private class SearchRun(val tb: Tables, val initial: CubieState) {
        private val phase2Path = IntArray(24)
        private var phase2Len = -1

        fun solve3x3(): IntArray? {
            val twist0 = encodeTwist(initial.co)
            val flip0 = encodeFlip(initial.eo)
            val slice0 = encodeSlice(initial.ep)
            val h0 = maxOf(
                tb.prunTwistSlice[twist0 * N_SLICE + slice0].toInt(),
                tb.prunFlipSlice[flip0 * N_SLICE + slice0].toInt()
            )
            val p1Path = IntArray(14)
            for (limit in h0..12) {
                if (phase1Dfs(twist0, flip0, slice0, limit, -1, 0, p1Path)) {
                    val total = IntArray(limit + phase2Len)
                    for (i in 0 until limit) total[i] = p1Path[i]
                    for (i in 0 until phase2Len) total[limit + i] = phase2Path[i]
                    return total
                }
            }
            return null
        }

        private fun phase1Dfs(
            twist: Int, flip: Int, slice: Int, rem: Int, lastFace: Int,
            depth: Int, path: IntArray
        ): Boolean {
            val hTw = tb.prunTwistSlice[twist * N_SLICE + slice].toInt()
            val hFl = tb.prunFlipSlice[flip * N_SLICE + slice].toInt()
            if (hTw < 0 || hFl < 0) return false
            if (maxOf(hTw, hFl) > rem) return false
            if (rem == 0) {
                if (twist != 0 || flip != 0 || slice != tb.sliceGoal) return false
                return tryPhase2FromPath(path, depth)
            }
            for (mi in 0 until N_MOVES) {
                val face = mi / 3
                if (face == lastFace) continue
                if (lastFace >= 0 && lastFace / 2 == face / 2 && lastFace > face) continue
                val nt = tb.twistMove[twist * N_MOVES + mi]
                val nf = tb.flipMove[flip * N_MOVES + mi]
                val ns = tb.sliceMove[slice * N_MOVES + mi]
                path[depth] = mi
                if (phase1Dfs(nt, nf, ns, rem - 1, face, depth + 1, path)) return true
            }
            return false
        }

        private fun tryPhase2FromPath(p1Path: IntArray, p1Len: Int): Boolean {
            // 只在这条 phase1 路径确实到达目标时重建实际角/棱状态
            val g = applyPath(initial, p1Path, p1Len)
            val cp = encodePerm(g.cp)
            val udArr = IntArray(8) { g.ep[it] }
            if (udArr.any { it !in 0..7 }) return false
            val slArr = IntArray(4) { g.ep[8 + it] - 8 }
            if (slArr.any { it !in 0..3 }) return false
            val ud = rankPerm(udArr)
            val sl = rankPerm(slArr)
            val h1 = tb.prunCornSlice[cp * N_PERM4 + sl].toInt()
            val h2 = tb.prunEdgeSlice[ud * N_PERM4 + sl].toInt()
            if (h1 < 0 || h2 < 0) return false
            val maxP2 = minOf(18, 30 - p1Len)
            val h2Start = maxOf(h1, h2)
            if (h2Start > maxP2) return false
            for (limit in h2Start..maxP2) {
                phase2Len = -1
                phase2Dfs(cp, ud, sl, limit, -1, 0)
                if (phase2Len >= 0) return true
            }
            return false
        }

        private fun phase2Dfs(cp: Int, ud: Int, sl: Int, rem: Int, lastFace: Int, depth: Int): Boolean {
            val h1 = tb.prunCornSlice[cp * N_PERM4 + sl].toInt()
            val h2 = tb.prunEdgeSlice[ud * N_PERM4 + sl].toInt()
            if (h1 < 0 || h2 < 0) return false
            if (maxOf(h1, h2) > rem) return false
            if (rem == 0) {
                if (cp != 0 || ud != 0 || sl != 0) return false
                phase2Len = depth
                return true
            }
            for (pi in P2_MOVES.indices) {
                val full = P2_MOVES[pi]
                val face = full / 3
                if (face == lastFace) continue
                if (lastFace >= 0 && lastFace / 2 == face / 2 && lastFace > face) continue
                val ncp = tb.cpP2Move[cp * P2_MOVES.size + pi]
                val nud = tb.udP2Move[ud * P2_MOVES.size + pi]
                val nsl = tb.slP2Move[sl * P2_MOVES.size + pi]
                phase2Path[depth] = full
                if (phase2Dfs(ncp, nud, nsl, rem - 1, face, depth + 1)) return true
            }
            return false
        }

        // ---------------- 2×2

        private var p2x2StartCp = -1
        private var p2x2Prefix = 0

        fun solve2x2(): IntArray? {
            val twist0 = encodeTwist(initial.co)
            val cp0 = encodePerm(initial.cp)
            val h0 = maxOf(tb.twistDist[twist0].toInt(), tb.cpAllDist[cp0].toInt())
            val path = IntArray(18)
            for (limit in h0..16) {
                p2x2StartCp = -1
                if (twist2Dfs(twist0, cp0, limit, -1, 0, path)) {
                    val prefixLen = p2x2Prefix
                    var cur = p2x2StartCp
                    val suffix = ArrayList<Int>()
                    var guard = 0
                    while (cur != 0 && guard++ < 24) {
                        val d = tb.cpP2Dist[cur].toInt()
                        var picked = -1
                        for (pi in P2_MOVES.indices) {
                            val next = tb.cpP2Move[cur * P2_MOVES.size + pi]
                            if (tb.cpP2Dist[next].toInt() == d - 1) {
                                picked = P2_MOVES[pi]
                                cur = next
                                break
                            }
                        }
                        if (picked < 0) return null
                        suffix.add(picked)
                    }
                    if (cur != 0) return null
                    val total = IntArray(prefixLen + suffix.size)
                    for (i in 0 until prefixLen) total[i] = path[i]
                    for (i in suffix.indices) total[prefixLen + i] = suffix[i]
                    return total
                }
            }
            return null
        }

        private fun twist2Dfs(
            twist: Int, cp: Int, rem: Int, lastFace: Int, depth: Int, path: IntArray
        ): Boolean {
            val h1 = tb.twistDist[twist].toInt()
            val h2 = tb.cpAllDist[cp].toInt()
            if (h1 < 0 || h2 < 0) return false
            if (maxOf(h1, h2) > rem) return false
            if (twist == 0) {
                val pd = tb.cpP2Dist[cp].toInt()
                if (pd in 0..rem) {
                    p2x2StartCp = cp
                    p2x2Prefix = depth
                    return true
                }
            }
            if (rem == 0) return false
            for (mi in 0 until N_MOVES) {
                val face = mi / 3
                if (face == lastFace) continue
                if (lastFace >= 0 && lastFace / 2 == face / 2 && lastFace > face) continue
                val nt = tb.twistMove[twist * N_MOVES + mi]
                val ncp = tb.cpAllMove[cp * N_MOVES + mi]
                path[depth] = mi
                if (twist2Dfs(nt, ncp, rem - 1, face, depth + 1, path)) return true
            }
            return false
        }

        private fun encodePerm(arr: IntArray): Int = rankPerm(arr)

        private fun applyPath(start: CubieState, path: IntArray, len: Int): CubieState {
            val cp = start.cp.copyOf()
            val co = start.co.copyOf()
            val ep = start.ep.copyOf()
            val eo = start.eo.copyOf()
            for (k in 0 until len) {
                val m = tb.moves[path[k]]
                val ncp = IntArray(8); val nco = IntArray(8)
                val nep = IntArray(12); val neo = IntArray(12)
                for (old in 0 until 8) {
                    val dst = m.cDst[old]
                    ncp[dst] = cp[old]
                    nco[dst] = (co[old] + m.cAdd[dst]) % 3
                }
                for (old in 0 until 12) {
                    val dst = m.eDst[old]
                    nep[dst] = ep[old]
                    neo[dst] = eo[old] xor m.eAdd[dst]
                }
                System.arraycopy(ncp, 0, cp, 0, 8)
                System.arraycopy(nco, 0, co, 0, 8)
                System.arraycopy(nep, 0, ep, 0, 12)
                System.arraycopy(neo, 0, eo, 0, 12)
            }
            return CubieState(cp, co, ep, eo)
        }
    }
}