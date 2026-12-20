package com.example.xiangqi.games.popular

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.R

/** 麻将玩法选择页：中国麻将 / 世界麻将（国标 MCR）/ 日本麻将（立直）。 */
class MahjongLobbyActivity : AppCompatActivity() {

    private data class Entry(val id: String, val title: String, val desc: String)

    private val entries = listOf(
        Entry("cn", "中国麻将（休闲）", "136 张牌，四人麻将；摸打、碰、杠、胡，支持七对与普通四面子一雀头；三家本地 AI"),
        Entry("mcr", "世界麻将（国标 MCR）", "官方 81 番算番、8 番起和；接 IJCAI-2026 冠军 AI kdens3（未接后端时本地 AI）"),
        Entry("riichi", "日本麻将（立直）", "立直、宝牌、振听、役种、符数与点数；接 Mortal v3 神经网络 AI（未接后端时本地 AI）")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = { v: Int -> PopularUi.dp(this, v) }
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)

        root.addView(PopularUi.label(this, "麻将", 24f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10); bottomMargin = dp(2)
            }
        })
        root.addView(PopularUi.label(this, "中国麻将 · 世界麻将 · 日本麻将", 13f, Color.parseColor("#FFE8D9B8")).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            }
        })

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
        }
        val list = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        for (e in entries) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = getDrawable(R.drawable.btn_action)
                setPadding(dp(16), dp(14), dp(16), dp(14))
                isClickable = true; isFocusable = true
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    setMargins(dp(4), dp(5), dp(4), dp(5))
                }
                setOnClickListener {
                    val target = when (e.id) {
                        "mcr" -> McrMahjongActivity::class.java
                        "riichi" -> RiichiMahjongActivity::class.java
                        else -> MahjongActivity::class.java
                    }
                    startActivity(Intent(this@MahjongLobbyActivity, target))
                }
            }
            tile.addView(TextView(this).apply {
                text = e.title
                setTextColor(Color.WHITE)
                textSize = 20f
                setTypeface(typeface, Typeface.BOLD)
            })
            tile.addView(TextView(this).apply {
                text = e.desc
                setTextColor(Color.parseColor("#FFE8D9B8"))
                textSize = 13f
                setPadding(0, dp(4), 0, 0)
            })
            list.addView(tile)
        }
        scroll.addView(list)
        root.addView(scroll)

        val back = PopularUi.button(this, "返回其他游戏", 17f) { finish() }
        (back.layoutParams as LinearLayout.LayoutParams).weight = 1f
        val row = PopularUi.row(this)
        row.addView(back)
        root.addView(row)

        setContentView(root)
    }
}