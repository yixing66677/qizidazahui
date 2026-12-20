package com.example.xiangqi.games.connect4

import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.MenuAction
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 四子棋主界面：连接 Connect4 完美解算器，失败时降级本地简单 AI。 */
class Connect4Activity : AppCompatActivity() {

    private lateinit var boardView: Connect4BoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: View
    private val game = Connect4GameManager()
    private lateinit var engine: Connect4Engine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_connect4)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        engine = Connect4Engine(applicationContext)
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onColumnTap = { col -> onColumnTap(col) }

        val saved = GameStore.get(this, "connect4")
        if (saved == null || !game.loadState(saved)) game.reset()

        setupButtons()
        lifecycleScope.launch { runComputerIfNeeded() }
    }

    private fun setupButtons() {
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfigDialog(true) }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showConfigDialog(false) }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel(
                hidden = setOf(MenuAction.FLIP, MenuAction.SETUP, MenuAction.SYSTEM)
            ) { handleMenuAction(it) }
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { onBack() }
        refreshBoard()
    }

    private fun showConfigDialog(isNewGame: Boolean) {
        val rows = listOf(
            OptionRow("红方（先手）", listOf("棋手", "电脑"), if (game.p1IsComputer) 1 else 0),
            OptionRow("黄方（后手）", listOf("棋手", "电脑"), if (game.p2IsComputer) 1 else 0)
        )
        dialogs.showOptionPanel(if (isNewGame) "新局" else "对局设置", rows) { sel ->
            val newP1 = sel[0].index == 1
            val newP2 = sel[1].index == 1
            if (isNewGame) {
                cancelThinking()
                game.p1IsComputer = newP1
                game.p2IsComputer = newP2
                game.reset()
            } else {
                if (newP1 != game.p1IsComputer || newP2 != game.p2IsComputer) cancelThinking()
                game.p1IsComputer = newP1
                game.p2IsComputer = newP2
            }
            persistState()
            refreshBoard()
            lifecycleScope.launch { runComputerIfNeeded() }
        }
    }

    private fun cancelThinking() {
        generation++
        if (busy) setBusy(false)
    }

    private fun onUndo() {
        if (busy) return
        if (!game.canUndo()) { toast("没有可悔棋的着法"); return }
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (busy) { toast("正在计算，请稍候"); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        if (game.result() != 0) { toast("本局已结束"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val remoteOnly = RemoteEngineClient.isEnabled(this@Connect4Activity)
            val raw = engine.bestColumn(game.history())
            // 校验列号与是否可落子；引擎返回非法/已满列时改用内置 AI，避免提示点了没反应
            val col = if (raw != null && raw in 0 until Connect4GameManager.COLS && game.dropRow(raw) >= 0) raw
                else if (remoteOnly) -1
                else withContext(Dispatchers.Default) { game.fallbackMove() }
            if (gen != generation) return@launch
            setBusy(false)
            if (col !in 0 until Connect4GameManager.COLS || game.dropRow(col) < 0) {
                if (remoteOnly) toast("后端推理失败或未返回合法着法，请检查后端服务")
                return@launch
            }
            toast("提示：建议放在第 ${col + 1} 列")
            boardView.hintColumn = col
            boardView.invalidate()
        }
    }

    private fun onBack() {
        if (dialogs.back()) return
        finish()
    }

    private fun onColumnTap(col: Int) {
        if (busy) return
        if (game.result() != 0) return
        if (game.isComputerTurn()) return
        if (!game.play(col)) return
        boardView.hintColumn = -1
        refreshBoard()
        val res = game.result()
        if (res != 0) handleResult(res) else lifecycleScope.launch { runComputerIfNeeded() }
    }

    private suspend fun runComputerIfNeeded() {
        if (busy || !game.isComputerTurn()) return
        if (game.result() != 0) { handleResult(game.result()); return }
        val gen = generation
        setBusy(true)
        while (true) {
            if (gen != generation) break
            if (!game.isComputerTurn()) break
            val res = game.result()
            if (res != 0) { handleResult(res); break }
            val remoteOnly = RemoteEngineClient.isEnabled(this@Connect4Activity)
            val col = engine.bestColumn(game.history()) ?: if (remoteOnly) -1 else withContext(Dispatchers.Default) { game.fallbackMove() }
            if (gen != generation) break
            if (col < 0) {
                if (remoteOnly) toast("后端推理失败或未返回着法，请检查后端服务")
                break
            }
            if (!game.play(col)) break
            refreshBoard()
        }
        if (gen == generation) setBusy(false)
    }

    private fun handleResult(res: Int) {
        when (res) {
            1 -> toast("红方四连获胜！")
            2 -> toast("黄方四连获胜！")
            -1 -> toast("棋盘下满，平局")
        }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.LOAD -> doLoadGame()
            MenuAction.SAVE -> {
                val name = GameSaves.save(this, "connect4", game.saveState())
                toast("已保存对局：$name")
            }
            MenuAction.RECORD -> {
                val list = game.history()
                val text = if (list.isEmpty()) "本局暂无走棋记录" else buildString {
                    list.forEachIndexed { i, c -> appendLine("${i + 1}. ${if (i % 2 == 0) "红" else "黄"} 第 ${c + 1} 列") }
                }.trimEnd()
                dialogs.showTextPanel(getString(R.string.menu_record), text)
            }
            MenuAction.ABOUT -> dialogs.showTextPanel("软件信息", "四子棋\n引擎：Pascal Pons Connect4 Solver（完美解算器），失败时降级本地 AI")
            MenuAction.EXIT -> finishAffinity()
            else -> Unit
        }
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "connect4")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "connect4", id)
            if (s != null && game.loadState(s)) {
                generation++
                busy = false
                thinkingIndicator.visibility = View.GONE
                refreshBoard()
                persistState()
                toast("已载入棋局")
                lifecycleScope.launch { runComputerIfNeeded() }
            } else toast("载入失败")
        }
    }

    private fun persistState() = GameStore.put(this, "connect4", game.saveState())

    private fun refreshBoard() {
        boardView.game = game
        boardView.invalidate()
        btnUndo.isEnabled = game.canUndo() && !busy
    }

    private fun setBusy(b: Boolean) {
        busy = b
        btnUndo.isEnabled = game.canUndo() && !busy
        thinkingIndicator.visibility = if (b) View.VISIBLE else View.GONE
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}