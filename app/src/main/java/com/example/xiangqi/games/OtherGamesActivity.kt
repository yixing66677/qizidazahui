package com.example.xiangqi.games

import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.R
import com.example.xiangqi.core.GameCatalog

/**
 * 其他棋种列表：暂无成熟开源 AI 引擎的棋类入口。
 * 点击后统一进入占位页，后续若评估为可做纯本地玩法再单独接入。
 */
class OtherGamesActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_other_games)

        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.otherRoot)) { v, insets ->
            val bars = insets.getInsets(
                androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                    androidx.core.view.WindowInsetsCompat.Type.displayCutout()
            )
            val base = (16 * resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }

        val list = findViewById<LinearLayout>(R.id.otherList)
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        for (info in GameCatalog.otherGames) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = getDrawable(R.drawable.btn_action)
                setPadding(dp(14), dp(10), dp(14), dp(10))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            }
            tile.addView(TextView(this).apply {
                text = info.name
                setTextColor(android.graphics.Color.WHITE)
                textSize = 18f
                android.graphics.Typeface.DEFAULT_BOLD
            })
            tile.addView(TextView(this).apply {
                text = "AI 引擎：${info.engine}　·　${info.note}"
                setTextColor(android.graphics.Color.parseColor("#FFE8D9B8"))
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
            })
            tile.setOnClickListener {
                when (info.id) {
                    "junqi" -> com.example.xiangqi.games.other.JunqiActivity.start(this)
                    "jungle" -> com.example.xiangqi.games.other.JungleActivity.start(this)
                    "chinese_checkers" -> com.example.xiangqi.games.other.ChineseCheckersActivity.start(this)
                    "aeroplane" -> com.example.xiangqi.games.other.LudoActivity.start(this)
                    "jieqi" -> com.example.xiangqi.games.other.JieqiActivity.start(this)
                    "nine_mens_morris" -> com.example.xiangqi.games.other.NineMensMorrisActivity.start(this)
                    "tic_tac_toe" -> com.example.xiangqi.games.other.TicTacToeActivity.start(this)
                    "banqi" -> com.example.xiangqi.games.other.BanqiActivity.start(this, false)
                    "banqi_god" -> com.example.xiangqi.games.other.BanqiActivity.start(this, true)
                    "puzzle15" -> com.example.xiangqi.games.other.Puzzle15Activity.start(this)
                    "sudoku" -> com.example.xiangqi.games.other.SudokuActivity.start(this)
                    "hex" -> com.example.xiangqi.games.other.HexActivity.start(this)
                    "quoridor" -> com.example.xiangqi.games.other.QuoridorActivity.start(this)
                    "guandan" -> com.example.xiangqi.games.other.GuandanActivity.start(this)
                    "oware" -> com.example.xiangqi.games.other.OwareActivity.start(this)
                    "texas_holdem" -> com.example.xiangqi.games.other.TexasHoldemActivity.start(this)
                    "hive" -> com.example.xiangqi.games.other.HiveActivity.start(this)
                    "mastermind" -> com.example.xiangqi.games.other.MastermindActivity.start(this)
                    "sokoban" -> com.example.xiangqi.games.other.SokobanActivity.start(this)
                    "dots_boxes" -> com.example.xiangqi.games.other.DotsAndBoxesActivity.start(this)
                    "havannah" -> com.example.xiangqi.games.other.HavannahActivity.start(this)
                    "uno" -> com.example.xiangqi.games.other.UnoActivity.start(this)
                    "pentago" -> com.example.xiangqi.games.other.PentagoActivity.start(this)
                    else -> GamePlaceholderActivity.start(this, info.id)
                }
            }
            list.addView(tile)
        }

        findViewById<TextView>(R.id.btnOtherBack).setOnClickListener { finish() }
    }
}