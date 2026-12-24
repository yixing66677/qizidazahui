package com.example.xiangqi

import android.os.Bundle
import android.content.Intent
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.online.OnlineGame
import com.example.xiangqi.online.OnlineGameController
import com.example.xiangqi.online.OnlineSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 主界面。
 *
 * 负责串联：棋盘 View、对局管理器 GameManager、皮卡鱼引擎 UCIEngine、弹窗 DialogManager。
 * 所有按钮均绑定真实业务逻辑：新局 / 设置 / 悔棋 / 菜单 / 提示 / 返回。
 *
 * 引擎与文件读写等耗时操作全部放在协程（lifecycleScope / engine 内部 IO 作用域），
 * 不阻塞主线程。
 */
class MainActivity : AppCompatActivity() {

    private lateinit var boardView: ChessBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var editBarScroll: android.widget.HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: android.view.View

    private val game = ChessGameManager()
    private lateinit var engine: UCIEngine
    private lateinit var dialogs: DialogManager

    /** 当前选中棋子（逻辑坐标）。 */
    private var selected: IntArray? = null

    /** 选中棋子的合法落点。 */
    private var currentLegal: List<Move> = emptyList()

    /** 引擎思考 / 电脑走棋中，禁止交互。 */
    private var busy = false

    /** 对局代际号：新局/载入/摆局完成时自增，用于终止过期的电脑思考循环。 */
    private var generation = 0

    /** 摆局画笔棋子（EMPTY 表示橡皮擦）。 */
    private var editBrush: Char = Piece.EMPTY
    private var editBackup: String? = null

    /** 本轮无吃子计数已经弹过哪些自然限着预警档位。 */
    private val naturalWarned = HashSet<Int>()
    private var lastNoCapturePlies = 0

    /** 当前循环已提醒过的（违规类型+违规方），避免同一循环里每个重复局面都弹一次。 */
    private var lastPerpetualWarningKey: String? = null

    private lateinit var soundPlayer: XiangqiSoundPlayer
    private var sfxVol: Float = 0.8f

    private var onlineMode = false
    private var onlineController: OnlineGameController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // 适配 edge-to-edge：把系统栏（状态栏/底部三大导航/刘海）作为内边距，
        // 避免最底部的按钮与手机导航栏重叠、点不到。
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        editBarScroll = findViewById(R.id.editBarScroll)
        editBar = findViewById(R.id.editBar)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)

        engine = UCIEngine(applicationContext)
        dialogs = DialogManager(this, overlayContainer)

        // 读取持久化设置：玩家配置/水平/提示深度/让子 + 线程数
        onlineMode = OnlineSession.isOnlineIntent(intent)
        if (!onlineMode) Prefs.loadIntoGame(this, game)
        val savedThreads = Prefs.loadThreads(this)
        if (savedThreads > 0) engine.setThreads(savedThreads)
        engine.setMultiPVPreference(Prefs.loadMultiPV(this))

        // 覆盖容器消费空白区触摸，避免弹窗打开时误点棋盘
        overlayContainer.isClickable = true
        // 点击面板外空白区域关闭当前弹窗（含菜单）
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onPointTap = { row, col -> onPointTap(row, col) }

        if (onlineMode) {
            val myFirst = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
            game.redIsComputer = false
            game.blackIsComputer = false
            game.hintDepth = intent.getIntExtra(OnlineSession.EXTRA_HINT_DEPTH, EngineLevel.ADVANCED.depth)
            game.editMode = false
            game.reset(keepConfig = true)
            boardView.flipped = !myFirst
            lastNoCapturePlies = game.noCapturePlies()
            boardView.board = game.board
        } else {
            boardView.flipped = getSharedPreferences("xiangqi", MODE_PRIVATE).getBoolean("flipped", false)
            val saved = GameStore.get(this, "xiangqi")
            if (saved != null) game.loadState(saved)
            lastNoCapturePlies = game.noCapturePlies()
            boardView.board = game.board
        }

        setupButtons()
        if (onlineMode) setupOnline()

        sfxVol = Prefs.loadSfxVol(this)
        soundPlayer = XiangqiSoundPlayer(this)

        // 启动引擎：复制 assets 文件 → 授权 → 启动进程 → UCI 握手
        lifecycleScope.launch {
            engine.startEngine()
            if (!engine.isRunning()) {
                toast("引擎启动失败：请确认设备为 arm64 且允许执行私有目录程序")
            }
        }
    }

    /** 绑定底部按钮点击。 */
    private fun setupButtons() {
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showNewGameDialog() }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showSettingsDialog() }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            // 再次点击菜单键关闭菜单（toggle）
            if (dialogs.topIsMenu()) dialogs.back() else showMenuDialog()
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { onBack() }
        refreshBoard()
    }

    // ------------------------------------------------------------------
    // 联机模式
    // ------------------------------------------------------------------

    private fun setupOnline() {
        val first = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
        val ctrl = OnlineGameController(
            activity = this,
            dialogs = dialogs,
            kind = OnlineGame.XIANGQI,
            initialFirst = first,
            getHintDepth = { game.hintDepth },
            setHintDepth = { game.hintDepth = it },
            getState = { game.saveState() },
            applySnapshot = { s ->
                cancelThinking()
                game.loadState(s)
                game.redIsComputer = false
                game.blackIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                resetRuleWarningState()
                clearSelection()
                refreshBoard()
            },
            afterSnapshotApplied = { checkOnlineResult() },
            isMyTurn = { isOnlineMyTurn() },
            canUndo = { game.canUndo() },
            performHint = { runHintNow() },
            computeSharedHint = { depth -> computeSharedHint(depth) },
            performUndoSteps = { },
            resumeDeadPhase = { },
            isDeadPhase = { false },
            resetGame = { depth, myFirst ->
                cancelThinking()
                game.hintDepth = depth
                game.redIsComputer = false
                game.blackIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                game.reset(keepConfig = true)
                resetRuleWarningState()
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

    private fun isOnlineMyTurn(): Boolean = onlineController?.meFirst?.let { first ->
        (game.turn == Side.RED) == first
    } ?: false

    private fun checkOnlineResult() {
        val r = game.evaluateResult()
        if (r != GameResult.Playing) handleGameOver(r)
    }

    // ------------------------------------------------------------------
    // 弹窗：新局 / 设置 / 菜单
    // ------------------------------------------------------------------

    private fun showNewGameDialog() {
        if (onlineMode) {
            onlineController?.showNewGamePanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.label_red), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.redIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true, levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.label_handicap_red), isHandicap = true, handicap = game.redHandicap.copy()),
            OptionRow(getString(R.string.label_handicap_black), isHandicap = true, handicap = game.blackHandicap.copy())
        )
        dialogs.showOptionPanel(getString(R.string.dlg_new_game), rows) { sel ->
            applyNewGameConfig(sel)
        }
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
        game.redIsComputer = rows[0].index == 1
        game.blackIsComputer = rows[1].index == 1
        game.computerDepth = rows[2].levelDepth
        game.redHandicap = rows[3].handicap
        game.blackHandicap = rows[4].handicap
        Prefs.saveGame(this, game)
        exitEditMode()
        game.reset()
        resetRuleWarningState()
        clearSelection()
        refreshBoard()
        // 新局：销毁旧引擎进程并重启，保证全局单进程；随后电脑若先手则自动走棋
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
            OptionRow(getString(R.string.label_red), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.redIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true, levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.label_hint_level), isLevel = true, levelDepth = game.hintDepth, levelLabel = labelForDepth(this, game.hintDepth))
        )
        dialogs.showOptionPanel(getString(R.string.dlg_settings), rows) { sel ->
            val newRed = sel[0].index == 1
            val newBlack = sel[1].index == 1
            val newDepth = sel[2].levelDepth
            val aiChanged = newRed != game.redIsComputer ||
                newBlack != game.blackIsComputer ||
                newDepth != game.computerDepth
            if (aiChanged) cancelThinking()
            game.redIsComputer = newRed
            game.blackIsComputer = newBlack
            game.computerDepth = newDepth
            game.hintDepth = sel[3].levelDepth
            Prefs.saveGame(this, game)
            persistState()
            refreshBoard()
            // 设置不重置棋盘，仅改变玩家类型与水平；若改完轮到电脑则触发走棋
            runComputerIfNeeded()
        }
    }

    private fun showMenuDialog() {
        if (onlineMode) {
            onlineController?.showMenu()
            return
        }
        dialogs.showMenuPanel { action -> handleMenuAction(action) }
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.FLIP -> {
                boardView.flipped = !boardView.flipped
                getSharedPreferences("xiangqi", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
            }
            MenuAction.LOAD -> doLoadRecords()
            MenuAction.SAVE -> doSaveRecord()
            MenuAction.SETUP -> enterEditMode()
            MenuAction.RECORD -> showRecordText()
            MenuAction.SYSTEM -> dialogs.showSystemSettingsPanel(
                engine.currentThreads(),
                Runtime.getRuntime().availableProcessors(),
                engine.currentMultiPV,
                onPickThreads = { n ->
                    engine.setThreads(n)
                    Prefs.saveThreads(this, n)
                    lifecycleScope.launch {
                        setBusy(true)
                        engine.restart()
                        setBusy(false)
                        toast("线程数已设为 $n，引擎已重启生效")
                    }
                },
                onPickMultiPV = { n ->
                    // 实时生效：记为用户设定值 + setoption，无需重启引擎
                    engine.setMultiPVPreference(n)
                    Prefs.saveMultiPV(this, n)
                    lifecycleScope.launch { engine.setMultiPV(n) }
                }
            )
            MenuAction.ABOUT -> showAbout()
            MenuAction.EXIT -> doExit()
        }
    }

    private fun showAbout() {
        val useFairyX86 = EngineRuntime.isX86()
        val info = buildString {
            appendLine(if (useFairyX86) "中国象棋（Fairy-Stockfish AI）" else "中国象棋（皮卡鱼 AI）")
            appendLine("版本：${packageManager.getPackageInfo(packageName, 0).versionName}")
            appendLine()
            appendLine("引擎：${engine.engineName}")
            if (engine.engineAuthor.isNotEmpty()) appendLine("作者：${engine.engineAuthor}")
            appendLine("协议：标准 UCI（中国象棋）")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
            appendLine()
            appendLine("开源许可：")
            appendLine(if (useFairyX86) "Fairy-Stockfish 为 GPLv3 开源引擎，" else "Pikafish 为 GPLv3 开源引擎，")
            appendLine("本项目仅用于学习与自用。")
        }
        dialogs.showTextPanel(getString(R.string.menu_about), info)
    }

    private fun showRecordText() {
        val list = game.moveTextList()
        val text = if (list.isEmpty()) "本局暂无走棋记录" else list.joinToString("\n")
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveRecord() {
        lifecycleScope.launch {
            val name = ChessRecordIO.save(applicationContext, game.startFen(), game.uciMoveList())
            toast("已保存对局：$name")
        }
    }

    private fun doLoadRecords() {
        lifecycleScope.launch {
            val records = ChessRecordIO.listRecords(applicationContext)
            dialogs.showListPanel(getString(R.string.menu_load), records.map { it.fileName to it.label }) { fileName ->
                lifecycleScope.launch {
                    val loaded = ChessRecordIO.load(applicationContext, fileName)
                    if (loaded != null) {
                        cancelThinking()
                        editBarScroll.visibility = android.view.View.GONE
                        if (!game.loadFromRecord(loaded.startFen, loaded.moves)) {
                            toast("棋谱数据损坏，载入失败")
                            return@launch
                        }
                        resetRuleWarningState()
                        clearSelection()
                        refreshBoard()
                        persistState()
                        toast("已载入：$fileName")
                        runComputerIfNeeded()
                    } else {
                        toast("载入失败")
                    }
                }
            }
        }
    }

    private fun doExit() {
        // 退出前同步销毁引擎进程，释放资源（不依赖已可能取消的协程）
        engine.shutdownSync()
        engine.destroyScope()
        finishAffinity()
    }

    // ------------------------------------------------------------------
    // 悔棋 / 提示 / 返回
    // ------------------------------------------------------------------

    private fun onUndo() {
        if (onlineMode) {
            onlineController?.requestUndo()
            return
        }
        if (busy || game.editMode) return
        if (!game.canUndo()) {
            toast("没有可悔棋的着法")
            return
        }
        game.undoForHuman()
        resetRuleWarningState()
        clearSelection()
        refreshBoard()
    }

    private fun onHint() {
        if (onlineMode) {
            if (busy) return
            onlineController?.requestHint()
            return
        }
        if (busy || game.editMode) return
        if (game.isComputerTurn()) {
            toast("轮到电脑，无需提示")
            return
        }
        runHintNow()
    }

    private fun runHintNow() {
        if (busy || game.editMode) return
        if (game.evaluateResult() != GameResult.Playing) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            var fromPeerAi = false
            var move: Move? = null
            if (onlineMode && OnlineSession.canUsePeerAi()) {
                val remote = onlineController?.requestRemoteAiHint()
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                if (!remote.isNullOrBlank()) {
                    val m = pickMove(listOf(remote))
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
                val cands = engine.think(game.startFen(), game.uciMoveList(), game.hintDepth, searchPV())
                // 提示期间局面已变（新局/载入/摆局/取消）：直接丢弃，不要动新局面的 busy 状态
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                move = pickMove(cands)
            }
            val chosen = move
            if (chosen != null) {
                // 悬浮提示文本需在走子前生成（走子后起点棋子已移动）
                val prefix = if (fromPeerAi) "提示（对方 AI）：" else "提示："
                val hintText = "$prefix${Piece.displayChar(game.board[chosen.fromRow][chosen.fromCol])} ${ChessRule.moveToUci(chosen)}"
                setBusy(false)
                toast(hintText)
                // 自动帮当前轮到的一方走这一步（并触发电脑回应/胜负判定）
                doHumanMove(chosen)
            } else {
                setBusy(false)
                toast("引擎未返回提示")
            }
        }
    }

    /** ARM 端替 x86 对端用本机引擎计算提示；只返回 UCI 着法，不操作棋盘。 */
    private suspend fun computeSharedHint(depth: Int): String? {
        if (game.evaluateResult() != GameResult.Playing) return null
        if (!engine.isRunning()) engine.startEngine()
        if (!engine.isRunning()) return null
        val fen = game.startFen()
        val history = game.uciMoveList()
        val cands = withContext(Dispatchers.IO) {
            engine.think(fen, history, depth.coerceIn(1, 32), searchPV())
        }
        if (fen != game.startFen() || history != game.uciMoveList()) return null
        val move = pickMove(cands) ?: return null
        return ChessRule.moveToUci(move)
    }

    /** 【返回】：优先关闭弹窗；其次退出摆局；都没有则返回主菜单（翻转方向只由菜单控制）。 */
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
        // 无可返回层级：真正回到主菜单
        finish()
    }

    // ------------------------------------------------------------------
    // 走子交互
    // ------------------------------------------------------------------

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
            if (!isOnlineMyTurn()) { toast("还没轮到你走棋"); return }
        }
        if (game.evaluateResult() != GameResult.Playing) return
        if (game.isComputerTurn()) return

        // 已选中且点击的是合法落点 → 走子
        val sel = selected
        if (sel != null && currentLegal.any { it.toRow == row && it.toCol == col }) {
            doHumanMove(Move(sel[0], sel[1], row, col))
            return
        }

        // 否则尝试选中本方棋子
        val piece = game.board[row][col]
        if (Piece.belongsTo(piece, game.turn)) {
            selected = intArrayOf(row, col)
            currentLegal = game.legalTargetsFor(row, col)
            boardView.selected = selected
            boardView.legalTargets = currentLegal
            boardView.hintMove = null
        } else {
            clearSelection()
        }
    }

    private fun doHumanMove(move: Move) {
        val captured = game.board[move.toRow][move.toCol] != Piece.EMPTY
        if (!game.playMove(move)) return
        val result = game.evaluateResult()
        // 先起音效，再做其余界面刷新，尽量做到“落子即响”
        announceMove(captured, result)
        clearSelection()
        refreshBoard()
        if (onlineMode) {
            onlineController?.onLocalStateChanged()
            if (result != GameResult.Playing) {
                onlineController?.markEnded()
                handleGameOver(result)
            } else {
                maybeShowRuleWarning()
            }
            return
        }
        if (result != GameResult.Playing) {
            handleGameOver(result)
        } else {
            if (!game.isComputerTurn()) maybeShowRuleWarning()
            runComputerIfNeeded()
        }
    }

    private fun clearSelection() {
        selected = null
        currentLegal = emptyList()
        boardView.selected = null
        boardView.legalTargets = emptyList()
    }

    // ------------------------------------------------------------------
    // 电脑走棋（协程循环，避免递归栈）
    // ------------------------------------------------------------------

    private fun runComputerIfNeeded() {
        if (onlineMode) return
        if (busy || game.editMode) return
        if (!game.isComputerTurn()) return
        if (game.evaluateResult() != GameResult.Playing) {
            handleGameOver(game.evaluateResult())
            return
        }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break            // 已开新局/载入/摆局，终止旧循环
                if (!game.isComputerTurn()) break
                val result = game.evaluateResult()
                if (result != GameResult.Playing) {
                    handleGameOver(result)
                    break
                }
                val startFen = game.startFen()
                val moves = game.uciMoveList()
                val depth = game.computerDepth
                val cands = engine.think(startFen, moves, depth, searchPV())
                if (gen != generation) break            // 思考期间局面已变，丢弃结果
                val move = pickMove(cands)
                if (move == null) {
                    if (engine.isRunning()) toast("引擎未返回走法")
                    break
                }
                // 若引擎返回的走法被规则判定非法（极少发生），终止循环避免死循环
                val captured = game.board[move.toRow][move.toCol] != Piece.EMPTY
                if (!game.playMove(move)) break
                val resultAfter = game.evaluateResult()
                // 先起音效再刷新界面，避免额外重绘拖慢落子声
                announceMove(captured, resultAfter)
                refreshBoard()
                // 电脑走完后可能已经将死/困毙/判和玩家；此时轮次不再属于电脑，
                // 必须在跳出循环前结算，否则界面会无提示地卡在终局。
                if (resultAfter != GameResult.Playing) {
                    handleGameOver(resultAfter)
                    break
                }
            }
            if (gen == generation) {
                setBusy(false)
                if (gen == generation) maybeShowRuleWarning()
            }
        }
    }

    /**
     * 本轮搜索用的 MultiPV：当前局面已重复出现 2 次时临时升到 4，
     * 好让引擎给出 4 条候选用来挑不重复的那步；恢复正常则由 [syncAutoMultiPV] 切回用户设定。
     */
    private fun searchPV(): Int =
        if (game.currentOccurrence() >= 2) 4.coerceAtLeast(engine.multiPV) else engine.multiPV

    /**
     * 从引擎候选里挑一步合法着：优先取不会造成重复的那条（首选不重复时就用首选）；
     * 全都重复才退回首选，再由三次判和兜底。不做任何随机换着。
     */
    private fun pickMove(candidates: List<String>): Move? {
        var first: Move? = null
        for (uci in candidates) {
            val m = ChessRule.uciToMove(uci) ?: continue
            if (!ChessRule.inBoard(m.fromRow, m.fromCol) || !ChessRule.inBoard(m.toRow, m.toCol)) continue
            if (!Piece.belongsTo(game.board[m.fromRow][m.fromCol], game.turn)) continue
            if (m !in ChessRule.legalMoves(game.board, m.fromRow, m.fromCol)) continue
            if (first == null) first = m
            if (!game.wouldRepeat(m)) return m
        }
        return first
    }

    private fun handleGameOver(result: GameResult) {
        if (result == GameResult.Playing) return
        if (onlineMode) onlineController?.markEnded()
        val msg = when (result) {
            is GameResult.Checkmate -> "将死！${sideName(result.winner)}获胜"
            is GameResult.Stalemate -> "困毙！${sideName(result.winner)}获胜"
            is GameResult.PerpetualViolation -> "${result.kind}违规判负！${sideName(result.winner)}获胜"
            GameResult.Draw -> "和棋：${game.drawReasonText()}"
            else -> return
        }
        toast(msg)
    }

    /**
     * 规则预警：像「提示」一样用短暂的 Toast 浮出，不遮挡棋盘、不需要点确认。
     * 在轮到玩家行动且局面仍在进行时检查，电脑思考期间不弹，避免文案被电脑应手作废。
     */
    private fun maybeShowRuleWarning() {
        if (game.editMode || busy) return
        if (game.evaluateResult() != GameResult.Playing) return
        if (game.isComputerTurn()) return
        val plies = game.noCapturePlies()
        if (plies < lastNoCapturePlies) naturalWarned.clear()
        lastNoCapturePlies = plies
        val perpetual = game.perpetualWarning()
        if (perpetual == null) {
            lastPerpetualWarningKey = null
        } else {
            val key = "${perpetual.kind}:${perpetual.violator?.name ?: "BOTH"}"
            if (key != lastPerpetualWarningKey) {
                lastPerpetualWarningKey = key
                val v = perpetual.violator
                val action = if (perpetual.kind == "长将") "将军" else "追捉"
                val msg = if (v == null) {
                    "${perpetual.kind}预警：双方连续${action}，继续重复同一局面将判和棋"
                } else {
                    "${perpetual.kind}预警：${sideName(v)}连续${action}形成循环，再重复一次将判${sideName(v)}${perpetual.kind}负"
                }
                toastLong(msg)
                return
            }
        }
        val left = game.naturalLimitRemaining()
        if (ChessGameManager.nextNaturalWarningThreshold(left, naturalWarned) == null) return
        // 把当前已达到的阈值一并记为已提醒，避免读档/一次跨越多个档位时连弹多次。
        naturalWarned.addAll(ChessGameManager.NATURAL_WARNING_REMAINING.filter { it >= left })
        toastLong("自然限着预警：已连续无吃子 $plies/120 步，还剩 $left 步将判和")
    }

    /** 清空自然限着预警记录（新局/读档/悔棋/摆局时调用）。 */
    private fun resetRuleWarningState() {
        naturalWarned.clear()
        lastNoCapturePlies = game.noCapturePlies()
        lastPerpetualWarningKey = null
    }

    private fun sideName(side: Side) = if (side == Side.RED) "红方" else "黑方"

    // ------------------------------------------------------------------
    // 摆设棋局（编辑模式）
    // ------------------------------------------------------------------

    private fun enterEditMode() {
        cancelThinking()
        resetRuleWarningState()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = Piece.R_PAWN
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
            resetRuleWarningState()
            refreshBoard()
            persistState()
        }
        editBarScroll.visibility = android.view.View.GONE
    }

    private fun finishSetup() {
        // 摆局必须保留双方将/帅；缺将的“对局”不是合法象棋局面，进入后判定与引擎行为都会异常
        if (ChessRule.findKing(game.board, Side.RED) == null || ChessRule.findKing(game.board, Side.BLACK) == null) {
            toast("摆局必须双方各保留一个将/帅，请补上后再完成")
            return
        }
        val redToMove = game.turn == Side.RED
        cancelThinking()
        exitEditMode()
        // 以当前棋盘为新局面，清空历史，沿用摆局前的轮走方
        game.setPosition(ChessRule.cloneBoard(game.board), if (redToMove) Side.RED else Side.BLACK)
        resetRuleWarningState()
        refreshBoard()
        toast(if (redToMove) "摆局完成，红方先行" else "摆局完成，黑方先行")
        runComputerIfNeeded()
    }

    private fun handleEditTap(row: Int, col: Int) {
        game.editPlace(row, col, editBrush)
        boardView.board = game.board
        boardView.invalidate()
    }

    /** 构建摆局工具栏：红黑棋子 + 橡皮擦 + 清空 + 完成。 */
    private fun buildEditBar() {
        editBar.removeAllViews()
        val redPieces = listOf(Piece.R_KING, Piece.R_ADVISOR, Piece.R_ELEPHANT, Piece.R_HORSE, Piece.R_CHARIOT, Piece.R_CANNON, Piece.R_PAWN)
        val blackPieces = listOf(Piece.B_KING, Piece.B_ADVISOR, Piece.B_ELEPHANT, Piece.B_HORSE, Piece.B_CHARIOT, Piece.B_CANNON, Piece.B_PAWN)
        for (p in redPieces) editBar.addView(editPieceButton(p))
        for (p in blackPieces) editBar.addView(editPieceButton(p))
        editBar.addView(editToolButton("擦") { editBrush = Piece.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.board = game.board; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun editPieceButton(piece: Char): TextView {
        return TextView(this).apply {
            text = Piece.displayChar(piece)
            setTextColor(if (Piece.isRed(piece)) 0xFFC0392B.toInt() else 0xFF3B2A00.toInt())
            textSize = 20f
            gravity = Gravity.CENTER
            setBackgroundResource(R.drawable.btn_action)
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

    // ------------------------------------------------------------------
    // 界面刷新
    // ------------------------------------------------------------------

    private fun persistState() {
        if (onlineMode) return
        GameStore.put(this, "xiangqi", game.saveState())
    }

    private fun refreshBoard() {
        boardView.board = game.board
        boardView.lastMove = game.lastMove
        boardView.selected = selected
        boardView.legalTargets = currentLegal
        boardView.hintMove = null
        boardView.invalidate()
        updateUndoEnabled()
        syncAutoMultiPV()
    }

    private fun updateUndoEnabled() {
        btnUndo.isEnabled = if (onlineMode) {
            game.canUndo() && !busy && !(onlineController?.isBusyWaiting() ?: false) && !(onlineController?.isEnded() ?: false)
        } else {
            game.canUndo() && !busy && !game.editMode
        }
    }

    /**
     * 局面重复出现 2 次时立刻把引擎 MultiPV 提到 2（实时 setoption，不用等 AI 思考），
     * 恢复正常就切回用户设定值。系统设置界面读的是引擎真实生效值，因此数字会跟着变。
     */
    private fun syncAutoMultiPV() {
        if (game.editMode) return
        val want = searchPV()
        if (engine.currentMultiPV != want) {
            lifecycleScope.launch { engine.setMultiPV(want) }
        }
    }

    private fun setBusy(b: Boolean) {
        busy = b
        updateUndoEnabled()
        // AI 思考提示条：思考期间常驻显示，思考结束隐藏；位于棋盘上方空白处，不遮挡棋盘
        thinkingIndicator.visibility = if (b) android.view.View.VISIBLE else android.view.View.GONE
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun toastLong(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    // ------------------------------------------------------------------
    // 音效与语音播报（本地 WAV 音效 + 人声，不再使用系统 TTS）
    // ------------------------------------------------------------------

    private fun announceMove(captured: Boolean, result: GameResult = game.evaluateResult()) {
        val checkmate = result is GameResult.Checkmate
        val check = result == GameResult.Playing && game.isCurrentInCheck()
        soundPlayer.playMove(captured, check, checkmate, sfxVol)
    }

    override fun onResume() {
        super.onResume()
        // 从主菜单设置页返回时同步最新音量
        sfxVol = Prefs.loadSfxVol(this)
    }

    override fun onPause() {
        super.onPause()
        if (::soundPlayer.isInitialized) soundPlayer.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        onlineController?.dispose()
        onlineController = null
        if (::soundPlayer.isInitialized) soundPlayer.release()
        // 此时 lifecycleScope 已被取消，无法再挂起；用同步方式确保引擎进程被销毁，防止后台残留
        engine.shutdownSync()
        engine.destroyScope()
    }
}
