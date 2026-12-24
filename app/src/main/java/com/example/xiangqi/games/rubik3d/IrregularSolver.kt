package com.example.xiangqi.games.rubik3d

import java.util.Random
import kotlin.math.abs

/**
 * 异形魔方通用真求解器（第一批）：
 * 把每个魔方的贴纸位置抽成 0..N-1 的槽位，从当前真实状态得到“贴纸 -> 槽位”的排列；
 * 用各魔方自己的合法转动生成置换群，通过 Schreier–Sims 稳定子链把任意状态拆成合法转动序列。
 * 全程只读取当前几何状态，不依赖打乱历史，也不倒放。
 */
internal object IrregularSolver {

    // 第一批接入真求解器的异形魔方（其余异形魔方留到第二批）。
    private val BATCH1_CUSTOM = setOf(
        "floppy", "cuboid_123", "pyramorphix", "ivy", "dino",
        "skewb", "skewb_diamond", "skewb_ultimate", "pyraminx"
    )

    private val BATCH1_SHAPE = setOf("mirror", "ghost", "mirror_2", "axis_2", "fisher_2")

    // 第二批走通用 BSGS 的异形（其余走 Batch2MacroSolver 的宏求解）。
    private val BATCH2_GENERIC = setOf("mastermorphix")
    // 长方体：正方形截面层 90°、长方形截面层 180°。
    private val CUBOID_GENERIC = setOf(
        "cuboid_335", "cuboid_223", "cuboid_233", "cuboid_224", "cuboid_334"
    )

    val SUPPORTED_KEYS: Set<String> =
        BATCH1_CUSTOM + BATCH1_SHAPE + BATCH2_GENERIC + CUBOID_GENERIC + Batch2MacroSolver.SUPPORTED_KEYS

    private val cache = HashMap<String, List<GroupSolver>>()

    fun supports(key: String): Boolean = key in SUPPORTED_KEYS

    internal fun auditPuzzle(key: String): String {
        val fresh = RubikFactory.create(key)
        val slots = slotsOf(fresh)
        val raw = fresh.randomMoves(Random(20261223L), 900)
        val distinct = ArrayList<MoveSpec>()
        for (m in raw) {
            val a = normalizeAngle(m.angleDeg)
            if (abs(a) < 0.02f) continue
            val mm = m.copy(angleDeg = a)
            if (distinct.none {
                    it.sameSelection(mm) && (it.axis dot mm.axis) > 0.9995f &&
                        abs(normalizeAngle(it.angleDeg - mm.angleDeg)) < 0.05f
                }) distinct.add(mm)
        }
        val selSizes = distinct.map { fresh.selectedPieceIds(it).size }.toSet()
        var genOk = 0
        for (m in distinct) {
            fresh.reset(); fresh.applyMove(m)
            if (extractState(fresh, slots) != null) genOk++
        }
        fresh.reset()
        val scr = fresh.randomMoves(Random(7), 12)
        for (m in scr) fresh.applyMove(m)
        val scrState = extractState(fresh, slots) != null
        return "audit key=$key pieces=${fresh.pieces.size} stickers=${slots.size} distinctMoves=${distinct.size} selSizes=$selSizes genOk=$genOk/${distinct.size} scrambleExtract=$scrState"
    }

    internal fun dumpGeneratorPerms(key: String): String {
        val fresh = RubikFactory.create(key)
        val slots = slotsOf(fresh)
        val gens = collectGenerators(key)
        val sb = StringBuilder()
        sb.append("KEY ").append(key).append(" N ").append(slots.size).append("\n")
        for (sl in slots) {
            sb.append("SLOT ").append(sl.cx).append(",").append(sl.cy).append(",").append(sl.cz)
                .append(",").append(sl.nx).append(",").append(sl.ny).append(",").append(sl.nz).append("\n")
        }
        for (p in fresh.pieces) {
            sb.append("PIECE ").append(p.initCenter.x).append(",").append(p.initCenter.y).append(",").append(p.initCenter.z)
                .append(",").append(p.stickers.size).append("\n")
        }
        for (g in gens) {
            sb.append(g.move.axis.x).append(",").append(g.move.axis.y).append(",").append(g.move.axis.z)
                .append(",").append(g.move.angleDeg).append(",").append(g.move.mode).append(",").append(g.move.value)
                .append(" | ")
            sb.append(g.perm.joinToString(",")).append("\n")
        }
        return sb.toString()
    }

    fun solve(puzzle: Puzzle3D): List<MoveSpec>? {
        if (!supports(puzzle.key)) return null
        if (puzzle.key in Batch2MacroSolver.SUPPORTED_KEYS) return Batch2MacroSolver.solve(puzzle)
        if (puzzle.key !in BATCH1_CUSTOM && puzzle.key !in BATCH2_GENERIC && puzzle.key !in CUBOID_GENERIC) return null
        val solvers = cache[puzzle.key] ?: synchronized(cache) {
            cache[puzzle.key] ?: buildSolvers(puzzle.key).also { cache[puzzle.key] = it }
        }
        val slots = solvers.firstOrNull()?.slots ?: return null
        val state = extractState(puzzle, slots) ?: return null
        var best: List<MoveSpec>? = null
        for (solver in solvers) {
            val res = try {
                solver.solveState(state)
            } catch (e: Exception) {
                null
            }
            if (res != null && (best == null || res.size < best.size)) best = res
        }
        return best
    }

    // ------------------------------------------------------------ slot geometry

    internal class Slot(
        val cx: Float, val cy: Float, val cz: Float,
        val nx: Float, val ny: Float, val nz: Float
    )

    private fun initCentroid(s: Sticker3D): V3 {
        val v = s.initVerts
        var x = 0f; var y = 0f; var z = 0f
        var i = 0
        while (i + 2 < v.size) {
            x += v[i]; y += v[i + 1]; z += v[i + 2]
            i += 3
        }
        val n = maxOf(1, v.size / 3).toFloat()
        return V3(x / n, y / n, z / n)
    }

    internal fun slotsOf(puzzle: Puzzle3D): List<Slot> {
        val out = ArrayList<Slot>()
        for (p in puzzle.pieces) {
            for (s in p.stickers) {
                val c = initCentroid(s)
                val n = s.initLogicalNormal
                out.add(Slot(c.x, c.y, c.z, n.x, n.y, n.z))
            }
        }
        return out
    }

    private fun matchSlot(slots: List<Slot>, cx: Float, cy: Float, cz: Float, nx: Float, ny: Float, nz: Float): Int {
        var best = -1
        var bestScore = Float.MAX_VALUE
        for (i in slots.indices) {
            val sl = slots[i]
            val dx = cx - sl.cx; val dy = cy - sl.cy; val dz = cz - sl.cz
            val d2 = dx * dx + dy * dy + dz * dz
            if (d2 > 0.09f) continue
            val dot = nx * sl.nx + ny * sl.ny + nz * sl.nz
            if (dot < 0.86f) continue
            val score = d2 + (1f - dot) * 0.08f
            if (score < bestScore) {
                bestScore = score
                best = i
            }
        }
        return best
    }

    internal fun extractState(puzzle: Puzzle3D, slots: List<Slot>): IntArray? {
        val n = slots.size
        val out = IntArray(n) { -1 }
        for (p in puzzle.pieces) {
            for (s in p.stickers) {
                val hc = initCentroid(s)
                val home = matchSlot(
                    slots,
                    hc.x, hc.y, hc.z,
                    s.initLogicalNormal.x, s.initLogicalNormal.y, s.initLogicalNormal.z
                )
                if (home < 0 || out[home] != -1) return null
                val cc = s.centroid()
                val cur = matchSlot(
                    slots,
                    cc.x, cc.y, cc.z,
                    s.logicalNormal.x, s.logicalNormal.y, s.logicalNormal.z
                )
                if (cur < 0) return null
                out[home] = cur
            }
        }
        val seen = BooleanArray(n)
        for (v in out) {
            if (v < 0 || v >= n || seen[v]) return null
            seen[v] = true
        }
        return out
    }

    // ------------------------------------------------------------ perm / word helpers

    private fun identityPerm(n: Int): IntArray = IntArray(n) { it }

    private fun isIdentity(p: IntArray): Boolean {
        for (i in p.indices) if (p[i] != i) return false
        return true
    }

    private fun samePerm(a: IntArray, b: IntArray): Boolean {
        if (a.size != b.size) return false
        for (i in a.indices) if (a[i] != b[i]) return false
        return true
    }

    /** 标准置换乘法 p*q：先应用 q 再应用 p，即 (p*q)[i] = p[q[i]]。 */
    private fun composePerm(p: IntArray, q: IntArray): IntArray {
        val out = IntArray(p.size)
        for (i in p.indices) out[i] = p[q[i]]
        return out
    }

    private fun inversePerm(p: IntArray): IntArray {
        val out = IntArray(p.size)
        for (i in p.indices) out[p[i]] = i
        return out
    }

    private fun appendMove(stack: ArrayList<MoveSpec>, move: MoveSpec) {
        val a = normalizeAngle(move.angleDeg)
        if (abs(a) < 0.02f) return
        val m = move.copy(angleDeg = a)
        while (stack.isNotEmpty()) {
            val last = stack[stack.size - 1]
            if (last.sameSelection(m) && (last.axis dot m.axis) > 0.9995f) {
                val combined = normalizeAngle(last.angleDeg + m.angleDeg)
                stack.removeAt(stack.size - 1)
                if (abs(combined) < 0.02f) return
                // 用合并后的转动继续与更前一步尝试合并（例如 120+120+120=360）
                val merged = last.copy(angleDeg = combined)
                stack.add(merged)
                if (abs(combined - a) < 0.02f) return
                return
            } else {
                break
            }
        }
        stack.add(m)
    }

    internal fun simplifyMoves(ms: List<MoveSpec>): List<MoveSpec> {
        val stack = ArrayList<MoveSpec>(ms.size)
        for (m in ms) appendMove(stack, m)
        return stack
    }

    private fun concatMoves(first: List<MoveSpec>, second: List<MoveSpec>): List<MoveSpec> {
        if (first.isEmpty()) return simplifyMoves(second)
        if (second.isEmpty()) return simplifyMoves(first)
        val stack = ArrayList<MoveSpec>(first.size + second.size)
        for (m in first) appendMove(stack, m)
        for (m in second) appendMove(stack, m)
        return stack
    }

    private class Word(val perm: IntArray, val moves: List<MoveSpec>) {
        fun inverse(): Word {
            val invMoves = ArrayList<MoveSpec>(moves.size)
            for (i in moves.indices.reversed()) invMoves.add(moves[i].inverted())
            return Word(inversePerm(perm), simplifyMoves(invMoves))
        }
    }

    /** 标准乘积 a*b（先 b 后 a）的 Word；转动列表按实际执行顺序拼接。 */
    private fun composeWord(a: Word, b: Word): Word =
        Word(composePerm(a.perm, b.perm), concatMoves(b.moves, a.moves))

    // ------------------------------------------------------------ Schreier–Sims group solver

    private class Level(
        val base: Int,
        val gens: List<Word>,
        val orbit: Map<Int, Word>,
        val invOrbit: Map<Int, Word>
    )

    private class GroupSolver(
        val slots: List<Slot>,
        val n: Int,
        val baseOrder: IntArray,
        val sgs: List<Word>,
        val levels: List<Level>
    ) {
        fun solveState(state: IntArray): List<MoveSpec>? {
            if (state.size != n || isIdentity(state)) return emptyList()
            var cur = inversePerm(state)
            val factors = ArrayList<Word>()
            for (j in 0 until n) {
                val b = baseOrder[j]
                val y = cur[b]
                if (y == b) continue
                val level = levels[j]
                val ty = level.orbit[y] ?: return null
                val invTy = level.invOrbit[y] ?: return null
                cur = composePerm(invTy.perm, cur)
                factors.add(ty)
            }
            if (!isIdentity(cur)) return null
            val out = ArrayList<MoveSpec>()
            for (k in factors.indices.reversed()) out.addAll(factors[k].moves)
            return simplifyMoves(out)
        }
    }

    internal class RawGenerator(val move: MoveSpec, val perm: IntArray)

    internal fun collectGenerators(key: String): List<RawGenerator> {
        val fresh = RubikFactory.create(key)
        val slots = slotsOf(fresh)
        val raw = fresh.randomMoves(Random(20261223L), 900)
        val distinctMoves = ArrayList<MoveSpec>()
        for (m in raw) {
            val a = normalizeAngle(m.angleDeg)
            if (abs(a) < 0.02f) continue
            val mm = m.copy(angleDeg = a)
            val exists = distinctMoves.any { old ->
                old.sameSelection(mm) && (old.axis dot mm.axis) > 0.9995f &&
                    abs(normalizeAngle(old.angleDeg - mm.angleDeg)) < 0.05f
            }
            if (!exists) distinctMoves.add(mm)
        }
        val out = ArrayList<RawGenerator>()
        for (m in distinctMoves) {
            fresh.reset()
            fresh.applyMove(m)
            val perm = extractState(fresh, slots)
            if (perm == null) {
                fresh.reset()
                continue
            }
            fresh.reset()
            if (isIdentity(perm)) continue
            if (out.any { samePerm(it.perm, perm) }) continue
            out.add(RawGenerator(m, perm))
        }
        return out
    }

    private fun fixesBefore(p: IntArray, baseOrder: IntArray, level: Int): Boolean {
        for (i in 0 until level) {
            val b = baseOrder[i]
            if (p[b] != b) return false
        }
        return true
    }

    private fun buildLevel(base: Int, gens: List<Word>, n: Int): Level {
        val orbit = HashMap<Int, Word>()
        val dist = HashMap<Int, Int>()
        val pq = java.util.PriorityQueue<Pair<Int, Int>>(compareBy { it.first })
        orbit[base] = Word(identityPerm(n), emptyList())
        dist[base] = 0
        pq.add(0 to base)
        while (pq.isNotEmpty()) {
            val (dx, x) = pq.poll() ?: break
            if (dx != (dist[x] ?: continue)) continue
            val wx = orbit[x] ?: continue
            for (g in gens) {
                val y = g.perm[x]
                val w = maxOf(1, g.moves.size)
                val nd = dx + w
                val old = dist[y]
                if (old == null || nd < old) {
                    dist[y] = nd
                    orbit[y] = composeWord(g, wx)
                    pq.add(nd to y)
                }
            }
        }
        val invOrbit = HashMap<Int, Word>(orbit.size * 2)
        for ((k, w) in orbit) invOrbit[k] = w.inverse()
        return Level(base, gens, orbit, invOrbit)
    }

    private fun buildLevels(sgs: List<Word>, n: Int, baseOrder: IntArray): List<Level> {
        val out = ArrayList<Level>(n)
        for (j in 0 until n) {
            val gens = ArrayList<Word>()
            for (g in sgs) if (fixesBefore(g.perm, baseOrder, j)) gens.add(g)
            out.add(buildLevel(baseOrder[j], gens, n))
        }
        return out
    }

    private class PermSet {
        private val buckets = HashMap<Int, MutableList<IntArray>>()

        fun add(p: IntArray): Boolean {
            val h = p.contentHashCode()
            val list = buckets.getOrPut(h) { ArrayList() }
            for (q in list) if (q.contentEquals(p)) return false
            list.add(p)
            return true
        }
    }

    private fun buildGroup(n: Int, generators: List<RawGenerator>, baseOrder: IntArray): Pair<List<Word>, List<Level>>? {
        val sgs = ArrayList<Word>()
        val permSet = PermSet()
        for (g in generators) {
            if (permSet.add(g.perm)) {
                sgs.add(Word(g.perm, listOf(g.move)))
            }
        }
        var guard = 0
        while (true) {
            guard++
            if (guard > 400 || sgs.size > 1200) return null
            val levels = buildLevels(sgs, n, baseOrder)
            val newGens = ArrayList<Word>()
            scan@ for (i in 0 until n) {
                val li = levels[i]
                val giList = li.gens
                for (s in giList) {
                    for (x in li.orbit.keys) {
                        val gx = s.perm[x]
                        val tx = li.orbit[x] ?: continue
                        val tgxInv = li.invOrbit[gx] ?: continue
                        // Schreier 生成元：tgx^{-1} * s * tx，固定 base 点 0..i
                        val sch = composeWord(composeWord(tgxInv, s), tx)
                        if (isIdentity(sch.perm)) continue
                        var cur = sch
                        var newLevel = -1
                        for (j in i + 1 until n) {
                            val b = baseOrder[j]
                            val y = cur.perm[b]
                            if (y == b) continue
                            val lj = levels[j]
                            val tyInv = lj.invOrbit[y]
                            if (tyInv == null) {
                                newLevel = j
                                break
                            }
                            cur = composeWord(tyInv, cur)
                        }
                        if (newLevel >= 0 && !isIdentity(cur.perm) && permSet.add(cur.perm)) {
                            newGens.add(cur)
                            // 一轮批量补多个生成元，避免每补一个就把全部层重建一遍。
                            if (newGens.size >= 32) break@scan
                        }
                    }
                }
            }
            if (newGens.isEmpty()) return sgs to levels
            sgs.addAll(newGens)
        }
    }

    private fun buildSolvers(key: String): List<GroupSolver> {
        val fresh = RubikFactory.create(key)
        val slots = slotsOf(fresh)
        val n = slots.size
        val gens = collectGenerators(key)
        val orders = ArrayList<IntArray>()
        orders.add(IntArray(n) { it })
        orders.add(IntArray(n) { n - 1 - it })
        val mid = n / 2
        orders.add(IntArray(n) { if (it < mid) 2 * it else 2 * (it - mid) + 1 })
        orders.add(IntArray(n) { i -> if (i % 2 == 0) i / 2 else n - 1 - i / 2 })
        orders.add(IntArray(n) { i -> if (i % 2 == 0) mid + i / 2 else i / 2 })
        for (seed in intArrayOf(17, 29, 43)) {
            val arr = IntArray(n) { it }
            val rnd = Random(seed.toLong() + n * 131L)
            for (i in n - 1 downTo 1) {
                val j = rnd.nextInt(i + 1)
                val t = arr[i]; arr[i] = arr[j]; arr[j] = t
            }
            orders.add(arr)
        }
        val out = ArrayList<GroupSolver>()
        // 长方体用 BSGS 构建较慢，只需要一套基序列即可；其余异形多试几套以缩短步数。
        val tryOrders = if (key in CUBOID_GENERIC) orders.take(1) else orders
        for (order in tryOrders) {
            val group = buildGroup(n, gens, order) ?: continue
            out.add(GroupSolver(slots, n, order, group.first, group.second))
        }
        if (out.isEmpty()) {
            val sgs = gens.map { Word(it.perm, listOf(it.move)) }
            val order = IntArray(n) { it }
            out.add(GroupSolver(slots, n, order, sgs, buildLevels(sgs, n, order)))
        }
        java.util.Collections.reverse(out)
        return out
    }
}
