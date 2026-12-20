package com.example.xiangqi.games.popular

import android.annotation.SuppressLint
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.MotionEvent
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore
import kotlin.math.abs
import kotlin.random.Random

/** 2048：4×4 合并数字，支持滑动和方向按钮。 */
class Game2048Activity : AppCompatActivity() {

    private var grid = Array(4) { IntArray(4) }
    private var score = 0
    private var won = false
    private lateinit var cells: Array<Array<TextView>>
    private lateinit var tvScore: TextView
    private lateinit var tvStatus: TextView
    private var downX = 0f
    private var downY = 0f
    private var hintDir = -1
    private lateinit var dirBtns: Array<TextView>
    private val dirLabels = arrayOf("←", "↑", "→", "↓")

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)
        tvScore = PopularUi.label(this, "", 17f, Color.WHITE, true)
        tvStatus = PopularUi.label(this, "", 15f, Color.parseColor("#FFE8D9B8"))
        root.addView(tvScore); root.addView(tvStatus)

        val gridBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(PopularUi.dp(this@Game2048Activity, 6), PopularUi.dp(this@Game2048Activity, 6),
                    PopularUi.dp(this@Game2048Activity, 6), PopularUi.dp(this@Game2048Activity, 6))
            }
            setBackgroundColor(Color.parseColor("#8D6E63"))
            setPadding(PopularUi.dp(this@Game2048Activity, 5), PopularUi.dp(this@Game2048Activity, 5),
                PopularUi.dp(this@Game2048Activity, 5), PopularUi.dp(this@Game2048Activity, 5))
        }
        cells = Array(4) { r ->
            Array(4) { c ->
                val tv = TextView(this).apply {
                    textSize = 26f
                    gravity = Gravity.CENTER
                    setTypeface(typeface, Typeface.BOLD)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
                        setMargins(PopularUi.dp(this@Game2048Activity, 4), PopularUi.dp(this@Game2048Activity, 4),
                            PopularUi.dp(this@Game2048Activity, 4), PopularUi.dp(this@Game2048Activity, 4))
                    }
                }
                tv
            }
        }
        for (r in 0..3) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            }
            for (c in 0..3) row.addView(cells[r][c])
            gridBox.addView(row)
        }
        gridBox.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downX = e.x; downY = e.y }
                MotionEvent.ACTION_UP -> {
                    val dx = e.x - downX; val dy = e.y - downY
                    if (maxOfPx(abs(dx), abs(dy)) > 60f) {
                        if (abs(dx) > abs(dy)) move(if (dx > 0) 2 else 0) else move(if (dy > 0) 3 else 1)
                    }
                }
            }
            true
        }
        root.addView(gridBox)

        val row = PopularUi.row(this)
        val bLeft = PopularUi.button(this, "←") { move(0) }
        val bUp = PopularUi.button(this, "↑") { move(1) }
        val bDown = PopularUi.button(this, "↓") { move(3) }
        val bRight = PopularUi.button(this, "→") { move(2) }
        row.addView(bLeft); row.addView(bUp); row.addView(bDown); row.addView(bRight)
        root.addView(row)
        dirBtns = arrayOf(bLeft, bUp, bRight, bDown)
        val row2 = PopularUi.row(this)
        row2.addView(PopularUi.button(this, "重开") { newGame() })
        row2.addView(PopularUi.button(this, "提示") { onHint() })
        root.addView(row2)

        setContentView(root)
        if (!restoreState()) newGame()
    }

    private fun saveState() {
        val board = grid.joinToString(";") { row -> row.joinToString(",") }
        GameStore.put(this, "2048", "$score|${if (won) 1 else 0}|$board")
    }

    private fun restoreState(): Boolean {
        val s = GameStore.get(this, "2048") ?: return false
        val parts = s.split("|")
        if (parts.size != 3) return false
        val sc = parts[0].toIntOrNull() ?: return false
        val w = parts[1].toIntOrNull() ?: return false
        val rowsData = parts[2].split(";")
        if (rowsData.size != 4) return false
        val g = Array(4) { r ->
            val vals = rowsData[r].split(",").map { it.toIntOrNull() ?: return false }
            if (vals.size != 4) return false
            vals.toIntArray()
        }
        if (g.any { row -> row.any { it < 0 } }) return false
        grid = g
        score = sc
        won = w == 1
        hintDir = -1
        renderDirButtons()
        refresh()
        return true
    }

    override fun onPause() {
        super.onPause()
        saveState()
    }

    private fun maxOfPx(a: Float, b: Float): Float = if (a > b) a else b

    private fun renderDirButtons() {
        for (d in 0..3) dirBtns[d].text = if (d == hintDir) "★${dirLabels[d]}" else dirLabels[d]
    }

    private fun onHint() {
        if (isGameOver()) {
            val msg = "游戏已结束，点「重开」再来一局"
            tvStatus.text = msg
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        val dir = Game2048Ai.bestDirection(grid)
        if (dir < 0) {
            val msg = "当前没有可合并或可移动的方向"
            tvStatus.text = msg
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
            return
        }
        hintDir = dir
        renderDirButtons()
        val msg = "提示：建议向 ${Game2048Ai.directionName(dir)} 滑动（★ 标出的方向）"
        tvStatus.text = msg
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun newGame() {
        grid = Array(4) { IntArray(4) }
        score = 0; won = false
        hintDir = -1
        if (::dirBtns.isInitialized) renderDirButtons()
        spawn(); spawn()
        refresh()
        saveState()
    }

    private fun spawn() {
        val empty = ArrayList<Pair<Int, Int>>()
        for (r in 0..3) for (c in 0..3) if (grid[r][c] == 0) empty.add(r to c)
        if (empty.isEmpty()) return
        val (r, c) = empty.random(Random.Default)
        grid[r][c] = if (Random.nextInt(10) == 0) 4 else 2
    }

    private fun collapse(vals: List<Int>): Pair<IntArray, Int> {
        val nz = vals.filter { it != 0 }.toMutableList()
        val out = ArrayList<Int>()
        var gain = 0
        var i = 0
        while (i < nz.size) {
            if (i + 1 < nz.size && nz[i] == nz[i + 1]) {
                val v = nz[i] * 2
                out.add(v); gain += v
                if (v == 2048) won = true
                i += 2
            } else {
                out.add(nz[i]); i++
            }
        }
        while (out.size < 4) out.add(0)
        return out.toIntArray() to gain
    }

    private fun move(dir: Int) {
        val before = Array(4) { grid[it].clone() }
        var gain = 0
        for (i in 0..3) {
            val coords = ArrayList<Pair<Int, Int>>()
            when (dir) {
                0 -> for (j in 0..3) coords.add(i to j)
                2 -> for (j in 3 downTo 0) coords.add(i to j)
                1 -> for (j in 0..3) coords.add(j to i)
                else -> for (j in 3 downTo 0) coords.add(j to i)
            }
            val vals = coords.map { grid[it.first][it.second] }
            val (res, g) = collapse(vals)
            gain += g
            for (k in 0..3) grid[coords[k].first][coords[k].second] = res[k]
        }
        var changed = false
        for (r in 0..3) for (c in 0..3) if (grid[r][c] != before[r][c]) changed = true
        if (!changed) return
        hintDir = -1
        renderDirButtons()
        score += gain
        spawn()
        refresh()
        saveState()
        if (won) {
            won = false
            Toast.makeText(this, "达到 2048！你赢了！", Toast.LENGTH_LONG).show()
        } else if (isGameOver()) {
            Toast.makeText(this, "无法移动，游戏结束", Toast.LENGTH_LONG).show()
        }
    }

    private fun isGameOver(): Boolean {
        for (r in 0..3) for (c in 0..3) {
            if (grid[r][c] == 0) return false
            if (r < 3 && grid[r][c] == grid[r + 1][c]) return false
            if (c < 3 && grid[r][c] == grid[r][c + 1]) return false
        }
        return true
    }

    @SuppressLint("SetTextI18n")
    private fun refresh() {
        tvScore.text = "分数：$score"
        tvStatus.text = if (isGameOver()) "游戏结束，点「重开」再来" else "滑动或点方向按钮合并相同数字"
        for (r in 0..3) for (c in 0..3) {
            val v = grid[r][c]
            val tv = cells[r][c]
            tv.text = if (v == 0) "" else v.toString()
            tv.setBackgroundColor(tileColor(v))
            tv.setTextColor(if (v <= 4) Color.parseColor("#776E65") else Color.parseColor("#FFF8E1"))
            tv.textSize = when {
                v >= 1024 -> 18f
                v >= 128 -> 21f
                else -> 27f
            }
        }
    }

    private fun tileColor(v: Int): Int = when (v) {
        0 -> Color.parseColor("#CDC1B4")
        2 -> Color.parseColor("#EEE4DA")
        4 -> Color.parseColor("#EDE0C8")
        8 -> Color.parseColor("#F2B179")
        16 -> Color.parseColor("#F59563")
        32 -> Color.parseColor("#F67C5F")
        64 -> Color.parseColor("#F65E3B")
        128 -> Color.parseColor("#EDCF72")
        256 -> Color.parseColor("#EDCC61")
        512 -> Color.parseColor("#EDC850")
        1024 -> Color.parseColor("#EDC53F")
        2048 -> Color.parseColor("#EDC22E")
        else -> Color.parseColor("#3C3A32")
    }
}