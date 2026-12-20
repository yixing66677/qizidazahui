package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.core.GameStore
import kotlin.random.Random

/**
 * 扫雷：经典 Windows 灰底立体格界面 + 红字计数器 + 难度预设（初级 9×9/10、中级 16×16/40、高级 30×16/99、自定义）。
 * 玩法保持经典规则：首点必安全、空白连片展开、数字提示周围雷数、插旗、点数字和弦；
 * 手机端额外提供「插旗模式」开关（也可长按插旗）以及大棋盘双指缩放/单指拖动。
 */
class MinesweeperActivity : AppCompatActivity() {

    private var cols = 9
    private var rows = 9
    private var totalMines = 10
    private var presetName = "初级"
    private var game = MinesweeperGame(cols, rows, totalMines)
    private var random = Random.Default
    private var wrongFlags = Array(rows) { BooleanArray(cols) }
    private lateinit var tvStatus: TextView
    private lateinit var tvMines: TextView
    private lateinit var tvTime: TextView
    private lateinit var btnSmiley: TextView
    private lateinit var btnFlagMode: TextView
    private lateinit var boardView: MinesweeperBoardView
    private val presetButtons = ArrayList<Triple<String, TextView, Int>>()

    private var seconds = 0
    private var flagMode = false
    private val timerHandler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            if (game.started && !game.ended) {
                seconds++
                updateCounters()
                timerHandler.postDelayed(this, 1000L)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)
        root.setBackgroundColor(Color.parseColor("#C0C0C0"))

        // 难度预设行（经典三档 + 自定义）
        val presetRow = PopularUi.row(this)
        addPreset(presetRow, "初级", 9, 9, 10)
        addPreset(presetRow, "中级", 16, 16, 40)
        addPreset(presetRow, "高级", 30, 16, 99)
        presetRow.addView(classicButton("自定义", 14f) { showCustomDialog() })
        root.addView(presetRow)

        // 经典凹槽双计数器 + 笑脸重置按钮
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bevelPanel(Color.parseColor("#C0C0C0"), inset = true)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(6), dp(2), dp(6), dp(4)) }
        }
        tvMines = ledView().also { header.addView(it, LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT)) }
        btnSmiley = TextView(this).apply {
            text = "🙂"
            textSize = 28f
            gravity = Gravity.CENTER
            background = bevelPanel(Color.parseColor("#D4D0C8"), inset = false)
            setOnClickListener { newGame() }
            layoutParams = LinearLayout.LayoutParams(dp(58), dp(46)).apply {
                setMargins(dp(10), 0, dp(10), 0)
            }
        }
        header.addView(btnSmiley)
        tvTime = ledView().also { header.addView(it, LinearLayout.LayoutParams(dp(76), LinearLayout.LayoutParams.WRAP_CONTENT)) }
        root.addView(header)

        tvStatus = PopularUi.label(this, "", 12.5f, Color.parseColor("#222222"), false)
        root.addView(tvStatus)

        boardView = MinesweeperBoardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply {
                setMargins(dp(4), dp(3), dp(4), dp(3))
            }
            onCellTap = { r, c ->
                if (flagMode) handleLongPress(r, c) else handleTap(r, c)
            }
            onCellLongPress = { r, c -> handleLongPress(r, c) }
        }
        root.addView(boardView)

        // 底部操作行：插旗模式 / 提示 / 复位视野 / 返回
        val btnRow = PopularUi.row(this)
        btnFlagMode = classicButton("模式：挖开", 14f) {
            flagMode = !flagMode
            boardView.flagMode = flagMode
            updateFlagButton()
        }
        btnRow.addView(btnFlagMode)
        btnRow.addView(classicButton("提示", 14f) { onHint() })
        btnRow.addView(classicButton("复位视野", 14f) { boardView.resetView() })
        btnRow.addView(classicButton("返回", 14f) { finish() })
        root.addView(btnRow)

        setContentView(root)
        if (!restoreState()) newGame()
    }

    private fun saveState() {
        val text = listOf(
            presetName, cols.toString(), rows.toString(), totalMines.toString(),
            seconds.toString(), if (flagMode) "1" else "0", game.saveState()
        ).joinToString("|")
        GameStore.put(this, "minesweeper", text)
    }

    private fun restoreState(): Boolean {
        val raw = GameStore.get(this, "minesweeper") ?: return false
        val p = raw.split("|", limit = 7)
        if (p.size < 7) return false
        val c = p[1].toIntOrNull() ?: return false
        val r = p[2].toIntOrNull() ?: return false
        val m = p[3].toIntOrNull() ?: return false
        val sec = p[4].toIntOrNull() ?: return false
        if (c !in 4..60 || r !in 4..60 || m !in 1 until c * r || sec < 0) return false
        val g = MinesweeperGame(c, r, m)
        if (!g.loadState(p[6])) return false
        presetName = p[0].ifBlank { "自定义" }
        cols = c; rows = r; totalMines = m; seconds = sec
        flagMode = p[5] == "1"
        game = g
        wrongFlags = Array(rows) { BooleanArray(cols) }
        refreshWrongFlags()
        boardView.flagMode = flagMode
        boardView.clearHint()
        updatePresetStyle()
        updateFlagButton()
        updateCounters()
        syncBoard(resetView = true)
        tvStatus.text = when {
            game.ended && game.won -> "全部安全格已翻出，胜利！用时 $seconds 秒"
            game.ended -> {
                val wrong = countWrongFlags()
                "踩到地雷了！游戏结束" + if (wrong > 0) "（错误旗子 $wrong 面）" else ""
            }
            game.started -> "已恢复上局 · 已翻开 ${game.revealedCount} 格 · 剩余旗子 ${game.flagsLeft} · ${seconds} 秒"
            else -> "$presetName ${cols}×${rows} · ${totalMines} 雷 · 长按或切到「插旗」标雷 · 点数字和弦"
        }
        startTimerIfNeeded()
        return true
    }

    private fun addPreset(row: LinearLayout, name: String, c: Int, r: Int, m: Int) {
        val btn = classicButton(name, 14f) {
            presetName = name; cols = c; rows = r; totalMines = m
            newGame()
        }
        row.addView(btn)
        presetButtons.add(Triple(name, btn, 0))
    }

    private fun updateFlagButton() {
        btnFlagMode.text = if (flagMode) "模式：插旗" else "模式：挖开"
        btnFlagMode.setTextColor(if (flagMode) Color.parseColor("#B71C1C") else Color.parseColor("#111111"))
    }

    private fun updatePresetStyle() {
        for ((name, btn, _) in presetButtons) {
            val active = name == presetName
            btn.background = bevelPanel(if (active) Color.parseColor("#B8D2F0") else Color.parseColor("#D4D0C8"), inset = false)
            val lp = btn.layoutParams as LinearLayout.LayoutParams
            lp.setMargins(dp(2), dp(2), dp(2), dp(2))
            btn.layoutParams = lp
            btn.setTextColor(Color.parseColor("#111111"))
        }
    }

    private fun dp(v: Int): Int = PopularUi.dp(this, v)

    private fun bevelPanel(color: Int, inset: Boolean): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        setColor(color)
        cornerRadius = dp(2).toFloat()
        setStroke(dp(2), Color.parseColor(if (inset) "#808080" else "#F4F4F4"))
    }

    private fun classicButton(text: String, sizeSp: Float, onClick: () -> Unit): TextView =
        PopularUi.button(this, text, sizeSp, onClick).apply {
            setTextColor(Color.parseColor("#111111"))
            background = bevelPanel(Color.parseColor("#D4D0C8"), inset = false)
            typeface = Typeface.DEFAULT_BOLD
        }

    private fun ledView(): TextView = TextView(this).apply {
        text = "000"
        textSize = 23f
        gravity = Gravity.CENTER
        setTextColor(Color.parseColor("#FF2A1A"))
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#1A0000"))
            cornerRadius = dp(2).toFloat()
            setStroke(dp(2), Color.parseColor("#6E6E6E"))
        }
        setPadding(dp(6), dp(4), dp(6), dp(4))
    }

    private fun showCustomDialog() {
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(8), dp(24), dp(4))
        }
        fun edit(label: String, value: Int): EditText {
            ll.addView(TextView(this).apply {
                text = label; textSize = 14f; setPadding(0, dp(6), 0, dp(2))
            })
            val e = EditText(this).apply {
                inputType = InputType.TYPE_CLASS_NUMBER
                setText(value.toString())
                textSize = 16f
                isSingleLine = true
            }
            ll.addView(e)
            return e
        }
        val ew = edit("宽度（列，4~60）", cols)
        val eh = edit("高度（行，4~60）", rows)
        val em = edit("地雷数量", totalMines)
        ll.addView(TextView(this).apply {
            text = "大棋盘可用双指缩放、单指拖动，点「复位视野」恢复默认视图；首点保证安全并尽量展开一片。"
            textSize = 12f
            setTextColor(Color.parseColor("#555555"))
            setPadding(0, dp(6), 0, 0)
        })
        val scroll = ScrollView(this).apply { addView(ll) }
        val dialog = AlertDialog.Builder(this)
            .setTitle("自定义扫雷棋盘")
            .setView(scroll)
            .setPositiveButton("开始", null)
            .setNegativeButton("取消", null)
            .create()
        dialog.show()
        // 校验失败时保持弹窗不关闭，避免输入被悄悄改写或丢失
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val w = ew.text.toString().toIntOrNull()
            val h = eh.text.toString().toIntOrNull()
            val m = em.text.toString().toIntOrNull()
            if (w == null || w !in 4..60 || h == null || h !in 4..60) {
                Toast.makeText(this, "宽高必须是 4~60 的整数", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val maxMines = w * h - 1
            if (m == null || m !in 1..maxMines) {
                Toast.makeText(this, "当前 ${w}×${h} 棋盘地雷数必须是 1~$maxMines", Toast.LENGTH_LONG).show()
                return@setOnClickListener
            }
            presetName = "自定义"
            cols = w; rows = h; totalMines = m
            dialog.dismiss()
            newGame()
        }
    }

    private fun newGame() {
        timerHandler.removeCallbacks(ticker)
        seconds = 0
        game = MinesweeperGame(cols, rows, totalMines)
        wrongFlags = Array(rows) { BooleanArray(cols) }
        boardView.clearHint()
        boardView.flagMode = flagMode
        tvStatus.text = "$presetName ${cols}×${rows} · ${totalMines} 雷 · 长按或切到「插旗」标雷 · 点数字和弦"
        updatePresetStyle()
        updateFlagButton()
        updateCounters()
        syncBoard(resetView = true)
        saveState()
    }

    private fun updateCounters() {
        tvMines.text = "%03d".format(game.flagsLeft.coerceIn(0, 999))
        tvTime.text = "%03d".format(seconds.coerceIn(0, 999))
        btnSmiley.text = when {
            game.ended && game.won -> "😎"
            game.ended -> "😵"
            else -> "🙂"
        }
    }

    private fun startTimerIfNeeded() {
        timerHandler.removeCallbacks(ticker)
        if (game.started && !game.ended) timerHandler.postDelayed(ticker, 1000L)
    }

    private fun onHint() {
        val rec = MinesweeperHint.recommend(game)
        if (rec == null) {
            tvStatus.text = if (game.ended) "本局已结束，点「重开」再来一局" else "当前没有可提示的格子"
            Toast.makeText(this, tvStatus.text, Toast.LENGTH_SHORT).show()
            return
        }
        boardView.showHint(rec.r, rec.c)
        tvStatus.text = rec.message
        Toast.makeText(this, rec.message, Toast.LENGTH_LONG).show()
    }

    private fun handleTap(r: Int, c: Int) {
        if (game.ended) return
        boardView.clearHint()
        val wasRevealed = game.revealed[r][c]
        val changed = game.tap(r, c, random)
        if (!changed) return
        startTimerIfNeeded()
        when {
            game.ended && game.won -> {
                timerHandler.removeCallbacks(ticker)
                refreshWrongFlags()
                tvStatus.text = "全部安全格已翻出，胜利！用时 ${seconds} 秒"
                updateCounters()
                syncBoard(resetView = false)
            }
            game.ended -> {
                timerHandler.removeCallbacks(ticker)
                refreshWrongFlags()
                val wrong = countWrongFlags()
                tvStatus.text = "踩到地雷了！游戏结束" + if (wrong > 0) "（错误旗子 $wrong 面）" else ""
                updateCounters()
                syncBoard(resetView = false)
            }
            else -> {
                refreshWrongFlags()
                val hint = if (wasRevealed) "已和弦展开" else "已翻开 ${game.revealedCount} 格"
                tvStatus.text = "$hint · 剩余旗子 ${game.flagsLeft} · ${seconds} 秒"
                updateCounters()
                syncBoard(resetView = false)
            }
        }
        saveState()
    }

    private fun handleLongPress(r: Int, c: Int) {
        if (game.ended) return
        if (game.toggleFlag(r, c)) {
            boardView.clearHint()
            tvStatus.text = "已翻开 ${game.revealedCount} 格 · 剩余旗子 ${game.flagsLeft}"
            updateCounters()
            syncBoard(resetView = false)
            saveState()
        }
    }

    private fun refreshWrongFlags() {
        for (r in 0 until rows) for (c in 0 until cols) {
            wrongFlags[r][c] = game.ended && game.flagged[r][c] && !game.mine[r][c]
        }
    }

    private fun countWrongFlags(): Int {
        var n = 0
        for (r in 0 until rows) for (c in 0 until cols) if (wrongFlags[r][c]) n++
        return n
    }

    private fun syncBoard(resetView: Boolean) {
        boardView.setBoard(
            game.cols, game.rows, game.mine, game.revealed, game.flagged,
            resetView = resetView,
            explodedR = game.explodedR,
            explodedC = game.explodedC,
            wrongFlags = wrongFlags
        )
    }

    override fun onPause() {
        saveState()
        super.onPause()
        timerHandler.removeCallbacks(ticker)
    }

    override fun onResume() {
        super.onResume()
        startTimerIfNeeded()
    }
}