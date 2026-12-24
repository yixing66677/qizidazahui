package com.example.xiangqi

import com.example.xiangqi.core.MenuSearch
import com.example.xiangqi.core.MenuSearchEntry
import com.example.xiangqi.core.MenuSection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 主菜单玩法搜索逻辑测试（不依赖 Android）。 */
class MenuSearchTest {

    private val entries = listOf(
        MenuSearchEntry("xiangqi", "中国象棋", "Chinese Chess", "Chinese Chess", "Pikafish", MenuSection.AI),
        MenuSearchEntry("chess960", "随机象棋 960", "Random Chess 960", "Random Chess 960", "Fairy-Stockfish", MenuSection.AI),
        MenuSearchEntry("chess", "国际象棋", "Chess", "Chess", "Stockfish", MenuSection.AI),
        MenuSearchEntry("minesweeper", "扫雷（可自定义棋盘）", "Minesweeper (customizable board)", "Minesweeper (customizable board)", "Other Games", MenuSection.POPULAR),
        MenuSearchEntry("doudizhu", "斗地主", "Landlords", "Landlords", "Other Games", MenuSection.POPULAR),
        MenuSearchEntry("tic_tac_toe", "井字棋", "Tic-Tac-Toe", "Tic-Tac-Toe", "Other Chess · Built-in AI", MenuSection.OTHER),
        MenuSearchEntry("uno", "UNO", "UNO", "UNO", "Other Games · Built-in AI", MenuSection.CASUAL)
    )

    @Test
    fun chineseUi_englishAliasStillFindsChineseNamedModes() {
        val chineseUi = listOf(
            MenuSearchEntry("xiangqi", "中国象棋", "中国象棋", "Chinese Chess", "Pikafish", MenuSection.AI),
            MenuSearchEntry("chess", "国际象棋", "国际象棋", "Chess", "Stockfish", MenuSection.AI),
            MenuSearchEntry("doudizhu", "斗地主", "斗地主", "Landlords", "其他游戏", MenuSection.POPULAR)
        )
        assertEquals(listOf("xiangqi", "chess"), MenuSearch.filter("chess", chineseUi).map { it.id })
        assertEquals(listOf("xiangqi"), MenuSearch.filter("chinese chess", chineseUi).map { it.id })
        assertEquals(listOf("doudizhu"), MenuSearch.filter("landlords", chineseUi).map { it.id })
        assertEquals(listOf("xiangqi"), MenuSearch.filter("中国象棋", chineseUi).map { it.id })
    }

    @Test
    fun emptyQuery_keepsAllEntriesInOriginalOrder() {
        assertEquals(entries, MenuSearch.filter("", entries))
        assertEquals(entries, MenuSearch.filter("   ", entries))
    }

    @Test
    fun chineseSubstring_matchesChineseName() {
        assertEquals(listOf("xiangqi"), MenuSearch.filter("中国", entries).map { it.id })
        assertEquals(listOf("doudizhu"), MenuSearch.filter("斗地主", entries).map { it.id })
    }

    @Test
    fun englishQuery_matchesDisplayedEnglishNameIgnoringCaseAndSpaces() {
        assertEquals(listOf("xiangqi"), MenuSearch.filter("chinese chess", entries).map { it.id })
        assertEquals(listOf("xiangqi"), MenuSearch.filter("CHINESECHESS", entries).map { it.id })
        assertEquals(listOf("minesweeper"), MenuSearch.filter("customizable board", entries).map { it.id })
        assertEquals(listOf("tic_tac_toe"), MenuSearch.filter("tic tac toe", entries).map { it.id })
    }

    @Test
    fun idQuery_matchesBothChineseAndEnglishModes() {
        assertEquals(listOf("chess960"), MenuSearch.filter("chess960", entries).map { it.id })
        assertEquals(listOf("xiangqi"), MenuSearch.filter("xiangqi", entries).map { it.id })
        assertEquals(listOf("uno"), MenuSearch.filter("uno", entries).map { it.id })
    }

    @Test
    fun punctuationAndFullWidthBrackets_areIgnored() {
        assertEquals(listOf("minesweeper"), MenuSearch.filter("扫雷(可自定义棋盘)", entries).map { it.id })
        assertEquals(listOf("minesweeper"), MenuSearch.filter("扫雷可自定义棋盘", entries).map { it.id })
        assertEquals(listOf("chess960"), MenuSearch.filter("random chess 960", entries).map { it.id })
        assertEquals(listOf("chess960"), MenuSearch.filter("随机象棋960", entries).map { it.id })
    }

    @Test
    fun noMatch_returnsEmptyList() {
        assertTrue(MenuSearch.filter("不存在的玩法", entries).isEmpty())
        assertTrue(MenuSearch.filter("zzzz", entries).isEmpty())
        assertFalse(MenuSearch.matches("不存在的玩法", entries.first()))
    }
}