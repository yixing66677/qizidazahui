package com.example.xiangqi.games.other

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.games.popular.CardArtView
import com.example.xiangqi.games.popular.GameArt
import com.example.xiangqi.games.popular.PopularUi

/** 小众牌类共用的设置面板与小工具（掼蛋 / 德州扑克 / UNO）。 */
data class CardConfig(
    var aiLevel: Int = 1,
    var hintLevel: Int = 1,
    /** UNO 正式规则：摸到能出的牌可以立即打出；其它牌类忽略此项。 */
    var drawPlayAfterDraw: Boolean = true
)

object CardTablePanels {
    private const val PREFS = "niche_card_settings"
    private val levelNames = listOf("入门", "进阶", "大师")

    fun load(ctx: Context, key: String): CardConfig {
        val p = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return CardConfig(
            aiLevel = p.getInt("${key}_ai", 1).coerceIn(0, 2),
            hintLevel = p.getInt("${key}_hint", 1).coerceIn(0, 2),
            drawPlayAfterDraw = p.getBoolean("${key}_draw_play", true)
        )
    }

    fun save(ctx: Context, key: String, cfg: CardConfig) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt("${key}_ai", cfg.aiLevel.coerceIn(0, 2))
            .putInt("${key}_hint", cfg.hintLevel.coerceIn(0, 2))
            .putBoolean("${key}_draw_play", cfg.drawPlayAfterDraw)
            .apply()
    }

    fun show(
        dialogs: DialogManager, title: String, cfg: CardConfig,
        showDrawPlay: Boolean = false, onApply: () -> Unit
    ) {
        val rows = buildList {
            add(OptionRow("电脑等级", levelNames, cfg.aiLevel))
            add(OptionRow("提示等级", listOf("基础", "标准", "深度"), cfg.hintLevel))
            if (showDrawPlay) add(
                OptionRow("抽牌后可立即出", listOf("关闭", "开启"), if (cfg.drawPlayAfterDraw) 1 else 0)
            )
        }
        dialogs.showOptionPanel(title, rows) { sel ->
            cfg.aiLevel = sel[0].index.coerceIn(0, 2)
            cfg.hintLevel = sel[1].index.coerceIn(0, 2)
            if (showDrawPlay && sel.size > 2) cfg.drawPlayAfterDraw = sel[2].index == 1
            onApply()
        }
    }

    fun aiLevelName(level: Int): String = levelNames[level.coerceIn(0, 2)]
}

internal fun AppCompatActivity.applyCardTableInsets() {
    val root = findViewById<View>(R.id.cardTableRoot) ?: return
    ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
        val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
        val baseDp = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) 5 else 10
        val base = (baseDp * resources.displayMetrics.density).toInt()
        v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
        insets
    }
    ViewCompat.requestApplyInsets(root)
}

object CardTableUi {
    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    /** 标准 52 张 + 大小王展示（rank 1..13=A..K，suit 0♠1♥2♦3♣；16/17 为大小王）。 */
    fun bindPokerCard(view: CardArtView, rank: Int, suit: Int, selected: Boolean = false) {
        if (rank >= 16) view.setCard(rank, 0, selected)
        else view.setCard(GameArt.standardRank(rank), GameArt.standardSuit(suit), selected)
    }

    fun bindGdCard(view: CardArtView, card: GdCard, selected: Boolean) {
        if (card.isJoker) view.setCard(card.rank, 0, selected)
        else view.setCard(GameArt.standardRank(card.rank), GameArt.standardSuit(card.suit), selected)
    }

    fun newSmallCard(ctx: Context, wDp: Int = 44, hDp: Int = 62): CardArtView = CardArtView(ctx).apply {
        layoutParams = LinearLayout.LayoutParams(dp(ctx, wDp), dp(ctx, hDp)).apply {
            setMargins(dp(ctx, 1), 0, dp(ctx, 1), 0)
        }
        isClickable = true
        isFocusable = true
    }

    fun actionButton(ctx: Context, text: String, onClick: () -> Unit): TextView =
        PopularUi.button(ctx, text, 15f, onClick).apply {
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
            if (PopularUi.isLandscape(ctx)) {
                textSize = 13f
                minHeight = dp(ctx, 32)
                setPadding(dp(ctx, 3), dp(ctx, 4), dp(ctx, 3), dp(ctx, 4))
                (layoutParams as? LinearLayout.LayoutParams)?.apply {
                    setMargins(dp(ctx, 2), dp(ctx, 2), dp(ctx, 2), dp(ctx, 2))
                }
            } else {
                setPadding(dp(ctx, 4), dp(ctx, 7), dp(ctx, 4), dp(ctx, 7))
                (layoutParams as? LinearLayout.LayoutParams)?.apply {
                    setMargins(dp(ctx, 3), dp(ctx, 3), dp(ctx, 3), dp(ctx, 3))
                }
            }
        }

    fun rankName(rank: Int): String = when (rank) {
        1 -> "A"; 11 -> "J"; 12 -> "Q"; 13 -> "K"; else -> rank.toString()
    }

    fun standardCardName(rank: Int, suit: Int): String =
        rankName(rank) + arrayOf("♠", "♥", "♦", "♣")[suit.coerceIn(0, 3)]
}