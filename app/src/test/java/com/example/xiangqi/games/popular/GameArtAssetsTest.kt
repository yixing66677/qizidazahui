package com.example.xiangqi.games.popular

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 校验网络下载并打包的扑克牌 / 麻将牌面素材齐全、非空。 */
class GameArtAssetsTest {

    private fun asset(path: String): File? {
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            val f = File(dir, "src/main/assets/$path")
            if (f.isFile) return f
            dir = dir.parentFile
        }
        return null
    }

    @Test
    fun allPokerFacesPresent() {
        val suits = arrayOf("clubs", "diamonds", "hearts", "spades")
        for (r in 3..15) {
            for (s in suits) {
                val f = asset("cards/${r}_${s}.png")
                assertTrue("缺少扑克牌 cards/${r}_${s}.png", f != null && f.length() > 500)
            }
        }
        for (name in listOf("16_joker", "17_joker")) {
            val f = asset("cards/$name.png")
            assertTrue("缺少扑克牌 cards/$name.png", f != null && f.length() > 500)
        }
    }

    @Test
    fun allMahjongFacesPresent() {
        val names = ArrayList<String>()
        for (i in 1..9) {
            names += "man$i"; names += "sou$i"; names += "pin$i"
        }
        names += listOf("east", "south", "west", "north", "red", "green", "white", "back")
        for (name in names) {
            val f = asset("mahjong/$name.png")
            assertTrue("缺少麻将牌 mahjong/$name.png", f != null && f.length() > 500)
        }
    }
}