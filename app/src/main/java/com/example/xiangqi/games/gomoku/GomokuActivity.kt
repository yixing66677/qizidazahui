package com.example.xiangqi.games.gomoku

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
import com.example.xiangqi.core.engine.PlayLevel
import com.example.xiangqi.core.engine.PiskvorkEngine
import com.example.xiangqi.core.GameSaves
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.labelForDepth
import com.example.xiangqi.online.OnlineGame
import com.example.xiangqi.online.OnlineGameController
import com.example.xiangqi.online.OnlineSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 五子棋主界面：棋盘 + GomokuGameManager + 内置 AI(GomokuAi) + DialogManager。
 * 交互范式参考象棋：底部 新局/设置/悔棋/菜单/提示/返回；人机对弈；提示=自动落子+悬浮提示；
 * 思考期间顶部显示提示条；支持摆局。引擎：Rapfi(Piskvork) 优先，失败时内置 AI 自动降级。
 */
class GomokuActivity : AppCompatActivity() {

    private lateinit var boardView: GomokuBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: android.view.View
    private lateinit var editBarScroll: HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private var editBrush: Char = GomokuRule.BLACK
    private var editBackup: String? = null

    private val game = GomokuGameManager()
    private lateinit var engine: PiskvorkEngine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0
    private var onlineMode = false
    private var onlineController: OnlineGameController? = null

    /** 0=自由，1=标准，2=连珠（由主菜单入口传入）。 */
    private var rule: Int = GomokuRule.RULE_FREE
    private val saveKey: String
        get() = when (rule) {
            GomokuRule.RULE_STANDARD -> "gomoku_standard"
            GomokuRule.RULE_RENJU -> "gomoku_renju"
            else -> "gomoku"
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_gomoku)
        rule = intent.getIntExtra(EXTRA_RULE, GomokuRule.RULE_FREE).coerceIn(0, 2)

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

        engine = PiskvorkEngine(
            applicationContext,
            EngineProcess(
                "librapfi.so",
                listOf(
                    "config.toml", "model260809.bin",
                    "mix9svqfreestyle_bsmix.bin.lz4",
                    "mix9svqstandard_bs15.bin.lz4",
                    "mix9svqrenju_bs15_black.bin.lz4",
                    "mix9svqrenju_bs15_white.bin.lz4"
                ),
                "gomoku"
            ),
            logTag = "PiskvorkEngine"
        )
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onPointTap = { r, c -> onPointTap(r, c) }

        // 载入上次对局与翻转设置
        onlineMode = OnlineSession.isOnlineIntent(intent)
        boardView.flipped = false
        engine.setRule(rule)
        if (onlineMode) {
            val myFirst = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
            val extraSize = intent.getIntExtra(OnlineSession.EXTRA_SIZE, GOMOKU_SIZE)
            val size = if (rule == GomokuRule.RULE_FREE && GomokuRule.isValidFreeSize(extraSize)) extraSize else GOMOKU_SIZE
            game.blackIsComputer = false
            game.whiteIsComputer = false
            game.hintDepth = intent.getIntExtra(OnlineSession.EXTRA_HINT_DEPTH, EngineLevel.ADVANCED.depth)
            game.editMode = false
            game.reset(size, rule)
            boardView.flipped = !myFirst
        } else {
            boardView.flipped = getSharedPreferences("gomoku", MODE_PRIVATE).getBoolean("flipped", false)
            val saved = GameStore.get(this, saveKey)
            if (saved == null || !game.loadState(saved, rule)) game.reset(GOMOKU_SIZE, rule)
        }
        boardView.board = game.board

        setupButtons()
        if (onlineMode) setupOnline()

        lifecycleScope.launch {
            engine.start()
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

    private fun onlineKind(): OnlineGame = when (rule) {
        GomokuRule.RULE_STANDARD -> OnlineGame.GOMOKU_STANDARD
        GomokuRule.RULE_RENJU -> OnlineGame.GOMOKU_RENJU
        else -> OnlineGame.GOMOKU_FREE
    }

    private fun setupOnline() {
        val first = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
        val ctrl = OnlineGameController(
            activity = this,
            dialogs = dialogs,
            kind = onlineKind(),
            initialFirst = first,
            getHintDepth = { game.hintDepth },
            setHintDepth = { game.hintDepth = it },
            getState = { game.saveState() },
            applySnapshot = { s ->
                cancelThinking()
                game.loadState(s, rule)
                game.blackIsComputer = false
                game.whiteIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                refreshBoard()
            },
            afterSnapshotApplied = { checkOnlineResult() },
            isMyTurn = { onlineController?.meFirst?.let { (game.turn == GomokuRule.BLACK) == it } ?: false },
            canUndo = { game.canUndo() },
            performHint = { runHintNow() },
            computeSharedHint = { depth -> computeSharedHint(depth) },
            performUndoSteps = { },
            resumeDeadPhase = { },
            isDeadPhase = { false },
            resetGame = { depth, myFirst ->
                cancelThinking()
                game.hintDepth = depth
                game.blackIsComputer = false
                game.whiteIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                val size = if (rule == GomokuRule.RULE_FREE && GomokuRule.isValidFreeSize(game.size)) game.size else GOMOKU_SIZE
                game.reset(size, rule)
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
        if (r != GomokuResult.Playing) handleResult(r)
    }

    // ---------------- 弹窗 ----------------

    private fun showNewGameDialog() {
        if (onlineMode) {
            onlineController?.showNewGamePanel()
            return
        }
        val ruleNames = listOf("自由五子棋", "标准五子棋", "连珠（禁手）")
        var sizeRowHolder: OptionRow? = null
        val freeSizeLabels = GomokuRule.FREE_SIZES.map { getString(R.string.size_n, it) }
        val freeSizeValues = GomokuRule.FREE_SIZES
        fun syncSizeRow(isFree: Boolean) {
            val sr = sizeRowHolder ?: return
            if (isFree) {
                sr.popupLabels = freeSizeLabels
                sr.popupValues = freeSizeValues
                if (sr.popupValue !in sr.popupValues) sr.popupValue = GOMOKU_SIZE
            } else {
                sr.popupLabels = listOf("15×15（该规则固定）")
                sr.popupValues = listOf(15)
                sr.popupValue = 15
            }
        }
        val ruleRow = OptionRow("对局规则", isPopup = true, popupValue = rule,
            popupLabels = ruleNames, popupValues = listOf(0, 1, 2),
            onChanged = { r -> syncSizeRow(r.popupValue == 0) })
        val currentFreeSize = if (GomokuRule.isValidFreeSize(game.size)) game.size else GOMOKU_SIZE
        val sizeRow = OptionRow(getString(R.string.lbl_board_size), isPopup = true,
            popupValue = if (rule == GomokuRule.RULE_FREE) currentFreeSize else 15,
            popupLabels = if (rule == GomokuRule.RULE_FREE) freeSizeLabels else listOf("15×15（该规则固定）"),
            popupValues = if (rule == GomokuRule.RULE_FREE) freeSizeValues else listOf(15))
        sizeRowHolder = sizeRow
        if (sizeRow.popupValue !in sizeRow.popupValues) sizeRow.popupValue = GOMOKU_SIZE
        val rows = listOf(
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            ruleRow,
            sizeRow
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
        game.blackIsComputer = rows[0].index == 1
        game.whiteIsComputer = rows[1].index == 1
        game.computerDepth = rows[2].levelDepth
        val newRule = rows[3].popupValue.coerceIn(0, 2)
        rule = newRule
        engine.setRule(newRule)
        val newSize = if (newRule == GomokuRule.RULE_FREE) rows[4].popupValue else GOMOKU_SIZE
        game.reset(newSize, newRule)
        refreshBoard()
        persistState()
        runComputerIfNeeded()
    }

    private fun showSettingsDialog() {
        if (onlineMode) {
            onlineController?.showSettingsPanel()
            return
        }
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
                getSharedPreferences("gomoku", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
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
        val list = game.moveHistory()
        val text = if (list.isEmpty()) "本局暂无走棋记录" else buildString {
            list.forEachIndexed { i, p ->
                val side = if (i % 2 == 0) "黑" else "白"
                appendLine("${i + 1}. $side (${p.first + 1},${p.second + 1})")
            }
        }.trimEnd()
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveGame() {
        val name = GameSaves.save(this, saveKey, game.saveState())
        toast("已保存对局：$name")
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, saveKey)
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, saveKey, id)
            if (s != null && game.loadState(s, rule)) {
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
        val ruleName = when (rule) {
            GomokuRule.RULE_STANDARD -> "标准五子棋"
            GomokuRule.RULE_RENJU -> "连珠（禁手）"
            else -> "自由五子棋"
        }
        val info = buildString {
            appendLine(ruleName)
            appendLine("引擎：Rapfi (Piskvork)，引擎优先、内置 AI 自动降级")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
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
        if (busy || game.editMode) return
        if (!game.canUndo()) {
            toast("没有可悔棋的着法")
            return
        }
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (onlineMode) {
            if (!busy) onlineController?.requestHint()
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
        if (game.result() != GomokuResult.Playing) return
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            var fromPeerAi = false
            var pos: Pair<Int, Int>? = null
            if (onlineMode && OnlineSession.canUsePeerAi()) {
                val remote = onlineController?.requestRemoteAiHint()
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                if (!remote.isNullOrBlank()) {
                    val p = parseRemotePos(remote, game.board.size)
                    val checkBoard = snapshotBoard()
                    if (p != null && GomokuRule.canPlace(checkBoard, p.first, p.second) &&
                        !isForbiddenOn(checkBoard, game.turn, p.first, p.second, rule)) {
                        fromPeerAi = true
                        pos = p
                    } else {
                        toast("对方 AI 返回的着法无效，回退本机引擎")
                    }
                } else {
                    toast("对方 AI 暂不可用，回退本机引擎")
                }
            }
            if (pos == null) {
                // 提示用常驻 Figrid：BOARD 把当前局面喂进去、“该走方(人类)”标 1，引擎替人类算一手
                val side = game.turn
                val ms = figridMs(game.hintDepth)
                val stateBeforeLocal = game.saveState()
                val boardForEngine = snapshotBoard()
                val raw = engine.think(
                    GomokuRule.toPiskvorkBoard(boardForEngine, side),
                    PlayLevel.MoveTime(ms)
                )
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                val stateChanged = stateBeforeLocal != game.saveState()
                val boardSnapshot = if (stateChanged) snapshotBoard() else boardForEngine
                var localPos = if (stateChanged) null
                else raw?.let { GomokuRule.parsePiskvorkMove(it, boardSnapshot.size) }
                if (localPos == null || !GomokuRule.canPlace(boardSnapshot, localPos.first, localPos.second) ||
                    isForbiddenOn(boardSnapshot, side, localPos.first, localPos.second, rule)) {
                    // 引擎未返回或给出禁手时，改用内置 AI，并同样过滤连珠禁手点（黑方禁手只限制黑棋）
                    val sideForAi = if (stateChanged) game.turn else side
                    localPos = GomokuAi.bestMoveWithForbidden(boardSnapshot, sideForAi) { who, r, c ->
                        isForbiddenOn(boardSnapshot, who, r, c, rule)
                    }
                }
                pos = localPos
            }
            setBusy(false)
            if (gen != generation) return@launch
            val chosen = pos
            if (chosen == null) { toast("没有可提示的合法落点"); return@launch }
            val prefix = if (fromPeerAi) "提示（对方 AI）：" else "提示："
            toast("${prefix}建议落子 (${chosen.first + 1},${chosen.second + 1})")
            doHumanMove(chosen.first, chosen.second)
        }
    }

    private fun snapshotBoard(): Array<CharArray> =
        Array(game.board.size) { r -> game.board[r].clone() }

    /** 与 GomokuGameManager.isForbiddenMoveFor 同规则，但在指定副本上判断，不碰实时棋盘。 */
    private fun isForbiddenOn(
        board: Array<CharArray>,
        side: Char,
        r: Int,
        c: Int,
        ruleValue: Int
    ): Boolean {
        if (!GomokuRule.canPlace(board, r, c)) return true
        if (ruleValue != GomokuRule.RULE_RENJU || side != GomokuRule.BLACK) return false
        board[r][c] = GomokuRule.BLACK
        val forbidden = GomokuRule.renjuForbiddenReason(board, r, c) != null
        board[r][c] = GomokuRule.EMPTY
        return forbidden
    }

    /** 联机对端返回格式：`"r,c"`（0 基）。 */
    private fun parseRemotePos(raw: String, size: Int): Pair<Int, Int>? {
        val parts = raw.trim().split(",")
        if (parts.size != 2) return null
        val r = parts[0].trim().toIntOrNull() ?: return null
        val c = parts[1].trim().toIntOrNull() ?: return null
        if (r !in 0 until size || c !in 0 until size) return null
        return r to c
    }

    /** ARM 端替 x86 对端计算提示；只用棋盘深拷贝计算并返回 `"r,c"`，不操作棋盘。 */
    private suspend fun computeSharedHint(depth: Int): String? {
        if (game.result() != GomokuResult.Playing) return null
        if (!engine.isRunning()) engine.start()
        val stateBefore = game.saveState()
        val n = game.board.size
        val side = game.turn
        val ruleSnapshot = rule
        val board = snapshotBoard()
        val result = withContext(Dispatchers.IO) {
            var best: Pair<Int, Int>? = null
            if (engine.isRunning()) {
                val raw = engine.think(
                    GomokuRule.toPiskvorkBoard(board, side),
                    PlayLevel.MoveTime(figridMs(depth.coerceIn(1, 32)))
                )
                val parsed = raw?.let { GomokuRule.parsePiskvorkMove(it, n) }
                if (parsed != null && GomokuRule.canPlace(board, parsed.first, parsed.second) &&
                    !isForbiddenOn(board, side, parsed.first, parsed.second, ruleSnapshot)) {
                    best = parsed
                }
            }
            if (best == null) {
                best = GomokuAi.bestMoveWithForbidden(board, side) { who, r, c ->
                    isForbiddenOn(board, who, r, c, ruleSnapshot)
                }
            }
            best?.let { "${it.first},${it.second}" }
        }
        if (stateBefore != game.saveState()) return null
        return result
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
            if (!(c.meFirst && game.turn == GomokuRule.BLACK || !c.meFirst && game.turn != GomokuRule.BLACK)) {
                toast("还没轮到你走棋"); return
            }
        }
        if (game.result() != GomokuResult.Playing) return
        if (game.isComputerTurn()) return
        if (!GomokuRule.canPlace(game.board, row, col)) return
        doHumanMove(row, col)
    }

    private fun doHumanMove(row: Int, col: Int) {
        if (!game.play(row, col)) return
        refreshBoard()
        val result = game.result()
        if (onlineMode) {
            onlineController?.onLocalStateChanged()
            if (result != GomokuResult.Playing) {
                onlineController?.markEnded()
                handleResult(result)
            }
            return
        }
        if (result != GomokuResult.Playing) handleResult(result) else runComputerIfNeeded()
    }

    // ---------------- 电脑走棋 ----------------

    private fun runComputerIfNeeded() {
        if (onlineMode) return
        if (busy || game.editMode) return
        if (!game.isComputerTurn()) return
        if (game.result() != GomokuResult.Playing) {
            handleResult(game.result())
            return
        }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break
                if (!game.isComputerTurn()) break
                val result = game.result()
                if (result != GomokuResult.Playing) {
                    handleResult(result)
                    break
                }
                val side = game.turn
                val ms = figridMs(game.computerDepth)
                val raw = engine.think(
                    GomokuRule.toPiskvorkBoard(game.board, side),
                    PlayLevel.MoveTime(ms)
                )
                if (gen != generation) break
                var pos = raw?.let { GomokuRule.parsePiskvorkMove(it, game.board.size) }
                // 引擎走法缺失、非法或是连珠禁手时，降级内置 AI（同样避开禁手）
                if (pos == null || !GomokuRule.canPlace(game.board, pos.first, pos.second) || game.isForbiddenMove(pos.first, pos.second)) {
                    pos = GomokuAi.bestMoveWithForbidden(game.board, side) { who, r, c -> game.isForbiddenMoveFor(who, r, c) }
                }
                if (gen != generation || !game.isComputerTurn() || pos == null) break
                if (!GomokuRule.canPlace(game.board, pos.first, pos.second) || game.isForbiddenMove(pos.first, pos.second)) break
                if (!game.play(pos.first, pos.second)) break
                refreshBoard()
            }
            if (gen == generation) setBusy(false)
        }
    }

    private fun handleResult(result: GomokuResult) {
        if (result == GomokuResult.Playing) return
        if (onlineMode) onlineController?.markEnded()
        val msg = when (result) {
            is GomokuResult.Win -> result.reason ?: ((if (result.blackWins) "黑方" else "白方") + "五连获胜！")
            GomokuResult.Draw -> "棋盘下满，平局"
            else -> return
        }
        toast(msg)
    }

    // ---------------- 摆设棋局 ----------------

    private fun enterEditMode() {
        cancelThinking()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = GomokuRule.BLACK
        boardView.hintMove = null
        buildEditBar()
        editBarScroll.visibility = android.view.View.VISIBLE
        btnUndo.isEnabled = false
        toast("摆局模式：选择黑白子后点棋盘放置")
    }

    private fun exitEditMode(cancel: Boolean = false) {
        if (game.editMode) {
            game.editMode = false
            if (cancel) {
                val backup = editBackup
                if (backup != null) game.loadState(backup, rule)
                persistState()
            }
            editBackup = null
            refreshBoard()
        }
        editBarScroll.visibility = android.view.View.GONE
    }

    private fun finishSetup() {
        val blackToMove = game.turn == GomokuRule.BLACK
        cancelThinking()
        exitEditMode(cancel = false)
        game.setPosition(game.board, blackToMove)
        refreshBoard()
        toast(if (blackToMove) "摆局完成，黑方先行" else "摆局完成，白方先行")
        runComputerIfNeeded()
    }

    private fun handleEditTap(row: Int, col: Int) {
        game.editPlace(row, col, editBrush)
        boardView.board = game.board
        boardView.invalidate()
    }

    private fun buildEditBar() {
        editBar.removeAllViews()
        editBar.addView(editPieceButton(GomokuRule.BLACK, "●"))
        editBar.addView(editPieceButton(GomokuRule.WHITE, "○"))
        editBar.addView(editToolButton("擦") { editBrush = GomokuRule.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.board = game.board; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun editPieceButton(side: Char, glyph: String): TextView {
        return TextView(this).apply {
            text = glyph
            setTextColor(if (side == GomokuRule.BLACK) 0xFF1B1B1B.toInt() else 0xFFFAFAFA.toInt())
            textSize = 26f
            gravity = Gravity.CENTER
            setBackgroundColor(if (side == GomokuRule.BLACK) 0xFFDDDDDD.toInt() else 0xFF444444.toInt())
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

    /** 把水平深度映射为 Figrid 每手时间预算(ms)，通过 INFO timeout_turn 精确刹车。 */
    private fun figridMs(depth: Int): Long = when {
        depth <= 6 -> 500L
        depth <= 10 -> 1000L
        depth <= 14 -> 2000L
        depth <= 18 -> 4000L
        depth <= 24 -> 8000L
        else -> 15000L
    }

    // ---------------- 刷新 ----------------

    private fun persistState() {
        if (onlineMode || game.editMode) return
        GameStore.put(this, saveKey, game.saveState())
    }

    private fun refreshBoard() {
        boardView.board = game.board
        boardView.lastMove = game.lastMove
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

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    override fun onDestroy() {
        super.onDestroy()
        onlineController?.dispose()
        onlineController = null
        engine.shutdownSync()
        engine.destroyScope()
    }

    companion object {
        const val EXTRA_RULE = "gomoku_rule"

        fun start(context: android.content.Context, rule: Int) {
            context.startActivity(
                android.content.Intent(context, GomokuActivity::class.java)
                    .putExtra(EXTRA_RULE, rule)
            )
        }
    }
}
