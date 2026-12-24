package com.example.xiangqi.games.rubik3d

import java.util.ArrayDeque

/**
 * 第二批异形魔方的宏求解器：
 * -kilominx / impossiball / alexander_star / megaminx / fto / rex
 *
 * 只读取当前几何状态，用预计算的纯三循环与纯朝向宏，在当前状态上做共轭摆位后逐步消去置换和朝向；
 * 不使用打乱历史，也不倒放打乱步骤。
 */
internal object Batch2MacroSolver {

    val SUPPORTED_KEYS: Set<String> = setOf(
        "kilominx", "impossiball", "alexander_star", "megaminx", "fto", "rex"
    )

    private val cache = HashMap<String, MacroEngine>()

    fun solve(puzzle: Puzzle3D): List<MoveSpec>? {
        if (puzzle.key !in SUPPORTED_KEYS) return null
        val engine = cache[puzzle.key] ?: synchronized(cache) {
            cache[puzzle.key] ?: MacroEngine(puzzle.key).also { cache[puzzle.key] = it }
        }
        return engine.solve(puzzle)
    }

    private class MacroEngine(val key: String) {
        val fresh: Puzzle3D = RubikFactory.create(key)
        val slots: List<IrregularSolver.Slot> = IrregularSolver.slotsOf(fresh)
        val n: Int = slots.size
        val gens: List<IrregularSolver.RawGenerator> = IrregularSolver.collectGenerators(key)
        val m: Int = gens.size

        val pieceCount: Int = fresh.pieces.size
        val pieceStickerSlots: Array<IntArray>
        val pieceOfSlot: IntArray
        val genPerms: Array<IntArray> // 0..m-1 positive, m..2m-1 negative
        val piecePerms: Array<IntArray>
        val orbits: List<IntArray>
        val orbitOfPiece: IntArray

        private val pure3ByOrbit: Map<Int, List<Pure3Inst>>
        private val orientByOrbit: Map<Int, List<OrientInst>>

        init {
            require(m > 0) { "no generators for $key" }
            pieceStickerSlots = Array(pieceCount) { IntArray(fresh.pieces[it].stickers.size) }
            pieceOfSlot = IntArray(n)
            var slotIdx = 0
            for (p in 0 until pieceCount) {
                val arr = pieceStickerSlots[p]
                for (j in arr.indices) {
                    arr[j] = slotIdx
                    pieceOfSlot[slotIdx] = p
                    slotIdx++
                }
            }
            require(slotIdx == n) { "slot count mismatch for $key" }

            genPerms = Array(m * 2) { idx ->
                if (idx < m) gens[idx].perm
                else invertPerm(gens[idx - m].perm)
            }
            piecePerms = Array(m * 2) { si ->
                val gp = genPerms[si]
                IntArray(pieceCount) { p ->
                    val home = pieceStickerSlots[p]
                    val targetPiece = pieceOfSlot[gp[home[0]]]
                    for (j in 1 until home.size) {
                        require(pieceOfSlot[gp[home[j]]] == targetPiece) { "generator $si not piece-consistent for $key" }
                    }
                    targetPiece
                }
            }

            // Union-find piece orbits; orbit ordering matches Python prototype (scan piece ascending).
            val parent = IntArray(pieceCount) { it }
            fun find(x: Int): Int {
                var r = x
                while (parent[r] != r) r = parent[r]
                var y = x
                while (parent[y] != y) { val ny = parent[y]; parent[y] = r; y = ny }
                return r
            }
            fun union(a: Int, b: Int) {
                val ra = find(a); val rb = find(b)
                if (ra != rb) { if (ra < rb) parent[rb] = ra else parent[ra] = rb }
            }
            for (si in 0 until m * 2) for (p in 0 until pieceCount) union(p, piecePerms[si][p])
            val groups = LinkedHashMap<Int, MutableList<Int>>()
            for (p in 0 until pieceCount) groups.getOrPut(find(p)) { ArrayList() }.add(p)
            orbits = groups.values.map { it.sorted().toIntArray() }
            orbitOfPiece = IntArray(pieceCount) { -1 }
            for (oid in orbits.indices) for (p in orbits[oid]) orbitOfPiece[p] = oid

            val p3 = HashMap<Int, MutableList<Pure3Inst>>()
            for (def in Batch2MacroData.PURE3[key].orEmpty()) {
                val fwd = buildPure3(def.orbit, def.word) ?: continue
                p3.getOrPut(def.orbit) { ArrayList() }.add(fwd)
                val invWord = inverseWord(def.word)
                buildPure3(def.orbit, invWord)?.let { p3.getOrPut(def.orbit) { ArrayList() }.add(it) }
            }
            pure3ByOrbit = p3

            val ori = HashMap<Int, MutableList<OrientInst>>()
            for (def in Batch2MacroData.ORIENT[key].orEmpty()) {
                val fwd = buildOrient(def.orbit, def.word) ?: continue
                ori.getOrPut(def.orbit) { ArrayList() }.add(fwd)
                val invWord = inverseWord(def.word)
                buildOrient(def.orbit, invWord)?.let { ori.getOrPut(def.orbit) { ArrayList() }.add(it) }
            }
            orientByOrbit = ori
        }

        private fun buildPure3(orbitId: Int, word: IntArray): Pure3Inst? {
            if (orbitId !in orbits.indices) return null
            val perm = wordPerm(word)
            val gp = piecePermOfStickerPerm(perm) ?: return null
            val support = ArrayList<Int>(4)
            for (p in 0 until pieceCount) if (gp[p] != p) support.add(p)
            if (support.size != 3) return null
            if (support.any { orbitOfPiece[it] != orbitId }) return null
            val a = support[0]
            val b = gp[a]
            val c = gp[b]
            if (gp[c] != a) return null
            val triple = intArrayOf(a, b, c)
            return Pure3Inst(orbitId, triple, word, TupleBFS(orbitId, triple))
        }

        private fun buildOrient(orbitId: Int, word: IntArray): OrientInst? {
            if (orbitId !in orbits.indices) return null
            val perm = wordPerm(word)
            val gp = piecePermOfStickerPerm(perm) ?: return null
            for (p in 0 until pieceCount) if (gp[p] != p) return null
            val affected = ArrayList<Int>(4)
            for (p in 0 until pieceCount) {
                val home = pieceStickerSlots[p]
                var changed = false
                for (s in home) if (perm[s] != s) { changed = true; break }
                if (changed) affected.add(p)
            }
            if (affected.size != 2) return null
            if (affected.any { orbitOfPiece[it] != orbitId }) return null
            val pair = intArrayOf(affected[0], affected[1])
            return OrientInst(orbitId, word, TupleBFS(orbitId, pair))
        }

        fun solve(puzzle: Puzzle3D): List<MoveSpec>? {
            val state = IrregularSolver.extractState(puzzle, slots) ?: return null
            val symbols = ArrayList<Int>()
            if (!solvePermutation(state, symbols)) return null
            if (!solveOrientation(state, symbols)) return null
            for (i in state.indices) if (state[i] != i) return null
            val moves = ArrayList<MoveSpec>(symbols.size)
            for (s in symbols) {
                val move = if (s > 0) gens[s - 1].move else gens[-s - 1].move.inverted()
                moves.add(move)
            }
            return IrregularSolver.simplifyMoves(moves)
        }

        private fun symIndex(s: Int): Int = if (s > 0) s - 1 else m + (-s - 1)
        private fun symValue(si: Int): Int = if (si < m) si + 1 else -(si - m + 1)

        private fun solvePermutation(state: IntArray, symbols: MutableList<Int>): Boolean {
            for (oid in orbits.indices) {
                val orb = orbits[oid]
                if (orb.size <= 1) continue
                val macros = pure3ByOrbit[oid].orEmpty()
                var guard = 0
                while (true) {
                    if (++guard > 5000) return false
                    val pos = piecePos(state) ?: return false
                    var p = -1
                    for (q in orb) if (pos[q] != q) { p = q; break }
                    if (p < 0) break
                    val r = pos[p]
                    var s = -1
                    for (q in orb) if (q != p && q != r && pos[q] != q) { s = q; break }
                    if (s < 0) for (q in orb) if (q != p && q != r) { s = q; break }
                    if (s < 0) return false
                    val tup = intArrayOf(r, p, s)
                    var applied = false
                    for (macro in macros) {
                        if (macro.applyViaSetup(state, tup, symbols)) { applied = true; break }
                    }
                    if (!applied) return false
                }
            }
            return true
        }

        private fun solveOrientation(state: IntArray, symbols: MutableList<Int>): Boolean {
            for (oid in orbits.indices) {
                val orb = orbits[oid]
                if (orb.size <= 1) continue
                val deg = pieceStickerSlots[orb[0]].size
                if (deg != 2 && deg != 3 && deg != 4) continue
                val macros = orientByOrbit[oid].orEmpty()
                if (macros.isEmpty()) continue
                val q = if (deg == 3) 3 else 2
                val anchor = orb[orb.size - 1]
                var guard = 0
                while (true) {
                    if (++guard > 2000) return false
                    val ori = orbitOrientation(state, orb, deg) ?: return false
                    var p = -1
                    for (x in orb) if (x != anchor && ori[x] != 0) { p = x; break }
                    if (p < 0) break
                    val need = ori[p]
                    var applied = false
                    outer@ for (macro in macros) {
                        for (tup in arrayOf(intArrayOf(p, anchor), intArrayOf(anchor, p))) {
                            val setup = macro.bfs.setupWordFor(tup) ?: continue
                            val executed = concat(setup, macro.word, inverseWord(setup))
                            val effectPerm = wordPerm(executed)
                            val eff = orbitOrientation(effectPerm, orb, deg) ?: continue
                            var onlyPair = true
                            for (x in orb) if (x != p && x != anchor && eff[x] != 0) { onlyPair = false; break }
                            if (!onlyPair) continue
                            val dp = eff[p]
                            if (dp == 0) continue
                            val inv = invMod(dp, q)
                            val times = (((-need) % q + q) % q * inv) % q
                            if (times == 0) continue
                            repeat(times) {
                                applyWordToState(state, executed)
                                symbols.addAll(executed.toList())
                            }
                            applied = true
                            break@outer
                        }
                    }
                    if (!applied) return false
                }
                val ori = orbitOrientation(state, orb, deg) ?: return false
                for (x in orb) if (ori[x] != 0) return false
            }
            return true
        }

        /** 只在块置换正确时返回每个块的朝向值 0..q-1；否则返回 null。 */
        private fun orbitOrientation(state: IntArray, orb: IntArray, deg: Int): IntArray? {
            val out = IntArray(pieceCount)
            for (p in orb) {
                val home = pieceStickerSlots[p]
                val mp = IntArray(deg)
                for (j in 0 until deg) {
                    val curSlot = state[home[j]]
                    if (pieceOfSlot[curSlot] != p) return null
                    var k = -1
                    for (t in 0 until deg) if (home[t] == curSlot) { k = t; break }
                    if (k < 0) return null
                    mp[j] = k
                }
                val v = when (deg) {
                    2 -> when {
                        mp[0] == 0 && mp[1] == 1 -> 0
                        mp[0] == 1 && mp[1] == 0 -> 1
                        else -> return null
                    }
                    3 -> when {
                        mp[0] == 0 && mp[1] == 1 && mp[2] == 2 -> 0
                        mp[0] == 1 && mp[1] == 2 && mp[2] == 0 -> 1
                        mp[0] == 2 && mp[1] == 0 && mp[2] == 1 -> 2
                        else -> return null
                    }
                    else -> when {
                        mp[0] == 0 && mp[1] == 1 && mp[2] == 2 && mp[3] == 3 -> 0
                        mp[0] == 3 && mp[1] == 2 && mp[2] == 1 && mp[3] == 0 -> 1
                        else -> return null
                    }
                }
                out[p] = v
            }
            return out
        }

        private fun piecePos(state: IntArray): IntArray? {
            val pos = IntArray(pieceCount)
            for (p in 0 until pieceCount) {
                val home = pieceStickerSlots[p]
                val target = pieceOfSlot[state[home[0]]]
                for (j in 1 until home.size) {
                    if (pieceOfSlot[state[home[j]]] != target) return null
                }
                pos[p] = target
            }
            return pos
        }

        private fun piecePermOfStickerPerm(perm: IntArray): IntArray? {
            val gp = IntArray(pieceCount)
            for (p in 0 until pieceCount) {
                val home = pieceStickerSlots[p]
                val target = pieceOfSlot[perm[home[0]]]
                for (j in 1 until home.size) if (pieceOfSlot[perm[home[j]]] != target) return null
                gp[p] = target
            }
            return gp
        }

        fun wordPerm(word: IntArray): IntArray {
            var cur = IntArray(n) { it }
            for (s in word) {
                val g = genPerms[symIndex(s)]
                val next = IntArray(n)
                for (i in 0 until n) next[i] = g[cur[i]]
                cur = next
            }
            return cur
        }

        fun applyWordToState(state: IntArray, word: IntArray) {
            for (s in word) {
                val g = genPerms[symIndex(s)]
                for (i in 0 until n) state[i] = g[state[i]]
            }
        }

        inner class TupleBFS(val orbitId: Int, startTuple: IntArray) {
            val orbit = orbits[orbitId]
            val orbitSize = orbit.size
            val dim = startTuple.size
            val loc = IntArray(pieceCount) { -1 }
            val trans: Array<IntArray>
            val parent: IntArray
            val psym: IntArray

            init {
                for (i in orbit.indices) loc[orbit[i]] = i
                trans = Array(m * 2) { si ->
                    IntArray(orbitSize) { i -> loc[piecePerms[si][orbit[i]]] }
                }
                var total = 1
                repeat(dim) {
                    total *= orbitSize
                    require(total < 4_000_000) { "tuple state space too large for $key orbit $orbitId" }
                }
                parent = IntArray(total) { -2 }
                psym = IntArray(total)
                val startDigits = IntArray(dim) { loc[startTuple[it]] }
                val startCode = encode(startDigits)
                parent[startCode] = -1
                val queue = IntArray(total)
                var head = 0
                var tail = 0
                queue[tail++] = startCode
                val digits = IntArray(dim)
                while (head < tail) {
                    val code = queue[head++]
                    decode(code, digits)
                    for (si in 0 until m * 2) {
                        val row = trans[si]
                        var nc = 0
                        for (j in 0 until dim) nc = nc * orbitSize + row[digits[j]]
                        if (parent[nc] == -2) {
                            parent[nc] = code
                            psym[nc] = symValue(si)
                            queue[tail++] = nc
                        }
                    }
                }
            }

            private fun encode(digits: IntArray): Int {
                var code = 0
                for (d in digits) code = code * orbitSize + d
                return code
            }

            private fun decode(code: Int, out: IntArray) {
                var c = code
                for (j in dim - 1 downTo 0) {
                    out[j] = c % orbitSize
                    c /= orbitSize
                }
            }

            /** 返回把 targetTuple 送到 startTuple 的 setup 词 S；使用约定与 Python 原型一致。 */
            fun setupWordFor(targetTuple: IntArray): IntArray? {
                val digits = IntArray(dim) { loc[targetTuple[it]] }
                if (digits.any { it < 0 }) return null
                val tc = encode(digits)
                if (parent[tc] == -2) return null
                val rev = ArrayList<Int>()
                var cur = tc
                while (parent[cur] != -1) {
                    rev.add(-psym[cur])
                    cur = parent[cur]
                }
                return rev.toIntArray()
            }
        }

        inner class Pure3Inst(
            val orbitId: Int,
            val triple: IntArray,
            val word: IntArray,
            val bfs: TupleBFS
        ) {
            fun applyViaSetup(state: IntArray, targetTuple: IntArray, symbols: MutableList<Int>): Boolean {
                val setup = bfs.setupWordFor(targetTuple) ?: return false
                val executed = concat(setup, word, inverseWord(setup))
                applyWordToState(state, executed)
                for (s in executed) symbols.add(s)
                return true
            }
        }

        inner class OrientInst(
            val orbitId: Int,
            val word: IntArray,
            val bfs: TupleBFS
        )
    }

    private fun concat(a: IntArray, b: IntArray, c: IntArray): IntArray {
        val out = IntArray(a.size + b.size + c.size)
        var k = 0
        for (x in a) out[k++] = x
        for (x in b) out[k++] = x
        for (x in c) out[k++] = x
        return out
    }

    private fun inverseWord(w: IntArray): IntArray {
        val out = IntArray(w.size)
        for (i in w.indices) out[i] = -w[w.size - 1 - i]
        return out
    }

    private fun invertPerm(p: IntArray): IntArray {
        val q = IntArray(p.size)
        for (i in p.indices) q[p[i]] = i
        return q
    }

    private fun invMod(a: Int, q: Int): Int {
        for (x in 1 until q) if ((a * x) % q == 1) return x
        return 0
    }
}