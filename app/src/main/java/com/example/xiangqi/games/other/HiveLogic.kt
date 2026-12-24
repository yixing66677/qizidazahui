package com.example.xiangqi.games.other

import kotlin.random.Random
import kotlin.math.abs

/** 六角格轴向坐标 (q,r)，尖顶六边形。 */
data class Hex(val q: Int, val r: Int) {
    operator fun plus(o: Hex) = Hex(q + o.q, r + o.r)
    operator fun minus(o: Hex) = Hex(q - o.q, r - o.r)
    companion object {
        val DIRS = arrayOf(Hex(1, 0), Hex(1, -1), Hex(0, -1), Hex(-1, 0), Hex(-1, 1), Hex(0, 1))
        fun key(q: Int, r: Int): Int = ((q + 64) shl 8) or (r + 64)
        fun qOf(key: Int): Int = (key shr 8) - 64
        fun rOf(key: Int): Int = (key and 255) - 64
        fun ofKey(key: Int) = Hex(qOf(key), rOf(key))
        fun dist(a: Hex, b: Hex): Int {
            val dq = a.q - b.q; val dr = a.r - b.r
            return (abs(dq) + abs(dr) + abs(dq + dr)) / 2
        }
    }
}

/** 一步棋：place=true 从手里放新子；否则把棋盘上的 pieceId 移到 to。 */
data class HiveMove(val pieceId: Int, val to: Hex, val place: Boolean, val from: Hex? = null)

/** 昆虫棋（标准 11 子：蜂后1、蜘蛛2、甲虫2、蚱蜢3、蚂蚁3）。0~10 先手(你)，11~21 后手(电脑)。 */
class HiveState {
    /** cellKey -> 棋子 id 栈（底→顶），甲虫可叠在别的棋子上。 */
    val cells = LinkedHashMap<Int, ArrayList<Int>>()
    val pos = arrayOfNulls<Hex>(22)
    var turn = 0
    var over = false
    var winner = -1
    /** 已落子手数（每方最多 11） */
    val placedCount = IntArray(2)
    /** 局面重复计数：key 为 [HiveRules.positionKey]，用于三次重复局面判和。 */
    val repCounts = HashMap<Long, Int>()

    fun cellAt(c: Hex): ArrayList<Int>? = cells[Hex.key(c.q, c.r)]
    fun isOccupied(c: Hex): Boolean = cells.containsKey(Hex.key(c.q, c.r))
    fun topAt(c: Hex): Int? = cells[Hex.key(c.q, c.r)]?.lastOrNull()

    fun copy(): HiveState {
        val n = HiveState()
        for ((k, v) in cells) n.cells[k] = ArrayList(v)
        for (i in 0 until 22) n.pos[i] = pos[i]
        n.turn = turn; n.over = over; n.winner = winner
        n.placedCount[0] = placedCount[0]; n.placedCount[1] = placedCount[1]
        n.repCounts.putAll(repCounts)
        return n
    }
}

object HiveRules {
    const val Q = 0; const val S = 1; const val B = 2; const val G = 3; const val A = 4
    const val PER_PLAYER = 11
    val TYPE_OF = IntArray(22) { id ->
        when (id % PER_PLAYER) {
            0 -> Q
            1, 2 -> S
            3, 4 -> B
            5, 6, 7 -> G
            else -> A
        }
    }
    private val TYPE_CHAR = arrayOf("后", "蛛", "甲", "蚱", "蚁")
    private val TYPE_NAME = arrayOf("蜂后", "蜘蛛", "甲虫", "蚱蜢", "蚂蚁")

    fun ownerOf(id: Int): Int = if (id < PER_PLAYER) 0 else 1
    fun typeOf(id: Int): Int = TYPE_OF[id]
    fun typeChar(t: Int): String = TYPE_CHAR[t]
    fun typeName(t: Int): String = TYPE_NAME[t]
    fun pieceName(id: Int): String = typeName(typeOf(id))
    fun queenId(seat: Int): Int = seat * PER_PLAYER
    fun queenOnBoard(s: HiveState, seat: Int): Boolean = s.pos[queenId(seat)] != null

    fun initial(turn: Int = 0): HiveState = HiveState().apply {
        this.turn = turn
        resetRepetition(this)
    }

    /** 与落子顺序无关的局面指纹：包含全部格子上的棋子叠放顺序与当前行动方。 */
    fun positionKey(s: HiveState): Long {
        var h = -0x340d631b7bdddcdbL // FNV-1a 64-bit offset basis
        fun mix(v: Long) {
            h = h xor v
            h *= 0x100000001b3L
        }
        for (k in s.cells.keys.sorted()) {
            mix(k.toLong())
            val st = s.cells[k]!!
            mix(st.size.toLong())
            for (id in st) mix(id.toLong())
        }
        mix(s.turn.toLong())
        return h
    }

    /**
     * 搜索专用轻量局面指纹：只用于置换表，不要求与落子顺序相关的外部格式兼容。
     * 逐格混合后求和，因此与 cells 的插入顺序无关，且无需每次排序；包含叠子顺序与行动方。
     */
    fun searchKey(s: HiveState): Long {
        var sum = 0L
        for ((k, st) in s.cells) {
            var h = mix64(k.toLong() * -0x61c8864680b583ebL + st.size.toLong())
            for (id in st) h = mix64(h xor (id + 1).toLong())
            sum += h
        }
        val side = if (s.turn == 0) 0x123456789abcdefL else -0x61c8864680b583ebL
        return mix64(sum xor side)
    }

    private fun mix64(v: Long): Long {
        var z = v + -0x61c8864680b583ebL
        z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L
        z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L
        return z xor (z ushr 31)
    }

    /** 清空并重新记录当前局面。读档后也调用它，保证历史计数从当前局面开始。 */
    fun resetRepetition(s: HiveState) {
        s.repCounts.clear()
        s.repCounts[positionKey(s)] = 1
    }

    private fun adjacentToOpponent(s: HiveState, c: Hex, opp: Int): Boolean {
        for (d in Hex.DIRS) {
            val stack = s.cellAt(c + d) ?: continue
            for (p in stack) if (ownerOf(p) == opp) return true
        }
        return false
    }

    fun isQueenSurrounded(s: HiveState, seat: Int): Boolean {
        val q = s.pos[queenId(seat)] ?: return false
        for (d in Hex.DIRS) if (!s.isOccupied(q + d)) return false
        return true
    }

    /** 当前行动方的所有合法着法（放子 + 移动）。 */
    fun legalMoves(s: HiveState): List<HiveMove> {
        if (s.over) return emptyList()
        val seat = s.turn
        val opp = 1 - seat
        val out = ArrayList<HiveMove>()
        val placed = s.placedCount[seat]
        val queenOn = queenOnBoard(s, seat)
        val reserve = ArrayList<Int>()
        for (k in 0 until PER_PLAYER) {
            val id = seat * PER_PLAYER + k
            if (s.pos[id] == null) reserve.add(id)
        }
        if (reserve.isNotEmpty() && s.placedCount[0] + s.placedCount[1] < 22) {
            val allowed = if (!queenOn && placed >= 3) listOf(queenId(seat)) else reserve
            if (s.cells.isEmpty()) {
                val origin = Hex(0, 0)
                for (p in allowed) out.add(HiveMove(p, origin, true))
            } else {
                val total = s.placedCount[0] + s.placedCount[1]
                val cands = LinkedHashSet<Hex>()
                for (k in s.cells.keys) {
                    val base = Hex.ofKey(k)
                    for (d in Hex.DIRS) {
                        val c = base + d
                        if (s.isOccupied(c)) continue
                        if (!queenOn && placed == 0 && total == 1) {
                            // 后手第一枚子必须贴着先手第一枚子落下
                            cands.add(c)
                        } else if (!adjacentToOpponent(s, c, opp)) {
                            cands.add(c)
                        }
                    }
                }
                for (c in cands) for (p in allowed) out.add(HiveMove(p, c, true))
            }
        }
        // 蜂后未落场前不能移动棋子
        if (queenOn) {
            for (k in s.cells.keys) {
                val stack = s.cells[k]!!
                val top = stack.last()
                if (ownerOf(top) != seat) continue
                val from = Hex.ofKey(k)
                for (to in destinations(s, top, from)) out.add(HiveMove(top, to, false, from))
            }
        }
        return out
    }

    private fun connected(cells: Collection<Hex>): Boolean {
        if (cells.size <= 1) return true
        val set = cells.toHashSet()
        val start = cells.first()
        val seen = HashSet<Hex>()
        val q = ArrayDeque<Hex>()
        q.add(start); seen.add(start)
        while (q.isNotEmpty()) {
            val cur = q.removeFirst()
            for (d in Hex.DIRS) {
                val nb = cur + d
                if (nb in set && seen.add(nb)) q.add(nb)
            }
        }
        return seen.size == set.size
    }

    private fun commonNeighbors(a: Hex, b: Hex): List<Hex> {
        val around = HashSet<Hex>()
        for (d in Hex.DIRS) around.add(a + d)
        val out = ArrayList<Hex>(2)
        for (d in Hex.DIRS) {
            val c = b + d
            if (c in around) out.add(c)
        }
        return out
    }

    /** 滑步规则：相邻两格的两个公共邻格不能同时被占。 */
    private fun canSlide(from: Hex, to: Hex, occ: (Hex) -> Boolean): Boolean {
        val commons = commonNeighbors(from, to)
        if (commons.size < 2) return true
        var blocked = 0
        for (c in commons) if (occ(c)) blocked++
        return blocked < 2
    }

    /** 计算位于 from 顶层的 pieceId 能走到的目标格（不含原地）。 */
    fun destinations(s: HiveState, pieceId: Int, from: Hex): List<Hex> {
        val fromStack = s.cellAt(from) ?: return emptyList()
        val fromKey = Hex.key(from.q, from.r)
        // 假设棋子已从 from 拿起后的局面
        val occ: (Hex) -> Boolean = { c ->
            if (Hex.key(c.q, c.r) == fromKey) fromStack.size > 1 else s.isOccupied(c)
        }
        val remaining = ArrayList<Hex>()
        for (k in s.cells.keys) {
            val c = Hex.ofKey(k)
            if (occ(c)) remaining.add(c)
        }
        if (!connected(remaining)) return emptyList()
        val remainingSet = remaining.toHashSet()
        val out = ArrayList<Hex>()
        val seen = HashSet<Hex>()
        fun addIfConnected(c: Hex) {
            if (seen.add(c)) {
                val fin = if (c in remainingSet) remainingSet else remainingSet + c
                if (connected(fin)) out.add(c)
            }
        }
        fun hasHiveNeighbor(c: Hex): Boolean {
            for (d in Hex.DIRS) if (occ(c + d)) return true
            return false
        }
        when (typeOf(pieceId)) {
            Q -> {
                for (d in Hex.DIRS) {
                    val to = from + d
                    if (!occ(to) && canSlide(from, to, occ)) addIfConnected(to)
                }
            }
            B -> {
                // 甲虫走一步，可爬到任意相邻格（空格或已有棋子顶部）
                for (d in Hex.DIRS) {
                    val to = from + d
                    if (!occ(to) || s.isOccupied(to)) addIfConnected(to)
                }
            }
            G -> {
                // 蚱蜢：沿直线跳过至少 1 枚连续棋子，落第一空格
                for (d in Hex.DIRS) {
                    var cur = from + d
                    var jumped = false
                    while (occ(cur)) { jumped = true; cur += d }
                    if (jumped) addIfConnected(cur)
                }
            }
            S -> {
                // 蜘蛛：恰好 3 步滑行，不能重复经过同一格
                val path = HashSet<Hex>()
                path.add(from)
                fun dfs(cur: Hex, steps: Int) {
                    if (steps == 3) return
                    for (d in Hex.DIRS) {
                        val nxt = cur + d
                        if (nxt in path || occ(nxt)) continue
                        if (!canSlide(cur, nxt, occ)) continue
                        if (steps + 1 == 3) addIfConnected(nxt)
                        else {
                            path.add(nxt); dfs(nxt, steps + 1); path.remove(nxt)
                        }
                    }
                }
                dfs(from, 0)
            }
            A -> {
                // 蚂蚁：沿蜂巢外围绕行任意步（空格、可滑动、且贴着蜂巢），不能回到原地
                val visited = HashSet<Hex>()
                val queue = ArrayDeque<Hex>()
                visited.add(from)
                for (d in Hex.DIRS) {
                    val nb = from + d
                    if (occ(nb) || nb in visited) continue
                    if (!hasHiveNeighbor(nb)) continue
                    if (!canSlide(from, nb, occ)) continue
                    visited.add(nb); queue.add(nb)
                }
                while (queue.isNotEmpty()) {
                    val cur = queue.removeFirst()
                    addIfConnected(cur)
                    for (d in Hex.DIRS) {
                        val nxt = cur + d
                        if (nxt in visited || occ(nxt)) continue
                        if (!hasHiveNeighbor(nxt)) continue
                        if (!canSlide(cur, nxt, occ)) continue
                        visited.add(nxt); queue.add(nxt)
                    }
                }
            }
        }
        return out
    }

    /** 在 s 上直接执行一步（会切换 turn 并判定围死蜂后）。 */
    fun makeMove(s: HiveState, m: HiveMove): Boolean {
        if (s.over) return false
        val seat = s.turn
        if (m.place) {
            if (s.pos[m.pieceId] != null) return false
            val k = Hex.key(m.to.q, m.to.r)
            s.cells.getOrPut(k) { ArrayList() }.add(m.pieceId)
            s.pos[m.pieceId] = m.to
            s.placedCount[seat]++
        } else {
            val from = m.from ?: s.pos[m.pieceId] ?: return false
            val fk = Hex.key(from.q, from.r)
            val fs = s.cells[fk] ?: return false
            if (fs.isEmpty() || fs.last() != m.pieceId) return false
            fs.removeAt(fs.size - 1)
            if (fs.isEmpty()) s.cells.remove(fk)
            val tk = Hex.key(m.to.q, m.to.r)
            s.cells.getOrPut(tk) { ArrayList() }.add(m.pieceId)
            s.pos[m.pieceId] = m.to
        }
        val opp = 1 - seat
        val oppQ = queenId(opp); val myQ = queenId(seat)
        if (s.pos[oppQ] != null && isQueenSurrounded(s, opp)) {
            s.over = true; s.winner = seat
        } else if (s.pos[myQ] != null && isQueenSurrounded(s, seat)) {
            s.over = true; s.winner = opp
        }
        s.turn = opp
        if (!s.over) {
            val key = positionKey(s)
            val count = (s.repCounts[key] ?: 0) + 1
            s.repCounts[key] = count
            if (count >= 3) {
                // 正式规则：同一局面第三次出现，判和（winner = -1）
                s.over = true; s.winner = -1
            }
        }
        return true
    }

    fun applyMove(s: HiveState, m: HiveMove): HiveState {
        val n = s.copy(); makeMove(n, m); return n
    }
}

private object HiveAiLegacy {
    private const val INF = 1_000_000

    private class Ctx(val deadline: Long) { var aborted = false }

    /** 为当前行动方挑一步；没棋可走返回 null。level: 0入门 1中级 2高级。 */
    fun bestMove(state: HiveState, level: Int, rng: Random, budgetMs: Long = 800L): HiveMove? {
        if (state.over) return null
        val seat = state.turn
        val moves = HiveRules.legalMoves(state)
        if (moves.isEmpty()) return null
        if (moves.size == 1) return moves[0]
        // 1) 一步围死对方蜂后或让对手无子可走直接走；2) 避免自己送死
        val safe = ArrayList<HiveMove>()
        for (m in moves) {
            val n = state.copy(); HiveRules.makeMove(n, m)
            if (!n.over && HiveRules.legalMoves(n).isEmpty()) { n.over = true; n.winner = seat }
            if (n.over) {
                if (n.winner == seat) return m
                continue
            }
            safe.add(m)
        }
        val pool = if (safe.isEmpty()) moves else safe
        if (level <= 0) {
            var best = pool[0]; var bestSc = Int.MIN_VALUE
            for (m in pool) {
                val n = state.copy(); HiveRules.makeMove(n, m)
                val sc = evalFor(n, seat) + rng.nextInt(31) - 15
                if (sc > bestSc) { bestSc = sc; best = m }
            }
            return best
        }
        val deadline = System.nanoTime() + budgetMs * 1_000_000L
        val ctx = Ctx(deadline)
        val maxDepth = if (level >= 2) 3 else 2
        var best = pool[0]
        var completedDepth = 0
        val ordered = pool.sortedByDescending { quickOrder(state, it, seat) }
        for (depth in 1..maxDepth) {
            var localBest = ordered[0]
            var alphaBest = -INF
            var evaluated = 0
            for (m in ordered) {
                val n = state.copy(); HiveRules.makeMove(n, m)
                val sc = -negamax(n, depth - 1, -INF, -alphaBest, ctx)
                if (ctx.aborted) break
                evaluated++
                if (sc > alphaBest) { alphaBest = sc; localBest = m }
            }
            if (evaluated > 0) { best = localBest; completedDepth = depth }
            if (ctx.aborted || System.nanoTime() > deadline) break
        }
        return best
    }

    private fun quickOrder(s: HiveState, m: HiveMove, seat: Int): Int {
        var sc = 0
        val oppQ = s.pos[HiveRules.queenId(1 - seat)]
        if (m.place) {
            sc += 10
            if (m.pieceId == HiveRules.queenId(seat)) sc += if (s.placedCount[seat] >= 2) 60 else -25
            if (oppQ != null) sc += (5 - Hex.dist(m.to, oppQ)) * 3
        } else {
            sc += 5
            if (m.pieceId == HiveRules.queenId(seat)) sc -= 20
            if (oppQ != null) sc += (5 - Hex.dist(m.to, oppQ)) * 2
        }
        return sc
    }

    fun evalFor(s: HiveState, seat: Int): Int {
        if (s.over) return when {
            s.winner == -1 -> 0
            s.winner == seat -> INF
            else -> -INF
        }
        val opp = 1 - seat
        var score = 0
        val myQ = s.pos[HiveRules.queenId(seat)]
        val opQ = s.pos[HiveRules.queenId(opp)]
        if (myQ != null) {
            var n = 0
            for (d in Hex.DIRS) if (s.isOccupied(myQ + d)) n++
            score -= when (n) {
                6 -> 50000; 5 -> 500; 4 -> 90; 3 -> 25; else -> n * 6
            }
        } else {
            score -= s.placedCount[seat] * 4
        }
        if (opQ != null) {
            var n = 0
            for (d in Hex.DIRS) if (s.isOccupied(opQ + d)) n++
            score += when (n) {
                6 -> 50000; 5 -> 420; 4 -> 80; 3 -> 22; else -> n * 6
            }
            for (id in seat * HiveRules.PER_PLAYER until (seat + 1) * HiveRules.PER_PLAYER) {
                val p = s.pos[id] ?: continue
                val dist = Hex.dist(p, opQ)
                score += when (HiveRules.typeOf(id)) {
                    HiveRules.B -> if (dist == 1) 9 else 0
                    HiveRules.A -> if (dist <= 2) 6 else 0
                    HiveRules.S -> if (dist == 1) 4 else 0
                    HiveRules.G -> if (dist == 1) 3 else 0
                    else -> if (dist == 1) 2 else 0
                }
            }
        } else {
            score += s.placedCount[opp] * 4
        }
        // 甲虫压在对方蜂后头上：蜂后会被钉死不能移动，价值极高；自己的蜂后被压同理扣分
        if (opQ != null) {
            val top = s.topAt(opQ)
            if (top != null && HiveRules.ownerOf(top) == seat && HiveRules.typeOf(top) == HiveRules.B) score += 900
        }
        if (myQ != null) {
            val top = s.topAt(myQ)
            if (top != null && HiveRules.ownerOf(top) == opp && HiveRules.typeOf(top) == HiveRules.B) score -= 950
        }
        score += (s.placedCount[seat] - s.placedCount[opp]) * 4
        return score
    }

    private fun negamax(s: HiveState, depth: Int, alphaIn: Int, betaIn: Int, ctx: Ctx): Int {
        if (s.over) return when {
            s.winner == -1 -> 0
            s.winner == s.turn -> INF + depth
            else -> -INF - depth
        }
        if (depth <= 0) return evalFor(s, s.turn)
        if (System.nanoTime() > ctx.deadline) { ctx.aborted = true; return evalFor(s, s.turn) }
        val moves = HiveRules.legalMoves(s)
        if (moves.isEmpty()) return -INF - depth
        var alpha = alphaIn; var beta = betaIn
        var best = -INF - 10
        for (m in moves) {
            val n = s.copy(); HiveRules.makeMove(n, m)
            val sc = -negamax(n, depth - 1, -beta, -alpha, ctx)
            if (ctx.aborted) return best
            if (sc > best) best = sc
            if (best > alpha) alpha = best
            if (alpha >= beta) break
        }
        return best
    }
}