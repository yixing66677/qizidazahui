package com.example.xiangqi.games.other

import java.util.PriorityQueue

/** 推箱子：关卡解析 + A* 求解器（箱子到目标的最小匹配作为启发，玩家可达区域归一化去重）。 */
data class SokobanLevel(
    val name: String,
    val w: Int,
    val h: Int,
    val walls: BooleanArray,
    val goals: BooleanArray,
    val boxes: IntArray,
    val player: Int
) {
    fun isGoal(boxesNow: IntArray): Boolean = boxesNow.all { goals[it] }

    fun boxAt(cell: Int, boxesNow: IntArray): Int = boxesNow.indexOf(cell)

    companion object {
        fun parse(name: String, rows: List<String>): SokobanLevel {
            val w = rows.maxOf { it.length }
            val h = rows.size
            val walls = BooleanArray(w * h)
            val goals = BooleanArray(w * h)
            val boxes = ArrayList<Int>()
            var player = -1
            for (r in 0 until h) {
                val line = rows[r].padEnd(w, ' ')
                for (c in 0 until w) {
                    val ch = line[c]
                    val idx = r * w + c
                    when (ch) {
                        '#' -> walls[idx] = true
                        '.' -> goals[idx] = true
                        '$' -> boxes.add(idx)
                        '*' -> { boxes.add(idx); goals[idx] = true }
                        '@' -> player = idx
                        '+' -> { player = idx; goals[idx] = true }
                    }
                }
            }
            require(player >= 0) { "关卡缺少玩家: $name" }
            return SokobanLevel(name, w, h, walls, goals, boxes.sorted().toIntArray(), player)
        }
    }
}

object SokobanLevels {
    val all: List<SokobanLevel> = listOf(
        SokobanLevel.parse("第1关 · 一步到位", listOf(
            "#######",
            "#     #",
            "# @$. #",
            "#     #",
            "#######"
        )),
        SokobanLevel.parse("第2关 · 绕个弯", listOf(
            "#######",
            "#     #",
            "#  #  #",
            "# @$  #",
            "#   . #",
            "#     #",
            "#######"
        )),
        SokobanLevel.parse("第3关 · 双箱入位", listOf(
            "########",
            "#      #",
            "# .  . #",
            "# $  $ #",
            "#  @   #",
            "#      #",
            "########"
        )),
        SokobanLevel.parse("第4关 · 先横后竖", listOf(
            "########",
            "#   .  #",
            "#      #",
            "#  $   #",
            "#  @   #",
            "#      #",
            "########"
        )),
        SokobanLevel.parse("第5关 · 三箱齐推", listOf(
            "#########",
            "#       #",
            "#  ...  #",
            "#  $$$  #",
            "#   @   #",
            "#       #",
            "#########"
        )),
        SokobanLevel.parse("第6关 · 墙边搬运", listOf(
            "#########",
            "#       #",
            "#  #    #",
            "#  # .  #",
            "#  #    #",
            "#  $ @  #",
            "#       #",
            "#########"
        )),
        SokobanLevel.parse("第7关 · 双箱绕柱", listOf(
            "########",
            "#      #",
            "# .  . #",
            "#  ##  #",
            "#  $ $ #",
            "#   @  #",
            "#      #",
            "########"
        )),
        SokobanLevel.parse("第8关 · 四箱齐发", listOf(
            "#########",
            "#       #",
            "# ....  #",
            "#       #",
            "# $$$$  #",
            "#   @   #",
            "#       #",
            "#########"
        )),
        SokobanLevel.parse("第9关 · 三箱列队", listOf(
            "#########",
            "#       #",
            "#  ...  #",
            "#       #",
            "#  $ $  #",
            "#   $   #",
            "#   @   #",
            "#       #",
            "#########"
        )),
        SokobanLevel.parse("第10关 · 四箱进位", listOf(
            "#########",
            "#       #",
            "# .. .. #",
            "#   #   #",
            "#  $ $  #",
            "# $   $ #",
            "#   @   #",
            "#       #",
            "#########"
        ))
    ) + SokobanExtraLevels.all + SokobanMoreLevels.all
}

object SokobanSolver {
    // 0 上, 1 右, 2 下, 3 左
    val DR = intArrayOf(-1, 0, 1, 0)
    val DC = intArrayOf(0, 1, 0, -1)
    val DIR_NAMES = arrayOf("上", "右", "下", "左")

    private class Node(
        val key: Long, val boxes: IntArray, val player: Int, val canonPlayer: Int,
        val g: Int, val f: Int, val parent: Node?, val segment: IntArray
    )

    private data class HeapItem(val f: Int, val g: Int, val key: Long) : Comparable<HeapItem> {
        override fun compareTo(other: HeapItem): Int {
            if (f != other.f) return f.compareTo(other.f)
            return other.g.compareTo(g)
        }
    }

    private fun delta(level: SokobanLevel, dir: Int): Int = DR[dir] * level.w + DC[dir]

    private fun canStep(level: SokobanLevel, from: Int, dir: Int): Boolean {
        val r = from / level.w + DR[dir]; val c = from % level.w + DC[dir]
        if (r !in 0 until level.h || c !in 0 until level.w) return false
        return !level.walls[r * level.w + c]
    }

    private fun nextCell(level: SokobanLevel, from: Int, dir: Int): Int = from + delta(level, dir)

    /** 玩家在当前箱子布局下的可达区域里编号最小的格子；同一可达区域的走位都视为同一状态。 */
    private fun canonicalPlayer(level: SokobanLevel, player: Int, boxes: IntArray): Int {
        val seen = BooleanArray(level.w * level.h)
        val q = IntArray(level.w * level.h)
        var head = 0; var tail = 0
        seen[player] = true; q[tail++] = player
        var min = player
        while (head < tail) {
            val cur = q[head++]
            if (cur < min) min = cur
            for (d in 0 until 4) {
                if (!canStep(level, cur, d)) continue
                val nx = nextCell(level, cur, d)
                if (seen[nx] || level.walls[nx] || boxes.contains(nx)) continue
                seen[nx] = true; q[tail++] = nx
            }
        }
        return min
    }

    /** 静态死格：忽略其他箱子也永远推不到任何目标格的格子（死角/墙线）。 */
    private fun deadCells(level: SokobanLevel): BooleanArray {
        val size = level.w * level.h
        val alive = BooleanArray(size)
        val q = IntArray(size)
        var head = 0; var tail = 0
        for (i in 0 until size) {
            if (level.goals[i] && !level.walls[i]) { alive[i] = true; q[tail++] = i }
        }
        // 反向“拉箱”：若箱子能推到 cur，则也能从 prev 推过来（玩家站在 prev 身后一格）
        while (head < tail) {
            val cur = q[head++]
            val cr = cur / level.w; val cc = cur % level.w
            for (d in 0 until 4) {
                val pr = cr - DR[d]; val pc = cc - DC[d]
                if (pr !in 0 until level.h || pc !in 0 until level.w) continue
                val prev = pr * level.w + pc
                if (level.walls[prev] || alive[prev]) continue
                val sr = pr - DR[d]; val sc = pc - DC[d]
                if (sr !in 0 until level.h || sc !in 0 until level.w) continue
                val stand = sr * level.w + sc
                if (level.walls[stand]) continue
                alive[prev] = true
                q[tail++] = prev
            }
        }
        return BooleanArray(size) { !alive[it] && !level.walls[it] }
    }

    private fun packKey(boxes: IntArray, player: Int): Long {
        var k = player.toLong() and 127L
        var shift = 7
        for (b in boxes) {
            k = k or ((b.toLong() and 127L) shl shift)
            shift += 7
        }
        return k
    }

    private fun heuristic(level: SokobanLevel, goals: IntArray, boxes: IntArray): Int {
        if (goals.isEmpty()) return 0
        if (goals.size == boxes.size && boxes.size <= 8) {
            // 状态压缩 DP 求最小匹配：6 箱以上用贪心会明显低估导致搜索爆炸
            val n = boxes.size
            val full = 1 shl n
            val inf = Int.MAX_VALUE / 4
            val dp = IntArray(full) { inf }
            dp[0] = 0
            for (mask in 0 until full) {
                val i = Integer.bitCount(mask)
                if (i >= n || dp[mask] >= inf) continue
                val br = boxes[i] / level.w; val bc = boxes[i] % level.w
                for (j in 0 until n) {
                    if ((mask and (1 shl j)) != 0) continue
                    val g = goals[j]
                    val d = kotlin.math.abs(br - g / level.w) + kotlin.math.abs(bc - g % level.w)
                    val nm = mask or (1 shl j)
                    if (dp[mask] + d < dp[nm]) dp[nm] = dp[mask] + d
                }
            }
            return dp[full - 1]
        }
        var sum = 0
        for (b in boxes) {
            val br = b / level.w; val bc = b % level.w
            sum += goals.minOf { g -> kotlin.math.abs(br - g / level.w) + kotlin.math.abs(bc - g % level.w) }
        }
        return sum
    }

    /** 返回从当前局面到通关的方向序列（0上 1右 2下 3左）；超时或无解返回 null。 */
    fun solve(
        level: SokobanLevel, boxesStart: IntArray, playerStart: Int,
        maxNodes: Int = 160_000, budgetMs: Long = 1400L
    ): List<Int>? {
        if (level.isGoal(boxesStart)) return emptyList()
        val deadline = System.nanoTime() + budgetMs.coerceAtLeast(50L) * 1_000_000L
        val goals = (0 until level.w * level.h).filter { level.goals[it] }.toIntArray()
        val dead = deadCells(level)
        val size = level.w * level.h
        val sortedStart = boxesStart.sortedArray()
        val startCanon = canonicalPlayer(level, playerStart, sortedStart)
        val startKey = packKey(sortedStart, startCanon)
        val bestG = HashMap<Long, Int>(4096)
        val bestNodes = HashMap<Long, Node>(4096)
        val heap = PriorityQueue<HeapItem>()
        val startNode = Node(startKey, sortedStart, playerStart, startCanon, 0, heuristic(level, goals, sortedStart), null, IntArray(0))
        bestG[startKey] = 0
        bestNodes[startKey] = startNode
        heap.add(HeapItem(startNode.f, 0, startKey))
        var expanded = 0
        // 每个节点先用 BFS 扫出玩家能走到的区域，再直接生成“走到箱子后面 + 推一步”的宏观着法：
        // 这样既不会在无意义的走位上空转，又能把同一可达区域的走位归一成同一个状态去重。
        val reachPrev = IntArray(size)
        val reachDir = IntArray(size)
        val reachQ = IntArray(size)
        while (heap.isNotEmpty()) {
            if ((expanded and 255) == 0 && System.nanoTime() > deadline) return null
            val item = heap.poll() ?: break
            if (bestG[item.key] != item.g) continue
            val node = bestNodes[item.key] ?: continue
            if (level.isGoal(node.boxes)) return reconstruct(node)
            if (++expanded > maxNodes) return null
            java.util.Arrays.fill(reachPrev, -1)
            var head = 0; var tail = 0
            reachPrev[node.player] = node.player
            reachQ[tail++] = node.player
            while (head < tail) {
                val cur = reachQ[head++]
                for (d in 0 until 4) {
                    if (!canStep(level, cur, d)) continue
                    val nx = nextCell(level, cur, d)
                    if (reachPrev[nx] != -1 || level.walls[nx] || node.boxes.contains(nx)) continue
                    reachPrev[nx] = cur
                    reachDir[nx] = d
                    reachQ[tail++] = nx
                }
            }
            for (bi in node.boxes.indices) {
                val boxCell = node.boxes[bi]
                for (d in 0 until 4) {
                    val stand = boxCell - delta(level, d)
                    if (stand !in 0 until size || reachPrev[stand] == -1) continue
                    if (!canStep(level, boxCell, d)) continue
                    val beyond = boxCell + delta(level, d)
                    if (beyond !in 0 until size || level.walls[beyond]) continue
                    if (node.boxes.contains(beyond) || dead[beyond]) continue
                    val nb = node.boxes.copyOf()
                    nb[bi] = beyond
                    nb.sort()
                    // 重建：从当前位置走到 stand 的步数 + 最后推箱子这一步
                    val walkRev = ArrayList<Int>(8)
                    var c = stand
                    while (c != node.player) {
                        val pd = reachDir[c]
                        walkRev.add(pd)
                        c = reachPrev[c]
                    }
                    val seg = IntArray(walkRev.size + 1)
                    for (k in walkRev.indices) seg[k] = walkRev[walkRev.size - 1 - k]
                    seg[seg.size - 1] = d
                    val g2 = node.g + seg.size
                    val canon = canonicalPlayer(level, boxCell, nb)
                    val key = packKey(nb, canon)
                    val old = bestG[key]
                    if (old != null && old <= g2) continue
                    val f2 = g2 + heuristic(level, goals, nb)
                    val child = Node(key, nb, boxCell, canon, g2, f2, node, seg)
                    bestG[key] = g2
                    bestNodes[key] = child
                    heap.add(HeapItem(f2, g2, key))
                }
            }
        }
        return null
    }

    private fun reconstruct(goal: Node): List<Int> {
        val chunks = ArrayList<IntArray>()
        var cur: Node? = goal
        var total = 0
        while (cur != null && cur.parent != null) {
            chunks.add(cur.segment)
            total += cur.segment.size
            cur = cur.parent
        }
        val out = IntArray(total)
        var pos = total
        for (ch in chunks) {
            pos -= ch.size
            for (k in ch.indices) out[pos + k] = ch[k]
        }
        return out.toList()
    }
}