package com.example.xiangqi.games.rubik3d

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 4×4～32×32 普通正方体魔方的按状态真实求解器（降阶法）：
 *  1. 先只转动外层，还原角块（偶数阶按 2×2，奇数阶连同 12 个中棱按 3×3，中心盖作为配色基准）；
 *  2. 逐翼块轨道用纯 3-cycle 换位子公式还原所有翼块（必要时用一条内层 90° 转修正奇偶性）；
 *  3. 6 阶以上先用宽层并行的矩形 3-cycle 换位子批量还原中心块，剩余部分再逐轨道用纯中心 3-cycle 换位子收尾；
 *  4. 连续同轴动作会合并为宽层转，保持角块/棱块/翼块不受中心阶段影响。
 * 全程不读取打乱历史，也不倒放。
 */
internal object BigCubeSolver {

    private val FACE_CHARS = charArrayOf('R', 'L', 'U', 'D', 'F', 'B')
    private val FACE_AXIS = intArrayOf(0, 0, 1, 1, 2, 2)
    private val FACE_SIGN = intArrayOf(1, -1, 1, -1, 1, -1)
    private val FN_X = intArrayOf(1, -1, 0, 0, 0, 0)
    private val FN_Y = intArrayOf(0, 0, 1, -1, 0, 0)
    private val FN_Z = intArrayOf(0, 0, 0, 0, 1, -1)

    private data class Token(val depth: Int, val face: Char, val turns: Int)

    private fun axisOfFace(f: Char): Int = when (f) {
        'R', 'L' -> 0
        'U', 'D' -> 1
        else -> 2
    }

    private fun signOfFace(f: Char): Int = if (f == 'R' || f == 'U' || f == 'F') 1 else -1

    private fun posFaceForAxisSign(axis: Int, sign: Int): Char = when (axis) {
        0 -> if (sign > 0) 'R' else 'L'
        1 -> if (sign > 0) 'U' else 'D'
        else -> if (sign > 0) 'F' else 'B'
    }

    private fun faceIdOfChar(f: Char): Int = when (f) {
        'R' -> 0; 'L' -> 1; 'U' -> 2; 'D' -> 3; 'F' -> 4; else -> 5
    }

    private fun faceCharOfId(id: Int): Char = FACE_CHARS[id]

    private fun faceIdFromVec(x: Float, y: Float, z: Float): Int {
        val ax = abs(x); val ay = abs(y); val az = abs(z)
        return when {
            ax >= ay && ax >= az -> if (x > 0) 0 else 1
            ay >= ax && ay >= az -> if (y > 0) 2 else 3
            else -> if (z > 0) 4 else 5
        }
    }

    private fun faceIdFromIntVec(x: Int, y: Int, z: Int): Int = when {
        x > 0 -> 0; x < 0 -> 1; y > 0 -> 2; y < 0 -> 3; z > 0 -> 4; else -> 5
    }

    private fun token(d: Int, f: Char, turns: Int = 1) = Token(d, f, turns)

    private fun Token.inv(): Token = copy(turns = if (turns == 2) 2 else 4 - turns)

    private fun parseToken(s: String): Token {
        var i = 0
        while (i < s.length && s[i].isDigit()) i++
        val d = if (i == 0) 1 else s.substring(0, i).toInt()
        val f = s[i]
        val rest = s.substring(i + 1)
        val turns = when (rest) {
            "'" -> 3
            "2" -> 2
            else -> 1
        }
        return Token(d, f, turns)
    }

    private fun invertSeq(seq: Array<Token>): Array<Token> = Array(seq.size) { i -> seq[seq.size - 1 - i].inv() }

    private data class MoveKey(val axis: Int, val layerIndex: Int, val qt: Int) // qt: 1..3 around +axis

    private fun tokenToMoveKey(tk: Token, n: Int): MoveKey {
        val axis = axisOfFace(tk.face)
        val sign = signOfFace(tk.face)
        val li = if (sign > 0) n - tk.depth else tk.depth - 1
        var qt = (-sign * tk.turns) % 4
        if (qt < 0) qt += 4
        return MoveKey(axis, li, qt)
    }

    // ------------------------------------------------------------ geometry helpers

    private fun rotPos(x: Int, y: Int, z: Int, axis: Int, deg: Int): IntArray {
        var d = deg % 360
        if (d < 0) d += 360
        val c = when (d) { 0 -> 1; 90 -> 0; 180 -> -1; else -> 0 }
        val s = when (d) { 90 -> 1; 180 -> 0; 270 -> -1; else -> 0 }
        return when (axis) {
            0 -> intArrayOf(x, y * c - z * s, y * s + z * c)
            1 -> intArrayOf(x * c + z * s, y, -x * s + z * c)
            else -> intArrayOf(x * c - y * s, x * s + y * c, z)
        }
    }

    private fun rotFace(nf: Int, axis: Int, deg: Int): Int {
        val r = rotPos(FN_X[nf], FN_Y[nf], FN_Z[nf], axis, deg)
        return faceIdFromIntVec(r[0], r[1], r[2])
    }

    private data class RotMat(val perm: IntArray, val signs: IntArray)

    private fun rotMatVec(mat: RotMat, x: Int, y: Int, z: Int): IntArray {
        val src = intArrayOf(x, y, z)
        return intArrayOf(mat.signs[0] * src[mat.perm[0]], mat.signs[1] * src[mat.perm[1]], mat.signs[2] * src[mat.perm[2]])
    }

    private val ROT_MATS: List<RotMat> by lazy {
        val out = ArrayList<RotMat>(24)
        val perms = listOf(
            intArrayOf(0, 1, 2), intArrayOf(0, 2, 1), intArrayOf(1, 0, 2),
            intArrayOf(1, 2, 0), intArrayOf(2, 0, 1), intArrayOf(2, 1, 0)
        )
        for (p in perms) {
            var inv = 0
            for (i in 0 until 3) for (j in i + 1 until 3) if (p[i] > p[j]) inv++
            val par = if (inv % 2 == 0) 1 else -1
            for (s0 in intArrayOf(1, -1)) for (s1 in intArrayOf(1, -1)) for (s2 in intArrayOf(1, -1)) {
                if (par * s0 * s1 * s2 == 1) out.add(RotMat(p, intArrayOf(s0, s1, s2)))
            }
        }
        out
    }

    private fun Token.rotated(mat: RotMat): Token {
        val axis = axisOfFace(face)
        val sign = signOfFace(face)
        val nf = when (axis) { 0 -> if (sign > 0) 0 else 1; 1 -> if (sign > 0) 2 else 3; else -> if (sign > 0) 4 else 5 }
        val r = rotMatVec(mat, FN_X[nf], FN_Y[nf], FN_Z[nf])
        val nnf = faceIdFromIntVec(r[0], r[1], r[2])
        val nfChar = faceCharOfId(nnf)
        return Token(depth, nfChar, turns)
    }

    private fun encodePos(x: Int, y: Int, z: Int): Int = ((x + 32) * 64 + (y + 32)) * 64 + (z + 32)

    private fun encodeSticker(x: Int, y: Int, z: Int, nf: Int): Int = encodePos(x, y, z) * 6 + nf

    private fun encodeWingKey(x: Int, y: Int, z: Int, a: Int, b: Int): Int = encodePos(x, y, z) * 36 + a * 6 + b

    private fun canonicalTriple(a: Int, b: Int, c: Int): Int {
        val t0 = (a * 24 + b) * 24 + c
        val t1 = (b * 24 + c) * 24 + a
        val t2 = (c * 24 + a) * 24 + b
        return min(t0, min(t1, t2))
    }

    private fun decodeTriple(code: Int): IntArray {
        val c = code % 24
        val t = code / 24
        val b = t % 24
        val a = t / 24
        return intArrayOf(a, b, c)
    }

    // ------------------------------------------------------------ cube model (surface stickers only)

    private class PieceInfo(val x: Int, val y: Int, val z: Int, val stickers: IntArray)

    private class Model(val n: Int) {
        val H = n - 1
        val count: Int
        val px: IntArray
        val py: IntArray
        val pz: IntArray
        val nf: IntArray
        val keyToIndex: HashMap<Int, Int>
        val corners = ArrayList<PieceInfo>()
        val middleEdges = ArrayList<PieceInfo>()
        val wings = ArrayList<PieceInfo>()
        val centers = ArrayList<Int>()
        val caps = ArrayList<Int>()
        val wingKeyToIndex = HashMap<Int, Int>()
        val stickerOrbit: IntArray
        val centerOrbits: List<IntArray>
        val wingOrbits: List<IntArray>

        init {
            val total = 6 * n * n
            px = IntArray(total); py = IntArray(total); pz = IntArray(total); nf = IntArray(total)
            keyToIndex = HashMap<Int, Int>(total * 2)
            var cnt = 0
            val xs = IntArray(n) { -H + 2 * it }
            for (x in xs) for (y in xs) for (z in xs) {
                if (abs(x) == H) {
                    val f = if (x > 0) 0 else 1
                    addSlot(cnt++, x, y, z, f)
                }
                if (abs(y) == H) {
                    val f = if (y > 0) 2 else 3
                    addSlot(cnt++, x, y, z, f)
                }
                if (abs(z) == H) {
                    val f = if (z > 0) 4 else 5
                    addSlot(cnt++, x, y, z, f)
                }
            }
            count = cnt

            // 按同一小立方体位置聚合贴纸，划分角块 / 中棱 / 翼块 / 中心块 / 中心盖。
            val group = LinkedHashMap<Int, ArrayList<Int>>()
            for (i in 0 until count) {
                val pk = encodePos(px[i], py[i], pz[i])
                group.getOrPut(pk) { ArrayList(3) }.add(i)
            }
            for ((_, sts) in group) {
                val s0 = sts[0]
                val surf = (if (abs(px[s0]) == H) 1 else 0) +
                    (if (abs(py[s0]) == H) 1 else 0) +
                    (if (abs(pz[s0]) == H) 1 else 0)
                val arr = sts.toIntArray()
                val info = PieceInfo(px[s0], py[s0], pz[s0], arr)
                when (surf) {
                    3 -> corners.add(info)
                    2 -> {
                        val interior = when {
                            abs(px[s0]) != H -> px[s0]
                            abs(py[s0]) != H -> py[s0]
                            else -> pz[s0]
                        }
                        if (interior == 0) middleEdges.add(info) else wings.add(info)
                    }
                    else -> {
                        val axisOfNormal = FACE_AXIS[nf[s0]]
                        val t1 = when (axisOfNormal) { 0 -> py[s0]; 1 -> px[s0]; else -> px[s0] }
                        val t2 = when (axisOfNormal) { 0 -> pz[s0]; 1 -> pz[s0]; else -> py[s0] }
                        if (t1 == 0 && t2 == 0) caps.add(s0) else centers.add(s0)
                    }
                }
            }

            // 贴纸轨道（几何生成元 BFS），用于翼块两贴纸槽类型判定。
            stickerOrbit = IntArray(count) { -1 }
            var orbitId = 0
            val q = IntArray(count)
            for (start in 0 until count) {
                if (stickerOrbit[start] != -1) continue
                var head = 0; var tail = 0
                q[tail++] = start; stickerOrbit[start] = orbitId
                while (head < tail) {
                    val i = q[head++]
                    for (axis in 0 until 3) {
                        for (dir in intArrayOf(1, 3)) {
                            val nx = px[i]; val ny = py[i]; val nz = pz[i]
                            val rp = rotPos(nx, ny, nz, axis, dir * 90)
                            val rn = rotFace(nf[i], axis, dir * 90)
                            val key = encodeSticker(rp[0], rp[1], rp[2], rn)
                            val j = keyToIndex[key] ?: continue
                            if (stickerOrbit[j] == -1) {
                                stickerOrbit[j] = orbitId
                                q[tail++] = j
                            }
                        }
                    }
                }
                orbitId++
            }

            // 中心块按贴纸轨道分组（每轨道 24）。
            val cMap = LinkedHashMap<Int, ArrayList<Int>>()
            for (s in centers) cMap.getOrPut(stickerOrbit[s]) { ArrayList(24) }.add(s)
            centerOrbits = cMap.values.map { it.toIntArray() }

            // 翼块位置轨道（按位置 + 两个贴纸法向的几何槽位 BFS，每轨道 24）。
            val wMapLocal = wingKeyToIndex
            fun wingKeyOf(p: PieceInfo): Int {
                val a = nf[p.stickers[0]]; val b = nf[p.stickers[1]]
                val lo = min(a, b); val hi = if (a == lo) b else a
                return encodeWingKey(p.x, p.y, p.z, lo, hi)
            }
            for ((i, p) in wings.withIndex()) wMapLocal[wingKeyOf(p)] = i
            val wingVisited = BooleanArray(wings.size)
            val wOrbits = ArrayList<IntArray>()
            val wq = IntArray(wings.size)
            for (start in wings.indices) {
                if (wingVisited[start]) continue
                var head = 0; var tail = 0
                val list = ArrayList<Int>()
                wq[tail++] = start; wingVisited[start] = true
                while (head < tail) {
                    val idx = wq[head++]
                    list.add(idx)
                    val p = wings[idx]
                    val a = nf[p.stickers[0]]; val b = nf[p.stickers[1]]
                    val lo = min(a, b); val hi = if (a == lo) b else a
                    for (axis in 0 until 3) {
                        for (dir in intArrayOf(1, 3)) {
                            val rp = rotPos(p.x, p.y, p.z, axis, dir * 90)
                            val ra = rotFace(a, axis, dir * 90)
                            val rb = rotFace(b, axis, dir * 90)
                            val nlo = min(ra, rb); val nhi = if (ra == nlo) rb else ra
                            val key = encodeWingKey(rp[0], rp[1], rp[2], nlo, nhi)
                            val j = wMapLocal[key] ?: continue
                            if (!wingVisited[j]) {
                                wingVisited[j] = true
                                wq[tail++] = j
                            }
                        }
                    }
                }
                wOrbits.add(list.toIntArray())
            }
            wingOrbits = wOrbits
        }

        private fun addSlot(i: Int, x: Int, y: Int, z: Int, f: Int) {
            px[i] = x; py[i] = y; pz[i] = z; nf[i] = f
            keyToIndex[encodeSticker(x, y, z, f)] = i
        }

        fun fillColors(puzzle: CubeLikePuzzle): IntArray? {
            val out = IntArray(count) { -1 }
            val colorMap = mapOf(
                CubeColors.RED to 0, CubeColors.ORANGE to 1, CubeColors.WHITE to 2,
                CubeColors.YELLOW to 3, CubeColors.GREEN to 4, CubeColors.BLUE to 5
            )
            for (p in puzzle.pieces) {
                val x = Math.round(p.center.x * 2f)
                val y = Math.round(p.center.y * 2f)
                val z = Math.round(p.center.z * 2f)
                if (abs(x) > H || abs(y) > H || abs(z) > H) return null
                for (s in p.stickers) {
                    val f = faceIdFromVec(s.logicalNormal.x, s.logicalNormal.y, s.logicalNormal.z)
                    val idx = keyToIndex[encodeSticker(x, y, z, f)] ?: return null
                    val cid = colorMap[s.color] ?: return null
                    if (out[idx] != -1) return null
                    out[idx] = cid
                }
            }
            for (c in out) if (c == -1) return null
            return out
        }

        }

    // ------------------------------------------------------------ move effects on global colors

    private class MoveEffect(val srcs: IntArray, val dsts: IntArray, val tmp: IntArray)

    private class ColorWorld(val model: Model) {
        private val n = model.n
        private val H = model.H
        private val effects = HashMap<Int, MoveEffect>()

        fun applyMove(colors: IntArray, mk: MoveKey) {
            val key = (mk.axis * 64 + mk.layerIndex) * 4 + mk.qt
            var eff = effects[key]
            if (eff == null) {
                val srcs = ArrayList<Int>()
                val dsts = ArrayList<Int>()
                val coord = 2 * mk.layerIndex - H
                val deg = mk.qt * 90
                for (i in 0 until model.count) {
                    val c = when (mk.axis) { 0 -> model.px[i]; 1 -> model.py[i]; else -> model.pz[i] }
                    if (c != coord) continue
                    val rp = rotPos(model.px[i], model.py[i], model.pz[i], mk.axis, deg)
                    val rn = rotFace(model.nf[i], mk.axis, deg)
                    val dst = model.keyToIndex[encodeSticker(rp[0], rp[1], rp[2], rn)] ?: continue
                    srcs.add(i); dsts.add(dst)
                }
                val s = srcs.toIntArray(); val d = dsts.toIntArray()
                eff = MoveEffect(s, d, IntArray(s.size))
                effects[key] = eff
            }
            val tmp = eff.tmp
            for (k in eff.srcs.indices) tmp[k] = colors[eff.srcs[k]]
            for (k in eff.srcs.indices) colors[eff.dsts[k]] = tmp[k]
        }

        fun applyTokens(colors: IntArray, toks: List<Token>) {
            for (t in toks) applyMove(colors, tokenToMoveKey(t, n))
        }
    }

    // ------------------------------------------------------------ outer setup sequences (289)

    private val OUTER_SETUPS: List<Array<Token>> by lazy {
        val single = ArrayList<Token>(18)
        for (f in "RULDFB") {
            single.add(Token(1, f, 1))
            single.add(Token(1, f, 3))
            single.add(Token(1, f, 2))
        }
        val out = ArrayList<Array<Token>>(289)
        out.add(emptyArray())
        for (t in single) out.add(arrayOf(t))
        for (a in single) for (b in single) {
            if (a.face == b.face) continue
            out.add(arrayOf(a, b))
        }
        out
    }

    // ------------------------------------------------------------ orbit catalog (center / wing 3-cycle)

    private class OrbitCatalog(
        val n: Int,
        val kind: Int, // 0 = center sticker slots, 1 = wing piece slots
        private val lx: IntArray,
        private val ly: IntArray,
        private val lz: IntArray,
        private val ln0: IntArray,
        private val ln1: IntArray,
        val depths: IntArray
    ) {
        private val H = n - 1
        private val localMap = HashMap<Int, Int>(48)
        private val tokenMaps = HashMap<Int, IntArray>()
        private val base = HashMap<Int, Array<Token>>()
        private var setupTokens: Array<Array<Token>> = emptyArray()
        private var setupMaps: Array<IntArray> = emptyArray()
        private var setupInvTokens: Array<Array<Token>> = emptyArray()

        init {
            for (i in 0 until 24) {
                val key = if (kind == 0) encodeSticker(lx[i], ly[i], lz[i], ln0[i])
                else encodeWingKey(lx[i], ly[i], lz[i], ln0[i], ln1[i])
                localMap[key] = i
            }
            buildBase()
            val rotMaps = Array(ROT_MATS.size) { mi ->
                val mat = ROT_MATS[mi]
                IntArray(24) { i ->
                    val rp = rotMatVec(mat, lx[i], ly[i], lz[i])
                    if (kind == 0) {
                        val rn = rotateFaceByMat(ln0[i], mat)
                        localMap[encodeSticker(rp[0], rp[1], rp[2], rn)] ?: -1
                    } else {
                        val ra = rotateFaceByMat(ln0[i], mat)
                        val rb = rotateFaceByMat(ln1[i], mat)
                        val lo = min(ra, rb); val hi = if (ra == lo) rb else ra
                        localMap[encodeWingKey(rp[0], rp[1], rp[2], lo, hi)] ?: -1
                    }
                }
            }
            val expanded = HashMap<Int, Array<Token>>(base.size * 12)
            for ((code, toks) in base) {
                val tri = decodeTriple(code)
                for (mi in ROT_MATS.indices) {
                    val mat = ROT_MATS[mi]
                    val mp = rotMaps[mi]
                    if (mp[tri[0]] < 0 || mp[tri[1]] < 0 || mp[tri[2]] < 0) continue
                    val c2 = canonicalTriple(mp[tri[0]], mp[tri[1]], mp[tri[2]])
                    val nt = Array(toks.size) { idx -> toks[idx].rotated(mat) }
                    val old = expanded[c2]
                    if (old == null || nt.size < old.size) expanded[c2] = nt
                }
            }
            base.clear()
            base.putAll(expanded)

            val setupsList = OUTER_SETUPS
            setupTokens = Array(setupsList.size) { i -> setupsList[i] }
            setupInvTokens = Array(setupsList.size) { i -> invertSeq(setupsList[i]) }
            setupMaps = Array(setupsList.size) { si ->
                val qmp = IntArray(24) { it }
                for (tk in setupsList[si]) {
                    val tm = getTokenMap(tokenToMoveKey(tk, n))
                    val nm = IntArray(24)
                    for (i in 0 until 24) nm[i] = tm[qmp[i]]
                    for (i in 0 until 24) qmp[i] = nm[i]
                }
                qmp
            }
        }

        private fun rotateFaceByMat(nf: Int, mat: RotMat): Int {
            val r = rotMatVec(mat, FN_X[nf], FN_Y[nf], FN_Z[nf])
            return faceIdFromIntVec(r[0], r[1], r[2])
        }

        private fun getTokenMap(mk: MoveKey): IntArray {
            val key = (mk.axis * 64 + mk.layerIndex) * 4 + mk.qt
            tokenMaps[key]?.let { return it }
            val coord = 2 * mk.layerIndex - H
            val deg = mk.qt * 90
            val out = IntArray(24)
            for (i in 0 until 24) {
                val posCoord = when (mk.axis) { 0 -> lx[i]; 1 -> ly[i]; else -> lz[i] }
                if (posCoord != coord) {
                    out[i] = i
                    continue
                }
                val rp = rotPos(lx[i], ly[i], lz[i], mk.axis, deg)
                if (kind == 0) {
                    val rn = rotFace(ln0[i], mk.axis, deg)
                    out[i] = localMap[encodeSticker(rp[0], rp[1], rp[2], rn)] ?: i
                } else {
                    val ra = rotFace(ln0[i], mk.axis, deg)
                    val rb = rotFace(ln1[i], mk.axis, deg)
                    val lo = min(ra, rb); val hi = if (ra == lo) rb else ra
                    out[i] = localMap[encodeWingKey(rp[0], rp[1], rp[2], lo, hi)] ?: i
                }
            }
            tokenMaps[key] = out
            return out
        }

        private fun applyLocalTemplates(toks: Array<Token>, into: HashMap<Int, Array<Token>>) {
            val mp = IntArray(24) { it }
            val nm = IntArray(24)
            for (tk in toks) {
                val tm = getTokenMap(tokenToMoveKey(tk, n))
                for (i in 0 until 24) nm[i] = tm[mp[i]]
                for (i in 0 until 24) mp[i] = nm[i]
            }
            var m0 = -1; var cnt = 0
            for (i in 0 until 24) if (mp[i] != i) { cnt++; if (m0 < 0) m0 = i }
            if (cnt != 3) return
            val a = m0; val b = mp[a]; val c = mp[b]
            if (mp[c] != a) return
            val ck = canonicalTriple(a, b, c)
            val old = into[ck]
            if (old == null || toks.size < old.size) into[ck] = toks
            val inv = invertSeq(toks)
            val ik = canonicalTriple(a, c, b)
            val iold = into[ik]
            if (iold == null || inv.size < iold.size) into[ik] = inv
        }

        private fun buildBase() {
            val out = HashMap<Int, Array<Token>>(256)
            if (kind == 0) {
                val D = depths
                val mid = (n + 1) / 2
                fun plane(d: Int, f: Char): Int {
                    val sign = if (f == 'R' || f == 'U' || f == 'F') 1 else -1
                    return sign * (H - 2 * (d - 1))
                }
                for (d1 in D) for (d2 in D) {
                    for (f1 in charArrayOf('R', 'L')) for (f2 in charArrayOf('R', 'L')) {
                        if (plane(d1, f1) != plane(d2, f2)) {
                            // t1
                            val A = token(d1, f1)
                            val B = token(d2, f2, 3)
                            applyLocalTemplates(arrayOf(A, token(1, 'U'), B, token(1, 'U', 3), A.inv(), token(1, 'U'), token(d2, f2), token(1, 'U', 3)), out)
                            // t2
                            val A2 = token(d1, f1, 2)
                            val B2 = token(d2, f2, 2)
                            applyLocalTemplates(arrayOf(A2, token(1, 'U'), B2, token(1, 'U', 3), A2, token(1, 'U'), B2, token(1, 'U', 3)), out)
                            // t6
                            applyLocalTemplates(arrayOf(token(d1, f1), token(1, 'U'), token(d2, f2), token(1, 'U', 3), token(d1, f1, 3), token(1, 'U'), token(d2, f2, 3), token(1, 'U', 3)), out)
                        }
                    }
                    if (!(n % 2 == 1 && d1 == mid && d2 == mid)) {
                        for (fL in charArrayOf('L', 'R')) for (fU in charArrayOf('U', 'D')) {
                            // t3: A = d1 fL, d2 fU, d1 fL'
                            val Ai = token(d1, fL)
                            val A = arrayOf(Ai, token(d2, fU), Ai.inv())
                            val B = arrayOf(token(1, fU, 2))
                            val seq = A + B + invertSeq(A) + invertSeq(B)
                            applyLocalTemplates(seq, out)
                            for (fR in charArrayOf('R', 'L')) for (fF in charArrayOf('F', 'B')) {
                                val Ai2 = token(d1, fR)
                                val A2 = arrayOf(Ai2, token(1, fF, 2), token(d2, fU, 2), token(1, fF, 2), Ai2.inv())
                                val seq4 = A2 + B + invertSeq(A2) + invertSeq(B)
                                applyLocalTemplates(seq4, out)
                            }
                        }
                    }
                    for (fU in charArrayOf('U', 'D')) for (fL in charArrayOf('L', 'R')) {
                        if (plane(d2, fU) != -plane(d1, fL)) {
                            val A = arrayOf(token(d2, fU))
                            val B = arrayOf(token(1, 'B'), token(d1, fL), token(1, 'B', 3))
                            val seq = A + B + invertSeq(A) + invertSeq(B)
                            applyLocalTemplates(seq, out)
                        }
                    }
                }
            } else {
                // 29 条翼块纯 3-cycle 基础公式（论文 Appendix D 的 4048/4048 3-cycle 生成集）。
                for (pattern in WING_BASE_PATTERNS) {
                    val parts = pattern.trim().split(Regex("\\s+"))
                    val ptoks = parts.map { parseToken(it) }
                    val hasPlaceholder = BooleanArray(parts.size) { parts[it][0].isDigit() }
                    for (d in depths) {
                        val toks = Array(ptoks.size) { i ->
                            val base = ptoks[i]
                            // 公式中的“2B”等占位深度前缀 2 替换成实际深度 d；D2 等后缀 2 不动。
                            if (hasPlaceholder[i]) Token(d, base.face, base.turns) else base
                        }
                        applyLocalTemplates(toks, out)
                    }
                }
            }
            base.clear()
            base.putAll(out)
        }

        private val seqCache = HashMap<Int, Array<Token>>()
        private val noSequence = HashSet<Int>()

        fun findSequence(a0: Int, b0: Int, c0: Int): Array<Token>? {
            val target = decodeTriple(canonicalTriple(a0, b0, c0))
            val cacheKey = canonicalTriple(a0, b0, c0)
            seqCache[cacheKey]?.let { return it }
            if (cacheKey in noSequence) return null
            val t0 = target[0]; val t1 = target[1]; val t2 = target[2]
            var best: Array<Token>? = null
            for (si in setupMaps.indices) {
                val qmp = setupMaps[si]
                val ck = canonicalTriple(qmp[t0], qmp[t1], qmp[t2])
                val bt = base[ck] ?: continue
                val qt = setupTokens[si]
                val iq = setupInvTokens[si]
                val raw = ArrayList<Token>(qt.size + bt.size + iq.size)
                for (t in qt) raw.add(t)
                for (t in bt) raw.add(t)
                for (t in iq) raw.add(t)
                val cand = simplifyTokens(raw, n)
                if (best == null || cand.size < best.size) best = cand
            }
            if (best == null) {
                noSequence.add(cacheKey)
            } else {
                seqCache[cacheKey] = best
            }
            return best
        }
    }

    /** 连续同层转动合并（4 次抵消、3 次等价反向 1 次），用于压缩 setup 与公式拼接后的步数。 */
    private fun simplifyTokens(tokens: List<Token>, n: Int): Array<Token> {
        if (tokens.isEmpty()) return emptyArray()
        val keys = ArrayList<MoveKey>(tokens.size)
        for (tk in tokens) {
            val mk = tokenToMoveKey(tk, n)
            val last = keys.lastOrNull()
            if (last != null && last.axis == mk.axis && last.layerIndex == mk.layerIndex) {
                val nq = (last.qt + mk.qt) % 4
                keys.removeAt(keys.size - 1)
                if (nq != 0) keys.add(MoveKey(mk.axis, mk.layerIndex, nq))
            } else {
                keys.add(mk)
            }
        }
        return Array(keys.size) { i ->
            val k = keys[i]
            // 统一用正方向面表示同一层：MoveKey 才是求解器真正执行的动作
            val face = posFaceForAxisSign(k.axis, 1)
            val depth = n - k.layerIndex
            val turns = when (k.qt) { 1 -> 3; 2 -> 2; else -> 1 }
            Token(depth, face, turns)
        }
    }

    private val WING_BASE_PATTERNS = arrayOf(
        "F D 2B2 D' F' D 2B2 D'",
        "F' L' 2B2 L F L' 2B2 L",
        "F D 2B D' F' D 2B' D'",
        "F' L' 2B' L F L' 2B L",
        "F D 2F' D' F' D 2F D'",
        "F' L' 2F L F L' 2F' L",
        "F' L' 2F2 L F L' 2F2 L",
        "F D2 F' 2D F D2 F' 2D'",
        "F' L2 F 2L' F' L2 F 2L",
        "F D2 F' 2D2 F D2 F' 2D2",
        "F' L2 F 2L2 F' L2 F 2L2",
        "F' L 2F2 L' F L 2F2 L'",
        "F D 2B D' F2 D 2B' D' F",
        "F' L' 2B' L F2 L' 2B L F'",
        "F D F 2D F' D' F 2D' F2",
        "F' L' F' 2L' F L F' 2L F2",
        "F' L2 F' 2L' F L2 F' 2L F2",
        "F D' F 2D F' D F 2D' F2",
        "F' L F' 2L' F L' F' 2L F2",
        "F D' F 2D2 F' D F 2D2 F2",
        "F' L F' 2L2 F L' F' 2L2 F2",
        "F B 2D2 F' D F 2D2 F' D' B'",
        "F D' 2F2 D F' D' 2F2 D",
        "F' B' L F 2L F' L' F 2L' B",
        "F D' L F' D 2L D' F L' D F' 2L'",
        "F' L D' F L' 2D' L F' D L' F 2D",
        "F D 2F D' F D 2F' D' F2",
        "F' L' 2L' F L F' 2L F'",
        "F D' 2F' F' D F 2F D'"
    )

    // ------------------------------------------------------------ solve context

    private class Context(val puzzle: CubeLikePuzzle) {
        val n = puzzle.nx
        val model = Model(n)
        val colors: IntArray
        val targetColor = IntArray(6)
        val solution = ArrayList<Token>()
        val world: ColorWorld

        init {
            colors = model.fillColors(puzzle) ?: throw IllegalStateException("bad colors")
            if (n % 2 == 1) {
                if (model.caps.size != 6) throw IllegalStateException("caps")
                val seen = BooleanArray(6)
                for (cap in model.caps) {
                    val f = model.nf[cap]
                    val c = colors[cap]
                    if (seen[c]) throw IllegalStateException("dup cap")
                    seen[c] = true
                    targetColor[f] = c
                }
                for (c in seen) if (!c) throw IllegalStateException("missing cap")
            } else {
                for (f in 0 until 6) targetColor[f] = f
            }
            world = ColorWorld(model)
        }

        fun targetColorOfFace(f: Int): Int = targetColor[f]

        fun targetColorAt(stickerIdx: Int): Int = targetColor[model.nf[stickerIdx]]

        fun emit(toks: Array<Token>) {
            for (t in toks) {
                world.applyMove(colors, tokenToMoveKey(t, n))
                solution.add(t)
            }
        }

        fun emitList(toks: List<Token>) {
            for (t in toks) {
                world.applyMove(colors, tokenToMoveKey(t, n))
                solution.add(t)
            }
        }
    }

    fun solve(puzzle: CubeLikePuzzle): List<MoveSpec>? {
        return try {
            val ctx = Context(puzzle)
            if (!solveReduced(ctx)) return null
            if (!solveWings(ctx)) return null
            if (!solveCenters(ctx)) return null
            if (!checkAllSolved(ctx)) return null
            simplifyToSpecs(ctx.solution, ctx.n)
        } catch (e: Exception) {
            null
        }
    }

    private fun checkAllSolved(ctx: Context): Boolean {
        val m = ctx.model
        for (i in 0 until m.count) {
            if (ctx.colors[i] != ctx.targetColor[m.nf[i]]) return false
        }
        return true
    }

    private fun signCoord(v: Int): Int = if (v > 0) 1 else if (v < 0) -1 else 0

    private fun colorToFaceChars(ctx: Context): CharArray {
        val out = CharArray(6) { 'U' }
        for (f in 0 until 6) out[ctx.targetColor[f]] = FACE_CHARS[f]
        return out
    }

    private fun solveReduced(ctx: Context): Boolean {
        val m = ctx.model
        val colorChar = colorToFaceChars(ctx)
        val pieces = ArrayList<RubikSolver.Piece>()
        for (pi in m.corners) {
            val cols = HashMap<Char, Char>()
            for (s in pi.stickers) {
                val posFace = faceCharOfId(m.nf[s])
                val color = colorChar[ctx.colors[s]]
                cols[posFace] = color
            }
            pieces.add(RubikSolver.Piece(signCoord(pi.x), signCoord(pi.y), signCoord(pi.z), cols))
        }
        val moves: List<RubikSolver.Move>? = if (ctx.n % 2 == 1) {
            if (m.middleEdges.size != 12) return false
            for (pi in m.middleEdges) {
                val cols = HashMap<Char, Char>()
                for (s in pi.stickers) {
                    val posFace = faceCharOfId(m.nf[s])
                    val color = colorChar[ctx.colors[s]]
                    cols[posFace] = color
                }
                pieces.add(RubikSolver.Piece(signCoord(pi.x), signCoord(pi.y), signCoord(pi.z), cols))
            }
            val st = RubikSolver.State(pieces)
            RubikSolver.solve3x3State(st)
        } else {
            val st = RubikSolver.State(pieces)
            RubikSolver.solve2x2State(st)
        }
        if (moves == null) return false
        val out = ArrayList<Token>(moves.size)
        for (mv in moves) {
            val turns = when (mv.turns) {
                -1 -> 3
                2 -> 2
                3 -> 3
                else -> 1
            }
            out.add(Token(1, mv.face, turns))
        }
        ctx.emitList(out)
        return true
    }

    private fun solveWings(ctx: Context): Boolean {
        val m = ctx.model
        for (orbit in m.wingOrbits) {
            if (!solveWingOrbit(ctx, orbit)) return false
        }
        return true
    }

    private fun solveWingOrbit(ctx: Context, orbit: IntArray): Boolean {
        if (orbit.size != 24) return true
        val m = ctx.model; val n = ctx.n; val H = m.H
        // 局部 24 个槽位按 orbit 顺序排列
        val lx = IntArray(24); val ly = IntArray(24); val lz = IntArray(24)
        val la = IntArray(24); val lb = IntArray(24)
        val depthsSet = sortedSetOf<Int>()
        for (i in 0 until 24) {
            val p = m.wings[orbit[i]]
            lx[i] = p.x; ly[i] = p.y; lz[i] = p.z
            val a = m.nf[p.stickers[0]]; val b = m.nf[p.stickers[1]]
            la[i] = min(a, b); lb[i] = if (a == la[i]) b else a
            for (v in intArrayOf(p.x, p.y, p.z)) if (abs(v) != H) {
                depthsSet.add((n + 1 - v) / 2)
                depthsSet.add((n + 1 + v) / 2)
            }
        }
        val depths = depthsSet.toIntArray()
        val catalog = OrbitCatalog(n, 1, lx, ly, lz, la, lb, depths)

        // 每个翼块的两种贴纸槽类型
        val orbitType = minOf(
            m.stickerOrbit[m.wings[orbit[0]].stickers[0]],
            m.stickerOrbit[m.wings[orbit[0]].stickers[1]]
        )
        val slot0 = IntArray(24); val slot1 = IntArray(24)
        for (i in 0 until 24) {
            val p = m.wings[orbit[i]]
            val sA = p.stickers[0]; val sB = p.stickers[1]
            if (m.stickerOrbit[sA] == orbitType) { slot0[i] = sA; slot1[i] = sB }
            else { slot0[i] = sB; slot1[i] = sA }
        }
        val targetPairToPos = HashMap<Int, Int>(48)
        for (i in 0 until 24) {
            val pair = ctx.targetColorAt(slot0[i]) * 6 + ctx.targetColorAt(slot1[i])
            targetPairToPos[pair] = i
        }
        if (targetPairToPos.size != 24) return false

        fun mappingOf(): IntArray? {
            val mp = IntArray(24)
            for (i in 0 until 24) {
                val pair = ctx.colors[slot0[i]] * 6 + ctx.colors[slot1[i]]
                mp[i] = targetPairToPos[pair] ?: return null
            }
            return mp
        }

        var mapping = mappingOf() ?: return false
        if (parity(mapping) == 1) {
            // 找到这条翼块轨道对应的一条内层切片 90° 转，翻转轨道奇偶性。
            val p = m.wings[orbit[0]]
            val axis = when {
                abs(p.x) != H -> 0
                abs(p.y) != H -> 1
                else -> 2
            }
            val v = when (axis) { 0 -> p.x; 1 -> p.y; else -> p.z }
            val d = (n + 1 - v) / 2
            val face = posFaceForAxisSign(axis, 1)
            val tk = Token(d, face, 1)
            ctx.emit(arrayOf(tk))
            mapping = mappingOf() ?: return false
            if (parity(mapping) != 0) return false
        }

        var guard = 0
        while (true) {
            var anyWrong = false
            for (k in 0 until 24) if (mapping[k] != k) { anyWrong = true; break }
            if (!anyWrong) break
            guard++
            if (guard > 80) return false
            val inv = IntArray(24)
            for (p in 0 until 24) inv[mapping[p]] = p
            // 在所有待还原位置里挑“本步收益/步数”最优的 3-cycle，而不是只看第一个未还原位置。
            var bestSeq: Array<Token>? = null
            var bestScore = Int.MAX_VALUE
            var bestDelta = 0
            for (i in 0 until 24) {
                if (mapping[i] == i) continue
                val loc = inv[i]
                val curHome = mapping[i]
                if (loc != curHome) {
                    val seq = catalog.findSequence(loc, i, curHome) ?: continue
                    val delta = wingTripleDelta(mapping, loc, i, curHome)
                    val score = if (n >= 5) seq.size - 8 * delta else seq.size
                    if (score < bestScore || (score == bestScore && delta > bestDelta) ||
                        (score == bestScore && delta == bestDelta && bestSeq != null && seq.size < bestSeq.size)) {
                        bestScore = score; bestDelta = delta; bestSeq = seq
                    }
                } else {
                    // i 与 loc 构成 2-cycle，需要借另一个未还原位置合并成奇环。
                    for (k in 0 until 24) {
                        if (k == i || k == loc || mapping[k] == k) continue
                        val seq = catalog.findSequence(loc, i, k) ?: continue
                        val delta = wingTripleDelta(mapping, loc, i, k)
                        val score = if (n >= 5) seq.size - 8 * delta else seq.size
                        if (score < bestScore || (score == bestScore && delta > bestDelta) ||
                            (score == bestScore && delta == bestDelta && bestSeq != null && seq.size < bestSeq.size)) {
                            bestScore = score; bestDelta = delta; bestSeq = seq
                        }
                    }
                }
            }
            val seq = bestSeq ?: return false
            ctx.emit(seq)
            mapping = mappingOf() ?: return false
        }
        return true
    }

    // 三循环把 a→b→c→a 的翼块送到新位置，返回本步新归位的翼块数量。
    private fun wingTripleDelta(mapping: IntArray, a: Int, b: Int, c: Int): Int {
        var d = 0
        if (mapping[a] == b) d++
        if (mapping[b] == c) d++
        if (mapping[c] == a) d++
        return d
    }

    private fun parity(perm: IntArray): Int {
        val seen = BooleanArray(perm.size)
        var par = 0
        for (i in perm.indices) {
            if (seen[i]) continue
            var j = i; var len = 0
            while (!seen[j]) { seen[j] = true; len++; j = perm[j] }
            par = par xor ((len - 1) and 1)
        }
        return par
    }

    private fun solveCenters(ctx: Context): Boolean {
        // 6 阶以上先用“两层并行换位子”大面积批量处理中心块，剩下的再用逐轨道纯 3-cycle 收尾。
        if (ctx.n >= 6) solveCenterWideBatch(ctx)
        for (orbit in ctx.model.centerOrbits) {
            if (!solveCenterOrbit(ctx, orbit)) return false
        }
        return true
    }

    private class WideFrame(val eA: IntArray, val half: Boolean, val nC: IntArray?)

    private fun cross3(a: IntArray, b: IntArray): IntArray = intArrayOf(
        a[1] * b[2] - a[2] * b[1],
        a[2] * b[0] - a[0] * b[2],
        a[0] * b[1] - a[1] * b[0]
    )

    private fun rotate90(v: IntArray, axisVec: IntArray): IntArray {
        val ax = when { axisVec[0] != 0 -> 0; axisVec[1] != 0 -> 1; else -> 2 }
        val d = axisVec[ax]
        val x = v[0]; val y = v[1]; val z = v[2]
        return when (ax) {
            0 -> intArrayOf(x, -z * d, y * d)
            1 -> intArrayOf(z * d, y, -x * d)
            else -> intArrayOf(-y * d, x * d, z)
        }
    }

    private fun sliceTokenFor(eA: IntArray, coord: Int, angle: Int, n: Int): Token {
        val H = n - 1
        val ax = when { eA[0] != 0 -> 0; eA[1] != 0 -> 1; else -> 2 }
        val s = eA[ax]
        val p = coord * s
        val face = posFaceForAxisSign(ax, if (p > 0) 1 else -1)
        val depth = (H - abs(p)) / 2 + 1
        val outward = if (p > 0) 1 else -1
        var q = ((-angle * s * outward) % 4 + 4) % 4
        if (q == 0) q = 1
        return Token(depth, face, q)
    }

    /** 宽层批量中心阶段：用“矩形区域 × 宽层转”的并行 3-cycle 换位子一次归位多块中心，纯中心动作不碰角、棱、翼块。 */
    private fun solveCenterWideBatch(ctx: Context) {
        val m = ctx.model
        val n = ctx.n
        val H = m.H
        val odd = n % 2 == 1
        val coordList = ArrayList<Int>()
        var v = -H + 2
        while (v <= H - 2) {
            // 奇数阶不转中央切片，保证中心盖和配色基准始终不动。
            if (!(odd && v == 0)) coordList.add(v)
            v += 2
        }
        val coords = coordList.toIntArray()
        val cm = coords.size
        if (cm < 2) return

        fun faceNorm(f: Int) = intArrayOf(FN_X[f], FN_Y[f], FN_Z[f])

        fun colorAt(p: IntArray, face: Int): Int {
            val key = encodeSticker(p[0], p[1], p[2], face)
            val si = m.keyToIndex[key]
            return if (si == null) -1 else ctx.colors[si]
        }

        // 权重用整数放大：delta*16 - 宽层动作数*5（约等于每步收益 3.2 块）。
        val W = 16
        val COST = 5
        val pref = IntArray(cm + 1)

        var bestScore = 0
        var bestTotal = 0
        var bestI0 = 0; var bestI1 = 0; var bestJ0 = 0; var bestJ1 = 0
        var bestT = 0; var bestQ = 0
        var bestFrame: WideFrame? = null

        fun considerColumnInterval(arr: IntArray, lo: Int, hi: Int, minLen: Int, baseCost: Int, i0: Int, i1: Int, T: Int, Q: Int, fr: WideFrame) {
            val len = hi - lo + 1
            if (len < minLen) return
            if (minLen == 1) {
                val cost = baseCost + 2
                for (j in lo..hi) {
                    val total = arr[j]
                    val score = total * W - cost * COST
                    if (score > bestScore) {
                        bestScore = score; bestTotal = total
                        bestI0 = i0; bestI1 = i1; bestJ0 = j; bestJ1 = j
                        bestT = T; bestQ = Q; bestFrame = fr
                    }
                }
            } else {
                val cost = baseCost + 4
                pref[0] = 0
                for (t in 0 until len) pref[t + 1] = pref[t] + arr[lo + t]
                var minPref = pref[0]
                var minStart = 0
                for (e in 1 until len) {
                    val candidateIdx = e - 1
                    val pv = pref[candidateIdx]
                    if (pv < minPref) { minPref = pv; minStart = candidateIdx }
                    val total = pref[e + 1] - minPref
                    val score = total * W - cost * COST
                    if (score > bestScore) {
                        bestScore = score; bestTotal = total
                        bestI0 = i0; bestI1 = i1; bestJ0 = lo + minStart; bestJ1 = lo + e
                        bestT = T; bestQ = Q; bestFrame = fr
                    }
                }
            }
        }

        val vec = IntArray(3)
        val tmp = IntArray(3)
        while (true) {
            bestScore = 0; bestFrame = null
            for (T in 0 until 6) {
                val nT = faceNorm(T)
                for (Q in T + 1 until 6) {
                    val nQ = faceNorm(Q)
                    val frames = ArrayList<WideFrame>(4)
                    val opposite = nT[0] == -nQ[0] && nT[1] == -nQ[1] && nT[2] == -nQ[2]
                    if (!opposite) {
                        frames.add(WideFrame(cross3(nT, nQ), false, null))
                    } else {
                        for (ax in 0 until 3) {
                            if (nT[ax] != 0) continue
                            for (s in intArrayOf(1, -1)) {
                                val e = IntArray(3); e[ax] = s
                                frames.add(WideFrame(e, true, cross3(e, nT)))
                            }
                        }
                    }
                    val targetT = ctx.targetColorOfFace(T)
                    val targetQ = ctx.targetColorOfFace(Q)
                    for (fr in frames) {
                        var hasPos = false
                        val mat = Array(cm) { IntArray(cm) }
                        for (ip in 0 until cm) {
                            val p = coords[ip]
                            for (ic in 0 until cm) {
                                val c = coords[ic]
                                if (p == c) continue
                                // b = p*eA + H*nT - c*(nQ 或 nC)
                                // d1 = c*eA - p*nT + H*nD  (quarter)
                                // d2 = p*eA + c*nT + H*nD  (quarter)
                                // half 变体: nD = -nT 所在对面，坐标项用 nC
                                val eA = fr.eA
                                if (!fr.half) {
                                    for (k in 0 until 3) {
                                        vec[k] = p * eA[k] + H * nT[k] - c * nQ[k]
                                    }
                                    val cb = colorAt(intArrayOf(vec[0], vec[1], vec[2]), T)
                                    for (k in 0 until 3) {
                                        tmp[k] = c * eA[k] - p * nT[k] + H * nQ[k]
                                    }
                                    val c1 = colorAt(intArrayOf(tmp[0], tmp[1], tmp[2]), Q)
                                    for (k in 0 until 3) {
                                        tmp[k] = p * eA[k] + c * nT[k] + H * nQ[k]
                                    }
                                    val c2 = colorAt(intArrayOf(tmp[0], tmp[1], tmp[2]), Q)
                                    val oldc = (if (cb == targetT) 1 else 0) + (if (c1 == targetQ) 1 else 0) + (if (c2 == targetQ) 1 else 0)
                                    val newc = (if (c2 == targetT) 1 else 0) + (if (cb == targetQ) 1 else 0) + (if (c1 == targetQ) 1 else 0)
                                    val delta = newc - oldc
                                    mat[ip][ic] = delta
                                    if (delta != 0) hasPos = true
                                } else {
                                    val nC = fr.nC!!
                                    // half: b = p*eA + H*nT - c*nC, d1 = c*eA - H*nT - p*nC, d2 = p*eA - H*nT + c*nC
                                    for (k in 0 until 3) {
                                        vec[k] = p * eA[k] + H * nT[k] - c * nC[k]
                                    }
                                    val cb = colorAt(intArrayOf(vec[0], vec[1], vec[2]), T)
                                    for (k in 0 until 3) {
                                        tmp[k] = c * eA[k] - H * nT[k] - p * nC[k]
                                    }
                                    val c1 = colorAt(intArrayOf(tmp[0], tmp[1], tmp[2]), Q)
                                    for (k in 0 until 3) {
                                        tmp[k] = p * eA[k] - H * nT[k] + c * nC[k]
                                    }
                                    val c2 = colorAt(intArrayOf(tmp[0], tmp[1], tmp[2]), Q)
                                    val oldc = (if (cb == targetT) 1 else 0) + (if (c1 == targetQ) 1 else 0) + (if (c2 == targetQ) 1 else 0)
                                    val newc = (if (c2 == targetT) 1 else 0) + (if (cb == targetQ) 1 else 0) + (if (c1 == targetQ) 1 else 0)
                                    val delta = newc - oldc
                                    mat[ip][ic] = delta
                                    if (delta != 0) hasPos = true
                                }
                            }
                        }
                        if (!hasPos) continue
                        val arr = IntArray(cm)
                        for (i0 in 0 until cm) {
                            java.util.Arrays.fill(arr, 0)
                            for (i1 in i0 until cm) {
                                val row = mat[i1]
                                for (c in 0 until cm) arr[c] += row[c]
                                val lp = i1 - i0 + 1
                                val cA = if (lp == 1) 1 else 2
                                val baseCost = 4 + 2 * cA
                                if (i0 > 0) considerColumnInterval(arr, 0, i0 - 1, 1, baseCost, i0, i1, T, Q, fr)
                                if (i1 < cm - 1) considerColumnInterval(arr, i1 + 1, cm - 1, 1, baseCost, i0, i1, T, Q, fr)
                                if (i0 > 0 && i0 - 1 >= 1) considerColumnInterval(arr, 0, i0 - 1, 2, baseCost, i0, i1, T, Q, fr)
                                if (i1 < cm - 1 && cm - 1 - (i1 + 1) + 1 >= 2) considerColumnInterval(arr, i1 + 1, cm - 1, 2, baseCost, i0, i1, T, Q, fr)
                            }
                        }
                    }
                }
            }
            val fr = bestFrame ?: break
            if (bestScore <= 0) break
            val Pset = IntArray(bestI1 - bestI0 + 1) { coords[bestI0 + it] }
            val Cset = IntArray(bestJ1 - bestJ0 + 1) { coords[bestJ0 + it] }
            val eA = fr.eA
            val tokens = ArrayList<Token>(2 * Pset.size + 2 * Cset.size + 4)
            fun sliceGroup(set: IntArray, angle: Int) {
                for (x in set) ctx.emit(arrayOf(sliceTokenFor(eA, x, angle, n)))
            }
            if (!fr.half) {
                sliceGroup(Pset, -1)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 1)))
                sliceGroup(Cset, -1)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 3)))
                sliceGroup(Pset, 1)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 1)))
                sliceGroup(Cset, 1)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 3)))
            } else {
                sliceGroup(Pset, 2)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 1)))
                sliceGroup(Cset, 2)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 3)))
                sliceGroup(Pset, 2)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 1)))
                sliceGroup(Cset, 2)
                ctx.emit(arrayOf(Token(1, faceCharOfId(bestT), 3)))
            }
        }
    }

    private fun solveCenterOrbit(ctx: Context, orbit: IntArray): Boolean {
        val m = ctx.model; val n = ctx.n; val H = m.H
        val lx = IntArray(24); val ly = IntArray(24); val lz = IntArray(24); val ln = IntArray(24)
        val depthsSet = sortedSetOf<Int>()
        for (i in 0 until 24) {
            val s = orbit[i]
            lx[i] = m.px[s]; ly[i] = m.py[s]; lz[i] = m.pz[s]; ln[i] = m.nf[s]
            for (v in intArrayOf(lx[i], ly[i], lz[i])) if (abs(v) != H) {
                depthsSet.add((n + 1 - v) / 2)
                depthsSet.add((n + 1 + v) / 2)
            }
        }
        val depths = depthsSet.toIntArray()
        val catalog = OrbitCatalog(n, 0, lx, ly, lz, ln, IntArray(24), depths)
        val target = IntArray(24) { i -> ctx.targetColorAt(orbit[i]) }
        val cur = IntArray(24)
        fun refresh() { for (i in 0 until 24) cur[i] = ctx.colors[orbit[i]] }
        refresh()
        var guard = 0
        while (true) {
            var wrongCount = 0
            for (k in 0 until 24) if (cur[k] != target[k]) wrongCount++
            if (wrongCount == 0) break
            guard++
            if (guard > 60) return false
            // 枚举所有颜色匹配的 3-cycle（每色最多 4 个槽位），按“本步净归位数/步数”择优，
            // 不再只围绕第一个错位槽位找公式，这样能优先挑到一次归位 3 块的循环。
            val buckets = Array(4) { ArrayList<Int>() }
            for (i in 0 until 24) {
                if (cur[i] == target[i]) continue
                val X = target[i]; val Y = cur[i]
                for (c in 0 until 24) {
                    if (c == i || cur[c] != X) continue
                    for (b in 0 until 24) {
                        if (b == i || b == c || target[b] != Y) continue
                        val ni = cur[c]; val nb = cur[i]; val nc = cur[b]
                        var delta = 0
                        delta += (if (ni == target[i]) 1 else 0) - (if (cur[i] == target[i]) 1 else 0)
                        delta += (if (nb == target[b]) 1 else 0) - (if (cur[b] == target[b]) 1 else 0)
                        delta += (if (nc == target[c]) 1 else 0) - (if (cur[c] == target[c]) 1 else 0)
                        if (delta <= 0) continue
                        buckets[minOf(delta, 3)].add((i * 24 + c) * 24 + b)
                    }
                }
            }
            var bestSeq: Array<Token>? = null
            var bestScore = Int.MAX_VALUE
            var bestDelta = 0
            for (d in 3 downTo 1) {
                if (bestSeq != null && bestDelta >= d + 2) break
                val bucket = buckets[d]
                for (code in bucket) {
                    val b = code % 24
                    val t1 = code / 24
                    val c = t1 % 24
                    val i = t1 / 24
                    val seq = catalog.findSequence(c, i, b) ?: continue
                    val score = seq.size - 8 * d
                    if (score < bestScore || (score == bestScore && d > bestDelta) ||
                        (score == bestScore && d == bestDelta && bestSeq != null && seq.size < bestSeq.size)) {
                        bestScore = score; bestDelta = d; bestSeq = seq
                    }
                }
            }
            val seq = bestSeq ?: return false
            ctx.emit(seq)
            refresh()
        }
        return true
    }

    // ------------------------------------------------------------ output & simplification

    private data class LayerMove(val axis: Int, val layerIndex: Int, val qt: Int) // qt 1..3

    private fun simplifyToSpecs(tokens: List<Token>, n: Int): List<MoveSpec> {
        val stack = ArrayList<LayerMove>(tokens.size)
        for (tk in tokens) {
            val mk = tokenToMoveKey(tk, n)
            val last = stack.lastOrNull()
            if (last != null && last.axis == mk.axis && last.layerIndex == mk.layerIndex) {
                val nq = (last.qt + mk.qt) % 4
                stack.removeAt(stack.size - 1)
                if (nq != 0) stack.add(LayerMove(mk.axis, mk.layerIndex, nq))
            } else {
                stack.add(LayerMove(mk.axis, mk.layerIndex, mk.qt))
            }
        }
        val half = (n - 1) * 0.5f
        val out = ArrayList<MoveSpec>(stack.size)
        fun angleOf(qt: Int): Float = when (qt) {
            1 -> 90f
            2 -> 180f
            else -> -90f
        }
        fun addLayer(axis: Int, li: Int, qt: Int) {
            out.add(MoveSpec(V3.axis(axis), normalizeAngle(angleOf(qt)), SelectMode.LAYER, li - half))
        }
        fun addWideSuffix(axis: Int, from: Int, qt: Int) {
            // 选中 layerIndex >= from 的外侧连续层（靠正方向一面）
            out.add(MoveSpec(V3.axis(axis), normalizeAngle(angleOf(qt)), SelectMode.DOT_ABOVE, from - 0.5f - half))
        }
        fun addWidePrefix(axis: Int, to: Int, qt: Int) {
            // 选中 layerIndex <= to 的外侧连续层（靠负方向一面）
            out.add(MoveSpec(V3.axis(axis), normalizeAngle(angleOf(qt)), SelectMode.DOT_BELOW, to + 0.5f - half))
        }
        var i = 0
        while (i < stack.size) {
            val axis = stack[i].axis
            var j = i
            val agg = java.util.TreeMap<Int, Int>()
            while (j < stack.size && stack[j].axis == axis) {
                val mv = stack[j]
                val q = ((agg[mv.layerIndex] ?: 0) + mv.qt) % 4
                if (q == 0) agg.remove(mv.layerIndex) else agg[mv.layerIndex] = q
                j++
            }
            for (qt in 1..3) {
                val layers = agg.filter { it.value == qt }.keys.toList()
                if (layers.isEmpty()) continue
                var k = 0
                while (k < layers.size) {
                    var e = k
                    while (e + 1 < layers.size && layers[e + 1] == layers[e] + 1) e++
                    val a = layers[k]; val b = layers[e]; val len = b - a + 1
                    when {
                        a == 0 && b == n - 1 -> {
                            // 整颗魔方一起转没有还原意义，拆成两层动作，避免改变整体朝向。
                            if (n == 2) {
                                addLayer(axis, 0, qt); addLayer(axis, 1, qt)
                            } else {
                                addWidePrefix(axis, n - 2, qt); addLayer(axis, n - 1, qt)
                            }
                        }
                        a == 0 -> addWidePrefix(axis, b, qt)
                        b == n - 1 -> addWideSuffix(axis, a, qt)
                        len == 1 -> addLayer(axis, a, qt)
                        else -> {
                            // 内部连续段用两个宽层动作相减：先转后缀 [a..n-1]，再反向转 [b+1..n-1]。
                            addWideSuffix(axis, a, qt)
                            addWideSuffix(axis, b + 1, (4 - qt) % 4)
                        }
                    }
                    k = e + 1
                }
            }
            i = j
        }
        return out
    }
}