package com.example.xiangqi

import com.example.xiangqi.core.GameCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 确认「其他棋种」只保留棋盘/策略棋类，牌类与益智解谜归入「其他游戏」。 */
class GameCatalogCategoryTest {

    @Test
    fun otherGamesOnlyContainsBoardAndStrategyGames() {
        val boardIds = setOf(
            "banqi", "banqi_god", "junqi", "jungle", "chinese_checkers", "aeroplane",
            "jieqi", "nine_mens_morris", "tic_tac_toe", "hex", "quoridor", "oware",
            "hive", "dots_boxes", "havannah", "pentago"
        )
        val movedIds = setOf(
            "rubik3d", "puzzle15", "sudoku", "guandan", "texas_holdem", "mastermind", "sokoban", "uno"
        )

        assertEquals(boardIds, GameCatalog.otherGames.map { it.id }.toSet())
        assertEquals(movedIds, GameCatalog.casualGames.map { it.id }.toSet())
        assertTrue(GameCatalog.otherGames.none { it.id in movedIds })

        for (id in boardIds + movedIds) {
            val info = GameCatalog.find(id)
            assertNotNull("Missing catalog entry: $id", info)
            assertTrue("Game should be implemented: $id", info!!.implemented)
        }
    }
}