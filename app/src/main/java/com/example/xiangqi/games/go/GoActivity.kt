package com.example.xiangqi.games.go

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
import com.example.xiangqi.core.engine.GtpEngine
import com.example.xiangqi.core.engine.PlayLevel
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
 * 围棋主界面：GoBoardView + GoGameManager + KataGo(GtpEngine) + DialogManager。
 * 人类点交点落子 → 引擎 genmove 应一手。CPU 下 genmove 可能较慢(数十秒)。
 */
class GoActivity : AppCompatActivity() {

    private lateinit var boardView: GoBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var btnPass: TextView
    private lateinit var scoringBanner: TextView
    private lateinit var thinkingIndicator: android.view.View
    private lateinit var editBarScroll: HorizontalScrollView
    private lateinit var editBar: LinearLayout
    private var editBrush: Char = GoRule.BLACK
    private var editBackup: String? = null

    private val game = GoGameManager()
    private lateinit var engine: GtpEngine
    private lateinit var dialogs: DialogManager

    private var busy = false
    private var generation = 0
    private var onlineMode = false
    private var onlineController: OnlineGameController? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_go)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        btnPass = findViewById(R.id.btnPass)
        scoringBanner = findViewById(R.id.scoringBanner)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        editBarScroll = findViewById(R.id.editBarScroll)
        editBar = findViewById(R.id.editBar)

        engine = GtpEngine(
            applicationContext,
            EngineProcess("libkatago.so", listOf(MODEL), "go"),
            modelAsset = MODEL,
            logTag = "GoEngine"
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
            val extraSize = intent.getIntExtra(OnlineSession.EXTRA_SIZE, 19)
            val size = if (extraSize == 9 || extraSize == 13 || extraSize == 19) extraSize else 19
            game.blackIsComputer = false
            game.whiteIsComputer = false
            game.hintDepth = intent.getIntExtra(OnlineSession.EXTRA_HINT_DEPTH, EngineLevel.ADVANCED.depth)
            game.editMode = false
            game.reset(size)
            boardView.flipped = !myFirst
        } else {
            boardView.flipped = getSharedPreferences("go", MODE_PRIVATE).getBoolean("flipped", false)
            val saved = GameStore.get(this, "go")
            if (saved == null || !game.loadState(saved)) game.reset()
        }
        boardView.board = game.board
        boardView.deadMarks = game.deadMarks

        setupButtons()
        if (onlineMode) setupOnline()
        else if (game.isDeadPhase()) handleDeadPhaseStarted(showToast = false)

        lifecycleScope.launch {
            engine.start()
            if (engine.isUnavailable() && !onlineMode) toast("当前设备没有可用的围棋 AI 引擎")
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
        findViewById<TextView>(R.id.btnPass).setOnClickListener { onPass() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { onBack() }
        refreshBoard()
    }

    // ---------------- 联机模式 ----------------

    private fun setupOnline() {
        val first = intent.getBooleanExtra(OnlineSession.EXTRA_MY_FIRST, true)
        val ctrl = OnlineGameController(
            activity = this,
            dialogs = dialogs,
            kind = OnlineGame.GO,
            initialFirst = first,
            getHintDepth = { game.hintDepth },
            setHintDepth = { game.hintDepth = it },
            getState = { game.saveState() },
            applySnapshot = { },
            afterSnapshotApplied = { },
            isMyTurn = { onlineController?.meFirst?.let { (game.turn == GoRule.BLACK) == it } ?: false },
            canUndo = { game.canUndo() },
            performHint = { runHintNow() },
            computeSharedHint = { depth -> computeSharedHint(depth) },
            performUndoSteps = { steps ->
                cancelThinking()
                var done = 0
                while (done < steps && game.canUndo()) {
                    game.undoForHuman()
                    done++
                }
                refreshBoard()
            },
            resumeDeadPhase = {
                game.resumeFromDeadPhase()
                refreshBoard()
            },
            isDeadPhase = { game.isDeadPhase() },
            resetGame = { depth, myFirst ->
                cancelThinking()
                val size = game.size
                game.hintDepth = depth
                game.blackIsComputer = false
                game.whiteIsComputer = false
                game.editMode = false
                editBarScroll.visibility = android.view.View.GONE
                game.reset(size)
                boardView.flipped = !myFirst
                refreshBoard()
            },
            flipBoard = { boardView.flipped = !boardView.flipped },
            showRecord = { showRecordText() },
            showAbout = { showAbout() },
            exitApp = { doExit() },
            onLeaveMatch = { finish() },
            applyGoPlay = { r, c ->
                cancelThinking()
                if (game.play(r, c)) { refreshBoard(); checkOnlineGoResult() }
            },
            applyGoPass = {
                cancelThinking()
                game.pass()
                refreshBoard()
                if (game.isDeadPhase()) {
                    toast("双方连续停一手，进入死子确认阶段")
                    handleDeadPhaseStarted(showToast = false)
                } else {
                    toast("对手停一手")
                    checkOnlineGoResult()
                }
            },
            applyGoToggleDead = { r, c ->
                if (game.isDeadPhase() && game.toggleDeadAt(r, c)) {
                    val marked = game.deadMarks.getOrNull(r)?.getOrNull(c) == true
                    toast(if (marked) "对手将一处标记为死子" else "对手取消了一处死子标记")
                    refreshBoard()
                }
            },
            applyGoConfirmDead = { senderFirst ->
                if (game.isDeadPhase()) {
                    val side = if (senderFirst) GoRule.BLACK else GoRule.WHITE
                    game.confirmDead(side)
                    refreshBoard()
                    val r = game.result()
                    if (r != null) {
                        toast(r)
                        onlineController?.markEnded()
                        updateActionButtons()
                    } else {
                        toast("对手已确认死子，请核对并点击“确认死子”")
                    }
                }
            }
        )
        onlineController = ctrl
        ctrl.start()
    }

    private fun checkOnlineGoResult() {
        val r = game.result() ?: return
        toast(r)
        onlineController?.markEnded()
        updateActionButtons()
    }

    private fun isOnlineGoMyTurn(): Boolean = onlineController?.meFirst?.let { (game.turn == GoRule.BLACK) == it } ?: false

    private fun isMyGoSideConfirmed(): Boolean {
        if (!game.isDeadPhase()) return false
        val first = onlineController?.meFirst ?: return false
        return if (first) game.blackDeadConfirmed else game.whiteDeadConfirmed
    }

    // ---------------- 弹窗 ----------------

    private fun showNewGameDialog() {
        if (onlineMode) {
            onlineController?.showNewGamePanel()
            return
        }
        val rows = listOf(
            OptionRow(getString(R.string.label_black), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.blackIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_white), listOf(getString(R.string.opt_player), getString(R.string.opt_computer)), if (game.whiteIsComputer) 1 else 0),
            OptionRow(getString(R.string.label_level), isLevel = true,
                levelDepth = game.computerDepth, levelLabel = labelForDepth(this, game.computerDepth)),
            OptionRow(getString(R.string.lbl_board_size), isPopup = true, popupValue = game.size,
                popupLabels = listOf(getString(R.string.size_9), getString(R.string.size_13), getString(R.string.size_19)), popupValues = listOf(9, 13, 19))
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
        game.reset(rows[3].popupValue)
        refreshBoard()
        persistState()
        runComputerIfNeeded()
    }

    private fun showSettingsDialog() {
        if (onlineMode) {
            onlineController?.showSettingsPanel()
            return
        }
        if (game.isDeadPhase()) { toast("请先完成死子确认或悔棋回到对局"); return }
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
                getSharedPreferences("go", MODE_PRIVATE).edit().putBoolean("flipped", boardView.flipped).apply()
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
            list.forEachIndexed { i, (mv, col) ->
                val side = if (col == GoRule.BLACK) "黑" else "白"
                val m = if (mv.row < 0) "停一手" else GoRule.toGtp(mv)
                appendLine("${i + 1}. $side $m")
            }
        }.trimEnd()
        dialogs.showTextPanel(getString(R.string.menu_record), text)
    }

    private fun doSaveGame() {
        val name = GameSaves.save(this, "go", game.saveState())
        toast("已保存对局：$name")
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, "go")
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, "go", id)
            if (s != null && game.loadState(s)) {
                cancelThinking()
                editBarScroll.visibility = android.view.View.GONE
                refreshBoard()
                persistState()
                toast("已载入棋局")
                if (game.isDeadPhase()) handleDeadPhaseStarted(showToast = false) else runComputerIfNeeded()
            } else {
                toast("载入失败")
            }
        }
    }

    private fun showAbout() {
        val info = buildString {
            appendLine("围棋（KataGo v1.19.0）")
            appendLine("引擎：${engine.engineName()}，协议 GTP")
            appendLine("引擎进程：${if (engine.isRunning()) "运行中" else "未运行"}")
            appendLine("评估权重：b28c512nbt（2026-06 最新）")
            appendLine("KataGo 为 GPLv3 开源引擎，仅供学习自用。CPU 下每手较慢。")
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
            if (!busy && !game.editMode) onlineController?.requestUndo()
            return
        }
        if (busy || game.editMode) return
        if (game.isDeadPhase() && !game.canUndo()) {
            // 兼容旧存档/异常存档：没有悔棋栈时也能退出死子确认，恢复对弈
            game.resumeFromDeadPhase()
            refreshBoard()
            toast("已恢复到死子确认前的对局")
            return
        }
        if (!game.canUndo()) { toast("没有可悔棋的着法"); return }
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (onlineMode) {
            if (game.isDeadPhase()) { toast("死子确认阶段不能请求提示"); return }
            val canRemote = OnlineSession.canUsePeerAi()
            if (engine.isUnavailable() && !canRemote) { toast("当前设备没有可用的围棋 AI 引擎，无法使用提示"); return }
            if (!busy && !game.editMode) onlineController?.requestHint()
            return
        }
        if (busy || game.editMode) return
        if (game.result() != null) { toast(game.result()!!); return }
        if (game.isDeadPhase()) { toast("死子确认阶段不能请求提示"); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        if (engine.isUnavailable()) { toast("当前设备没有可用的围棋 AI 引擎，无法使用提示"); return }
        runHintNow()
    }

    private fun runHintNow() {
        if (busy || game.editMode) return
        if (game.result() != null) { toast(game.result()!!); return }
        if (game.isDeadPhase()) { toast("死子确认阶段不能请求提示"); return }
        val canRemote = onlineMode && OnlineSession.canUsePeerAi()
        if (!canRemote && engine.isUnavailable()) { toast("当前设备没有可用的围棋 AI 引擎，无法使用提示"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            var fromPeerAi = false
            var raw: String? = null
            if (canRemote) {
                val remote = onlineController?.requestRemoteAiHint()
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
                if (!remote.isNullOrBlank()) {
                    raw = remote
                    fromPeerAi = true
                } else {
                    toast("对方 AI 暂不可用，回退本机引擎")
                }
            }
            if (fromPeerAi && raw != null) {
                val isPass = raw.equals("pass", true)
                val mv = if (isPass) null else GoRule.parseGtp(raw)
                if (!isPass && (mv == null || !game.canPlay(mv.row, mv.col))) {
                    toast("对方 AI 返回的着法无效，回退本机引擎")
                    raw = null
                    fromPeerAi = false
                }
            }
            if (raw == null) {
                if (engine.isUnavailable()) {
                    setBusy(false)
                    toast(if (canRemote) "对方 AI 暂不可用，且本机没有可用的围棋 AI 引擎"
                    else "当前设备没有可用的围棋 AI 引擎，无法使用提示")
                    return@launch
                }
                raw = engine.think(game.gtpCommands(), PlayLevel.Depth(game.hintDepth))
                if (gen != generation) return@launch
                if (onlineController?.isEnded() == true) { setBusy(false); return@launch }
            }
            setBusy(false)
            if (raw == null) { toast("暂无提示"); return@launch }
            val prefix = if (fromPeerAi) "提示（对方 AI）：" else "提示："
            if (raw.equals("pass", true)) {
                toast("${prefix}停一手（pass）")
                game.pass()
                refreshBoard()
                if (onlineMode) {
                    onlineController?.sendGoAction("pass")
                    if (game.isDeadPhase()) {
                        toast("双方连续停一手，进入死子确认阶段")
                        handleDeadPhaseStarted(showToast = false)
                    }
                } else {
                    runComputerIfNeeded()
                }
                return@launch
            }
            val mv = GoRule.parseGtp(raw)
            if (mv == null || !game.canPlay(mv.row, mv.col)) {
                toast(if (engine.isUnavailable()) "当前设备没有可用的围棋 AI 引擎，无法使用提示" else "暂无提示")
                return@launch
            }
            toast("$prefix${GoRule.toGtp(mv)}")
            doHumanMove(mv.row, mv.col)
        }
    }

    /** ARM 端替 x86 对端计算提示；返回 GTP 坐标或 "pass"，不操作棋盘。 */
    private suspend fun computeSharedHint(depth: Int): String? {
        if (game.result() != null || game.isDeadPhase()) return null
        if (!engine.isRunning()) engine.start()
        if (!engine.isRunning()) return null
        val before = game.saveState()
        val commands = game.gtpCommands()
        val raw = withContext(Dispatchers.IO) {
            engine.think(commands, PlayLevel.Depth(depth.coerceIn(1, 32)))
        }
        if (before != game.saveState()) return null
        if (raw == null) return null
        if (raw.equals("pass", true)) return "pass"
        val mv = GoRule.parseGtp(raw) ?: return null
        if (!game.canPlay(mv.row, mv.col)) return null
        return GoRule.toGtp(mv)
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
            if (game.isDeadPhase()) {
                if (isMyGoSideConfirmed()) { toast("你已确认死子，等待对手确认"); return }
                if (game.toggleDeadAt(row, col)) {
                    val marked = game.deadMarks.getOrNull(row)?.getOrNull(col) == true
                    toast(if (marked) "已标记为死子" else "已取消死子标记")
                    refreshBoard()
                    c.sendGoAction("toggle_dead", row, col)
                }
                return
            }
            if (game.result() != null) { toast(game.result()!!); return }
            if (!isOnlineGoMyTurn()) { toast("还没轮到你走棋"); return }
        }
        if (game.isDeadPhase()) {
            // 死子确认阶段：点击棋子/整块切换死活标记
            if (game.toggleDeadAt(row, col)) {
                val marked = game.deadMarks.getOrNull(row)?.getOrNull(col) == true
                toast(if (marked) "已标记为死子" else "已取消死子标记")
            }
            return
        }
        if (game.result() != null) { toast(game.result()!!); return }
        if (game.isComputerTurn()) return
        if (!game.canPlay(row, col)) return
        doHumanMove(row, col)
    }

    private fun doHumanMove(row: Int, col: Int) {
        if (!game.play(row, col)) return
        refreshBoard()
        if (onlineMode) {
            onlineController?.sendGoAction("play", row, col)
            checkOnlineGoResult()
            return
        }
        runComputerIfNeeded()
    }

    private fun onPass() {
        if (busy || game.editMode) return
        if (onlineMode) {
            val c = onlineController ?: return
            if (c.isEnded()) { toast("本局已结束，可点击新局再来一盘"); return }
            if (c.isBusyWaiting()) return
            // 死子确认阶段：这个按钮变成“确认死子”
            if (game.isDeadPhase()) { onConfirmDead(); return }
            if (game.result() != null) { toast(game.result()!!); return }
            if (!isOnlineGoMyTurn()) { toast("还没轮到你走棋"); return }
            game.pass()
            refreshBoard()
            c.sendGoAction("pass")
            if (game.isDeadPhase()) {
                toast("双方连续停一手，进入死子确认阶段")
                handleDeadPhaseStarted(showToast = false)
            } else {
                toast("你停一手")
            }
            return
        }
        // 死子确认阶段：这个按钮变成“确认死子”
        if (game.isDeadPhase()) { onConfirmDead(); return }
        if (game.result() != null) { toast(game.result()!!); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需停一手"); return }
        game.pass()
        if (game.isDeadPhase()) {
            refreshBoard()
            toast("双方连续停一手，进入死子确认阶段")
            handleDeadPhaseStarted(showToast = false)
            return
        }
        toast("你停一手")
        refreshBoard()
        runComputerIfNeeded()
    }

    /** 进入死子确认阶段后：若双方都是电脑则自动确认；否则等待玩家点击棋盘标记死子并确认。 */
    private fun handleDeadPhaseStarted(showToast: Boolean) {
        if (!game.isDeadPhase()) return
        if (game.blackIsComputer && game.whiteIsComputer) {
            game.confirmDead(GoRule.BLACK)
            game.confirmDead(GoRule.WHITE)
            val r = game.result()
            if (r != null) toast(r)
            refreshBoard()
        } else if (showToast) {
            toast("死子确认阶段：点击棋子或整块标记死子，再点“确认死子”")
        }
    }

    /** 玩家点击“确认死子”：双人局双方依次确认；人机局由电脑确认玩家当前标记。 */
    private fun onConfirmDead() {
        if (busy || !game.isDeadPhase()) return
        if (onlineMode) {
            val c = onlineController ?: return
            if (c.isEnded()) return
            if (c.isBusyWaiting()) return
            val mySide = if (c.meFirst) GoRule.BLACK else GoRule.WHITE
            val already = if (mySide == GoRule.BLACK) game.blackDeadConfirmed else game.whiteDeadConfirmed
            if (already) { toast("你已确认死子，等待对手确认"); return }
            if (!game.confirmDead(mySide)) return
            refreshBoard()
            c.sendGoAction("confirm_dead")
            val r = game.result()
            if (r != null) {
                toast(r)
                c.markEnded()
                updateActionButtons()
            } else {
                toast("已确认死子，等待对手确认")
            }
            return
        }
        val blackHuman = !game.blackIsComputer
        val whiteHuman = !game.whiteIsComputer
        when {
            !blackHuman && !whiteHuman -> {
                game.confirmDead(GoRule.BLACK)
                game.confirmDead(GoRule.WHITE)
            }
            blackHuman && whiteHuman -> {
                // 双人：谁还没确认就确认谁（双方都未确认时由当前轮走方先确认）
                val side = when {
                    !game.blackDeadConfirmed && !game.whiteDeadConfirmed -> game.turn
                    !game.blackDeadConfirmed -> GoRule.BLACK
                    else -> GoRule.WHITE
                }
                game.confirmDead(side)
                if (game.result() == null) {
                    val sideName = if (side == GoRule.BLACK) "黑方" else "白方"
                    val nextName = if (side == GoRule.BLACK) "白方" else "黑方"
                    toast("${sideName}已确认死子，请${nextName}核对（改动标记会重置双方确认）")
                    refreshBoard()
                    return
                }
            }
            else -> {
                // 人机：玩家确认即代表电脑同意当前死子标记；若想继续验证死活可点悔棋或新开一局
                val humanSide = if (blackHuman) GoRule.BLACK else GoRule.WHITE
                val computerSide = if (blackHuman) GoRule.WHITE else GoRule.BLACK
                val ok1 = game.confirmDead(computerSide)
                val ok2 = game.confirmDead(humanSide)
                if (!ok1 || !ok2) return
            }
        }
        val r = game.result()
        if (r != null) toast(r)
        refreshBoard()
        persistState()
    }

    // ---------------- 电脑走棋 ----------------

    private fun runComputerIfNeeded() {
        if (onlineMode) return
        if (busy || game.editMode) return
        if (game.isDeadPhase()) return
        if (game.result() != null) { toast(game.result()!!); return }
        if (!game.isComputerTurn()) return
        if (engine.isUnavailable()) { toast("当前设备没有可用的围棋 AI 引擎，电脑无法走棋"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            while (true) {
                if (gen != generation) break
                if (game.isDeadPhase()) break
                if (game.result() != null) { toast(game.result()!!); break }
                if (!game.isComputerTurn()) break
                if (engine.isUnavailable()) { toast("当前设备没有可用的围棋 AI 引擎，电脑无法走棋"); break }
                val raw = engine.think(game.gtpCommands(), PlayLevel.Depth(game.computerDepth))
                if (gen != generation) break
                if (raw == null) {
                    toast(if (engine.isUnavailable()) "当前设备没有可用的围棋 AI 引擎，电脑无法走棋" else "引擎未返回着法")
                    break
                }
                if (raw.equals("resign", true)) {
                    game.finishByResign(game.turn)
                    val r = game.result()
                    if (r != null) toast(r) else toast("电脑认输")
                    break
                }
                if (raw.equals("pass", true)) {
                    // 引擎停一手：也要真正切换轮次并记入历史，否则会永远停在“电脑回合”
                    toast("电脑停一手")
                    game.pass()
                    refreshBoard()
                    if (game.isDeadPhase()) {
                        toast("双方连续停一手，进入死子确认阶段")
                        handleDeadPhaseStarted(showToast = false)
                        break
                    }
                    val ended = game.result()
                    if (ended != null) { toast(ended); break }
                    continue
                }
                val mv = GoRule.parseGtp(raw)
                if (mv == null) { toast("引擎着法无法解析：$raw"); break }
                if (!game.play(mv.row, mv.col)) { toast("引擎着法不符合当前规则：$raw"); break }
                refreshBoard()
            }
            if (gen == generation) setBusy(false)
            // 退出思考遮罩后由界面再次同步按钮/提示状态
            if (gen == generation) refreshBoard()
        }
    }

    // ---------------- 摆设棋局（编辑模式） ----------------

    private fun enterEditMode() {
        if (game.isDeadPhase()) { toast("请先完成死子确认，或悔棋/继续对弈后再摆局"); return }
        cancelThinking()
        if (!game.editMode) editBackup = game.saveState()
        game.editMode = true
        editBrush = GoRule.BLACK
        buildEditBar()
        editBarScroll.visibility = android.view.View.VISIBLE
        btnUndo.isEnabled = false
        toast("摆局模式：选择黑白子后点棋盘放置，选“擦”移除")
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
        val blackToMove = game.turn == GoRule.BLACK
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
        editBar.addView(editPieceButton(GoRule.BLACK, "●"))
        editBar.addView(editPieceButton(GoRule.WHITE, "○"))
        editBar.addView(editToolButton("擦") { editBrush = GoRule.EMPTY })
        editBar.addView(editToolButton("清空") { game.editClear(); boardView.board = game.board; boardView.invalidate() })
        editBar.addView(editToolButton("完成") { finishSetup() })
    }

    private fun editPieceButton(side: Char, glyph: String): TextView {
        return TextView(this).apply {
            text = glyph
            setTextColor(if (side == GoRule.BLACK) 0xFF1B1B1B.toInt() else 0xFFFAFAFA.toInt())
            textSize = 26f
            gravity = Gravity.CENTER
            setBackgroundColor(if (side == GoRule.BLACK) 0xFFDDDDDD.toInt() else 0xFF444444.toInt())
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

    // ---------------- 刷新 ----------------

    private fun persistState() {
        if (onlineMode || game.editMode) return
        GameStore.put(this, "go", game.saveState())
    }

    private fun refreshBoard() {
        boardView.board = game.board
        boardView.lastMove = game.lastMove
        boardView.deadMarks = game.deadMarks
        boardView.invalidate()
        val deadPhase = game.isDeadPhase()
        scoringBanner.visibility = if (deadPhase) android.view.View.VISIBLE else android.view.View.GONE
        btnPass.text = if (deadPhase) {
            if (onlineMode && isMyGoSideConfirmed()) "等待对手确认" else "确认死子"
        } else "停一手"
        updateActionButtons()
    }

    private fun updateActionButtons() {
        if (onlineMode) {
            val blocked = busy || (onlineController?.isBusyWaiting() ?: false) || (onlineController?.isEnded() ?: false)
            btnPass.isEnabled = !blocked && !(game.isDeadPhase() && isMyGoSideConfirmed())
            btnUndo.isEnabled = !blocked && game.canUndo()
        } else {
            btnPass.isEnabled = !busy && !game.editMode
            btnUndo.isEnabled = game.canUndo() && !busy && !game.editMode
        }
    }

    private fun setBusy(b: Boolean) {
        busy = b
        updateActionButtons()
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
        // 注意：assets 里的 .gz 会被 aapt 解压并去掉 .gz 扩展名，运行时真实名是 .bin
        // 权重：kata1-b28c512nbt-s13255194368-d5935380940（2026-06-07，官方 b28 线最新）
        private const val MODEL = "kata1-b28c512nbt-s13255194368-d5935380940.bin"
    }
}
