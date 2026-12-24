package com.example.xiangqi.games.shogi

import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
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
import com.example.xiangqi.EngineLevel
import com.example.xiangqi.MenuAction
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.core.engine.PlayLevel
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.UciEngine
import com.example.xiangqi.labelForDepth
import com.example.xiangqi.online.OnlineGame
import com.example.xiangqi.online.OnlineGameController
import com.example.xiangqi.online.OnlineSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 将棋主界面：ShogiBoardView(含持子盘) + ShogiGameManager + 引擎(UciEngine, USI) + DialogManager。
 * ARM64 使用 YaneuraOu；x86_64 使用 Fairy-Stockfish + 将棋 NNUE 权重。
 * 交互：点己方棋子→高亮合法点→点目标(可选成子弹框)；点持子→打入；电脑走子/提示用引擎。
 */
class ShogiActivity : AppCompatActivity() {

    private val useFairyX86 = EngineRuntime.isX86()

    private lateinit var boardView: ShogiBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: android.view.View
    private lateinit var editBarScroll: HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private var editBrush: Char = ShogiRule.PAWN
    private var editBackup: String? = null

    private val game = ShogiGameManager()
    private lateinit var engine: UciEngine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0
    private var selected: IntArray? = null
    private var selectedHand: Char = ' '
    private var onlineMode = false
    private var onlineController: OnlineGameController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_shogi)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        editBarScroll = findViewById(R.id.editBarScroll)
        editBar = findViewById(R.id.editBar)

        engine = if (useFairyX86) {
            UciEngine(
                applicationContext,
                EngineProcess(
                    EngineRuntime.FAIRY_LIB,
                    listOf(EngineRuntime.SHOGI_NNUE_ASSET),
                    EngineRuntime.SHOGI_X86_FAIRY_DIR
                ),
                variant = "shogi",
                evalFile = EngineRuntime.SHOGI_NNUE_ASSET,
                positionCmd = "sfen",
                logTag = "ShogiEngine",
                usi = true,
                remoteEngine = "yaneuraou"
            )
        } else {
            UciEngine(
                applicationContext,
                EngineProcess(
                    "libyaneuraou.so",
                    listOf("eval/nn.bin", "eval/eval_options.txt"),
                    "shogi"
                ),
                positionCmd = "sfen",
                logTag = "ShogiEngine",
                usi = true,
                evalDir = "eval",
                remoteEngine = "yaneuraou"
            )
        }
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onCellTap = { r, c -> onCellTap(r, c) }
        boardView.onHandTap = { piece, sente -> onHandTap(piece, sente) }

        onlineMode = OnlineSession.isOnlineIntent(intent)
        boardView.flipped = false
        if (onlineMode) {
            val myFirst = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
            game.senteIsComputer = false
            game.goteIsComputer = false
            game.hintDepth = intent.getIntExtra(OnlineSession.EXTRA_HINT_DEPTH, EngineLevel.ADVANCED.depth)
            game.editMode = false
            game.reset()
            boardView.flipped = !myFirst
        } else {
            boardView.flipped = getSharedPreferences("shogi", MODE_PRIVATE).getBoolean("flipped", false)
            val saved = GameStore.get(this, "shogi")
            if (saved == null || !game.loadState(saved)) game.reset()
        }
        boardView.state = game.state

        setupButtons()
        if (onlineMode) setupOnline()

        lifecycleScope.launch {
            engine.start()
            if (!engine.isRunning()) toast(if (useFairyX86) "Fairy 引擎启动失败" else "YaneuraOu 引擎启动失败")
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

    // ---------------- 联机模式 ----------------

    private fun setupOnline() {
        val first = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
        val ctrl = OnlineGameController(
            activity = this,
            dialogs = dialogs,
            kind = OnlineGame.SHOGI,
            initialFirst = first,
            getHintDepth = { game.hintDepth },
            setHintDepth = { game.hintDepth = it },
            getState = { game.saveState() },
            applySnapshot = { s ->
                cancelThinking()
                game.loadState(s)
                game.senteIsComputer = false
                game.goteIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                clearSelection()
                refreshBoard()
            },
            afterSnapshotApplied = { checkOnlineResult() },
            isMyTurn = { onlineController?.meFirst?.let { game.isSenteTurn() == it } ?: false },
            canUndo = { game.canUndo() },
            performHint = { runHintNow() },
            computeSharedHint = { depth -> computeSharedHint(depth) },
            performUndoSteps = { },
            resumeDeadPhase = { },
            isDeadPhase = { false },
            resetGame = { depth, myFirst ->
                cancelThinking()
                game.hintDepth = depth
                game.senteIsComputer = false
                game.goteIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                game.reset()
                clearSelection()
                boardView.flipped = !myFirst
                refreshBoard()
            },
            flipBoard = { boardView.flipped = !boardView.flipped },
            showRecord = { showRecordText() },
            showAbout = { showAbout() },
            exitApp = { doExit() },
            onLeaveMatch = { finish() }
        )
        onlineController = ctrl
        ctrl.start()
    }

    private fun checkOnlineResult() {
        val r = game.result()
        if (r != ShogiResult.Playing) handleResult(r)
    }

    // ---------------- 弹窗 ----------------

    private fun showNewGameDialog() {
        if (onlineMode) {
            onlineController?.showNewGamePanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.opt_sente), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.senteIsComputer) 1 else 0),
            OptionRow(getString(R.string.opt_gote), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.goteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_new_game), rows) { applyNewGameConfig(it) }
    }

    private fun cancelThinking() {
        generation++
        onlineController?.cancelRemoteAiHint()
        if (busy) {
            engine.cancelThink()
            setBusy(false)
        }
    }

    private fun applyNewGameConfig(rows: List<OptionRow>) {
        cancelThinking()
        game.senteIsComputer = rows[0].index == 1
        game.goteIsComputer = rows[1].index == 1
        game.computerDepth = rows[2].levelDepth
        game.reset()
        clearSelection()
        refreshBoard()
        runComputerIfNeeded()
    }

    private fun showSettingsDialog() {
        if (onlineMode) {
            onlineController?.showSettingsPanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.opt_sente), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.senteIsComputer) 1 else 0),
            OptionRow(getString(R.string.opt_gote), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.goteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.label_hint_level), isLevel = true,
                levelDepth = game.hintDepth, levelLabel = labelForDepth(this, game.hintDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_settings), rows) { sel ->
            val newSente = sel[0].index == 1
            val newGote = sel[1].index == 1
            val newDepth = sel[2].levelDepth
            val aiChanged = newSente != game.senteIsComputer ||
                newGote != game.goteIsComputer ||
                newDepth != game.computerDepth
            if (aiChanged) cancelThinking()
            game.senteIsComputer = newSente
            game.goteIsComputer = newGote
            game.computerDepth = newDepth
            game.hintDepth = sel[3].levelDepth
            persistState()
            refreshBoard()
            runComputerIfNeeded()
        }
    }

    private fun showMenuDialog() {
        if (onlineMode) {
            onlineController?.showMenu()
            return
        }
        dialogs.showMenuPanel { handleMenuAction(it) }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> {
                boardView.flipped = !boardView.flipped
                getSharedPreferences("shogi", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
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
                val side = if (i % 2 == 0) "先手" else "后手"
                appendLine("${i + 1}. $side ${ShogiRule.moveToUci(m)}")
            }
        }.trimEnd()
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveGame() {
        val name = GameSaves.save(this, "shogi", game.saveState())
        toast("已保存对局：$name")
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "shogi")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "shogi", id)
            if (s != null && game.loadState(s)) {
                cancelThinking()
                editBarScroll.visibility = android.view.View.GONE
                clearSelection()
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
        val engineFamily = if (useFairyX86) "Fairy-Stockfish" else "YaneuraOu"
        val evalDesc = if (useFairyX86) "将棋评估：shogi-9ab5e57f31d0 (NNUE)" else "评估函数：水匠5 (NNUE)"
        val info = buildString {
            appendLine("日本将棋（将棋）")
            appendLine("引擎：${engine.engineName()}，协议 USI（将棋专用）")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
            appendLine("$engineFamily 为 GPLv3 开源引擎，$evalDesc，仅供学习自用。")
            appendLine("棋子素材：Kadagaden/shogi-pieces（CC BY 4.0）")
        }
        dialogs.showTextPanel(getString(R.string.menu_about), info)
    }

    private fun doExit() {
        engine.shutdownSync()
        engine.destroyScope()
        finishAffinity()
    }

    private fun onUndo() {
        if (onlineMode) {
            if (!busy) onlineController?.requestUndo()
            return
        }
        if (busy || game.editMode) return
        if (!game.canUndo()) { toast("没有可悔棋的着法"); return }
        clearSelection()
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (onlineMode) {
            if (!busy) onlineController?.requestHint()
            return
        }
        if (busy || game.editMode) return
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        runHintNow()
    }

    private fun runHintNow() {
        if (busy || game.editMode) return
        if (game.result() != ShogiResult.Playing) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            var fromPeerAi = false
            var m: ShogiMove? = null
            if (onlineMode && OnlineSession.canUsePeerAi()) {
                val remote = onlineController?.requestRemoteAiHint()
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                if (!remote.isNullOrBlank()) {
                    val parsed = validatedMove(remote)
                    if (parsed != null) {
                        fromPeerAi = true
                        m = parsed
                    } else {
                        toast("对方 AI 返回的着法无效，回退本机引擎")
                    }
                } else {
                    toast("对方 AI 暂不可用，回退本机引擎")
                }
            }
            if (m == null) {
                val raw = engine.think(game.currentSfen(), PlayLevel.Depth(game.hintDepth))
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                m = raw?.let { validatedMove(it) }
            }
            setBusy(false)
            val move = m
            if (move == null) { toast("暂无提示"); return@launch }
            if (!game.play(move)) { toast("引擎提示着法不符合当前规则"); return@launch }
            val prefix = if (fromPeerAi) "提示（对方 AI）：" else "提示："
            toast("$prefix${ShogiRule.moveToUci(move)}")
            afterHumanMove()
        }
    }

    /** 校验对端返回的 USI 着法确实是当前局面的合法着法。 */
    private fun validatedMove(raw: String): ShogiMove? {
        val m = ShogiRule.parseUci(raw.trim()) ?: return null
        return if (m in game.allLegalMoves()) m else null
    }

    /** ARM 端替 x86 对端计算提示；只返回 USI 着法，不操作棋盘。 */
    private suspend fun computeSharedHint(depth: Int): String? {
        if (game.result() != ShogiResult.Playing) return null
        if (!engine.isRunning()) engine.start()
        if (!engine.isRunning()) return null
        val sfen = game.currentSfen()
        val raw = withContext(Dispatchers.IO) {
            engine.think(sfen, PlayLevel.Depth(depth.coerceIn(1, 32)))
        }
        if (sfen != game.currentSfen()) return null
        val move = validatedMove(raw ?: return null) ?: return null
        return ShogiRule.moveToUci(move)
    }

    private fun onBack() {
        if (dialogs.back()) return
        if (onlineMode) {
            onlineController?.confirmLeave()
            return
        }
        if (game.editMode) {
            exitEditMode(cancel = true)
            runComputerIfNeeded()
            return
        }
        finish()
    }

    // ---------------- 走子交互 ----------------

    private fun onCellTap(row: Int, col: Int) {
        if (game.editMode) {
            handleEditTap(row, col)
            return
        }
        if (busy) return
        if (onlineMode) {
            val c = onlineController ?: return
            if (c.isEnded()) { toast("本局已结束，可点击新局再来一盘"); return }
            if (c.isBusyWaiting()) return
            if (!(c.meFirst && game.isSenteTurn() || !c.meFirst && !game.isSenteTurn())) {
                toast("还没轮到你走棋"); return
            }
        }
        if (game.result() != ShogiResult.Playing) return
        if (game.isComputerTurn()) return

        // 打入模式：点棋盘空位执行打入
        if (selectedHand != ' ') {
            val drop = game.allLegalMoves().firstOrNull { it.drop == selectedHand && it.toRow == row && it.toCol == col }
            if (drop != null) { clearSelection(); doHumanMove(listOf(drop)) } else clearSelection()
            refreshBoard()
            return
        }

        // 已选棋子且点到其合法目标 → 走子
        val sel = selected
        if (sel != null) {
            val moves = game.allLegalMoves().filter {
                it.fromRow == sel[0] && it.fromCol == sel[1] && it.toRow == row && it.toCol == col
            }
            if (moves.isNotEmpty()) { clearSelection(); doHumanMove(moves); return }
        }

        // 选中己方棋子
        val p = game.state.board[row][col]
        if (p != ShogiRule.EMPTY && ShogiRule.isSente(p) == game.state.senteToMove) {
            selected = intArrayOf(row, col)
            boardView.selected = selected
            boardView.legalTargets = game.legalMovesFor(row, col)
        } else {
            clearSelection()
            refreshBoard()
        }
    }

    private fun onHandTap(piece: Char, sente: Boolean) {
        if (busy || game.editMode) return
        if (onlineMode) {
            val c = onlineController ?: return
            if (c.isEnded()) { toast("本局已结束，可点击新局再来一盘"); return }
            if (c.isBusyWaiting()) return
            if (!(c.meFirst && game.isSenteTurn() || !c.meFirst && !game.isSenteTurn())) {
                toast("还没轮到你走棋"); return
            }
        }
        if (game.result() != ShogiResult.Playing) return
        if (game.isComputerTurn()) return
        if (sente != game.state.senteToMove) return
        selected = null; boardView.selected = null
        selectedHand = piece
        boardView.selectedHand = piece
        boardView.legalTargets = game.allLegalMoves().filter { it.drop == piece }
    }

    private fun doHumanMove(moves: List<ShogiMove>) {
        if (moves.size == 1) {
            game.play(moves[0]); afterHumanMove()
        } else {
            // 可选升变：弹框选成/不成
            val promote = moves.firstOrNull { it.promo }
            val noPromote = moves.firstOrNull { !it.promo }
            AlertDialog.Builder(this)
                .setTitle("是否升变？")
                .setNegativeButton("不成") { d, _ -> if (noPromote != null) { game.play(noPromote); afterHumanMove() }; d.dismiss() }
                .setPositiveButton("成子") { d, _ -> if (promote != null) { game.play(promote); afterHumanMove() }; d.dismiss() }
                .show()
        }
    }

    private fun afterHumanMove() {
        clearSelection()
        refreshBoard()
        val result = game.result()
        if (onlineMode) {
            onlineController?.onLocalStateChanged()
            if (result != ShogiResult.Playing) {
                onlineController?.markEnded()
                handleResult(result)
            }
            return
        }
        if (result != ShogiResult.Playing) handleResult(result) else runComputerIfNeeded()
    }

    private fun clearSelection() {
        selected = null; selectedHand = ' '
        boardView.selected = null; boardView.selectedHand = ' '; boardView.legalTargets = emptyList()
    }

    // ---------------- 电脑走棋 ----------------

    private fun runComputerIfNeeded() {
        if (onlineMode) return
        if (busy || game.editMode) return
        if (game.result() != ShogiResult.Playing) { handleResult(game.result()); return }
        if (!game.isComputerTurn()) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break
                if (game.result() != ShogiResult.Playing) { handleResult(game.result()); break }
                if (!game.isComputerTurn()) break
                val raw = engine.think(game.currentSfen(), PlayLevel.Depth(game.computerDepth))
                android.util.Log.i("ShogiDebug", "bestmove=[$raw]")
                if (gen != generation) break
                if (raw == null || raw.isEmpty()) { toast("引擎未返回走法"); break }
                if (raw.equals("resign", true) || raw.equals("none", true)) { toast("电脑认输"); break }
                val m = ShogiRule.parseUci(raw)
                android.util.Log.i("ShogiDebug", "parsed=$m")
                if (m == null) { toast("引擎着法无法解析：$raw"); break }
                if (!game.playEngine(m)) { toast("引擎着法非法：$raw"); break }
                refreshBoard()
            }
            if (gen == generation) setBusy(false)
        }
    }

    private fun handleResult(result: ShogiResult) {
        if (result == ShogiResult.Playing) return
        if (onlineMode) onlineController?.markEnded()
        val msg = when (result) {
            is ShogiResult.Checkmate -> (if (result.senteWins) "先手(上家)获胜！" else "后手(下家)获胜！") + "（詰み）"
            is ShogiResult.Sennichite -> when (result.winner) {
                null -> "千日手：同一局面出现 4 次，和棋"
                true -> "千日手：后手连续王手判负，先手(上家)获胜"
                false -> "千日手：先手连续王手判负，后手(下家)获胜"
            }
            else -> return
        }
        toast(msg)
    }

    // ---------------- 摆设棋局（编辑模式） ----------------

    private fun enterEditMode() {
        cancelThinking()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = ShogiRule.PAWN
        clearSelection()
        buildEditBar()
        editBarScroll.visibility = android.view.View.VISIBLE
        btnUndo.isEnabled = false
        toast("摆局模式：选择棋子后点棋盘放置，选“擦”移除")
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
        // 将棋摆局不允许缺王将：缺王将时无法判断将军/将死，引擎也无法给出合法对局
        val b = game.state.board
        if (b.none { row -> row.contains(ShogiRule.KING) } || b.none { row -> row.contains(ShogiRule.KING.lowercaseChar()) }) {
            toast("摆局必须双方各保留一个王将，请补上后再完成")
            return
        }
        val senteToMove = game.state.senteToMove
        cancelThinking()
        exitEditMode(cancel = false)
        game.setPosition(game.state, senteToMove)
        editBackup = null
        clearSelection()
        refreshBoard()
        toast(if (senteToMove) "摆局完成，先手先行" else "摆局完成，后手先行")
        runComputerIfNeeded()
    }

    private fun handleEditTap(row: Int, col: Int) {
        game.editPlace(row, col, editBrush)
        boardView.state = game.state
        boardView.invalidate()
    }

    private fun buildEditBar() {
        editBar.removeAllViews()
        val types = listOf(
            ShogiRule.KING, ShogiRule.ROOK, ShogiRule.BISHOP, ShogiRule.GOLD,
            ShogiRule.SILVER, ShogiRule.KNIGHT, ShogiRule.LANCE, ShogiRule.PAWN
        )
        for (t in types) editBar.addView(editPieceButton(t))
        for (t in types) editBar.addView(editPieceButton(t.lowercaseChar()))
        editBar.addView(editToolButton("擦") { editBrush = ShogiRule.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.state = game.state; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun shogiGlyph(piece: Char): String = when (piece.uppercaseChar()) {
        ShogiRule.KING -> "王"; ShogiRule.ROOK -> "飛"; ShogiRule.BISHOP -> "角"; ShogiRule.GOLD -> "金"
        ShogiRule.SILVER -> "銀"; ShogiRule.KNIGHT -> "桂"; ShogiRule.LANCE -> "香"; ShogiRule.PAWN -> "歩"
        else -> "?"
    }

    private fun editPieceButton(piece: Char): TextView {
        val sente = ShogiRule.isSente(piece)
        return TextView(this).apply {
            text = (if (sente) "☗" else "☖") + shogiGlyph(piece)
            setTextColor(if (sente) 0xFF3B2A18.toInt() else 0xFFF5E6C8.toInt())
            textSize = 17f
            gravity = Gravity.CENTER
            setBackgroundColor(if (sente) 0xFFE8C98F.toInt() else 0xFF4A3B2A.toInt())
            val m = (resources.displayMetrics.density * 4).toInt()
            layoutParams = LinearLayout.LayoutParams(wrapPx(), wrapPx()).apply { setMargins(m, m, m, m) }
            setOnClickListener { editBrush = piece }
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

    // ---------------- 刷新 ----------------

    private fun persistState() {
        if (onlineMode || game.editMode) return
        GameStore.put(this, "shogi", game.saveState())
    }

    private fun refreshBoard() {
        boardView.state = game.state
        boardView.lastMove = game.lastMove
        if (!busy && !game.editMode && selected == null && selectedHand == ' ') boardView.legalTargets = emptyList()
        boardView.invalidate()
        updateUndoEnabled()
    }

    private fun updateUndoEnabled() {
        btnUndo.isEnabled = if (onlineMode) {
            game.canUndo() && !busy && !(onlineController?.isBusyWaiting() ?: false) && !(onlineController?.isEnded() ?: false)
        } else {
            game.canUndo() && !busy && !game.editMode
        }
    }

    private fun setBusy(b: Boolean) {
        busy = b
        updateUndoEnabled()
        thinkingIndicator.visibility = if (b) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        onlineController?.dispose()
        onlineController = null
        engine.shutdownSync()
        engine.destroyScope()
    }
}
