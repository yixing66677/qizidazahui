package com.example.xiangqi.games.popular

import android.os.Bundle
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.R
import com.example.xiangqi.core.GameCatalog

/** 其他游戏集合页：热门休闲游戏 + 非棋类的本地 AI 牌类/益智游戏。 */
class PopularGamesActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_popular_games)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.popularRoot)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            val base = PopularUi.dp(this, 16)
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }
        val list = findViewById<LinearLayout>(R.id.popularList)
        val dp = { v: Int -> PopularUi.dp(this, v) }
        val items = PopularUi.games + GameCatalog.casualGames.map {
            PopularUi.Item(it.id, it.name, "${it.engine} · ${it.note}")
        }
        for (item in items) {
            val tile = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = getDrawable(R.drawable.btn_action)
                setPadding(dp(14), dp(11), dp(14), dp(11))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { setMargins(dp(4), dp(4), dp(4), dp(4)) }
            }
            tile.addView(TextView(this).apply {
                text = item.name
                setTextColor(android.graphics.Color.WHITE)
                textSize = 19f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
            })
            tile.addView(TextView(this).apply {
                text = item.desc
                setTextColor(android.graphics.Color.parseColor("#FFE8D9B8"))
                textSize = 12f
                setPadding(0, dp(3), 0, 0)
            })
            tile.setOnClickListener { launch(item.id) }
            list.addView(tile)
        }
        findViewById<TextView>(R.id.btnPopularBack).setOnClickListener { finish() }
    }

    private fun launch(id: String) {
        when (id) {
            "doudizhu" -> startActivity(android.content.Intent(this, DouDiZhuLobbyActivity::class.java))
            "mahjong" -> startActivity(android.content.Intent(this, MahjongLobbyActivity::class.java))
            "blackjack" -> startActivity(android.content.Intent(this, BlackjackActivity::class.java))
            "2048" -> startActivity(android.content.Intent(this, Game2048Activity::class.java))
            "snake" -> startActivity(android.content.Intent(this, SnakeActivity::class.java))
            "minesweeper" -> startActivity(android.content.Intent(this, MinesweeperActivity::class.java))
            "tetris" -> startActivity(android.content.Intent(this, TetrisActivity::class.java))
            "spider" -> SolitaireActivity.start(this, SolitaireMode.SPIDER)
            "klondike" -> SolitaireActivity.start(this, SolitaireMode.KLONDIKE)
            "freecell" -> SolitaireActivity.start(this, SolitaireMode.FREECELL)
            "puzzle15" -> com.example.xiangqi.games.other.Puzzle15Activity.start(this)
            "sudoku" -> com.example.xiangqi.games.other.SudokuActivity.start(this)
            "guandan" -> com.example.xiangqi.games.other.GuandanActivity.start(this)
            "texas_holdem" -> com.example.xiangqi.games.other.TexasHoldemActivity.start(this)
            "mastermind" -> com.example.xiangqi.games.other.MastermindActivity.start(this)
            "sokoban" -> com.example.xiangqi.games.other.SokobanActivity.start(this)
            "uno" -> com.example.xiangqi.games.other.UnoActivity.start(this)
            "rubik3d" -> com.example.xiangqi.games.rubik3d.Rubik3DListActivity.start(this)
        }
    }
}