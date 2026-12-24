package com.example.xiangqi.games.other

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class NichePuzzleLogicTest {
    @Test fun puzzle15ShuffleSolveAndHint() {
        val rng = Random(42)
        repeat(5) {
            val b = Puzzle15Logic.shuffle(4, 22, rng)
            assertTrue(Puzzle15Logic.solvable(b, 4))
            assertTrue(!Puzzle15Logic.isSolved(b))
            val first = Puzzle15Ai.nextMove(b, 4, 1200L)
            assertTrue(b.indexOf(first) in Puzzle15Logic.neighbors(b.indexOf(0), 4))
            val path = Puzzle15Ai.solve(b, 4, 2500L)
            assertNotNull(path)
            var blank = b.indexOf(0)
            val work = b.copyOf()
            for (tile in path!!) {
                val pos = work.indexOf(tile)
                assertTrue(pos in Puzzle15Logic.neighbors(blank, 4))
                work[blank] = tile; work[pos] = 0; blank = pos
            }
            assertTrue(Puzzle15Logic.isSolved(work))
        }
    }

    @Test fun puzzle15SupportsFiveToEightBoardSizes() {
        val rng = Random(2026)
        for (n in 5..8) {
            val b = Puzzle15Logic.shuffle(n, n * n * 2, rng)
            assertEquals(n * n, b.size)
            assertEquals((0 until n * n).toList(), b.sorted())
            assertEquals(1, b.count { it == 0 })
            assertTrue("${n}×${n} 打乱后必须有解", Puzzle15Logic.solvable(b, n))
            assertTrue("${n}×${n} 打乱后不应已完成", !Puzzle15Logic.isSolved(b))

            val blank = b.indexOf(0)
            val mv = Puzzle15Ai.nextMove(b, n, 300L)
            assertTrue("${n}×${n} 提示必须是空格旁合法一步", b.indexOf(mv) in Puzzle15Logic.neighbors(blank, n))

            var cur = b.copyOf()
            var prev = -1
            repeat(6) { step ->
                val tile = Puzzle15Ai.nextMove(cur, n, 300L, prev)
                val tp = cur.indexOf(tile)
                val zp = cur.indexOf(0)
                assertTrue("${n}×${n} 第 ${step + 1} 步必须合法", tp in Puzzle15Logic.neighbors(zp, n))
                if (prev >= 0) assertTrue("${n}×${n} 帮走不应立刻退回上一张牌", tile != prev)
                cur[zp] = tile
                cur[tp] = 0
                prev = tile
                assertEquals((0 until n * n).toList(), cur.sorted())
                assertTrue(Puzzle15Logic.solvable(cur, n))
            }
        }
    }

    @Test fun sudokuGeneratesUniqueValidPuzzle() {
        val rng = Random(7)
        for (d in 0..2) {
            val p = SudokuLogic.generate(d, rng)
            assertTrue(p.given.count { it } >= 25)
            for (i in 0..80) if (!p.given[i]) assertEquals(0, p.puzzle[i])
            assertEquals(1, SudokuLogic.countSolutions(p.puzzle, 2))
            assertEquals(9, p.solution.toSet().size)
            val solved = SudokuLogic.solve(p.puzzle)
            assertNotNull(solved)
            assertTrue(solved!!.contentEquals(p.solution))
            assertTrue(SudokuLogic.conflicts(p.solution).none { it })
        }
        // 高难度打乱也能给出合法下一步（IDA* 超时由加权 A* 兜底）
        val hard = Puzzle15Logic.shuffle(4, 40, Random(99))
        val hardMove = Puzzle15Ai.nextMove(hard, 4, 900L)
        assertTrue(hard.indexOf(hardMove) in Puzzle15Logic.neighbors(hard.indexOf(0), 4))

        val dup = IntArray(81).also { it[0] = 5; it[1] = 5 }
        val bad = SudokuLogic.conflicts(dup)
        assertTrue(bad[0] && bad[1])

        // 候选数与逻辑提示必须尊重题目给出的数字
        val sol = SudokuLogic.generateSolution(Random(11))
        val giv = BooleanArray(81); val board = IntArray(81)
        for (i in 0..80) if (i % 3 == 0 || i == 1) { giv[i] = true; board[i] = sol[i] }
        val hint = SudokuLogic.logicHint(board, giv, sol)
        assertNotNull(hint)
        assertTrue(!hint!!.wrong)
        assertEquals(sol[hint.index], hint.value)
        assertEquals(0, board[hint.index])
        val row = IntArray(81); for (i in 0..7) row[i] = i + 1
        assertEquals(1 shl 8, SudokuLogic.candidateMask(row, 8))
    }

    @Test fun mastermindFeedbackAndSolver() {
        assertEquals(0x04, MastermindRules.feedback(intArrayOf(0, 1, 2, 3), intArrayOf(3, 2, 1, 0)))
        assertEquals(0x40, MastermindRules.feedback(intArrayOf(0, 1, 2, 3), intArrayOf(0, 1, 2, 3)))
        assertEquals(0x10, MastermindRules.feedback(intArrayOf(0, 1, 2, 3), intArrayOf(0, 0, 0, 0)))
        val solver = MastermindSolver(4, 6)
        val secret = MastermindRules.encode(intArrayOf(0, 1, 2, 3), 6)
        val hist = ArrayList<Pair<Int, Int>>()
        var solved = false
        for (turn in 1..6) {
            val g = solver.bestGuess(hist, 2)
            val fb = solver.feedbackOf(g, secret)
            hist.add(g to fb)
            if (MastermindRules.black(fb) == 4) { solved = true; break }
        }
        assertTrue("Knuth 风格猜解应在 6 次内命中", solved)
    }

    @Test fun sokobanAllLevelsSolvable() {
        assertEquals("推箱子应正好 500 关", 500, SokobanLevels.all.size)
        assertEquals(SokobanLevels.all.size, SokobanLevels.all.map { it.name }.toSet().size)
        // 后 400 关按 4 箱→5 箱→6 箱分层，箱子数单调不减，结尾为 6 箱
        for (i in 100 until SokobanLevels.all.size) {
            val count = SokobanLevels.all[i].boxes.size
            assertEquals("第 ${i + 1} 关箱数应与后续分层一致", if (i < 200) 4 else if (i < 340) 5 else 6, count)
            if (i > 100) assertTrue("第 ${i + 1} 关箱数不应减少", count >= SokobanLevels.all[i - 1].boxes.size)
        }
        assertEquals(6, SokobanLevels.all.last().boxes.size)
        for (lv in SokobanLevels.all) {
            val path = SokobanSolver.solve(lv, lv.boxes.copyOf(), lv.player, 160_000, 1100L)
            assertNotNull("${lv.name} 应该有解", path)
            // 按方向序列回放，验证路径确实能过关
            val boxes = lv.boxes.copyOf()
            var player = lv.player
            for (d in path!!) {
                val dr = SokobanSolver.DR[d]; val dc = SokobanSolver.DC[d]
                val pr = player / lv.w; val pc = player % lv.w
                val nr = pr + dr; val nc = pc + dc
                assertTrue(nr in 0 until lv.h && nc in 0 until lv.w)
                val np = nr * lv.w + nc
                assertTrue(!lv.walls[np])
                val bi = boxes.indexOf(np)
                if (bi >= 0) {
                    val br = nr + dr; val bc = nc + dc
                    assertTrue(br in 0 until lv.h && bc in 0 until lv.w)
                    val beyond = br * lv.w + bc
                    assertTrue(!lv.walls[beyond] && !boxes.contains(beyond))
                    boxes[bi] = beyond
                }
                player = np
            }
            assertTrue("${lv.name} 回放后应通关", lv.isGoal(boxes))
        }
    }
}