package com.example.xiangqi.games.popular

import kotlin.math.abs

/**
 * 贪吃蛇内置提示与 AI（纯逻辑，可 JVM 单测）。
 *
 * 计算步骤：
 * 1. 枚举所有不反向、不撞墙、不立刻撞身的候选方向，模拟走完一步后的蛇身；
 * 2. 用一次 BFS 同时算出待走区域的连通空间、能否追到蛇尾（保证不会自封死路）；
 * 3. 用“考虑蛇尾逐拍腾格”的时间感知 BFS 计算到食物的最短安全路径；
 * 4. 虚拟蛇沿最短路径走完整条路线并吃掉食物，再检查吃完后的蛇是否仍能追到蛇尾/仍有空间，
 *    避免看似能吃到食物、实际吃完就把自己关死的走法；
 * 5. 综合安全、空间、食物可达性与路径收益选最优方向。
 */
object SnakeHint {
    data class Recommendation(val dx: Int, val dy: Int, val message: String)

    private val DIRS = arrayOf(
        intArrayOf(1, 0),
        intArrayOf(-1, 0),
        intArrayOf(0, -1),
        intArrayOf(0, 1)
    )

    private data class ReachInfo(
        val space: Int,
        val tailReachable: Boolean,
        val tailDistance: Int,
        val foodReachable: Boolean
    )

    private data class VirtualOutcome(val distance: Int, val postSpace: Int, val postTailReachable: Boolean)

    private class MoveOption(
        val dx: Int,
        val dy: Int,
        val eats: Boolean,
        val info: ReachInfo,
        val strictSafe: Boolean,
        val foodSafe: Boolean,
        val score: Double
    )

    private fun inside(cols: Int, rows: Int, x: Int, y: Int): Boolean =
        x in 0 until cols && y in 0 until rows

    private fun idx(cols: Int, x: Int, y: Int): Int = y * cols + x

    /**
     * 为偶数行棋盘构造覆盖全部格子的哈密顿环顺序。
     * 路径从 (0,0) 沿第 0 行向右，再在其余行蛇形往返，最后沿第 0 列向上闭合；
     * 18×24 正式棋盘下第 12 行是从左向右，与贪吃蛇初始向右的方向一致。
     */
    private var cycleCols = -1
    private var cycleRows = -1
    private var cycleCache: IntArray? = null

    @Synchronized
    private fun buildCycleOrder(cols: Int, rows: Int): IntArray? {
        if (cols == cycleCols && rows == cycleRows && cycleCache != null) return cycleCache
        if (cols < 2 || rows < 2 || rows % 2 != 0) return null
        val n = cols * rows
        val order = IntArray(n) { -1 }
        val cells = ArrayList<Int>(n)
        cells.add(idx(cols, 0, 0))
        for (c in 1 until cols) cells.add(idx(cols, c, 0))
        for (r in 1 until rows) {
            if (r % 2 == 1) {
                for (c in cols - 1 downTo 1) cells.add(idx(cols, c, r))
            } else {
                for (c in 1 until cols) cells.add(idx(cols, c, r))
            }
        }
        cells.add(idx(cols, 0, rows - 1))
        for (r in rows - 2 downTo 1) cells.add(idx(cols, 0, r))
        if (cells.size != n) return null
        for (i in cells.indices) order[cells[i]] = i
        cycleCols = cols
        cycleRows = rows
        cycleCache = order
        return order
    }

    /**
     * 哈密顿环推进策略：整条蛇在环上的下标从尾到头保持单调递增（允许中间有空隙，但绝不交叉）。
     * 蛇头只沿环向前走，可选相邻格中沿环前进最多的一步（不能越过食物），
     * 这样既比逐格沿环快得多，又始终保持“沿环走必定能吃到食物、且能长满全盘”的拓扑安全。
     */
    private fun recommendCycle(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        curDx: Int,
        curDy: Int,
        food: Pair<Int, Int>,
        order: IntArray
    ): Recommendation? {
        val n = cols * rows
        val head = snake.first()
        val tail = snake.last()
        val hPos = order[idx(cols, head.first, head.second)]
        val tPos = order[idx(cols, tail.first, tail.second)]
        val fPos = order[idx(cols, food.first, food.second)]
        if (hPos < 0 || tPos < 0 || fPos < 0) return null
        val toTail = (tPos - hPos + n) % n
        val toFood = (fPos - hPos + n) % n
        if (toTail == 0 || toFood == 0) return null
        val foodAhead = toFood < toTail
        val body = BooleanArray(n)
        for (i in 0 until snake.size - 1) {
            val c = snake[i]
            body[idx(cols, c.first, c.second)] = true
        }
        // 从食物反向做一次静态 BFS，得到每个空格到食物的网格最短路长度（只看当前蛇身，不穿墙）。
        // 候选方向仍严格满足“沿环向前、不越过食物”，因此拓扑安全不变，但每一步都能挑网格上更近的方向。
        val foodDist = IntArray(n) { -1 }
        val q = IntArray(n)
        var qh = 0
        var qt = 0
        val foodCell = idx(cols, food.first, food.second)
        if (!body[foodCell]) {
            foodDist[foodCell] = 0
            q[qt++] = foodCell
        }
        while (qh < qt) {
            val cur = q[qh++]
            val cx = cur % cols
            val cy = cur / cols
            val nd = foodDist[cur] + 1
            for (d in DIRS) {
                val nx = cx + d[0]
                val ny = cy + d[1]
                if (!inside(cols, rows, nx, ny)) continue
                val ni = idx(cols, nx, ny)
                if (foodDist[ni] >= 0 || body[ni]) continue
                foodDist[ni] = nd
                q[qt++] = ni
            }
        }
        var bestDx = 0
        var bestDy = 0
        var bestDelta = -1
        var bestDist = Int.MAX_VALUE
        for (d in DIRS) {
            val ndx = d[0]
            val ndy = d[1]
            if (SnakeRules.isOpposite(curDx, curDy, ndx, ndy)) continue
            val nx = head.first + ndx
            val ny = head.second + ndy
            if (!inside(cols, rows, nx, ny)) continue
            val cell = idx(cols, nx, ny)
            if (body[cell]) continue
            val delta = (order[cell] - hPos + n) % n
            if (delta <= 0 || delta > toTail) continue
            if (foodAhead && delta > toFood) continue
            val dist = foodDist[cell]
            val dRank = if (dist >= 0) dist else 100000
            if (dRank < bestDist || (dRank == bestDist && delta > bestDelta)) {
                bestDist = dRank
                bestDelta = delta
                bestDx = ndx
                bestDy = ndy
            }
        }
        if (bestDelta < 0) return null
        val name = when (bestDx to bestDy) {
            1 to 0 -> "右 →"
            -1 to 0 -> "左 ←"
            0 to -1 -> "上 ↑"
            else -> "下 ↓"
        }
        return Recommendation(bestDx, bestDy, "提示：建议下一格向 $name 移动（橙色格为建议落点）")
    }

    /**
     * 尾格视为下一步会让出：除蛇头和蛇尾外，其余身体格都不可进入。
     * 同时返回可达格数、是否追得到蛇尾（追尾即保证有持续安全走法）、追尾距离，
     * 以及静态连通意义上是否还能走到食物（避免把食物封进蛇身死口袋里）。
     */
    private fun reachInfo(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        food: Pair<Int, Int>? = null
    ): ReachInfo {
        val n = cols * rows
        val blocked = BooleanArray(n)
        for (i in 1 until snake.size - 1) {
            val (x, y) = snake[i]
            if (inside(cols, rows, x, y)) blocked[idx(cols, x, y)] = true
        }
        val (hx, hy) = snake.first()
        val start = idx(cols, hx, hy)
        val (tx, ty) = snake.last()
        val tail = idx(cols, tx, ty)
        val seen = BooleanArray(n)
        val dist = IntArray(n) { -1 }
        val q = IntArray(n)
        var qh = 0
        var qt = 0
        q[qt++] = start
        seen[start] = true
        dist[start] = 0
        var space = 0
        while (qh < qt) {
            val cur = q[qh++]
            space++
            val cx = cur % cols
            val cy = cur / cols
            val nd = dist[cur] + 1
            for (d in DIRS) {
                val nx = cx + d[0]
                val ny = cy + d[1]
                if (!inside(cols, rows, nx, ny)) continue
                val ni = idx(cols, nx, ny)
                if (seen[ni] || blocked[ni]) continue
                seen[ni] = true
                dist[ni] = nd
                q[qt++] = ni
            }
        }
        val foodReachable = food == null || (inside(cols, rows, food.first, food.second) &&
            seen[idx(cols, food.first, food.second)])
        return ReachInfo(space, seen[tail], if (seen[tail]) dist[tail] else -1, foodReachable)
    }

    /**
     * 时间感知 BFS：蛇身第 i 节（蛇头为 0）会在第 snake.size - i 步让出，
     * 因此下一格到该格的最短步数 d 必须满足 d >= snake.size - i 才可通过。
     * 返回从蛇头下一格开始、一直到食物格为止的格子下标路径；不可达返回 null。
     */
    private fun timeAwarePath(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        food: Pair<Int, Int>
    ): IntArray? {
        if (snake.isEmpty()) return null
        if (!inside(cols, rows, food.first, food.second)) return null
        val n = cols * rows
        val len = snake.size
        val bodyIdx = IntArray(n) { -1 }
        for (i in snake.indices) {
            val (x, y) = snake[i]
            if (!inside(cols, rows, x, y)) return null
            val ci = idx(cols, x, y)
            if (bodyIdx[ci] >= 0) return null
            bodyIdx[ci] = i
        }
        val (hx, hy) = snake.first()
        val start = idx(cols, hx, hy)
        val target = idx(cols, food.first, food.second)
        if (bodyIdx[target] >= 0) return null
        val dist = IntArray(n) { -1 }
        val parent = IntArray(n) { -1 }
        val q = IntArray(n)
        var qh = 0
        var qt = 0
        q[qt++] = start
        dist[start] = 0
        while (qh < qt) {
            val cur = q[qh++]
            val cx = cur % cols
            val cy = cur / cols
            val nd = dist[cur] + 1
            for (d in DIRS) {
                val nx = cx + d[0]
                val ny = cy + d[1]
                if (!inside(cols, rows, nx, ny)) continue
                val ni = idx(cols, nx, ny)
                if (dist[ni] >= 0) continue
                val bi = bodyIdx[ni]
                if (bi >= 0 && nd < len - bi) continue
                dist[ni] = nd
                parent[ni] = cur
                if (ni == target) {
                    val path = IntArray(nd)
                    var p = ni
                    for (k in nd - 1 downTo 0) {
                        path[k] = p
                        p = parent[p]
                    }
                    return path
                }
                q[qt++] = ni
            }
        }
        return null
    }

    /**
     * 虚拟蛇：沿时间感知最短路径从 [snake] 走到食物并吃掉，
     * 验证途中不撞身、吃完后仍能追到蛇尾（或刚好填满棋盘结束）。
     */
    private fun simulateVirtualSnake(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        food: Pair<Int, Int>
    ): VirtualOutcome? {
        val path = timeAwarePath(cols, rows, snake, food) ?: return null
        val n = cols * rows
        val occ = BooleanArray(n)
        val sim = ArrayDeque<Pair<Int, Int>>()
        for (cell in snake) {
            if (!inside(cols, rows, cell.first, cell.second)) return null
            val ci = idx(cols, cell.first, cell.second)
            if (occ[ci]) return null
            occ[ci] = true
            sim.addLast(cell)
        }
        for (step in path.indices) {
            val cellIdx = path[step]
            val x = cellIdx % cols
            val y = cellIdx / cols
            val isFood = step == path.lastIndex
            if (!isFood) {
                // 非进食步：蛇尾会在本步让出，先移除尾格再判断是否撞身。
                val oldTail = sim.removeLast()
                occ[idx(cols, oldTail.first, oldTail.second)] = false
                if (occ[cellIdx]) return null
            } else {
                if (occ[cellIdx]) return null
            }
            sim.addFirst(x to y)
            occ[cellIdx] = true
        }
        val afterList = ArrayList<Pair<Int, Int>>(sim.size)
        sim.forEach { afterList.add(it) }
        val info = reachInfo(cols, rows, afterList)
        val fullBoard = afterList.size >= n
        return VirtualOutcome(
            distance = path.size,
            postSpace = info.space,
            postTailReachable = fullBoard || info.tailReachable
        )
    }

    /**
     * 生成接下来最多 [maxSteps] 步的连续指导路线（格子坐标，第一步在前）。
     *
     * 优先采用“时间感知最短路 + 吃完后仍能追到蛇尾/不封死”的安全路线，因此苹果在同一行前方时
     * 会直接沿直线标出，不再因为哈密顿环捷径每步改推荐而左右乱抖；如果直接吃苹果不安全，
     * 再退回哈密顿环安全推进路线。路线终点是苹果时会提前结束，吃完后下一拍重新规划新苹果。
     */
    fun plan(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        curDx: Int,
        curDy: Int,
        food: Pair<Int, Int>,
        maxSteps: Int = 15
    ): List<Pair<Int, Int>> {
        if (maxSteps <= 0 || snake.isEmpty() || cols <= 0 || rows <= 0) return emptyList()
        if (food.first < 0 || food.second < 0) return emptyList()
        if (snake.size >= cols * rows) return emptyList()
        if (!inside(cols, rows, food.first, food.second)) return emptyList()

        val safePath = timeAwarePath(cols, rows, snake, food)
        if (safePath != null) {
            val outcome = simulateVirtualSnake(cols, rows, snake, food)
            if (outcome != null && outcome.postTailReachable) {
                return safePath.take(maxSteps).map { cell ->
                    (cell % cols) to (cell / cols)
                }
            }
        }

        if (rows % 2 == 0 && cols >= 2 && cols * rows >= 300) {
            val order = buildCycleOrder(cols, rows)
            if (order != null) {
                val cyclePath = simulateDirectionPlan(cols, rows, snake, curDx, curDy, food, maxSteps) { s, d, f ->
                    val rec = recommendCycle(cols, rows, s, d.first, d.second, f, order)
                    rec?.let { it.dx to it.dy }
                }
                if (cyclePath.isNotEmpty()) return cyclePath
            }
        }
        return simulateDirectionPlan(cols, rows, snake, curDx, curDy, food, maxSteps) { s, d, f ->
            val rec = recommend(cols, rows, s, d.first, d.second, f)
            rec?.let { it.dx to it.dy }
        }
    }

    private fun simulateDirectionPlan(
        cols: Int,
        rows: Int,
        snake: List<Pair<Int, Int>>,
        curDx: Int,
        curDy: Int,
        food: Pair<Int, Int>,
        maxSteps: Int,
        choose: (List<Pair<Int, Int>>, Pair<Int, Int>, Pair<Int, Int>) -> Pair<Int, Int>?
    ): List<Pair<Int, Int>> {
        val sim = ArrayDeque<Pair<Int, Int>>()
        sim.addAll(snake)
        var sdx = curDx
        var sdy = curDy
        val out = ArrayList<Pair<Int, Int>>(maxSteps)
        for (step in 0 until maxSteps) {
            val current = sim.toList()
            val dir = choose(current, sdx to sdy, food) ?: break
            if (dir.first == 0 && dir.second == 0) break
            if (SnakeRules.isOpposite(sdx, sdy, dir.first, dir.second)) break
            val head = current.first()
            val nx = head.first + dir.first
            val ny = head.second + dir.second
            if (!inside(cols, rows, nx, ny)) break
            var hitBody = false
            for (i in 0 until current.size - 1) {
                val c = current[i]
                if (c.first == nx && c.second == ny) { hitBody = true; break }
            }
            if (hitBody) break
            val eats = nx == food.first && ny == food.second
            out.add(nx to ny)
            sim.addFirst(nx to ny)
            if (eats) break
            sim.removeLast()
            sdx = dir.first
            sdy = dir.second
        }
        return out
    }

    /**
     * [snake] 蛇头在前、蛇尾在后；[curDx]/[curDy] 为当前实际行进方向。
     * 没有安全方向（或棋盘已满/食物无效）时返回 null。
     */
    fun recommend(
        cols: Int, rows: Int, snake: List<Pair<Int, Int>>, curDx: Int, curDy: Int, food: Pair<Int, Int>
    ): Recommendation? {
        if (snake.isEmpty() || cols <= 0 || rows <= 0) return null
        if (food.first < 0 || food.second < 0) return null
        if (snake.size >= cols * rows) return null
        val head = snake.first()
        val bodyWithoutTail = snake.subList(0, snake.size - 1)
        if (rows % 2 == 0 && cols >= 2 && cols * rows >= 300) {
            val order = buildCycleOrder(cols, rows)
            if (order != null) {
                val cycleRec = recommendCycle(cols, rows, snake, curDx, curDy, food, order)
                if (cycleRec != null) return cycleRec
            }
        }
        val options = ArrayList<MoveOption>(4)
        for (d in DIRS) {
            val ndx = d[0]
            val ndy = d[1]
            if (SnakeRules.isOpposite(curDx, curDy, ndx, ndy)) continue
            val nx = head.first + ndx
            val ny = head.second + ndy
            if (!inside(cols, rows, nx, ny)) continue
            // 不能撞到当前蛇身（尾格非进食时会腾出，允许进入）
            var hitBody = false
            for (i in bodyWithoutTail.indices) {
                val b = bodyWithoutTail[i]
                if (b.first == nx && b.second == ny) { hitBody = true; break }
            }
            if (hitBody) continue
            val eats = nx == food.first && ny == food.second
            val after = ArrayList<Pair<Int, Int>>(snake.size + 1)
            after.add(nx to ny)
            if (eats) {
                after.addAll(snake)
            } else {
                for (i in 0 until snake.size - 1) after.add(snake[i])
            }
            val info = reachInfo(cols, rows, after, food)
            val fullAfter = after.size >= cols * rows
            val strictSafe = fullAfter || info.tailReachable
            val foodSafe = eats || fullAfter || info.foodReachable
            var score = info.space * 6.0
            if (fullAfter) {
                score += 100000.0
            } else if (info.tailReachable) {
                score += 5200.0 + minOf(info.tailDistance, 80) * 4.0
            } else {
                score -= 6500.0
            }
            if (eats) {
                // 立即进食收益最高；若吃完追不到尾，只能在没有安全走法时作为兜底。
                score += 42000.0 + info.space * 4.0
            } else {
                val outcome = simulateVirtualSnake(cols, rows, after, food)
                if (outcome != null && outcome.postTailReachable) {
                    // 虚拟蛇能安全吃到食物且吃完仍可追尾：路线越短、吃完后空间越大越优。
                    score += 16000.0 - outcome.distance * 12.0 + outcome.postSpace * 3.0 + 1800.0
                } else {
                    val path = timeAwarePath(cols, rows, after, food)
                    if (path != null) {
                        // 能靠近食物但吃完不安全：只给较小的接近奖励，避免贪吃送命。
                        score += 3200.0 - path.size * 9.0 + info.space * 1.5
                    } else {
                        score -= (abs(nx - food.first) + abs(ny - food.second)) * 1.5
                    }
                }
            }
            if (!foodSafe) {
                // 走到这一步会把食物封进蛇身内部口袋，几乎等于永远吃不到，重罚。
                score -= 30000.0
            }
            // 同分时略偏向保持当前方向，减少无意义折返。
            if (ndx == curDx && ndy == curDy) score += 0.1
            options.add(MoveOption(ndx, ndy, eats, info, strictSafe, foodSafe, score))
        }
        if (options.isEmpty()) return null

        val strictOptions = options.filter { it.strictSafe }
        val foodSafeStrict = strictOptions.filter { it.foodSafe }
        val pool = when {
            foodSafeStrict.isNotEmpty() -> foodSafeStrict
            strictOptions.isNotEmpty() -> strictOptions
            else -> options
        }
        val best = pool.maxByOrNull { it.score }
        val chosen = best ?: return null
        val bestDx = chosen.dx
        val bestDy = chosen.dy
        val name = when (bestDx to bestDy) {
            1 to 0 -> "右 →"
            -1 to 0 -> "左 ←"
            0 to -1 -> "上 ↑"
            else -> "下 ↓"
        }
        return Recommendation(bestDx, bestDy, "提示：建议下一格向 $name 移动（橙色格为建议落点）")
    }
}