package com.example.xiangqi.core

import java.util.Locale

/** 主菜单搜索条目所属的分区，决定点击后跳转到哪类入口。 */
enum class MenuSection { AI, OTHER, POPULAR, CASUAL }

/**
 * 主菜单可搜索的一个玩法入口。
 *
 * [rawName] 为中文原名，[displayName] 为当前界面语言显示名，
 * [englishName] 固定保存英文译名（中文界面也能用英文名搜索），
 * [id] 也纳入匹配，保证中英文输入、大小写、空格/标点差异都能搜到。
 */
data class MenuSearchEntry(
    val id: String,
    val rawName: String,
    val displayName: String,
    val englishName: String,
    val subtitle: String,
    val section: MenuSection
)

/** 主菜单玩法名实时搜索（纯逻辑，方便单元测试）。 */
object MenuSearch {

    /**
     * 归一化：转小写，去掉空白和常见中英文标点。
     * 这样输入“扫雷可自定义棋盘”也能命中“扫雷（可自定义棋盘）”，
     * 输入“chess 960”也能命中“随机象棋 960 / chess960”。
     */
    fun normalize(text: String): String {
        val sb = StringBuilder(text.length)
        for (ch in text.lowercase(Locale.ROOT)) {
            if (ch.isWhitespace()) continue
            if (ch in "()（）[]【】{}·•-—_/\\'’\"“”.,，。:：;；!！?？") continue
            sb.append(ch)
        }
        return sb.toString()
    }

    /** 查询串为空时返回 true；否则同时匹配中文名、当前显示名、固定英文名和 id。 */
    fun matches(query: String, entry: MenuSearchEntry): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return true
        return normalize(entry.rawName).contains(q) ||
            normalize(entry.displayName).contains(q) ||
            normalize(entry.englishName).contains(q) ||
            normalize(entry.id).contains(q)
    }

    /** 实时筛选：保持目录原有顺序，不改变结果数量以外的东西。 */
    fun filter(query: String, entries: List<MenuSearchEntry>): List<MenuSearchEntry> {
        val q = normalize(query)
        if (q.isEmpty()) return entries
        return entries.filter { matches(q, it) }
    }
}