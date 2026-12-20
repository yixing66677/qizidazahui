package com.example.xiangqi.games.connect6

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
import com.example.xiangqi.games.gomoku.GomokuBoardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 六子棋界面：19 路棋盘，Cloudict 引擎。 */
class Connect6Activity : AppCompatActivity() {

    private lateinit var boardView: GomokuBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: View
    private val game = Connect6GameManager()
    private lateinit var engine: Connect6Engine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_connect6)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        engine = Connect6Engine(applicationContext)
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onPointTap = { r, c -> onPointTap(r, c) }
        boardView.flipped = getSharedPreferences("connect6", MODE_PRIVATE).getBoolean("flipped", false)

        val saved = GameStore.get(this, "connect6")
        if (saved == null || !game.loadState(saved)) game.reset()

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfigDialog(true) }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showConfigDialog(false) }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel(
                hidden = setOf(MenuAction.SETUP, MenuAction.SYSTEM)
            ) { handleMenuAction(it) }
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        refreshBoard()
        lifecycleScope.launch { runComputerIfNeeded(generation) }
    }

    private fun showConfigDialog(isNewGame: Boolean) {
        val rows = listOf(
            OptionRow("黑方（先手）", listOf("棋手", "电脑"), if (game.blackIsComputer) 1 else 0),
            OptionRow("白方（后手）", listOf("棋手", "电脑"), if (game.whiteIsComputer) 1 else 0)
        )
        dialogs.showOptionPanel(if (isNewGame) "新局" else "对局设置", rows) { sel ->
            val newBlack = sel[0].index == 1
            val newWhite = sel[1].index == 1
            if (isNewGame) {
                cancelThinking()
                game.blackIsComputer = newBlack
                game.whiteIsComputer = newWhite
                game.reset()
            } else {
                if (newBlack != game.blackIsComputer || newWhite != game.whiteIsComputer) cancelThinking()
                game.blackIsComputer = newBlack
                game.whiteIsComputer = newWhite
            }
            persistState()
            refreshBoard()
            val gen = generation
            lifecycleScope.launch { runComputerIfNeeded(gen) }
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
        if (game.winner() != null) { toast("本局已结束"); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val side = game.turn
            val remoteOnly = RemoteEngineClient.isEnabled(this@Connect6Activity)
            val engineMoves = engine.bestMoves(side == Connect6GameManager.BLACK, game.stonesOf('X'), game.stonesOf('O'))
            if (gen != generation) return@launch
            var hintMoves = Connect6Hint.sanitize(engineMoves, game)
            if (hintMoves.isEmpty() && !remoteOnly) {
                val fallback = withContext(Dispatchers.Default) { game.fallbackMoves() }
                if (gen != generation) return@launch
                hintMoves = Connect6Hint.sanitize(fallback, game)
            }
            setBusy(false)
            if (hintMoves.isEmpty()) {
                if (remoteOnly) toast("后端推理失败或未返回合法着法，请检查后端服务")
                else toast("暂时没有可提示的合法落点")
                return@launch
            }
            boardView.hintMoves = hintMoves
            boardView.invalidate()
            toast("提示：建议下在 ${Connect6Hint.describe(hintMoves)}")
        }
    }

    private fun onPointTap(row: Int, col: Int) {
        if (busy) return
        if (game.winner() != null) return
        if (game.isComputerTurn()) return
        val prevHints = boardView.hintMoves
        val prevTurn = game.turn
        if (!game.play(row, col)) return
        // 一回合两子：只下掉提示的第一手时，保留第二手提示；换手/获胜/悔棋/新局则清空
        val keepHints = if (game.winner() == null && game.turn == prevTurn && game.remaining > 0) {
            Connect6Hint.sanitize(prevHints.filter { it != (row to col) }, game)
        } else emptyList()
        refreshBoard(keepHints)
        val w = game.winner()
        if (w != null) { handleWin(w); return }
        if (game.isBoardFull()) { toast("棋盘下满，平局"); return }
        if (game.isComputerTurn()) lifecycleScope.launch { runComputerIfNeeded(generation) }
    }

    private suspend fun runComputerIfNeeded(gen: Int) {
        if (gen != generation) return
        if (busy || !game.isComputerTurn() || game.winner() != null) return
        setBusy(true)
        while (gen == generation) {
            if (!game.isComputerTurn()) break
            if (game.winner() != null) break
            val side = game.turn
            val res = engine.bestMoves(side == Connect6GameManager.BLACK, game.stonesOf('X'), game.stonesOf('O'))
                ?: emptyList()
            val remoteOnly = RemoteEngineClient.isEnabled(this@Connect6Activity)
            var placed = false
            for (p in res) {
                if (gen != generation) break
                if (!game.isComputerTurn()) break
                if (!game.canPlace(p.first, p.second)) continue
                game.play(p.first, p.second)
                placed = true
                refreshBoard()
                val w = game.winner()
                if (w != null) { handleWin(w); break }
            }
            if (gen != generation) break
            if (game.winner() != null) break
            if (!placed) {
                if (remoteOnly) {
                    toast("后端推理失败或未返回着法，请检查后端服务")
                    break
                }
                val fbs = withContext(Dispatchers.Default) { game.fallbackMoves() }
                if (fbs.isEmpty()) break
                for (fb in fbs) {
                    if (!game.isComputerTurn()) break
                    if (!game.canPlace(fb.first, fb.second)) continue
                    game.play(fb.first, fb.second)
                    refreshBoard()
                    val w = game.winner()
                    if (w != null) { handleWin(w); break }
                }
            }
            if (game.isBoardFull()) { toast("棋盘下满，平局"); break }
        }
        if (gen == generation) setBusy(false)
    }

    private fun handleWin(w: Char) {
        toast(if (w == Connect6GameManager.BLACK) "黑方六连获胜！" else "白方六连获胜！")
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> {
                boardView.flipped = !boardView.flipped
                getSharedPreferences("connect6", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
                boardView.invalidate()
            }
            MenuAction.SAVE -> {
                val name = GameSaves.save(this, "connect6", game.saveState())
                toast("已保存对局：$name")
            }
            MenuAction.LOAD -> doLoadGame()
            MenuAction.RECORD -> {
                val list = game.history()
                val text = if (list.isEmpty()) "本局暂无走棋记录" else
                    list.mapIndexed { i, m ->
                        "${i + 1}. ${if (m.second == 'X') "黑" else "白"} (${m.first.first + 1},${m.first.second + 1})"
                    }.joinToString("\n")
                dialogs.showTextPanel(getString(R.string.menu_record), text)
            }
            MenuAction.ABOUT -> dialogs.showTextPanel("软件信息", "六子棋\n引擎：Cloudict（Connect6，每手两子）")
            MenuAction.EXIT -> finishAffinity()
            else -> Unit
        }
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "connect6")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "connect6", id)
            if (s != null && game.loadState(s)) {
                generation++
                busy = false
                thinkingIndicator.visibility = View.GONE
                refreshBoard()
                persistState()
                toast("已载入棋局")
                lifecycleScope.launch { runComputerIfNeeded(generation) }
            } else toast("载入失败")
        }
    }

    private fun persistState() = GameStore.put(this, "connect6", game.saveState())

    private fun refreshBoard(hintMoves: List<Pair<Int, Int>> = emptyList()) {
        boardView.board = game.board
        boardView.lastMove = game.lastMove
        boardView.hintMove = null
        boardView.hintMoves = hintMoves
        boardView.invalidate()
        btnUndo.isEnabled = game.canUndo() && !busy
    }

    private fun setBusy(b: Boolean) {
        busy = b
        thinkingIndicator.visibility = if (b) View.VISIBLE else View.GONE
        btnUndo.isEnabled = game.canUndo() && !busy
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
}