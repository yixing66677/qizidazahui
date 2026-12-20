package com.example.xiangqi.games.variant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShatarEndRulesTest {

    @Test fun loneKingFenIsDetectedAsRobado() {
        assertTrue(ShatarEndRules.isLoneKingPosition("4k3/8/8/8/8/8/8/R3K3 w - - 0 1"))
        assertTrue(ShatarEndRules.isLoneKingPosition("4K3/8/8/8/8/8/8/4k3 w - - 0 1"))
        assertFalse(ShatarEndRules.isLoneKingPosition("4k2r/8/8/8/8/8/8/RN2K3 w - - 0 1"))
        assertEquals(
            "和棋：罗巴多（Robado，一方只剩单王）",
            ShatarEndRules.describe("4k3/8/8/8/8/8/8/R3K3 w - - 0 1", 'w', "cp 0", "")
        )
    }

    @Test fun knightOrNoShakMateIsNiolDraw() {
        assertEquals(
            "和棋：恩利奥尔（Niol，蒙古象棋特殊将死判和）",
            ShatarEndRules.describe("k7/r1K5/1N6/8/8/8/8/8 b - - 0 1", 'b', "cp 0", "b6")
        )
        assertEquals(
            "和棋：恩利奥尔（Niol，蒙古象棋特殊将死判和）",
            ShatarEndRules.describe("k7/nBK5/8/8/8/8/8/8 b - - 0 1", 'b', "cp 0", "b7")
        )
    }

    @Test fun normalMateStillHasWinner() {
        assertEquals(
            "将死！先手胜",
            ShatarEndRules.describe("kR6/r1K5/8/8/8/8/8/8 b - - 0 1", 'b', "mate 0", "b8")
        )
        assertEquals(
            "将死！后手胜",
            ShatarEndRules.describe("8/8/8/8/8/8/P1k5/Kr6 w - - 0 1", 'w', "mate 0", "a1")
        )
    }

    @Test fun stalemateWithoutCheckIsDraw() {
        assertEquals(
            "和棋：困毙（无合法着法）",
            ShatarEndRules.describe("7k/5Pp1/6K1/8/8/8/8/8 b - - 0 1", 'b', "cp 0", "")
        )
    }
}