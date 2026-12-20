package com.example.xiangqi.games.popular

/**
 * 扫雷提示求解器（纯逻辑，可 JVM 单测）。
 *
 * 只依据已翻开数字做确定性约束推理，不偷看地雷布局，也不盲信玩家旗子：
 * - 某数字周围未翻开格数等于剩余雷数 -> 全是雷；
 * - 剩余雷数为 0 -> 全是安全格；
 * - 双约束包含关系（子集差集）继续推出安全格/雷；
 * 推不出确定结论时才退化为“风险较低的推测格”。
 */
object MinesweeperHint {
    enum class Kind { SAFE, MINE, GUESS }
    data class Recommendation(val kind: Kind, val r: Int, val c: Int, val message: String)

    private data class Constraint(val cells: Set<Int>, val need: Int)
    private data class Norm(val cells: Set<Int>, val need: Int)

    private fun id(game: MinesweeperGame, r: Int, c: Int) = r * game.cols + c
    private fun row(game: MinesweeperGame, id: Int) = id / game.cols
    private fun col(game: MinesweeperGame, id: Int) = id % game.cols

    private fun neighbors(game: MinesweeperGame, r: Int, c: Int): List<Int> {
        val out = ArrayList<Int>(8)
        for (dr in -1..1) for (dc in -1..1) {
            if (dr == 0 && dc == 0) continue
            val nr = r + dr; val nc = c + dc
            if (game.inBounds(nr, nc)) out.add(id(game, nr, nc))
        }
        return out
    }

    fun recommend(game: MinesweeperGame): Recommendation? {
        if (game.ended) return null
        if (!game.started) {
            val r = game.rows / 2; val c = game.cols / 2
            return Recommendation(Kind.SAFE, r, c, "首点必安全：建议先点中央 (${r + 1},${c + 1})，会优先展开一片空白")
        }

        // 相同（未翻开邻格集合 + 雷数）的线索合并去重，避免大棋盘/密集数字格导致重复推导
        val constraintMap = LinkedHashMap<Pair<List<Int>, Int>, Constraint>()
        for (r in 0 until game.rows) for (c in 0 until game.cols) {
            if (!game.revealed[r][c]) continue
            val n = game.adjacentMines(r, c)
            if (n <= 0) continue
            val un = neighbors(game, r, c).filter { !game.revealed[row(game, it)][col(game, it)] }.sorted()
            if (un.isEmpty()) continue
            val key = un to n
            if (!constraintMap.containsKey(key)) constraintMap[key] = Constraint(un.toSet(), n)
        }
        val constraints = constraintMap.values.toList()

        val knownMine = HashSet<Int>()
        val knownSafe = HashSet<Int>()
        fun norm(c: Constraint): Norm? {
            val mines = c.cells.count { it in knownMine }
            val cells = c.cells.filter { it !in knownMine && it !in knownSafe }.toSet()
            val need = c.need - mines
            if (need < 0 || need > cells.size) return null
            return Norm(cells, need)
        }

        var changed = true
        var guard = 0
        while (changed && guard++ < 200) {
            changed = false
            // 单约束
            for (c in constraints) {
                val n = norm(c) ?: continue
                if (n.cells.isEmpty()) continue
                if (n.need == 0) {
                    for (x in n.cells) if (x !in knownMine && knownSafe.add(x)) changed = true
                } else if (n.need == n.cells.size) {
                    for (x in n.cells) if (x !in knownSafe && knownMine.add(x)) changed = true
                }
            }
            // 子集差集约束：B ⊂ A 时，A\B 中的雷数为 needA - needB
            // 每轮先拍快照，避免在数千条约束的棋盘上反复分配集合；大小不严格大于 B 的不可能是真子集
            val snapshot = constraints.mapNotNull { c -> norm(c)?.let { c to it } }
            if (snapshot.size <= 800) {
                for ((a, na) in snapshot) {
                    if (na.cells.isEmpty()) continue
                    for ((b, nb) in snapshot) {
                        if (a === b || nb.cells.isEmpty()) continue
                        if (na.cells.size <= nb.cells.size) continue
                        if (!na.cells.containsAll(nb.cells)) continue
                        val diff = na.cells - nb.cells
                        val diffMines = na.need - nb.need
                        if (diffMines == 0) {
                            for (x in diff) if (x !in knownMine && knownSafe.add(x)) changed = true
                        } else if (diffMines == diff.size) {
                            for (x in diff) if (x !in knownSafe && knownMine.add(x)) changed = true
                        }
                    }
                }
            }
        }

        val unrevealed = ArrayList<Int>()
        for (r in 0 until game.rows) for (c in 0 until game.cols) {
            if (!game.revealed[r][c]) unrevealed.add(id(game, r, c))
        }
        fun flagged(x: Int) = game.flagged[row(game, x)][col(game, x)]

        // 1. 确定安全格：优先推荐没插旗、能立即翻开的格子
        val safeCands = unrevealed.filter { it in knownSafe && it !in knownMine }
            .sortedWith(compareBy<Int> { if (flagged(it)) 1 else 0 }
                .thenByDescending { x ->
                    // 靠近更多已翻开数字的格子更容易带来连锁展开
                    val r = row(game, x); val c = col(game, x)
                    neighbors(game, r, c).count { game.revealed[row(game, it)][col(game, it)] }
                }
                .thenBy { it })
        if (safeCands.isNotEmpty()) {
            val x = safeCands.first()
            val r = row(game, x); val c = col(game, x)
            return if (flagged(x)) {
                Recommendation(Kind.SAFE, r, c, "提示：(${r + 1},${c + 1}) 一定安全，但插了旗；请长按取消旗子再点开")
            } else {
                Recommendation(Kind.SAFE, r, c, "提示：(${r + 1},${c + 1}) 一定安全，点开它")
            }
        }

        // 2. 确定雷格：优先未插旗的
        val mineCands = unrevealed.filter { it in knownMine && it !in knownSafe && !flagged(it) }
        if (mineCands.isNotEmpty()) {
            val x = mineCands.first()
            val r = row(game, x); val c = col(game, x)
            val msg = if (game.flagsLeft > 0) {
                "提示：(${r + 1},${c + 1}) 一定是雷，长按插旗标记"
            } else {
                "提示：(${r + 1},${c + 1}) 一定是雷，但剩余旗子为 0，请检查是否插错旗"
            }
            return Recommendation(Kind.MINE, r, c, msg)
        }

        // 3. 无法确定必安全格：给出局部风险最低的推测格（明确标注“推测”）
        val unknown = unrevealed.filter { it !in knownMine && it !in knownSafe }
        if (unknown.isEmpty()) return null
        val normed = constraints.mapNotNull { norm(it) }
        // 未受任何数字约束的格子没有局部信息，用全局剩余雷密度作为风险（而不是一律 50%）
        val remainingMines = (game.totalMines - knownMine.size).coerceAtLeast(0)
        val baseRisk = (remainingMines.toDouble() / unknown.size).coerceIn(0.0, 1.0)
        var best = -1
        var bestRisk = Double.MAX_VALUE
        var bestFlagged = true
        for (x in unknown) {
            var risk = baseRisk
            var constrained = false
            for (n in normed) {
                if (n.cells.isNotEmpty() && x in n.cells) {
                    val p = n.need.toDouble() / n.cells.size
                    if (!constrained) {
                        risk = p
                        constrained = true
                    } else if (p > risk) {
                        risk = p
                    }
                }
            }
            val fl = flagged(x)
            if (best < 0 || risk < bestRisk - 1e-9 || (kotlin.math.abs(risk - bestRisk) <= 1e-9 && !fl && bestFlagged)) {
                best = x; bestRisk = risk; bestFlagged = fl
            }
        }
        if (best < 0) return null
        val r = row(game, best); val c = col(game, best)
        val pct = (bestRisk * 100).toInt().coerceIn(0, 100)
        return Recommendation(Kind.GUESS, r, c, "暂时无法确定必安全格；推测 (${r + 1},${c + 1}) 风险较低（约 $pct%），可谨慎尝试")
    }
}