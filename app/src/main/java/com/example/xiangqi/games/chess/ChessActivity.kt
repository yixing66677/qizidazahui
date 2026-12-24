package com.example.xiangqi.games.chess

import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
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
 * 国际象棋主界面：串联棋盘 View、ChessGameManager、Stockfish(UciEngine)、DialogManager。
 *
 * 交互范式参考中国象棋：底部 新局/设置/悔棋/菜单/提示/返回；人机对弈；提示=自动走子+悬浮提示；
 * AI 思考期间顶部显示“AI 正在思考”提示条。额外支持兵升变弹选、逼和判和。
 */
class ChessActivity : AppCompatActivity() {

    private lateinit var boardView: ChessBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: android.view.View
    private lateinit var editBarScroll: HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private var editBrush: Char = 'P'
    private var editBackup: String? = null

    private val game = ChessGameManager()
    private lateinit var engine: UciEngine
    private lateinit var dialogs: DialogManager

    private var selected: IntArray? = null
    private var currentLegal: List<ChessMove> = emptyList()
    private var busy = false
    private var generation = 0
    private var onlineMode = false
    private var onlineController: OnlineGameController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_chess)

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

        val useFairyX86 = EngineRuntime.isX86()
        engine = UciEngine(
            applicationContext,
            if (useFairyX86) {
                // x86_64 只携带 Fairy-Stockfish：标准国际象棋使用内置 nn-46832cfbead3.nnue
                EngineProcess(EngineRuntime.FAIRY_LIB, emptyList(), EngineRuntime.CHESS_X86_FAIRY_DIR)
            } else {
                EngineProcess("libstockfish.so", emptyList(), "chess")
            },
            variant = if (useFairyX86) "chess" else null,
            logTag = if (useFairyX86) "ChessFairyEngine" else "ChessEngine",
            remoteEngine = "stockfish"
        )
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onPointTap = { r, c -> onPointTap(r, c) }

        onlineMode = OnlineSession.isOnlineIntent(intent)
        boardView.flipped = false
        if (onlineMode) {
            val myFirst = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
            game.whiteIsComputer = false
            game.blackIsComputer = false
            game.hintDepth = intent.getIntExtra(OnlineSession.EXTRA_HINT_DEPTH, EngineLevel.ADVANCED.depth)
            game.editMode = false
            game.reset()
            boardView.flipped = !myFirst
        } else {
            boardView.flipped = getSharedPreferences("chess", MODE_PRIVATE).getBoolean("flipped", false)
            val saved = GameStore.get(this, "chess")
            if (saved == null || !game.loadState(saved)) game.reset()
        }
        boardView.board = game.state.board

        setupButtons()
        if (onlineMode) setupOnline()

        lifecycleScope.launch {
            engine.start()
            if (!engine.isRunning()) toast(if (useFairyX86) "Fairy 引擎启动失败" else "Stockfish 引擎启动失败")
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
            kind = OnlineGame.CHESS,
            initialFirst = first,
            getHintDepth = { game.hintDepth },
            setHintDepth = { game.hintDepth = it },
            getState = { game.saveState() },
            applySnapshot = { s ->
                cancelThinking()
                game.loadState(s)
                game.whiteIsComputer = false
                game.blackIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                clearSelection()
                refreshBoard()
            },
            afterSnapshotApplied = { checkOnlineResult() },
            isMyTurn = { onlineController?.meFirst?.let { game.isWhiteTurn() == it } ?: false },
            canUndo = { game.canUndo() },
            performHint = { runHintNow() },
            computeSharedHint = { depth -> computeSharedHint(depth) },
            performUndoSteps = { },
            resumeDeadPhase = { },
            isDeadPhase = { false },
            resetGame = { depth, myFirst ->
                cancelThinking()
                game.hintDepth = depth
                game.whiteIsComputer = false
                game.blackIsComputer = false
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
        if (r != ChessResult.Playing) handleGameOver(r)
    }

    // ---------------- 弹窗 ----------------

    private fun showNewGameDialog() {
        if (onlineMode) {
            onlineController?.showNewGamePanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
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
        game.whiteIsComputer = rows[0].index == 1
        game.blackIsComputer = rows[1].index == 1
        game.computerDepth = rows[2].levelDepth
        game.reset()
        clearSelection()
        refreshBoard()
        lifecycleScope.launch {
            setBusy(true)
            engine.restart()
            setBusy(false)
            runComputerIfNeeded()
        }
    }

    private fun showSettingsDialog() {
        if (onlineMode) {
            onlineController?.showSettingsPanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.label_hint_level), isLevel = true,
                levelDepth = game.hintDepth, levelLabel = labelForDepth(this, game.hintDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_settings), rows) { sel ->
            val newWhite = sel[0].index == 1
            val newBlack = sel[1].index == 1
            val newDepth = sel[2].levelDepth
            val aiChanged = newWhite != game.whiteIsComputer ||
                newBlack != game.blackIsComputer ||
                newDepth != game.computerDepth
            if (aiChanged) cancelThinking()
            game.whiteIsComputer = newWhite
            game.blackIsComputer = newBlack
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
                getSharedPreferences("chess", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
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
                val side = if (i % 2 == 0) "白" else "黑"
                appendLine("${i + 1}. $side ${ChessRule.moveToUci(m)}")
            }
        }.trimEnd()
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveGame() {
        val name = GameSaves.save(this, "chess", game.saveState())
        toast("已保存对局：$name")
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "chess")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "chess", id)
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
        val useFairyX86 = EngineRuntime.isX86()
        val info = buildString {
            appendLine(if (useFairyX86) "国际象棋（Fairy-Stockfish）" else "国际象棋（Stockfish）")
            appendLine("引擎：${engine.engineName()}")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
            appendLine()
            appendLine(if (useFairyX86) "Fairy-Stockfish 为 GPLv3 开源引擎，本项目仅用于学习与自用。" else "Stockfish 为 GPLv3 开源引擎，本项目仅用于学习与自用。")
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
        if (onlineMode) {
            if (!busy) onlineController?.requestUndo()
            return
        }
        if (busy) return
        if (!game.canUndo()) {
            toast("没有可悔棋的着法")
            return
        }
        game.undoForHuman()
        clearSelection()
        refreshBoard()
    }

    private fun onHint() {
        if (onlineMode) {
            if (!busy) onlineController?.requestHint()
            return
        }
        if (busy) return
        if (game.isComputerTurn()) {
            toast("轮到电脑，无需提示")
            return
        }
        runHintNow()
    }

    private fun runHintNow() {
        if (busy) return
        if (game.result() != ChessResult.Playing) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            var fromPeerAi = false
            var move: ChessMove? = null
            if (onlineMode && OnlineSession.canUsePeerAi()) {
                val remote = onlineController?.requestRemoteAiHint()
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                if (!remote.isNullOrBlank()) {
                    val m = validatedMove(remote)
                    if (m != null) {
                        fromPeerAi = true
                        move = m
                    } else {
                        toast("对方 AI 返回的着法无效，回退本机引擎")
                    }
                } else {
                    toast("对方 AI 暂不可用，回退本机引擎")
                }
            }
            if (move == null) {
                val best = engine.think(game.currentFen(), PlayLevel.Depth(game.hintDepth))
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                move = best?.let { validatedMove(it) }
                if (move == null) {
                    setBusy(false)
                    toast("引擎未返回提示")
                    return@launch
                }
                if (!fromPeerAi) {
                    val piece = game.state.board[move.fromRow][move.fromCol]
                    toast("提示：${pieceName(piece)} ${ChessRule.moveToUci(move)}")
                }
            }
            if (gen != generation) return@launch
            if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
            val chosen = move ?: return@launch
            setBusy(false)
            if (fromPeerAi) {
                val piece = game.state.board[chosen.fromRow][chosen.fromCol]
                toast("提示（对方 AI）：${pieceName(piece)} ${ChessRule.moveToUci(chosen)}")
            }
            doHumanMove(chosen)
        }
    }

    /** 校验对端返回的 UCI 着法确实是当前局面的合法着法。 */
    private fun validatedMove(uci: String): ChessMove? {
        val clean = uci.trim().lowercase()
        if (!Regex("^[a-h][1-8][a-h][1-8][qrbn]?$").matches(clean)) return null
        val m = parseUci(clean) ?: return null
        if (m.fromRow !in 0..7 || m.fromCol !in 0..7 || m.toRow !in 0..7 || m.toCol !in 0..7) return null
        return if (m in game.legalMovesFor(m.fromRow, m.fromCol)) m else null
    }

    /** ARM 端替 x86 对端计算提示；只返回 UCI 着法，不操作棋盘。 */
    private suspend fun computeSharedHint(depth: Int): String? {
        if (game.result() != ChessResult.Playing) return null
        if (!engine.isRunning()) engine.start()
        if (!engine.isRunning()) return null
        val fen = game.currentFen()
        val best = withContext(Dispatchers.IO) {
            engine.think(fen, PlayLevel.Depth(depth.coerceIn(1, 32)))
        }
        if (fen != game.currentFen()) return null
        val move = best?.let { validatedMove(it) } ?: return null
        return ChessRule.moveToUci(move)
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
        // 无可返回层级：真正回到主菜单（翻转方向只由菜单控制）
        finish()
    }

    // ---------------- 走子交互 ----------------

    private fun onPointTap(row: Int, col: Int) {
        if (game.editMode) {
            handleEditTap(row, col)
            return
        }
        if (busy) return
        if (onlineMode) {
            val c = onlineController ?: return
            if (c.isEnded()) { toast("本局已结束，可点击新局再来一盘"); return }
            if (c.isBusyWaiting()) return
            if (!(c.meFirst && game.isWhiteTurn() || !c.meFirst && !game.isWhiteTurn())) {
                toast("还没轮到你走棋"); return
            }
        }
        if (game.result() != ChessResult.Playing) return
        if (game.isComputerTurn()) return

        val sel = selected
        if (sel != null) {
            val candidates = currentLegal.filter { it.toRow == row && it.toCol == col }
            if (candidates.isNotEmpty()) {
                if (candidates.size > 1 && candidates[0].promo != ChessRule.EMPTY) {
                    showPromotionDialog(candidates) { doHumanMove(it) }
                } else {
                    doHumanMove(candidates[0])
                }
                return
            }
        }

        val p = game.state.board[row][col]
        if (!ChessRule.isEmpty(p) && ChessRule.isWhite(p) == game.isWhiteTurn()) {
            selected = intArrayOf(row, col)
            currentLegal = game.legalMovesFor(row, col)
            boardView.selected = selected
            boardView.legalTargets = currentLegal
            boardView.hintMove = null
        } else {
            clearSelection()
        }
    }

    private fun doHumanMove(move: ChessMove) {
        if (!game.playMove(move)) return
        clearSelection()
        refreshBoard()
        val result = game.result()
        if (onlineMode) {
            onlineController?.onLocalStateChanged()
            if (result != ChessResult.Playing) {
                onlineController?.markEnded()
                handleGameOver(result)
            }
            return
        }
        if (result != ChessResult.Playing) handleGameOver(result) else runComputerIfNeeded()
    }

    private fun clearSelection() {
        selected = null
        currentLegal = emptyList()
        boardView.selected = null
        boardView.legalTargets = emptyList()
    }

    private fun showPromotionDialog(candidates: List<ChessMove>, onPick: (ChessMove) -> Unit) {
        val labels = listOf("后(Q)", "车(R)", "象(B)", "马(N)")
        val promos = charArrayOf('Q', 'R', 'B', 'N')
        AlertDialog.Builder(this)
            .setTitle("选择升变棋子")
            .setItems(labels.toTypedArray()) { d, which ->
                val chosen = candidates.firstOrNull { it.promo == promos[which] } ?: candidates[0]
                d.dismiss()
                onPick(chosen)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    // ---------------- 电脑走棋 ----------------

    private fun runComputerIfNeeded() {
        if (onlineMode) return
        if (busy || game.editMode) return
        if (!game.isComputerTurn()) return
        if (game.result() != ChessResult.Playing) {
            handleGameOver(game.result())
            return
        }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break
                if (!game.isComputerTurn()) break
                val result = game.result()
                if (result != ChessResult.Playing) {
                    handleGameOver(result)
                    break
                }
                val best = engine.think(game.currentFen(), PlayLevel.Depth(game.computerDepth))
                if (gen != generation) break
                val move = best?.let { parseUci(it) }
                if (move == null) {
                    if (engine.isRunning()) toast("引擎未返回走法")
                    break
                }
                if (!game.playMove(move)) break
                refreshBoard()
            }
            if (gen == generation) setBusy(false)
        }
    }

    /** 解析引擎 UCI 走法；过滤 (none)。 */
    private fun parseUci(uci: String): ChessMove? {
        if (uci.length < 4 || uci == "(none)") return null
        return try {
            ChessRule.uciToMove(uci)
        } catch (_: Exception) {
            null
        }
    }

    private fun handleGameOver(result: ChessResult) {
        if (result == ChessResult.Playing) return
        if (onlineMode) onlineController?.markEnded()
        val msg = when (result) {
            is ChessResult.Checkmate -> "将死！" + (if (result.whiteWins) "白方" else "黑方") + "获胜"
            ChessResult.Stalemate -> "逼和，和棋"
            ChessResult.FiftyMove -> "五十步规则，和棋"
            ChessResult.ThreefoldRepetition -> "三次重复局面，和棋"
            ChessResult.InsufficientMaterial -> "子力不足，和棋"
            else -> return
        }
        toast(msg)
    }

    private fun pieceName(p: Char): String = when (ChessRule.typeOf(p)) {
        'K' -> "王"; 'Q' -> "后"; 'R' -> "车"; 'B' -> "象"; 'N' -> "马"; 'P' -> "兵"; else -> ""
    }

    // ---------------- 刷新 ----------------

    private fun persistState() {
        if (onlineMode) return
        GameStore.put(this, "chess", game.saveState())
    }

    private fun refreshBoard() {
        boardView.board = game.state.board
        boardView.lastMove = game.lastMove
        boardView.selected = selected
        boardView.legalTargets = currentLegal
        boardView.hintMove = null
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

    // ---------------- 摆设棋局（编辑模式） ----------------

    private fun enterEditMode() {
        cancelThinking()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = 'P'
        clearSelection()
        boardView.hintMove = null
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
            }
            editBackup = null
            refreshBoard()
            persistState()
        }
        editBarScroll.visibility = android.view.View.GONE
    }

    private fun finishSetup() {
        // 国际象棋摆局不允许缺王：缺王时将军/将死/引擎 FEN 分析都失去意义，也会导致局面无法正常结束
        val b = game.state.board
        if (b.none { row -> row.contains('K') } || b.none { row -> row.contains('k') }) {
            toast("摆局必须双方各保留一个王，请补上后再完成")
            return
        }
        val whiteToMove = game.state.whiteToMove
        cancelThinking()
        exitEditMode()
        game.setPosition(game.state.board, whiteToMove)
        refreshBoard()
        toast(if (whiteToMove) "摆局完成，白方先行" else "摆局完成，黑方先行")
        runComputerIfNeeded()
    }

    private fun handleEditTap(row: Int, col: Int) {
        game.editPlace(row, col, editBrush)
        boardView.board = game.state.board
        boardView.invalidate()
    }

    private fun buildEditBar() {
        editBar.removeAllViews()
        val whites = listOf('K', 'Q', 'R', 'B', 'N', 'P')
        val blacks = listOf('k', 'q', 'r', 'b', 'n', 'p')
        for (p in whites) editBar.addView(editPieceButton(p))
        for (p in blacks) editBar.addView(editPieceButton(p))
        editBar.addView(editToolButton("擦") { editBrush = ChessRule.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.board = game.state.board; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun editPieceButton(piece: Char): TextView {
        return TextView(this).apply {
            text = chessSymbol(piece)
            setTextColor(if (ChessRule.isWhite(piece)) 0xFF212121.toInt() else 0xFFFAFAFA.toInt())
            textSize = 24f
            gravity = Gravity.CENTER
            setBackgroundColor(if (ChessRule.isWhite(piece)) 0xFFFAFAFA.toInt() else 0xFF2B2B2B.toInt())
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

    private fun chessSymbol(p: Char): String = when (ChessRule.typeOf(p)) {
        'K' -> "♚"; 'Q' -> "♛"; 'R' -> "♜"; 'B' -> "♝"; 'N' -> "♞"; 'P' -> "♟"; else -> ""
    }

    private fun wrapPx(): Int = (resources.displayMetrics.density * 48).toInt()

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        onlineController?.dispose()
        onlineController = null
        engine.shutdownSync()
        engine.destroyScope()
    }
}
