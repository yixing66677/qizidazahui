package com.example.xiangqi.games.reversi

import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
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
import com.example.xiangqi.core.engine.EdaxEngine
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.PlayLevel
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.labelForDepth
import kotlinx.coroutines.launch

/**
 * 黑白棋主界面：棋盘 + ReversiGameManager + Edax(EdaxEngine) + DialogManager。
 * 交互范式参考象棋/五子棋；电脑走子与提示都用 Edax（init+play+go 精确同步、无偏离），
 * 引擎失败时兜底选一个合法落点。
 */
class ReversiActivity : AppCompatActivity() {

    private lateinit var boardView: ReversiBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: android.view.View
    private lateinit var editBarScroll: HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private var editBrush: Char = ReversiRule.BLACK
    private var editBackup: String? = null

    private val game = ReversiGameManager()
    private lateinit var engine: EdaxEngine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reversi)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        editBarScroll = findViewById(R.id.editBarScroll)
        editBar = findViewById(R.id.editBar)

        engine = EdaxEngine(
            applicationContext,
            EngineProcess("libedax.so", listOf("eval.dat"), "reversi"),
            logTag = "ReversiEngine"
        )
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onPointTap = { r, c -> onPointTap(r, c) }

        boardView.flipped = getSharedPreferences("reversi", MODE_PRIVATE).getBoolean("flipped", false)
        val saved = GameStore.get(this, "reversi")
        if (saved == null || !game.loadState(saved)) game.reset()
        boardView.board = game.board

        setupButtons()

        lifecycleScope.launch {
            engine.start()
            if (!engine.isRunning()) toast("Edax 引擎启动失败")
        }
    }

    private fun setupButtons() {
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showNewGameDialog() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else showMenuDialog()
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { onBack() }
        refreshBoard()
    }

    // ---------------- 弹窗 ----------------

    private fun showNewGameDialog() {
        val rows = listOf(
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_new_game), rows) { applyNewGameConfig(it) }
    }

    private fun cancelThinking() {
        generation++
        if (busy) {
            engine.cancelThink()
            setBusy(false)
        }
    }

    private fun applyNewGameConfig(rows: List<OptionRow>) {
        cancelThinking()
        game.blackIsComputer = rows[0].index == 1
        game.whiteIsComputer = rows[1].index == 1
        game.computerDepth = rows[2].levelDepth
        game.reset()
        refreshBoard()
        runComputerIfNeeded()
    }

    private fun showSettingsDialog() {
        val rows = listOf(
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.label_hint_level), isLevel = true,
                levelDepth = game.hintDepth, levelLabel = labelForDepth(this, game.hintDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_settings), rows) { sel ->
            val newBlack = sel[0].index == 1
            val newWhite = sel[1].index == 1
            val newDepth = sel[2].levelDepth
            val aiChanged = newBlack != game.blackIsComputer ||
                newWhite != game.whiteIsComputer ||
                newDepth != game.computerDepth
            if (aiChanged) cancelThinking()
            game.blackIsComputer = newBlack
            game.whiteIsComputer = newWhite
            game.computerDepth = newDepth
            game.hintDepth = sel[3].levelDepth
            persistState()
            refreshBoard()
            runComputerIfNeeded()
        }
    }

    private fun showMenuDialog() = dialogs.showMenuPanel { handleMenuAction(it) }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> {
                boardView.flipped = !boardView.flipped
                getSharedPreferences("reversi", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
            }
            MenuAction.LOAD -> doLoadGame()
            MenuAction.SAVE -> doSaveGame()
            MenuAction.SETUP -> enterEditMode()
            MenuAction.RECORD -> showRecordText()
            MenuAction.SYSTEM -> dialogs.showSystemSettingsPanel(
                engine.currentThreads(),
                Runtime.getRuntime().availableProcessors(),
                1,
                onPickThreads = { n ->
                    engine.setThreads(n)
                    lifecycleScope.launch {
                        setBusy(true)
                        engine.restart()
                        setBusy(false)
                        toast("线程数已设为 $n，引擎已重启生效")
                    }
                },
                onPickMultiPV = {},
                showMultiPV = false
            )
            MenuAction.ABOUT -> showAbout()
            MenuAction.EXIT -> doExit()
            }
    }

    private fun showRecordText() {
        val list = game.moveList()
        val text = if (list.isEmpty()) "本局暂无走棋记录" else buildString {
            list.forEachIndexed { i, m ->
                val side = if (i % 2 == 0) "黑" else "白"
                appendLine("${i + 1}. $side ${ReversiRule.moveToEdax(m)}")
            }
        }.trimEnd()
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveGame() {
        val name = GameSaves.save(this, "reversi", game.saveState())
        toast("已保存对局：$name")
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "reversi")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "reversi", id)
            if (s != null && game.loadState(s)) {
                cancelThinking()
                editBarScroll.visibility = android.view.View.GONE
                refreshBoard()
                persistState()
                toast("已载入棋局")
                runComputerIfNeeded()
            } else {
                toast("载入失败")
            }
        }
    }

    private fun showAbout() {
        val info = buildString {
            appendLine("黑白棋（Edax）")
            appendLine("引擎：${engine.engineName()}，协议 -edax")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
            appendLine("Edax 为 GPLv3 开源引擎，仅供学习自用。")
        }
        dialogs.showTextPanel(getString(R.string.menu_about), info)
    }

    private fun doExit() {
        engine.shutdownSync()
        engine.destroyScope()
        finishAffinity()
    }

    // ---------------- 悔棋 / 提示 / 返回 ----------------

    private fun onUndo() {
        if (busy || game.editMode) return
        if (!game.canUndo()) {
            toast("没有可悔棋的着法")
            return
        }
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (busy || game.editMode) return
        if (game.isComputerTurn()) {
            toast("轮到电脑，无需提示")
            return
        }
        if (game.result() != ReversiResult.Playing) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val raw = engine.think(game.edaxCommands(), PlayLevel.MoveTime(edaxMs(game.hintDepth)))
            if (gen != generation) return@launch
            var mv = raw?.let { ReversiRule.parseEdaxMove(it) }
            if (mv == null || !game.canPlay(mv.row, mv.col)) mv = game.legalTargets().firstOrNull()
            setBusy(false)
            if (mv == null) return@launch
            toast("提示：${ReversiRule.moveToEdax(mv)}")
            doHumanMove(mv.row, mv.col)
        }
    }

    private fun onBack() {
        if (dialogs.back()) return
        if (game.editMode) {
            exitEditMode(cancel = true)
            runComputerIfNeeded()
            return
        }
        finish()
    }

    // ---------------- 走子交互 ----------------

    private fun onPointTap(row: Int, col: Int) {
        if (game.editMode) {
            handleEditTap(row, col)
            return
        }
        if (busy) return
        if (game.result() != ReversiResult.Playing) return
        if (game.isComputerTurn()) return
        if (!game.canPlay(row, col)) return
        doHumanMove(row, col)
    }

    private fun doHumanMove(row: Int, col: Int) {
        if (!game.play(row, col)) return
        refreshBoard()
        val result = game.result()
        if (result != ReversiResult.Playing) handleResult(result) else runComputerIfNeeded()
    }

    // ---------------- 电脑走棋 ----------------

    private fun runComputerIfNeeded() {
        if (busy || game.editMode) return
        if (game.result() != ReversiResult.Playing) {
            handleResult(game.result())
            return
        }
        if (game.turn == ' ' || !game.isComputerTurn()) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break
                if (game.result() != ReversiResult.Playing) {
                    handleResult(game.result())
                    break
                }
                if (game.turn == ' ') break
                if (!game.isComputerTurn()) break
                val raw = engine.think(game.edaxCommands(), PlayLevel.MoveTime(edaxMs(game.computerDepth)))
                var mv = raw?.let { ReversiRule.parseEdaxMove(it) }
                if (mv == null || !game.canPlay(mv.row, mv.col)) mv = game.legalTargets().firstOrNull()
                if (gen != generation || mv == null) break
                if (!game.play(mv.row, mv.col)) break
                refreshBoard()
            }
            if (gen == generation) setBusy(false)
        }
    }

    private fun handleResult(result: ReversiResult) {
        val msg = when (result) {
            is ReversiResult.Win -> (if (result.blackWins) "黑方" else "白方") + "获胜！"
            ReversiResult.Draw -> "平局"
            else -> return
        }
        toast(msg)
    }

    // ---------------- 摆设棋局 ----------------

    private fun enterEditMode() {
        cancelThinking()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = ReversiRule.BLACK
        boardView.hintMove = null
        buildEditBar()
        editBarScroll.visibility = android.view.View.VISIBLE
        btnUndo.isEnabled = false
        toast("摆局模式：选黑白子点棋盘放置，选“擦”移除")
    }

    private fun exitEditMode(cancel: Boolean = false) {
        if (game.editMode) {
            game.editMode = false
            if (cancel) {
                val backup = editBackup
                if (backup != null) game.loadState(backup)
                persistState()
            }
            editBackup = null
            refreshBoard()
        }
        editBarScroll.visibility = android.view.View.GONE
    }

    private fun finishSetup() {
        val blackToMove = game.turn == ReversiRule.BLACK
        cancelThinking()
        exitEditMode(cancel = false)
        game.setPosition(game.board, blackToMove)
        refreshBoard()
        toast(when (game.turn) {
            ReversiRule.BLACK -> "摆局完成，黑方先行"
            ReversiRule.WHITE -> "摆局完成，白方先行"
            else -> "摆局完成"
        })
        runComputerIfNeeded()
    }

    private fun handleEditTap(row: Int, col: Int) {
        game.editPlace(row, col, editBrush)
        boardView.board = game.board
        boardView.invalidate()
    }

    private fun buildEditBar() {
        editBar.removeAllViews()
        editBar.addView(editPieceButton(ReversiRule.BLACK, "●"))
        editBar.addView(editPieceButton(ReversiRule.WHITE, "○"))
        editBar.addView(editToolButton("擦") { editBrush = ReversiRule.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.board = game.board; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun editPieceButton(side: Char, glyph: String): TextView {
        return TextView(this).apply {
            text = glyph
            setTextColor(if (side == ReversiRule.BLACK) 0xFF111111.toInt() else 0xFFF5F5F5.toInt())
            textSize = 26f
            gravity = Gravity.CENTER
            setBackgroundColor(if (side == ReversiRule.BLACK) 0xFFDDDDDD.toInt() else 0xFF444444.toInt())
            val m = (resources.displayMetrics.density * 4).toInt()
            layoutParams = LinearLayout.LayoutParams(wrapPx(), wrapPx()).apply { setMargins(m, m, m, m) }
            setOnClickListener { editBrush = side }
        }
    }

    private fun editToolButton(label: String, onClick: () -> Unit): TextView {
        return TextView(this).apply {
            text = label
            setTextColor(0xFFFFFFFF.toInt())
            textSize = 18f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.btn_action)
            val m = (resources.displayMetrics.density * 4).toInt()
            layoutParams = LinearLayout.LayoutParams(wrapPx(), wrapPx()).apply { setMargins(m, m, m, m) }
            setPadding(m, m * 2, m, m * 2)
            setOnClickListener { onClick() }
        }
    }

    private fun wrapPx(): Int = (resources.displayMetrics.density * 48).toInt()

    /** 水平深度 → Edax 每手时间(ms)。 */
    private fun edaxMs(depth: Int): Long = when {
        depth <= 6 -> 500L
        depth <= 10 -> 1000L
        depth <= 14 -> 2000L
        depth <= 18 -> 4000L
        depth <= 24 -> 8000L
        else -> 15000L
    }

    // ---------------- 刷新 ----------------

    private fun persistState() {
        if (game.editMode) return
        GameStore.put(this, "reversi", game.saveState())
    }

    private fun refreshBoard() {
        boardView.board = game.board
        boardView.lastMove = game.lastMove
        boardView.legalTargets = if (busy || game.editMode) emptyList() else game.legalTargets()
        boardView.hintMove = null
        boardView.invalidate()
        btnUndo.isEnabled = game.canUndo() && !busy && !game.editMode
    }

    private fun setBusy(b: Boolean) {
        busy = b
        btnUndo.isEnabled = game.canUndo() && !busy && !game.editMode
        thinkingIndicator.visibility = if (b) android.view.View.VISIBLE else android.view.View.GONE
        if (!b) boardView.legalTargets = game.legalTargets()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        engine.shutdownSync()
        engine.destroyScope()
    }
}
