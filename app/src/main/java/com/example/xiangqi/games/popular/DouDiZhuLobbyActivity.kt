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

/** 斗地主玩法选择页：经典三人 / 二人单挑 / 四人两副牌。 */
class DouDiZhuLobbyActivity : AppCompatActivity() {

    private data class Entry(val mode: String, val title: String, val desc: String)

    private val entries = listOf(
        Entry("classic", "经典三人斗地主", "54 张牌，3 人各 17 张 + 3 张底牌；1 地主 vs 2 农民，叫地主、炸弹/王炸、飞机与四带二；接 DouZero AI"),
        Entry("two", "二人斗地主", "官方 46 张牌（去掉 3 和 4），2 人各 17 张 + 3 张底牌；1 对 1 单挑，先出完牌者胜"),
        Entry("four", "四人斗地主（两副牌）", "108 张牌，4 人各 25 张 + 8 张底牌；1 地主 vs 3 农民，三带二、飞机带对、4~8 张炸弹与四王天王炸")
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = { v: Int -> PopularUi.dp(this, v) }
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)

        root.addView(PopularUi.label(this, "斗地主", 24f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10); bottomMargin = dp(2)
            }
        })
        root.addView(PopularUi.label(this, "选择一种斗地主玩法", 13f, Color.parseColor("#FFE8D9B8")).apply {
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
                    startActivity(Intent(this@DouDiZhuLobbyActivity, DouDiZhuActivity::class.java).putExtra("mode", e.mode))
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
        back.gravity = Gravity.CENTER
        val row = PopularUi.row(this)
        row.addView(back)
        root.addView(row)

        setContentView(root)
    }
}