package com.example.xiangqi.games.connect6

/** 六子棋提示辅助：过滤引擎返回的非法/重复/已占用着法，并按本回合剩余手数截断。 */
object Connect6Hint {
    fun sanitize(raw: List<Pair<Int, Int>>?, game: Connect6GameManager): List<Pair<Int, Int>> {
        val need = game.remaining
        if (raw == null || need <= 0) return emptyList()
        val out = ArrayList<Pair<Int, Int>>(need)
        for (p in raw) {
            if (out.size >= need) break
            if (game.canPlace(p.first, p.second) && p !in out) out.add(p)
        }
        return out
    }

    fun describe(moves: List<Pair<Int, Int>>): String =
        moves.joinToString("、") { "(${it.first + 1},${it.second + 1})" }
}