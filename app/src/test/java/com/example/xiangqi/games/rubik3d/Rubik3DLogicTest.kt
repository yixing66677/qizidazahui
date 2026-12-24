package com.example.xiangqi.games.rubik3d

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class Rubik3DLogicTest {

    @Test
    fun catalogHasAllRequestedPuzzles() {
        assertEquals(31, RubikCatalog.entries.count { !it.irregular })
        assertEquals(38, RubikCatalog.entries.count { it.irregular })
        assertEquals(69, RubikCatalog.entries.size)
        assertEquals(false, RubikCatalog.SHOW_IRREGULAR)
        assertEquals(31, RubikCatalog.visibleEntries.size)
        assertTrue(RubikCatalog.visibleEntries.none { it.irregular })
        assertTrue(RubikCatalog.visibleEntries.any { it.key == "cube_2" })
        assertTrue(RubikCatalog.visibleEntries.any { it.key == "cube_32" })
        val keys = RubikCatalog.entries.map { it.key }.toSet()
        for (k in listOf(
            "mirror", "fisher", "axis", "windmill", "ghost", "cuboid_335", "cuboid_223",
            "pyraminx", "skewb", "megaminx", "square1", "dino", "pyramorphix", "kilominx",
            "cuboid_233", "cuboid_224", "cuboid_334", "cuboid_445", "cube_2", "cube_32",
            "square2", "skewb_diamond", "skewb_ultimate", "master_pyraminx",
            "mirror_2", "axis_2", "fisher_2", "floppy", "cuboid_123",
            "rex", "mastermorphix", "bump", "ivy", "gigaminx", "fto",
            "helicopter", "curvy_copter", "dogic", "impossiball", "alexander_star"
        )) {
            assertTrue(k, k in keys)
        }
    }

    @Test
    fun allOrdinaryCubesBuildAndUndoScramble() {
        val rnd = Random(12345)
        for (n in 2..32) {
            val p = RubikFactory.create("cube_$n")
            val stickerCount = p.pieces.sumOf { it.stickers.size }
            assertEquals("cube_$n sticker count", 6 * n * n, stickerCount)
            assertTrue("cube_$n initial solved", p.isSolved())
            val moves = p.randomMoves(rnd, 8)
            assertTrue(moves.isNotEmpty())
            for (m in moves) p.applyMove(m)
            assertFalse("cube_$n scrambled", p.isSolved())
            for (m in moves.asReversed()) p.applyMove(m.inverted())
            assertTrue("cube_$n restored", p.isSolved())
            p.reset()
            assertTrue(p.isSolved())
        }
    }

    @Test
    fun highOrderCubeFacesHaveFullBackingAtTopAndBottomEdges() {
        val axes = listOf(V3.X, -V3.X, V3.Y, -V3.Y, V3.Z, -V3.Z)
        for (n in listOf(7, 28, 32)) {
            val p = RubikFactory.create("cube_$n") as CubeLikePuzzle
            val half = n * 0.5f
            assertEquals(
                "cube_$n backing count",
                6 * n * n,
                p.pieces.sumOf { pc -> pc.body.count { it.color == CubeColors.DARK_BODY } }
            )
            for (nrm in axes) {
                val e1 = if (abs(nrm.y) > 0.5f) V3.X else V3.Y
                val e2 = nrm cross e1
                var count = 0
                var minU = Float.MAX_VALUE
                var maxU = -Float.MAX_VALUE
                var minV = Float.MAX_VALUE
                var maxV = -Float.MAX_VALUE
                var area = 0.0
                for (pc in p.pieces) for (bp in pc.body) {
                    if (bp.color != CubeColors.DARK_BODY || (bp.normal dot nrm) < 0.99f) continue
                    val plane = bp.verts[0] * nrm.x + bp.verts[1] * nrm.y + bp.verts[2] * nrm.z
                    if (abs(plane - half) > 1e-3f) continue
                    val vc = bp.verts.size / 3
                    assertTrue("cube_$n backing must be a full cell quad", vc == 4)
                    count++
                    for (i in 0 until vc) {
                        val x = bp.verts[i * 3]; val y = bp.verts[i * 3 + 1]; val z = bp.verts[i * 3 + 2]
                        val u = x * e1.x + y * e1.y + z * e1.z
                        val v = x * e2.x + y * e2.y + z * e2.z
                        if (u < minU) minU = u
                        if (u > maxU) maxU = u
                        if (v < minV) minV = v
                        if (v > maxV) maxV = v
                    }
                    var twice = 0.0
                    for (i in 0 until vc) {
                        val j = (i + 1) % vc
                        val xi = bp.verts[i * 3]; val yi = bp.verts[i * 3 + 1]; val zi = bp.verts[i * 3 + 2]
                        val xj = bp.verts[j * 3]; val yj = bp.verts[j * 3 + 1]; val zj = bp.verts[j * 3 + 2]
                        val ui = xi * e1.x + yi * e1.y + zi * e1.z
                        val vi = xi * e2.x + yi * e2.y + zi * e2.z
                        val uj = xj * e1.x + yj * e1.y + zj * e1.z
                        val vj = xj * e2.x + yj * e2.y + zj * e2.z
                        twice += ui * vj - uj * vi
                    }
                    area += abs(twice) * 0.5
                }
                assertEquals("cube_$n face $nrm backing cells", n * n, count)
                assertEquals("cube_$n face $nrm outer min", -half, minU, 1e-3f)
                assertEquals("cube_$n face $nrm outer max", half, maxU, 1e-3f)
                assertEquals("cube_$n face $nrm vertical min", -half, minV, 1e-3f)
                assertEquals("cube_$n face $nrm vertical max", half, maxV, 1e-3f)
                assertEquals("cube_$n face $nrm seamless area", (n * n).toDouble(), area, 0.05)
            }
        }
    }

    @Test
    fun allIrregularPuzzlesBuildAndUndoScramble() {
        val rnd = Random(9876)
        val keys = RubikCatalog.entries.filter { it.irregular }.map { it.key }
        for (key in keys) {
            val p = RubikFactory.create(key)
            assertTrue("$key has pieces", p.pieces.isNotEmpty())
            assertTrue("$key has stickers", p.pieces.any { it.stickers.isNotEmpty() })
            assertTrue("$key initial solved", p.isSolved())
            val moves = p.randomMoves(rnd, 6)
            assertTrue("$key moves", moves.isNotEmpty())
            for (m in moves) p.applyMove(m)
            assertFalse("$key scrambled", p.isSolved())
            for (m in moves.asReversed()) p.applyMove(m.inverted())
            assertTrue("$key restored", p.isSolved())
            p.reset()
            assertTrue(p.isSolved())
        }
    }

    @Test
    fun singleMoveRepeatedReturnsToSolved() {
        val rnd = Random(77)
        val keys = listOf("cube_2", "cube_3", "cube_32", "cuboid_335", "cuboid_223") +
            RubikCatalog.entries.filter { it.irregular }.map { it.key }
        for (key in keys) {
            val p = RubikFactory.create(key)
            val move = p.randomMoves(rnd, 1).first()
            val angle = abs(move.angleDeg)
            val times = when {
                abs(angle - 30f) < 0.1f -> 12
                abs(angle - 60f) < 0.1f -> 6
                abs(angle - 90f) < 0.1f -> 4
                abs(angle - 120f) < 0.1f -> 3
                abs(angle - 72f) < 0.1f -> 5
                abs(angle - 180f) < 0.1f -> 2
                else -> 4
            }
            for (i in 0 until times) p.applyMove(move)
            assertTrue("$key move repeated $times times (angle=$angle) should be solved", p.isSolved())
        }
    }

    @Test
    fun irregularMoveSelectionsAreSane() {
        val mega = RubikFactory.create("megaminx")
        val mm = mega.randomMoves(Random(1), 1).first()
        assertEquals(11, mega.selectedPieceIds(mm).size)
        assertEquals(26, mega.selectedStickerCount(mm))

        val skewb = RubikFactory.create("skewb")
        val sm = skewb.randomMoves(Random(1), 1).first()
        assertEquals(7, skewb.selectedPieceIds(sm).size)
        assertEquals(15, skewb.selectedStickerCount(sm))

        val sq1 = RubikFactory.create("square1") as Square1Puzzle
        assertEquals(16, sq1.pieces.size)
        assertEquals(8, sq1.pieces.count { it.stickers.size == 3 })
        assertEquals(8, sq1.pieces.count { it.stickers.size == 2 })
        assertEquals(40, sq1.pieces.sumOf { it.stickers.size })
        // 顶层/底层转动应选中该层 8 块；对齐时切片翻转选中半边 8 块
        val sqm = sq1.randomMoves(Random(1), 3)
        for (m in sqm) assertEquals(8, sq1.selectedPieceIds(m).size)
        val slash = MoveSpec(Square1Puzzle.SLICE_AXIS, 180f, SelectMode.DOT_ABOVE, 0f)
        assertEquals(8, sq1.selectedPieceIds(slash).size)
        assertTrue(sq1.canSlice())
        val slashBelow = MoveSpec(Square1Puzzle.SLICE_AXIS, 180f, SelectMode.DOT_BELOW, 0f)
        assertEquals(8, sq1.selectedPieceIds(slashBelow).size)

        val pyra = RubikFactory.create("pyraminx")
        val pym = pyra.randomMoves(Random(1), 1).first()
        val pc = pyra.selectedStickerCount(pym)
        assertTrue("pyraminx cap should not be empty", pc > 0)
        assertTrue("pyraminx cap should not cover all stickers", pc < 36)
    }

    @Test
    fun newIrregularPuzzlesHaveCorrectStructuresAndMoves() {
        val dino = RubikFactory.create("dino")
        assertEquals(12, dino.pieces.size)
        assertEquals(24, dino.pieces.sumOf { it.stickers.size })
        val dm = dino.randomMoves(Random(1), 1).first()
        assertEquals(3, dino.selectedPieceIds(dm).size)
        assertEquals(6, dino.selectedStickerCount(dm))

        val morph = RubikFactory.create("pyramorphix")
        assertEquals(8, morph.pieces.size)
        assertEquals(16, morph.pieces.sumOf { it.stickers.size })
        val pm = morph.randomMoves(Random(1), 1).first()
        assertEquals("Pyramorphix is edge-turning: a half turn moves 2 corners + 2 face centers",
            4, morph.selectedPieceIds(pm).size)
        assertEquals(8, morph.selectedStickerCount(pm))
        assertEquals(180f, abs(pm.angleDeg), 0.01f)

        val kilo = RubikFactory.create("kilominx")
        assertEquals(20, kilo.pieces.size)
        assertEquals(60, kilo.pieces.sumOf { it.stickers.size })
        val km = kilo.randomMoves(Random(1), 1).first()
        assertEquals(5, kilo.selectedPieceIds(km).size)
        assertEquals(15, kilo.selectedStickerCount(km))

        val expectedStickers = mapOf(
            "cuboid_233" to 42,
            "cuboid_224" to 40,
            "cuboid_334" to 66,
            "cuboid_445" to 112
        )
        for ((key, count) in expectedStickers) {
            val p = RubikFactory.create(key)
            assertEquals("$key stickers", count, p.pieces.sumOf { it.stickers.size })
            assertTrue("$key initial solved", p.isSolved())
        }
    }

    @Test
    fun scrambleDepthScalesWithOrderAndCoversInnerLayers() {
        assertEquals(30, RubikFactory.create("cube_2").suggestedScrambleCount())
        assertEquals(30, RubikFactory.create("cube_3").suggestedScrambleCount())
        assertEquals(48, RubikFactory.create("cube_4").suggestedScrambleCount())
        assertEquals(192, RubikFactory.create("cube_10").suggestedScrambleCount())
        assertEquals(720, RubikFactory.create("cube_32").suggestedScrambleCount())
        assertTrue(RubikFactory.create("megaminx").suggestedScrambleCount() >= 96)
        assertTrue(RubikFactory.create("square1").suggestedScrambleCount() >= 48)

        val rnd = Random(2026)
        val p = RubikFactory.create("cube_32")
        val moves = p.randomMoves(rnd, p.suggestedScrambleCount())
        assertEquals(720, moves.size)
        // 32 阶 3 个轴 × 32 层 = 96 个层选区，全部都必须被转到位，不能只转外层。
        val cells = moves.map { m ->
            val ai = when { abs(m.axis.x) > 0.5f -> 0; abs(m.axis.y) > 0.5f -> 1; else -> 2 }
            val li = (m.value + 15.5f).toInt()
            ai * 32 + li
        }.toSet()
        assertEquals(96, cells.size)
        for (i in 1 until moves.size) {
            assertFalse("相邻两步不应是同一层", moves[i - 1].sameSelection(moves[i]))
        }
        for (m in moves) p.applyMove(m)
        assertFalse(p.isSolved())
        for (m in moves.asReversed()) p.applyMove(m.inverted())
        assertTrue(p.isSolved())
    }

    @Test
    fun pickAndTouchMoveOnThreeCube() {
        val p = RubikFactory.create("cube_3") as CubeLikePuzzle
        // 从正前方 +Z 射向原点，应命中前表面中心贴纸
        val hit = p.pick(V3(0f, 0f, 10f), V3(0f, 0f, -1f))
        assertNotNull(hit)
        assertTrue(abs(hit!!.logicalNormal.z) > 0.9f)
        // 拖拽向右（屏幕 +X），应选中并转动水平切片（绕 Y 轴）
        val move = p.touchMove(hit, V3(80f, 0f, 0f)) { point, delta ->
            // 简化投影：世界 X 对应屏幕 X，世界 Y 对应屏幕 -Y
            V3(delta.x * 100f, -delta.y * 100f, 0f)
        }
        assertNotNull(move)
        assertTrue(abs(move!!.axis.y) > 0.9f)
        assertTrue(p.matches(hit.piece, move))
    }

    @Test
    fun rayThroughStickerGapDoesNotPickBackFace() {
        val p = RubikFactory.create("cube_3")
        // 正前方 x=0.5 正好落在两块贴纸的缝隙里：不能穿过去选中背面的贴纸。
        val hit = p.pick(V3(0.5f, 0f, 10f), V3(0f, 0f, -1f))
        assertTrue(hit == null)
        // 正常点中正面贴纸仍然能选中，且不会误选到背面。
        val front = p.pick(V3(0f, 0f, 10f), V3(0f, 0f, -1f))
        assertNotNull(front)
        assertTrue(front!!.sticker.normal.z > 0.9f)
    }

    @Test
    fun realSolverSolves3x3RandomScrambles() {
        val rnd = Random(20261223)
        for (trial in 0 until 12) {
            val p = RubikFactory.create("cube_3") as CubeLikePuzzle
            // randomMoves 会覆盖三个轴的全部层（含中间层），能检验中心块换位后的状态求解。
            val scramble = p.randomMoves(rnd, 18)
            for (m in scramble) p.applyMove(m)
            assertFalse("trial $trial should be scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("trial $trial solution", solution)
            assertTrue("trial $trial non-empty", solution!!.isNotEmpty())
            for (m in solution) p.applyMove(m)
            assertTrue("trial $trial solved by real solver (steps=${solution.size})", p.isSolved())
            println("RubikSolver cube_3 trial=$trial scramble=${scramble.size} solution=${solution.size} time=${ms}ms")
        }
    }

    @Test
    fun shortSolverKeeps3x3WithinThirtyMovesOnManyScrambles() {
        val rnd = Random(20261224)
        var maxSteps = 0
        var totalSteps = 0
        for (trial in 0 until 30) {
            val p = RubikFactory.create("cube_3") as CubeLikePuzzle
            val scramble = p.randomMoves(rnd, 30)
            for (m in scramble) p.applyMove(m)
            assertFalse("trial $trial scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("trial $trial solution", solution)
            val steps = solution!!.size
            assertTrue("trial $trial must be <= 30 steps, got $steps", steps <= 30)
            maxSteps = maxOf(maxSteps, steps)
            totalSteps += steps
            for (m in solution) p.applyMove(m)
            assertTrue("trial $trial solved after $steps steps", p.isSolved())
            println("Kociemba3x3 trial=$trial scramble=${scramble.size} steps=$steps solve=${ms}ms")
        }
        println("Kociemba3x3 30 trials: max=$maxSteps avg=${totalSteps / 30.0}")
    }

    @Test
    fun shortSolverSolves2x2WithShortSolutions() {
        val rnd = Random(20261225)
        var maxSteps = 0
        var totalSteps = 0
        for (trial in 0 until 20) {
            val p = RubikFactory.create("cube_2") as CubeLikePuzzle
            val scramble = p.randomMoves(rnd, 20)
            for (m in scramble) p.applyMove(m)
            assertFalse("2x2 trial $trial scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("2x2 trial $trial solution", solution)
            val steps = solution!!.size
            assertTrue("2x2 trial $trial short non-empty solution, steps=$steps", steps in 1..12)
            maxSteps = maxOf(maxSteps, steps)
            totalSteps += steps
            for (m in solution) p.applyMove(m)
            assertTrue("2x2 trial $trial solved, steps=$steps", p.isSolved())
            println("Short2x2 trial=$trial steps=$steps solve=${ms}ms")
        }
        println("Short2x2 20 trials: max=$maxSteps avg=${totalSteps / 20.0}")
    }

    @Test
    fun realSolverSolves2x2AndColoredShapeMods() {
        val rnd = Random(31415)
        for (key in listOf("cube_2", "fisher", "axis", "windmill")) {
            for (trial in 0 until 3) {
                val p = RubikFactory.create(key) as CubeLikePuzzle
                val scramble = p.randomMoves(rnd, 12)
                for (m in scramble) p.applyMove(m)
                assertFalse("$key scrambled", p.isSolved())
                val solution = RubikSolver.solve(p)
                assertNotNull("$key solution", solution)
                for (m in solution!!) p.applyMove(m)
                assertTrue("$key trial $trial solved", p.isSolved())
            }
        }
    }

    @Test
    fun square1ScrambleIsLegalAndReversible() {
        val rnd = Random(20261223)
        for (trial in 0 until 4) {
            val sq = RubikFactory.create("square1") as Square1Puzzle
            assertTrue("initial solved", sq.isSolved())
            assertTrue("initial slice aligned", sq.canSlice())
            val moves = sq.randomMoves(rnd, 50)
            assertEquals(50, moves.size)
            assertTrue(moves.any { abs(abs(it.angleDeg) - 180f) < 0.1f })
            assertTrue(moves.any { abs(abs(it.angleDeg) - 180f) > 1f })
            for (m in moves) {
                if (abs(abs(m.angleDeg) - 180f) < 0.1f) {
                    assertTrue("trial $trial slash must only happen when aligned", sq.canSlice())
                }
                sq.applyMove(m)
            }
            assertFalse("trial $trial should not be solved after scramble", sq.isSolved())
            for (m in moves.asReversed()) {
                if (abs(abs(m.angleDeg) - 180f) < 0.1f) {
                    assertTrue("trial $trial reverse slash must be aligned", sq.canSlice())
                }
                sq.applyMove(m.inverted())
            }
            assertTrue("trial $trial should restore by inverse moves", sq.isSolved())
        }

        // 转 30° 后切口被块跨过，此时切片应被锁住；再转 60°（共 90°）后重新出现对齐缝隙。
        val sq = RubikFactory.create("square1") as Square1Puzzle
        sq.applyMove(MoveSpec(V3.Y, 30f, SelectMode.DOT_ABOVE, 0f))
        assertFalse("30° offset should block the slice", sq.canSlice())
        sq.applyMove(MoveSpec(V3.Y, 60f, SelectMode.DOT_ABOVE, 0f))
        assertTrue("90° offset realigns a seam with the cut line", sq.canSlice())
    }

    @Test
    fun batch1IrregularPuzzlesHaveCorrectStructuresAndMoves() {
        val sq2 = RubikFactory.create("square2") as Square2Puzzle
        assertEquals(24, sq2.pieces.size)
        assertEquals(48, sq2.pieces.sumOf { it.stickers.size })
        assertEquals(24, sq2.pieces.count { it.stickers.size == 2 })
        val sq2Layer = sq2.randomMoves(Random(1), 4).firstOrNull { abs(it.angleDeg) < 170f }!!
        assertEquals(12, sq2.selectedPieceIds(sq2Layer).size)
        val sq2Slash = MoveSpec(Square1Puzzle.SLICE_AXIS, 180f, SelectMode.DOT_ABOVE, 0f)
        assertEquals(12, sq2.selectedPieceIds(sq2Slash).size)

        val diamond = RubikFactory.create("skewb_diamond")
        assertEquals(14, diamond.pieces.size)
        assertEquals(32, diamond.pieces.sumOf { it.stickers.size })
        assertEquals(6, diamond.pieces.count { it.stickers.size == 4 })
        assertEquals(8, diamond.pieces.count { it.stickers.size == 1 })
        val dm = diamond.randomMoves(Random(1), 1).first()
        assertEquals(7, diamond.selectedPieceIds(dm).size)
        assertEquals(16, diamond.selectedStickerCount(dm))

        val ultimate = RubikFactory.create("skewb_ultimate")
        assertEquals(14, ultimate.pieces.size)
        assertEquals(48, ultimate.pieces.sumOf { it.stickers.size })
        assertEquals(8, ultimate.pieces.count { it.stickers.size == 3 })
        assertEquals(6, ultimate.pieces.count { it.stickers.size == 4 })
        val um = ultimate.randomMoves(Random(1), 1).first()
        assertEquals(7, ultimate.selectedPieceIds(um).size)
        assertEquals(24, ultimate.selectedStickerCount(um))

        val master = RubikFactory.create("master_pyraminx")
        assertEquals(30, master.pieces.size)
        assertEquals(64, master.pieces.sumOf { it.stickers.size })
        assertEquals(4, master.pieces.count { it.stickers.size == 1 })
        assertEquals(18, master.pieces.count { it.stickers.size == 2 })
        val masterMoves = master.randomMoves(Random(7), 80)
        val pieceCounts = masterMoves.map { master.selectedPieceIds(it).size }.toSet()
        assertTrue("master pyraminx moves should cover 1/2/3 layers, got $pieceCounts", pieceCounts.containsAll(setOf(1, 5, 14)))
        val stickerCounts = masterMoves.map { master.selectedStickerCount(it) }.toSet()
        assertTrue("master pyraminx sticker counts $stickerCounts", stickerCounts.containsAll(setOf(3, 12, 27)))

        val floppy = RubikFactory.create("floppy")
        assertEquals(9, floppy.pieces.size)
        assertEquals(30, floppy.pieces.sumOf { it.stickers.size })
        val fm = floppy.randomMoves(Random(1), 1).first()
        assertEquals(3, floppy.selectedPieceIds(fm).size)
        assertEquals(11, floppy.selectedStickerCount(fm))

        val c123 = RubikFactory.create("cuboid_123")
        assertEquals(6, c123.pieces.size)
        assertEquals(22, c123.pieces.sumOf { it.stickers.size })
        val cMoves = c123.randomMoves(Random(3), 8)
        val cSelected = cMoves.map { c123.selectedPieceIds(it).size }.toSet()
        assertTrue("1x2x3 moves should select 2 or 3 pieces, got $cSelected", cSelected.contains(2) && cSelected.contains(3))

        for (key in listOf("mirror_2", "axis_2", "fisher_2")) {
            val p = RubikFactory.create(key)
            assertEquals("$key pieces", 8, p.pieces.size)
            assertEquals("$key stickers", 24, p.pieces.sumOf { it.stickers.size })
            assertTrue("$key initial solved", p.isSolved())
        }
        val m2 = RubikFactory.create("mirror_2")
        assertTrue("2x2 mirror uses gold stickers", m2.pieces.flatMap { it.stickers }.all { it.color == CubeColors.GOLD })
    }

    @Test
    fun batch2IrregularPuzzlesHaveCorrectStructuresAndMoves() {
        val rex = RubikFactory.create("rex")
        assertEquals(42, rex.pieces.size)
        assertEquals(54, rex.pieces.sumOf { it.stickers.size })
        assertEquals(30, rex.pieces.count { it.stickers.size == 1 })
        assertEquals(12, rex.pieces.count { it.stickers.size == 2 })
        val rm = rex.randomMoves(Random(1), 1).first()
        assertEquals(15, rex.selectedPieceIds(rm).size)
        assertEquals(18, rex.selectedStickerCount(rm))

        val morphix = RubikFactory.create("mastermorphix")
        assertEquals(22, morphix.pieces.size)
        assertEquals(36, morphix.pieces.sumOf { it.stickers.size })
        assertEquals(4, morphix.pieces.count { it.stickers.size == 3 })
        assertEquals(6, morphix.pieces.count { it.stickers.size == 2 })
        assertEquals(12, morphix.pieces.count { it.stickers.size == 1 })
        val mm = morphix.randomMoves(Random(1), 1).first()
        assertEquals("Mastermorphix is edge-turning: a half turn moves 9 visible pieces",
            9, morphix.selectedPieceIds(mm).size)
        assertEquals(14, morphix.selectedStickerCount(mm))
        assertEquals(180f, abs(mm.angleDeg), 0.01f)

        val bump = RubikFactory.create("bump")
        assertEquals(26, bump.pieces.size)
        assertEquals(54, bump.pieces.sumOf { it.stickers.size })
        assertTrue("bump initial solved", bump.isSolved())

        val ivy = RubikFactory.create("ivy")
        assertEquals(10, ivy.pieces.size)
        assertEquals(18, ivy.pieces.sumOf { it.stickers.size })
        assertEquals(4, ivy.pieces.count { it.stickers.size == 3 })
        assertEquals(6, ivy.pieces.count { it.stickers.size == 1 })
        val im = ivy.randomMoves(Random(1), 1).first()
        assertEquals(4, ivy.selectedPieceIds(im).size)
        assertEquals(6, ivy.selectedStickerCount(im))

        val giga = RubikFactory.create("gigaminx")
        assertEquals(242, giga.pieces.size)
        assertEquals(372, giga.pieces.sumOf { it.stickers.size })
        assertEquals(20, giga.pieces.count { it.stickers.size == 3 })
        assertEquals(90, giga.pieces.count { it.stickers.size == 2 })
        assertEquals(132, giga.pieces.count { it.stickers.size == 1 })
        val gm = giga.randomMoves(Random(1), 1).first()
        assertEquals(31, giga.selectedPieceIds(gm).size)
        assertEquals(56, giga.selectedStickerCount(gm))

        val fto = RubikFactory.create("fto")
        assertEquals(42, fto.pieces.size)
        assertEquals(72, fto.pieces.sumOf { it.stickers.size })
        assertEquals(6, fto.pieces.count { it.stickers.size == 4 })
        assertEquals(12, fto.pieces.count { it.stickers.size == 2 })
        assertEquals(24, fto.pieces.count { it.stickers.size == 1 })
        val fm = fto.randomMoves(Random(1), 1).first()
        assertEquals(9, fto.selectedPieceIds(fm).size)
        assertEquals(21, fto.selectedStickerCount(fm))
    }

    @Test
    fun batch3IrregularPuzzlesHaveCorrectStructuresAndMoves() {
        val heli = RubikFactory.create("helicopter")
        assertEquals(32, heli.pieces.size)
        assertEquals(48, heli.pieces.sumOf { it.stickers.size })
        assertEquals(8, heli.pieces.count { it.stickers.size == 3 })
        assertEquals(24, heli.pieces.count { it.stickers.size == 1 })
        val hm = heli.randomMoves(Random(1), 1).first()
        assertEquals(6, heli.selectedPieceIds(hm).size)
        assertEquals(10, heli.selectedStickerCount(hm))

        val curvy = RubikFactory.create("curvy_copter")
        assertEquals(44, curvy.pieces.size)
        assertEquals(72, curvy.pieces.sumOf { it.stickers.size })
        assertEquals(8, curvy.pieces.count { it.stickers.size == 3 })
        assertEquals(12, curvy.pieces.count { it.stickers.size == 2 })
        assertEquals(24, curvy.pieces.count { it.stickers.size == 1 })
        val cm = curvy.randomMoves(Random(1), 1).first()
        assertEquals(11, curvy.selectedPieceIds(cm).size)
        assertEquals(20, curvy.selectedStickerCount(cm))

        val dogic = RubikFactory.create("dogic")
        assertEquals(80, dogic.pieces.size)
        assertEquals(80, dogic.pieces.sumOf { it.stickers.size })
        val dogicMoves = dogic.randomMoves(Random(7), 80)
        val dogicSel = dogicMoves.map { dogic.selectedPieceIds(it).size }.toSet()
        assertTrue("dogic should have shallow 5 and deep 20 moves, got $dogicSel", 5 in dogicSel && 20 in dogicSel)

        val imp = RubikFactory.create("impossiball")
        assertEquals(20, imp.pieces.size)
        assertEquals(60, imp.pieces.sumOf { it.stickers.size })
        assertTrue(imp.pieces.all { it.stickers.size == 3 })
        val im = imp.randomMoves(Random(1), 1).first()
        assertEquals(5, imp.selectedPieceIds(im).size)
        assertEquals(15, imp.selectedStickerCount(im))

        val star = RubikFactory.create("alexander_star")
        assertEquals(30, star.pieces.size)
        assertEquals(60, star.pieces.sumOf { it.stickers.size })
        assertTrue(star.pieces.all { it.stickers.size == 2 })
        val sm = star.randomMoves(Random(1), 1).first()
        assertEquals(5, star.selectedPieceIds(sm).size)
        assertEquals(10, star.selectedStickerCount(sm))
        // 绕每个星形顶点都应恰好选中它的 5 条星臂
        for (i in 0 until 12) {
            val mv = star.randomMoves(Random(100L + i), 1).first()
            assertEquals(5, star.selectedPieceIds(mv).size)
        }
    }

    @Test
    fun batch3MovesPreserveStickerGeometryClosure() {
        for (key in listOf("helicopter", "curvy_copter", "dogic", "impossiball", "alexander_star")) {
            for (seed in 1..6) {
                val p = RubikFactory.create(key)
                val before = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }.toMutableList()
                val move = p.randomMoves(Random(seed * 131L + key.hashCode()), 1).first()
                p.applyMove(move)
                val after = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }
                assertEquals("$key sticker count", before.size, after.size)
                for (c in after) {
                    var bestIdx = -1
                    var bestD = Float.MAX_VALUE
                    for (i in before.indices) {
                        val d = before[i] - c
                        val dist = d dot d
                        if (dist < bestD) { bestD = dist; bestIdx = i }
                    }
                    assertTrue("$key move ${move.axis} ${move.angleDeg} c=$c must map stickers onto existing surface positions (minDist=$bestD)", bestD < 0.0012f)
                    before.removeAt(bestIdx)
                }
            }
        }
    }

    @Test
    fun batch2MovesPreserveStickerGeometryClosure() {
        for (key in listOf("rex", "mastermorphix", "ivy", "gigaminx", "fto")) {
            for (seed in 1..4) {
                val p = RubikFactory.create(key)
                val before = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }.toMutableList()
                val move = p.randomMoves(Random(seed * 97L + key.hashCode()), 1).first()
                p.applyMove(move)
                val after = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }
                assertEquals("$key sticker count", before.size, after.size)
                for (c in after) {
                    var bestIdx = -1
                    var bestD = Float.MAX_VALUE
                    for (i in before.indices) {
                        val d = before[i] - c
                        val dist = d dot d
                        if (dist < bestD) { bestD = dist; bestIdx = i }
                    }
                    assertTrue("$key move ${move.axis} ${move.angleDeg} c=$c must map stickers onto existing surface positions (minDist=$bestD)", bestD < 0.0004f)
                    before.removeAt(bestIdx)
                }
            }
        }
    }

    @Test
    fun shapeModGeometryNeverOverlapsAfterScramble() {
        val keys = listOf("mirror", "mirror_2", "axis", "axis_2", "ghost", "bump", "fisher", "fisher_2")
        for (key in keys) {
            for (seed in 1..3) {
                val p = RubikFactory.create(key)
                val moves = p.randomMoves(Random(seed * 991L + key.hashCode()), 48)
                for (m in moves) p.applyMove(m)
                for (pc in p.pieces) {
                    for (bp in pc.body) {
                        var k = 0
                        while (k + 2 < bp.verts.size) {
                            val dx = abs(bp.verts[k] - pc.center.x)
                            val dy = abs(bp.verts[k + 1] - pc.center.y)
                            val dz = abs(bp.verts[k + 2] - pc.center.z)
                            assertTrue("$key piece body escaped its logical cell dx=$dx dy=$dy dz=$dz",
                                dx <= 0.505f && dy <= 0.505f && dz <= 0.505f)
                            k += 3
                        }
                    }
                }
                // 每两块自身包围盒的内部都不能相交（边界贴合允许）。
                val boxes = p.pieces.map { pc ->
                    var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE
                    var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
                    var minZ = Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
                    for (bp in pc.body) {
                        var k = 0
                        while (k + 2 < bp.verts.size) {
                            val x = bp.verts[k]; val y = bp.verts[k + 1]; val z = bp.verts[k + 2]
                            if (x < minX) minX = x; if (x > maxX) maxX = x
                            if (y < minY) minY = y; if (y > maxY) maxY = y
                            if (z < minZ) minZ = z; if (z > maxZ) maxZ = z
                            k += 3
                        }
                    }
                    floatArrayOf(minX, maxX, minY, maxY, minZ, maxZ)
                }
                for (i in boxes.indices) for (j in i + 1 until boxes.size) {
                    val a = boxes[i]; val b = boxes[j]
                    val ox = minOf(a[1], b[1]) - maxOf(a[0], b[0])
                    val oy = minOf(a[3], b[3]) - maxOf(a[2], b[2])
                    val oz = minOf(a[5], b[5]) - maxOf(a[4], b[4])
                    assertFalse("$key seed=$seed pieces $i and $j overlap: $ox,$oy,$oz",
                        ox > 0.002f && oy > 0.002f && oz > 0.002f)
                }
            }
        }
    }

    @Test
    fun shapeModsLockMiddleSlices() {
        for (key in listOf("mirror", "axis", "ghost", "bump", "fisher")) {
            val p = RubikFactory.create(key) as CubeLikePuzzle
            assertTrue("$key must lock middle slice", p.locksMiddleSlice)
            val moves = p.randomMoves(Random(2026), 48)
            assertEquals("$key scramble count", 48, moves.size)
            for (m in moves) assertTrue("$key inner layer leaked: ${m.value}", abs(m.value) > 0.05f)
            // 正面中心贴纸位于中间层，拖它不能把整条中间层连同其他面心一起搬走。
            val hit = p.pick(V3(0f, 0f, 10f), V3(0f, 0f, -1f))
            assertNotNull(hit)
            val move = p.touchMove(hit!!, V3(80f, 0f, 0f)) { point, delta ->
                V3(delta.x * 100f, -delta.y * 100f, 0f)
            }
            assertTrue("$key center sticker must not trigger middle slice", move == null)
        }
        val normal = RubikFactory.create("cube_3") as CubeLikePuzzle
        assertFalse(normal.locksMiddleSlice)
    }

    @Test
    fun irregularSequencesNeverSelectBrokenSubsets() {
        val keys = listOf(
            "megaminx", "kilominx", "gigaminx", "master_pyraminx", "mastermorphix",
            "rex", "fto", "helicopter", "curvy_copter", "dogic", "impossiball",
            "alexander_star", "skewb_diamond", "skewb_ultimate", "pyraminx", "skewb",
            "dino", "pyramorphix", "ivy"
        )
        for (key in keys) {
            for (seed in 1..3) {
                val p = RubikFactory.create(key)
                val slots = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }
                val moves = p.randomMoves(Random(seed * 733L + key.hashCode()), 14)
                for (m in moves) {
                    p.applyMove(m)
                    val after = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }
                    assertEquals("$key sticker count", slots.size, after.size)
                    for (c in after) {
                        var bestD = Float.MAX_VALUE
                        for (s in slots) {
                            val d = s - c
                            val dist = d dot d
                            if (dist < bestD) bestD = dist
                        }
                        assertTrue("$key seed=$seed broken move ${m.axis} ${m.angleDeg} c=$c minDist=$bestD",
                            bestD < 0.004f)
                    }
                }
            }
        }
    }

    @Test
    fun realSolverSolvesBatch2MacroPuzzles() {
        val keys = listOf("kilominx", "impossiball", "alexander_star", "megaminx", "fto", "rex", "mastermorphix")
        for ((ki, key) in keys.withIndex()) {
            for (trial in 0 until 2) {
                val p = RubikFactory.create(key)
                val scramble = p.randomMoves(Random(24680L + ki * 101L + trial * 37L), 10 + trial * 4)
                for (m in scramble) p.applyMove(m)
                assertFalse("$key trial=$trial should be scrambled", p.isSolved())
                val t0 = System.currentTimeMillis()
                val solution = RubikSolver.solve(p)
                val ms = System.currentTimeMillis() - t0
                assertNotNull("$key trial=$trial needs a real solution", solution)
                assertTrue("$key trial=$trial non-empty", solution!!.isNotEmpty())
                for (m in solution) p.applyMove(m)
                assertTrue("$key trial=$trial solved after ${solution.size} steps (${ms}ms)", p.isSolved())
                println("Batch2Solver key=$key trial=$trial scramble=${scramble.size} steps=${solution.size} solve=${ms}ms")
            }
        }
    }

    @Test
    fun realSolverSolvesBatch1IrregularPuzzles() {
        val keys = listOf(
            "mirror", "ghost", "mirror_2", "axis_2", "fisher_2",
            "floppy", "cuboid_123", "pyramorphix", "ivy", "dino",
            "skewb", "skewb_diamond", "skewb_ultimate", "pyraminx"
        )
        for ((ti, key) in keys.withIndex()) {
            for (trial in 0 until 3) {
                val p = RubikFactory.create(key)
                var scramble = p.randomMoves(Random(13579L + ti * 101L + trial * 31L), 8 + trial * 3)
                for (m in scramble) p.applyMove(m)
                var retry = 0
                while (p.isSolved() && retry < 12) {
                    scramble = p.randomMoves(Random(7777L + ti * 13L + trial * 7L + retry * 97L), 9)
                    for (m in scramble) p.applyMove(m)
                    retry++
                }
                assertFalse("$key trial=$trial should be scrambled", p.isSolved())
                val t0 = System.currentTimeMillis()
                val solution = RubikSolver.solve(p)
                val ms = System.currentTimeMillis() - t0
                assertNotNull("$key trial=$trial should have a real solution", solution)
                assertTrue("$key trial=$trial solution non-empty", solution!!.isNotEmpty())
                for (m in solution) p.applyMove(m)
                assertTrue("$key trial=$trial must be solved after ${solution.size} steps (${ms}ms)", p.isSolved())
                println("Batch1RealSolver key=$key trial=$trial scramble=${scramble.size} steps=${solution.size} solve=${ms}ms")
            }
        }
    }

    @Test
    fun pyramorphixMovesPreserveStickerGeometryClosure() {
        for (seed in 1..4) {
            val p = RubikFactory.create("pyramorphix")
            val before = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }.toMutableList()
            val move = p.randomMoves(Random(seed * 73L), 1).first()
            p.applyMove(move)
            val after = p.pieces.flatMap { pc -> pc.stickers.map { it.centroid() } }
            for (c in after) {
                var bestIdx = -1
                var bestD = Float.MAX_VALUE
                for (i in before.indices) {
                    val d = before[i] - c
                    val dist = d dot d
                    if (dist < bestD) { bestD = dist; bestIdx = i }
                }
                assertTrue("pyramorphix move must map stickers onto existing slots (minDist=$bestD)", bestD < 0.0012f)
                before.removeAt(bestIdx)
            }
        }
    }

    @Test
    fun morphixPuzzlesUseEdgeHalfTurnsNotVertexTurns() {
        for (key in listOf("pyramorphix", "mastermorphix")) {
            val p = RubikFactory.create(key)
            val moves = p.randomMoves(Random(4242L), 120)
            assertEquals("$key must not contain 120 degree vertex turns",
                0, moves.count { abs(abs(it.angleDeg) - 120f) < 1f })
            assertTrue("$key uses only 180 degree half turns", moves.all { abs(abs(it.angleDeg) - 180f) < 0.01f })
            for (m in moves) {
                val ax = m.axis
                val cardinal = maxOf(abs(ax.x), abs(ax.y), abs(ax.z))
                assertEquals("$key axis must pass through opposite tetra edge midpoints", 1f, cardinal, 0.001f)
                val selected = p.pieces.filter { p.matches(it, m) }
                if (key == "pyramorphix") {
                    assertEquals("Pyramorphix half turn = 2 corner tips + 2 face centers",
                        2, selected.count { it.stickers.size == 3 })
                    assertEquals(2, selected.count { it.stickers.size == 1 })
                    assertEquals(8, selected.sumOf { it.stickers.size })
                } else {
                    assertEquals("Mastermorphix half turn = 2 big corners + 1 edge center + 6 single face pieces",
                        2, selected.count { it.stickers.size == 3 })
                    assertEquals(1, selected.count { it.stickers.size == 2 })
                    assertEquals(6, selected.count { it.stickers.size == 1 })
                    assertEquals(14, selected.sumOf { it.stickers.size })
                }
            }
            val dirs = moves.map { Triple(it.axis.x.toInt(), it.axis.y.toInt(), it.axis.z.toInt()) }.toSet()
            assertEquals("$key covers all six ±X/±Y/±Z edge axes", 6, dirs.size)

            // 触摸一个 3 贴纸尖角块上的贴纸：返回的必须是 ±X/±Y/±Z 的 180° 翻转，
            // 绝不能像之前那样绕 (1,1,1) 顶点轴转 120° 把周围贴纸一起拧走。
            val tip = p.pieces.first { it.stickers.size == 3 }
            val st = tip.stickers.first()
            val hit = PickHit(tip, st, st.centroid(), st.logicalNormal)
            val move = p.touchMove(hit, V3(20f, -10f, 0f)) { _, d -> d }
            assertNotNull("$key touch should produce a legal edge half turn", move)
            assertEquals(180f, abs(move!!.angleDeg), 0.01f)
            assertEquals(1f, maxOf(abs(move.axis.x), abs(move.axis.y), abs(move.axis.z)), 0.001f)
        }
    }

    @Test
    fun shortSolverHandlesEveryOrderFrom2x2To32x32() {
        val rnd = Random(20321232)
        for (n in 2..32) {
            val p = RubikFactory.create("cube_$n") as CubeLikePuzzle
            val scramble = p.randomMoves(rnd, maxOf(16, 4 * n))
            for (m in scramble) p.applyMove(m)
            assertFalse("cube_$n scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("cube_$n solution", solution)
            assertTrue("cube_$n non-empty solution", solution!!.isNotEmpty())
            if (n == 3) assertTrue("cube_3 <=30, got ${solution.size}", solution.size <= 30)
            if (n == 2) assertTrue("cube_2 <=16, got ${solution.size}", solution.size <= 16)
            for (m in solution) p.applyMove(m)
            assertTrue("cube_$n solved by solver, steps=${solution.size}", p.isSolved())
            println("ShortRange cube_$n scramble=${scramble.size} steps=${solution.size} solve=${ms}ms")
        }
    }

    @Test
    fun realSolverSolvesBigCubesByReduction() {
        val rnd = Random(777)
        for (n in listOf(4, 5, 6, 8)) {
            for (trial in 0 until 10) {
                val p = RubikFactory.create("cube_$n") as CubeLikePuzzle
                val scramble = p.randomMoves(rnd, maxOf(24, 6 * n))
                for (m in scramble) p.applyMove(m)
                assertFalse("cube_$n trial $trial scrambled", p.isSolved())
                val t0 = System.currentTimeMillis()
                val solution = RubikSolver.solve(p)
                val ms = System.currentTimeMillis() - t0
                assertNotNull("cube_$n trial $trial solution", solution)
                assertTrue("cube_$n solution non-empty, steps=${solution!!.size}", solution.isNotEmpty())
                for (m in solution) p.applyMove(m)
                assertTrue("cube_$n trial $trial solved, steps=${solution.size}, ${ms}ms", p.isSolved())
                println("BigCubeSolver cube_$n trial=$trial scramble=${scramble.size} solution=${solution.size} time=${ms}ms")
            }
        }
    }

    @Test
    fun realSolverSolvesLargeCubes() {
        val rnd = Random(888)
        for (n in listOf(10, 16, 32)) {
            val p = RubikFactory.create("cube_$n") as CubeLikePuzzle
            val scramble = p.randomMoves(rnd, maxOf(40, 6 * n))
            for (m in scramble) p.applyMove(m)
            assertFalse("cube_$n scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("cube_$n solution", solution)
            assertTrue("cube_$n solution non-empty", solution!!.isNotEmpty())
            val tApply0 = System.currentTimeMillis()
            for (m in solution) p.applyMove(m)
            val applyMs = System.currentTimeMillis() - tApply0
            assertTrue("cube_$n solved, steps=${solution.size}", p.isSolved())
            println("BigCubeSolver cube_$n scramble=${scramble.size} solution=${solution.size} solve=${ms}ms apply=${applyMs}ms")
        }
    }

    @Test
    fun realSolverSolvesCuboidsWithNinetyAndHalfTurns() {
        val rnd = Random(2718)
        val keys = listOf("cuboid_335", "cuboid_223", "cuboid_233", "cuboid_224", "cuboid_334")
        for (key in keys) {
            val p = RubikFactory.create(key) as CubeLikePuzzle
            val scramble = p.randomMoves(rnd, 16)
            // 截面为正方形的轴必须能 90°，长方形截面的轴必须能 180°。
            assertTrue("$key has 90-degree moves", scramble.any { abs(it.angleDeg) == 90f })
            assertTrue("$key has 180-degree moves", scramble.any { abs(it.angleDeg) == 180f })
            for (m in scramble) p.applyMove(m)
            assertFalse("$key scrambled", p.isSolved())
            val t0 = System.currentTimeMillis()
            val solution = RubikSolver.solve(p)
            val ms = System.currentTimeMillis() - t0
            assertNotNull("$key solution", solution)
            for (m in solution!!) p.applyMove(m)
            assertTrue("$key solved, steps=${solution.size}", p.isSolved())
            println("CuboidRealSolver key=$key scramble=${scramble.size} steps=${solution.size} solve=${ms}ms")
        }
        // 4×4×5 目前保留沿 4×4 正方形截面逐层 90° 转动，真求解器同样可解。
        val p445 = RubikFactory.create("cuboid_445") as CubeLikePuzzle
        val s445 = p445.randomMoves(rnd, 16)
        assertTrue("cuboid_445 only 90-degree moves", s445.all { abs(it.angleDeg) == 90f })
        for (m in s445) p445.applyMove(m)
        val sol445 = RubikSolver.solve(p445)
        assertNotNull("cuboid_445 solution", sol445)
        for (m in sol445!!) p445.applyMove(m)
        assertTrue("cuboid_445 solved", p445.isSolved())
    }

    @Test
    fun cuboidHorizontalDragTurnsHalfTurn() {
        val p = RubikFactory.create("cuboid_335") as CubeLikePuzzle
        // 找 +X 长侧面上的一个贴纸；绕 Y 轴翻 180° 的线速度在屏幕上横向明显。
        val piece = p.pieces.first { it.center.x > 0.8f && it.stickers.any { s -> s.logicalNormal.x > 0.8f } }
        val sticker = piece.stickers.first { it.logicalNormal.x > 0.8f }
        val hit = PickHit(piece, sticker, sticker.centroid(), sticker.logicalNormal)
        val project: (V3, V3) -> V3 = { _, d -> V3((d.x + d.z) * 100f, -d.y * 100f, 0f) }
        val yVelocity = V3.Y cross hit.point
        val drag = project(hit.point, yVelocity * 0.25f)
        val move = p.touchMove(hit, drag, project)
        assertNotNull("horizontal drag on 3x3x5 should turn a layer", move)
        assertEquals("rectangular slab must turn 180 degrees", 180f, abs(move!!.angleDeg), 0.01f)
        assertTrue("axis should be Y (horizontal flip)", abs((move.axis dot V3.Y) - 1f) < 0.01f)
    }

    @Test
    fun pyraminxUsesPhysicalPiecesAndCoherentTurns() {
        val p = RubikFactory.create("pyraminx")
        assertEquals("14 physical pieces", 14, p.pieces.size)
        assertEquals("4 tips + 4 axial centers with 3 stickers", 8, p.pieces.count { it.stickers.size == 3 })
        assertEquals("6 edges with 2 stickers", 6, p.pieces.count { it.stickers.size == 2 })
        assertEquals("36 stickers", 36, p.pieces.sumOf { it.stickers.size })
        val rnd = Random(99)
        val moves = p.randomMoves(rnd, 40)
        var sawTipOnly = false
        var sawCap = false
        for (m in moves) {
            val ids = p.selectedPieceIds(m)
            if (ids.size == 1) sawTipOnly = true
            if (ids.size == 5) sawCap = true
            assertTrue("pyraminx move selects 1 tip or 5 cap pieces, got ${ids.size}", ids.size == 1 || ids.size == 5)
        }
        assertTrue("scramble includes tip moves", sawTipOnly)
        assertTrue("scramble includes cap moves", sawCap)
        // 连续打乱后每个面仍必须有 9 张三角形贴纸，且贴纸不离开表面。
        for (m in moves) p.applyMove(m)
        for (n in p.faceNormals) {
            val count = p.pieces.sumOf { piece ->
                piece.stickers.count { (it.logicalNormal dot n) > 0.8f }
            }
            assertEquals("every face keeps 9 stickers", 9, count)
        }
        assertFalse("pyraminx scrambled", p.isSolved())
        val solution = RubikSolver.solve(p)
        assertNotNull("pyraminx solution", solution)
        for (m in solution!!) p.applyMove(m)
        assertTrue("pyraminx solved by real solver", p.isSolved())
    }

    @Test
    fun cubeStateCodecRoundTripsGeometryHistoryAndUndoData() {
        val rnd = Random(20261224)
        for (key in listOf("cube_2", "cube_3", "cube_5", "cube_32", "skewb", "pyraminx")) {
            val p = RubikFactory.create(key)
            val moves = p.randomMoves(rnd, if (key == "cube_32") 24 else 36)
            for (m in moves) p.applyMove(m)
            val savedHistory = moves
            val snapshot = Cube3DStateCodec.encode(p, savedHistory, moves.size)

            val copy = RubikFactory.create(key)
            val progress = Cube3DStateCodec.restore(snapshot, copy)
            assertNotNull("$key restore succeeds", progress)
            assertEquals("$key history restored", savedHistory.size, progress!!.history.size)
            assertEquals("$key userMoveCount", moves.size, progress.userMoveCount)
            assertEquals("$key solved flag", p.isSolved(), copy.isSolved())
            assertEquals("$key piece count", p.pieces.size, copy.pieces.size)

            var maxCenterErr = 0f
            var maxVertErr = 0f
            var maxNormalErr = 0f
            for (i in p.pieces.indices) {
                val a = p.pieces[i]; val b = copy.pieces[i]
                maxCenterErr = maxOf(maxCenterErr, (a.center - b.center).length())
                assertEquals("$key piece $i sticker count", a.stickers.size, b.stickers.size)
                for (si in a.stickers.indices) {
                    val sa = a.stickers[si]; val sb = b.stickers[si]
                    assertEquals("$key vert count", sa.verts.size, sb.verts.size)
                    for (vi in sa.verts.indices) {
                        maxVertErr = maxOf(maxVertErr, abs(sa.verts[vi] - sb.verts[vi]))
                    }
                    maxNormalErr = maxOf(maxNormalErr, (sa.logicalNormal - sb.logicalNormal).length())
                }
            }
            assertTrue("$key center error $maxCenterErr", maxCenterErr < 2e-4f)
            assertTrue("$key vertex error $maxVertErr", maxVertErr < 2e-4f)
            assertTrue("$key normal error $maxNormalErr", maxNormalErr < 2e-4f)

            // 恢复后的历史可直接继续使用：按存档历史逐步撤销应回到初始状态。
            for (m in progress.history.asReversed()) copy.applyMove(m.inverted())
            assertTrue("$key restored history undoes to solved", copy.isSolved())
        }
    }

    @Test
    fun cubeStateCodecRejectsCorruptOrMismatchedSavesWithoutChangingPuzzle() {
        val p = RubikFactory.create("cube_3")
        val moves = p.randomMoves(Random(77), 12)
        for (m in moves) p.applyMove(m)
        val valid = Cube3DStateCodec.encode(p, moves, 0)

        val other = RubikFactory.create("cube_4")
        assertEquals(null, Cube3DStateCodec.restore(valid, other))
        assertTrue("mismatched puzzle stays solved", other.isSolved())
        assertEquals(null, Cube3DStateCodec.restore("not-base64!!!", RubikFactory.create("cube_3")))
        assertEquals(null, Cube3DStateCodec.restore("", RubikFactory.create("cube_3")))
        val fresh = RubikFactory.create("cube_3")
        assertTrue(Cube3DStateCodec.restore(valid, fresh) != null)
    }

    @Test
    fun cameraOrbitStaysUprightAllowsFull360AndSnapsNearStandardAngles() {
        var yaw = 0.62f
        var pitch = 0.42f
        val steps = 720
        val perDx = -(2f * Math.PI.toFloat() / CAMERA_DRAG_RAD_PER_PX) / steps
        // 横向连续拖满 360°：俯仰角必须保持不动，魔方不会越拖越歪。
        for (i in 0 until steps) {
            val r = orbitCameraAngles(yaw, pitch, perDx, 0f)
            yaw = r.yaw; pitch = r.pitch
            assertEquals("horizontal drag never changes pitch", 0.42f, pitch, 1e-6f)
        }
        assertTrue("full horizontal round trip yaw", abs(kotlin.math.sin(yaw) - kotlin.math.sin(0.62f)) < 2e-3f)
        assertTrue("full horizontal round trip cos", abs(kotlin.math.cos(yaw) - kotlin.math.cos(0.62f)) < 2e-3f)

        // 纵向可以拖到接近正顶/正底，但永远不会翻过极点导致上方向倒置。
        val top = orbitCameraAngles(yaw, 0f, 0f, 100000f)
        assertEquals(CAMERA_MAX_PITCH, top.pitch, 1e-6f)
        assertTrue("max pitch below pole", top.pitch < Math.PI.toFloat() / 2f - 0.01f)
        val bottom = orbitCameraAngles(yaw, 0f, 0f, -100000f)
        assertEquals(-CAMERA_MAX_PITCH, bottom.pitch, 1e-6f)
        val cp = kotlin.math.cos(top.pitch)
        val eyeTop = V3(cp * kotlin.math.sin(yaw), kotlin.math.sin(top.pitch), cp * kotlin.math.cos(yaw))
        assertTrue("top view stays away from pole singularity", (eyeTop cross V3.Y).length() > 0.015f)

        // 靠近水平/45° 网格时吸附，偏离网格的任意喜欢角度保持不变。
        val snap = CAMERA_SNAP_STEP
        assertTrue(abs(snapYawTarget(snap + 0.05f)!! - snap) < 1e-4f)
        assertTrue(snapYawTarget(snap * 0.5f) == null)
        assertTrue(abs(snapPitchTarget(0.04f)!!) < 1e-4f)
        assertTrue(abs(snapPitchTarget(snap + 0.04f)!! - snap) < 1e-4f)
        assertEquals(CAMERA_MAX_PITCH, snapPitchTarget(CAMERA_MAX_PITCH)!!, 1e-6f)
        assertEquals(-CAMERA_MAX_PITCH, snapPitchTarget(-CAMERA_MAX_PITCH)!!, 1e-6f)
        assertTrue(snapPitchTarget(snap * 0.5f) == null)

        // 回正走最短路径，不会因为当前角度在 ±π 接缝处而绕一整圈。
        val delta = shortestYawDelta(3.1f, -3.1f)
        assertTrue("shortest yaw delta wraps", delta > 0f && delta < 0.2f)
    }

    @Test
    fun snapshotCloneSolveResultAlsoSolvesTheOriginalLivePuzzle() {
        // 模拟后台求解路径：正式魔方不动，克隆状态在另一份魔方上求解，再把解应用到正式魔方。
        val rnd = Random(20261225)
        for (key in listOf("cube_2", "cube_5", "cube_32")) {
            val live = RubikFactory.create(key)
            val scramble = live.randomMoves(rnd, if (key == "cube_32") 30 else 24)
            for (m in scramble) live.applyMove(m)
            val snapshot = Cube3DStateCodec.encode(live, scramble, 0)

            val workerCopy = RubikFactory.create(key)
            assertNotNull("$key worker clone restore", Cube3DStateCodec.restore(snapshot, workerCopy))
            val solution = RubikSolver.solve(workerCopy)
            assertNotNull("$key solution from worker clone", solution)
            assertTrue("$key solution non-empty", solution!!.isNotEmpty())
            for (m in solution) live.applyMove(m)
            assertTrue("$key original solved by worker-clone solution", live.isSolved())
        }
    }

    @Test
    fun cameraPanFollowsFingersInScreenSpaceAndIsClamped() {
        val moved = updateCameraPan(0f, 0f, 30f, -20f, 1000, 2000)
        assertEquals(30f, moved.first, 1e-4f)
        assertEquals(-20f, moved.second, 1e-4f)

        // 向同一方向持续拖，像素偏移线性累加，直到限制在画布内（42% 处）。
        val clamped = updateCameraPan(moved.first, moved.second, 10000f, 10000f, 1000, 2000)
        assertEquals(420f, clamped.first, 1e-4f)
        assertEquals(840f, clamped.second, 1e-4f)
        val clampedNeg = updateCameraPan(0f, 0f, -10000f, -10000f, 1000, 2000)
        assertEquals(-420f, clampedNeg.first, 1e-4f)
        assertEquals(-840f, clampedNeg.second, 1e-4f)

        // 屏幕 x 向右对应 NDC 正向；屏幕 y 向下对应 NDC 负向，保证魔方严格跟手。
        val ndc = cameraPanNdc(200f, 100f, 1000, 2000)
        assertTrue(abs(ndc.first - 0.4f) < 1e-5f)
        assertTrue(abs(ndc.second + 0.1f) < 1e-5f)

        // 同时做缩放与平移时，中点移动只改变屏幕位置，不会污染角度。
        var yaw = 0.7f
        var pitch = 0.3f
        val after = orbitCameraAngles(yaw, pitch, 0f, 0f)
        assertEquals(yaw, after.yaw, 1e-6f)
        assertEquals(pitch, after.pitch, 1e-6f)
    }
}