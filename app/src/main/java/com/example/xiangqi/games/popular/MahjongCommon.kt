package com.example.xiangqi.games.popular

import android.graphics.Color
import kotlin.random.Random

/** 日本立直麻将 / 国标麻将共用的 34 种牌编号与本地兜底 AI 工具。 */
object MahjongTiles {
    const val TYPE_COUNT = 34
    val names: Array<String> = Array(TYPE_COUNT) { t ->
        when {
            t < 9 -> "${t + 1}万"
            t < 18 -> "${t - 9 + 1}条"
            t < 27 -> "${t - 18 + 1}筒"
            else -> listOf("东", "南", "西", "北", "中", "发", "白")[t - 27]
        }
    }

    fun name(tile: Int): String = names.getOrElse(tile) { "?" }

    fun isHonor(tile: Int): Boolean = tile >= 27

    fun isTerminal(tile: Int): Boolean = tile < 27 && (tile % 9 == 0 || tile % 9 == 8)

    fun isTerminalOrHonor(tile: Int): Boolean = isHonor(tile) || isTerminal(tile)

    fun isSimple(tile: Int): Boolean = !isTerminalOrHonor(tile)

    /** 清一色/混一色等用：返回牌的花色 0 万 / 1 条 / 2 筒 / 3 字。 */
    fun suit(tile: Int): Int = if (tile < 27) tile / 9 else 3

    fun newWall(): MutableList<Int> {
        val w = ArrayList<Int>(136)
        for (t in 0 until 34) repeat(4) { w.add(t) }
        w.shuffle(Random.Default)
        return w
    }

    fun color(tile: Int): Int = when {
        tile < 9 -> Color.parseColor("#B71C1C")
        tile < 18 -> Color.parseColor("#1B5E20")
        tile < 27 -> Color.parseColor("#0D47A1")
        else -> Color.parseColor("#4A148C")
    }

    /** 本地兜底 AI 出牌：向听数最小、进张最多，再优先孤张字牌/幺九与安全牌。 */
    fun chooseLocalDiscard(
        hand: List<Int>,
        meldCount: Int = -1,
        visible: IntArray? = null,
        allowQuadAsTwoPairs: Boolean = true
    ): Int = MahjongShanten.chooseDiscard(hand, meldCount, visible, allowQuadAsTwoPairs)
}

/** 国标麻将 JNI 算番库（直接复用官方 C++ MahjongFanCalculator 算法）。 */
object McrFanNative {
    init {
        System.loadLibrary("mcrfan")
    }

    /** packs: 每个副露 3 个 int = [0 吃/1 碰/2 杠, 牌编号, offer 0..3]；返回 [番数, count0..count82]。 */
    external fun calc(
        packs: IntArray,
        hand: IntArray,
        winTileIdx: Int,
        winFlags: Int,
        seatWind: Int,
        prevalentWind: Int
    ): IntArray
}

data class McrMeld(
    val type: Int,      // 0 吃（tile 为中间张），1 碰，2 杠
    val tile: Int,      // 牌编号 0..33
    val offer: Int,     // 供牌相对位置：0 暗杠，1 上家，2 对家，3 下家
    val concealed: Boolean = false,
    val fromSeat: Int = -1
) {
    fun tiles(): List<Int> = when (type) {
        0 -> {
            val suit = tile / 9
            val rank = tile % 9
            listOf(suit * 9 + rank - 1, tile, suit * 9 + rank + 1).filter { it in 0 until 34 }
        }
        1 -> listOf(tile, tile, tile)
        else -> listOf(tile, tile, tile, tile)
    }
}

data class McrFanResult(
    val total: Int,
    val fans: List<Pair<String, Int>>,
    val error: String = ""
)

/** 国标麻将（MCR）规则与 81 番算番。 */
object McrRules {
    val fanNames: List<String> = listOf(
        "无", "大四喜", "大三元", "绿一色", "九莲宝灯", "四杠", "连七对", "十三幺",
        "清幺九", "小四喜", "小三元", "字一色", "四暗刻", "一色双龙会",
        "一色四同顺", "一色四节高", "一色四步高", "三杠", "混幺九",
        "七对", "七星不靠", "全双刻", "清一色", "一色三同顺", "一色三节高", "全大", "全中", "全小",
        "清龙", "三色双龙会", "一色三步高", "全带五", "三同刻", "三暗刻",
        "全不靠", "组合龙", "大于五", "小于五", "三风刻",
        "花龙", "推不倒", "三色三同顺", "三色三节高", "无番和", "妙手回春", "海底捞月", "杠上开花", "抢杠和",
        "碰碰和", "混一色", "三色三步高", "五门齐", "全求人", "双暗杠", "双箭刻",
        "全带幺", "不求人", "双明杠", "和绝张",
        "箭刻", "圈风刻", "门风刻", "门前清", "平和", "四归一", "双同刻", "双暗刻", "暗杠", "断幺",
        "一般高", "喜相逢", "连六", "老少副", "幺九刻", "明杠", "缺一门", "无字", "独听·边张", "独听·嵌张", "独听·单钓", "自摸",
        "花牌", "明暗杠"
    )
    val fanValues: IntArray = intArrayOf(
        0,
        88, 88, 88, 88, 88, 88, 88,
        64, 64, 64, 64, 64, 64,
        48, 48,
        32, 32, 32,
        24, 24, 24, 24, 24, 24, 24, 24, 24,
        16, 16, 16, 16, 16, 16,
        12, 12, 12, 12, 12,
        8, 8, 8, 8, 8, 8, 8, 8, 8,
        6, 6, 6, 6, 6, 6, 6,
        4, 4, 4, 4,
        2, 2, 2, 2, 2, 2, 2, 2, 2, 2,
        1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1,
        1, 5
    )

    const val WIN_SELF_DRAWN = 1
    const val WIN_LAST_TILE = 2
    const val WIN_KONG_INVOLVED = 4
    const val WIN_WALL_LAST = 8

    private fun packArray(melds: List<McrMeld>): IntArray {
        val arr = IntArray(melds.size * 3)
        for (i in melds.indices) {
            val m = melds[i]
            arr[i * 3] = m.type
            arr[i * 3 + 1] = m.tile
            arr[i * 3 + 2] = if (m.concealed) 0 else m.offer.coerceIn(1, 3)
        }
        return arr
    }

    fun calculateFan(
        hand: List<Int>,
        winTile: Int,
        melds: List<McrMeld>,
        selfDrawn: Boolean,
        is4thTile: Boolean,
        aboutKong: Boolean,
        wallLast: Boolean,
        seatWind: Int,
        prevalentWind: Int
    ): McrFanResult {
        if (winTile !in 0 until 34) return McrFanResult(0, emptyList(), "和牌张无效")
        val h = ArrayList(hand)
        val idx = h.indexOf(winTile)
        if (idx < 0) return McrFanResult(0, emptyList(), "手牌中没有和牌张")
        h.removeAt(idx)
        if (h.size + melds.size * 3 != 13) return McrFanResult(0, emptyList(), "牌数不正确")
        var flags = 0
        if (selfDrawn) flags = flags or WIN_SELF_DRAWN
        if (is4thTile) flags = flags or WIN_LAST_TILE
        if (aboutKong) flags = flags or WIN_KONG_INVOLVED
        if (wallLast) flags = flags or WIN_WALL_LAST
        val out = try {
            McrFanNative.calc(packArray(melds), h.toIntArray(), winTile, flags, seatWind, prevalentWind)
        } catch (e: Throwable) {
            return McrFanResult(0, emptyList(), "算番库异常: ${e.message}")
        }
        val total = out.getOrElse(0) { -3 }
        if (total <= 0) {
            val err = when (total) {
                -1 -> "牌数不正确"
                -2 -> "同一种牌超过 4 张"
                -3 -> "牌型不成和"
                else -> "算番失败($total)"
            }
            return McrFanResult(0, emptyList(), err)
        }
        val list = ArrayList<Pair<String, Int>>()
        for (i in 1 until out.size) {
            val cnt = out[i]
            if (cnt > 0 && i < fanNames.size) list.add(fanNames[i] to fanValues[i] * cnt)
        }
        return McrFanResult(total, list)
    }

    fun canWin(
        handFull: List<Int>,
        winTile: Int,
        melds: List<McrMeld>,
        selfDrawn: Boolean,
        is4thTile: Boolean,
        aboutKong: Boolean,
        wallLast: Boolean,
        seatWind: Int,
        prevalentWind: Int
    ): Boolean = calculateFan(
        handFull, winTile, melds, selfDrawn, is4thTile, aboutKong, wallLast, seatWind, prevalentWind
    ).total >= 8

    /** 上家打出 tile 后，手里的吃法（每个元素是 3 张顺子，含被吃的牌）。 */
    fun chiOptions(hand: List<Int>, tile: Int): List<List<Int>> {
        if (tile >= 27) return emptyList()
        val suit = tile / 9
        val rank = tile % 9
        val out = ArrayList<List<Int>>()
        val c = IntArray(34)
        for (t in hand) if (t in 0 until 34) c[t]++
        fun add(start: Int) {
            if (start < 0 || start > 6) return
            val a = suit * 9 + start
            val b = a + 1
            val d = a + 2
            val need = ArrayList<Int>()
            if (a != tile) need.add(a)
            if (b != tile) need.add(b)
            if (d != tile) need.add(d)
            if (need.size != 2) return
            val tmp = c.copyOf()
            var ok = true
            for (t in need) {
                if (tmp[t] <= 0) { ok = false; break }
                tmp[t]--
            }
            if (ok) out.add(listOf(a, b, d))
        }
        add(rank - 2)
        add(rank - 1)
        add(rank)
        return out
    }

    fun packsJsonForAi(melds: List<McrMeld>): List<Map<String, Any>> = melds.map { m ->
        val type = when (m.type) { 0 -> "CHI"; 1 -> "PENG"; else -> "GANG" }
        mapOf(
            "type" to type,
            "tile" to m.tile,
            "offer" to m.offer,
            "concealed" to m.concealed,
            "from_seat" to m.fromSeat
        )
    }
}
