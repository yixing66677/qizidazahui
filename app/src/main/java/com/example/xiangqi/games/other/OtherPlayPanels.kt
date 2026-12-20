package com.example.xiangqi.games.other

import android.content.Context
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow

/** 「其他棋种」通用对局设置：模式、先后手、电脑等级、提示等级、翻转棋盘。 */
data class OtherPlayConfig(
    var pvp: Boolean = false,
    var secondFirst: Boolean = false,
    var aiLevel: Int = 1,
    var hintLevel: Int = 1,
    var flipped: Boolean = false
)

object OtherPlayPanels {
    private const val PREFS = "other_play_settings"

    fun load(ctx: Context, key: String): OtherPlayConfig {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return OtherPlayConfig(
            pvp = p.getBoolean("${key}_pvp", false),
            secondFirst = p.getBoolean("${key}_second_first", false),
            aiLevel = p.getInt("${key}_ai", 1).coerceIn(0, 2),
            hintLevel = p.getInt("${key}_hint", 1).coerceIn(0, 2),
            flipped = p.getBoolean("${key}_flipped", false)
        )
    }

    fun save(ctx: Context, key: String, cfg: OtherPlayConfig) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putBoolean("${key}_pvp", cfg.pvp)
            .putBoolean("${key}_second_first", cfg.secondFirst)
            .putInt("${key}_ai", cfg.aiLevel)
            .putInt("${key}_hint", cfg.hintLevel)
            .putBoolean("${key}_flipped", cfg.flipped)
            .apply()
    }

    fun rows(
        cfg: OtherPlayConfig,
        firstLabels: List<String> = listOf("红方先走", "黑方先走"),
        showFlip: Boolean = true
    ): List<OptionRow> {
        val list = ArrayList<OptionRow>()
        list.add(OptionRow("对战模式", listOf("人机对战", "双人同机"), if (cfg.pvp) 1 else 0))
        list.add(OptionRow("先走方", firstLabels, if (cfg.secondFirst) 1 else 0))
        list.add(OptionRow("电脑等级", listOf("入门", "进阶", "大师"), cfg.aiLevel))
        list.add(OptionRow("提示等级", listOf("基础", "标准", "深度"), cfg.hintLevel))
        if (showFlip) list.add(OptionRow("翻转棋盘", listOf("正向", "翻转 180°"), if (cfg.flipped) 1 else 0))
        return list
    }

    fun apply(rows: List<OptionRow>, cfg: OtherPlayConfig) {
        cfg.pvp = rows[0].index == 1
        cfg.secondFirst = rows[1].index == 1
        cfg.aiLevel = rows[2].index.coerceIn(0, 2)
        cfg.hintLevel = rows[3].index.coerceIn(0, 2)
        cfg.flipped = if (rows.size > 4) rows[4].index == 1 else false
    }

    /** 电脑搜索预算（深度 to 毫秒）。 */
    fun aiBudget(cfg: OtherPlayConfig): Pair<Int, Long> = when (cfg.aiLevel) {
        0 -> 2 to 220L
        2 -> 10 to 1600L
        else -> 6 to 750L
    }

    /** 提示搜索预算（深度 to 毫秒）。 */
    fun hintBudget(cfg: OtherPlayConfig): Pair<Int, Long> = when (cfg.hintLevel) {
        0 -> 3 to 320L
        2 -> 10 to 1500L
        else -> 6 to 750L
    }

    fun show(
        dialogs: DialogManager,
        title: String,
        cfg: OtherPlayConfig,
        firstLabels: List<String> = listOf("红方先走", "黑方先走"),
        showFlip: Boolean = true,
        onApply: () -> Unit
    ) {
        dialogs.showOptionPanel(title, rows(cfg, firstLabels, showFlip)) { sel ->
            apply(sel, cfg)
            onApply()
        }
    }
}