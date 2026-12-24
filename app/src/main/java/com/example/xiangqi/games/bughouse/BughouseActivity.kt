package com.example.xiangqi.games.bughouse

import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.DialogManager
import com.example.xiangqi.OptionRow
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.PlayLevel
import com.example.xiangqi.core.engine.UciEngine
import com.example.xiangqi.games.chess.ChessRule
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import com.example.xiangqi.i18n.Toast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Bughouse 双盘搭档赛专属界面。
 *
 * 设计要点：
 *  - 独立于普通单盘变体页：上下/左右双棋盘卡片（主盘 A + 副盘 B），各自带双方向俘虏区；
 *  - 主盘白/黑、副盘白/黑 4 个座位都可以单独设为真人或电脑，支持 0～4 个真人；
 *  - 吃子立即跨盘传给搭档，横幅高亮传子信息；点击己方俘虏区棋子再点空格即可空投；
 *  - 深色蓝金主题与原有棋类界面区分；新局/设置/悔棋/提示/规则都使用专属布局。
 */
class BughouseActivity : AppCompatActivity() {

    private lateinit var bughouseRoot: LinearLayout
    private lateinit var boardsContainer: LinearLayout
    private lateinit var cardPartner: LinearLayout
    private lateinit var cardYou: LinearLayout
    private lateinit var infoPartner: LinearLayout
    private lateinit var infoYou: LinearLayout
    private lateinit var boardFramePartner: FrameLayout
    private lateinit var boardFrameYou: FrameLayout
    private lateinit var board0View: BughouseBoardView
    private lateinit var board1View: BughouseBoardView
    private lateinit var tvTitle: TextView
    private lateinit var tvSubtitle: TextView
    private lateinit var tvBanner: TextView
    private lateinit var tvBoard0Tag: TextView
    private lateinit var tvBoard0Turn: TextView
    private lateinit var tvBoard1Tag: TextView
    private lateinit var tvBoard1Turn: TextView
    private lateinit var progress0: ProgressBar
    private lateinit var progress1: ProgressBar
    private lateinit var pocket0White: LinearLayout
    private lateinit var pocket0Black: LinearLayout
    private lateinit var pocket1White: LinearLayout
    private lateinit var pocket1Black: LinearLayout
    private lateinit var btnUndo: TextView
    private lateinit var btnHint: TextView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var dialogs: DialogManager
    private lateinit var engine: UciEngine

    private val game = BughouseGame()

    private var aiLevelIndex = 1
    private var hintRunning = false
    private var thinkingBoard = -1
    private var engineWarned = false
    private var generation = 0
    private var aiJob: Job? = null
    private var hintJob: Job? = null

    private var interactionBoard = -1
    private var selectedSquare: Pair<Int, Int>? = null
    private var selectedDropPiece: Char? = null
    private var currentLegal: List<BughouseMove> = emptyList()
    private var hintMove: BughouseMove? = null
    private var hintBoardIdx = -1
    /** 上一手电脑走完的棋盘：下一轮普通局面优先照顾另一盘，避免全电脑盘饿死另一盘。 */
    private var deprioritizeAiBoard = -1
    private var resultDialogShownKey: String? = null
    private var promotionDialog: androidx.appcompat.app.AlertDialog? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_bughouse)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        bindViews()
        setupResponsiveLayout()
        setupButtons()

        val prefs = getSharedPreferences("bughouse", MODE_PRIVATE)
        aiLevelIndex = prefs.getInt("ai_level", 1).coerceIn(0, 2)
        val saved = GameStore.get(this, "bughouse")
        if (saved == null || !game.loadState(saved)) {
            game.reset(loadConfiguredSeats())
        }
        // 把当前生效的座位配置同步回偏好，旧存档升级后下次新局也能沿用。
        persistConfig(game.humanSeats)

        engine = UciEngine(
            applicationContext,
            EngineProcess("libfairy.so", emptyList(), "bughouse"),
            variant = "crazyhouse",
            logTag = "BughouseEngine",
            remoteEngine = "fairy"
        )
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        board0View.onPointTap = { r, c -> onBoardTap(0, r, c) }
        board1View.onPointTap = { r, c -> onBoardTap(1, r, c) }

        refreshUi()
    }

    override fun onResume() {
        super.onResume()
        refreshUi()
        if (game.matchResult != null) {
            showResultDialog()
        } else {
            ensureAutomation()
        }
    }

    private fun loadConfiguredSeats(): Set<BughouseSeat> {
        val prefs = getSharedPreferences("bughouse", MODE_PRIVATE)
        val encoded = prefs.getString("human_seats", null)
        if (encoded != null) {
            BughouseSeat.decodeSeats(encoded)?.let { return it }
        }
        // 兼容旧版仅保存单个 human_seat 的偏好。
        val legacyName = prefs.getString("human_seat", BughouseSeat.A_WHITE.name)
            ?: BughouseSeat.A_WHITE.name
        val legacy = BughouseSeat.values().firstOrNull { it.name == legacyName }
        return if (legacy != null && legacy.board == 0) setOf(legacy) else setOf(BughouseSeat.A_WHITE)
    }

    private fun persistConfig(seats: Set<BughouseSeat>) {
        getSharedPreferences("bughouse", MODE_PRIVATE).edit()
            .putInt("ai_level", aiLevelIndex)
            .putString("human_seats", BughouseSeat.encodeSeats(seats))
            .remove("human_seat")
            .apply()
    }

    private fun bindViews() {
        bughouseRoot = findViewById(R.id.bughouseRoot)
        boardsContainer = findViewById(R.id.boardsContainer)
        cardPartner = findViewById(R.id.cardPartner)
        cardYou = findViewById(R.id.cardYou)
        infoPartner = findViewById(R.id.infoPartner)
        infoYou = findViewById(R.id.infoYou)
        boardFramePartner = findViewById(R.id.boardFramePartner)
        boardFrameYou = findViewById(R.id.boardFrameYou)
        board0View = findViewById(R.id.boardViewYou)
        board1View = findViewById(R.id.boardViewPartner)
        tvTitle = findViewById(R.id.tvTitle)
        tvSubtitle = findViewById(R.id.tvSubtitle)
        tvBanner = findViewById(R.id.tvBanner)
        tvBoard0Tag = findViewById(R.id.tvBoard0Tag)
        tvBoard0Turn = findViewById(R.id.tvBoard0Turn)
        tvBoard1Tag = findViewById(R.id.tvBoard1Tag)
        tvBoard1Turn = findViewById(R.id.tvBoard1Turn)
        progress0 = findViewById(R.id.progress0)
        progress1 = findViewById(R.id.progress1)
        pocket0White = findViewById(R.id.pocket0White)
        pocket0Black = findViewById(R.id.pocket0Black)
        pocket1White = findViewById(R.id.pocket1White)
        pocket1Black = findViewById(R.id.pocket1Black)
        btnUndo = findViewById(R.id.btnUndo)
        btnHint = findViewById(R.id.btnHint)
        overlayContainer = findViewById(R.id.overlayContainer)
    }

    private fun setupResponsiveLayout() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        boardsContainer.removeAllViews()
        if (landscape) {
            boardsContainer.orientation = LinearLayout.HORIZONTAL
            boardsContainer.addView(cardYou)
            boardsContainer.addView(cardPartner)
            bughouseRoot.setPadding(dp(6), dp(3), dp(6), dp(3))
            tvTitle.textSize = 17f
            tvSubtitle.textSize = 9f
            tvBanner.textSize = 10f
            tvBanner.setPadding(dp(6), dp(2), dp(6), dp(2))
            tvBoard0Tag.textSize = 10f
            tvBoard1Tag.textSize = 10f
            tvBoard0Turn.textSize = 9.5f
            tvBoard1Turn.textSize = 9.5f
            // 横屏每盘信息栏只有约 170dp，四座位标签与回合文字同行会被截断；
            // 横屏改为标签独占一行、回合文字换到下一行，竖屏保持原水平排版。
            for (rowId in listOf(R.id.rowBoard0Head, R.id.rowBoard1Head)) {
                val row = findViewById<LinearLayout>(rowId)
                row.orientation = LinearLayout.VERTICAL
                row.gravity = Gravity.START
                for (i in 0 until row.childCount) {
                    val child = row.getChildAt(i)
                    if (child is TextView) {
                        child.layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        if (child.id == R.id.tvBoard0Turn || child.id == R.id.tvBoard1Turn) {
                            child.setPadding(0, dp(2), 0, 0)
                        }
                    }
                }
            }
            for (b in listOf(
                findViewById<TextView>(R.id.btnRules),
                findViewById<TextView>(R.id.btnNewGame),
                findViewById<TextView>(R.id.btnSettings),
                btnUndo,
                btnHint,
                findViewById<TextView>(R.id.btnBack)
            )) {
                b.layoutParams = (b.layoutParams as LinearLayout.LayoutParams).apply { height = dp(24) }
            }
        } else {
            boardsContainer.orientation = LinearLayout.VERTICAL
            boardsContainer.addView(cardPartner)
            boardsContainer.addView(cardYou)
        }
        val ordered = if (landscape) listOf(cardYou, cardPartner) else listOf(cardPartner, cardYou)
        ordered.forEachIndexed { index, card ->
            val lp = (card.layoutParams as? LinearLayout.LayoutParams)
                ?: LinearLayout.LayoutParams(0, 0)
            card.orientation = if (landscape) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            if (landscape) {
                lp.width = 0
                lp.height = LinearLayout.LayoutParams.MATCH_PARENT
                lp.weight = 1f
                lp.topMargin = 0
                lp.bottomMargin = 0
                lp.marginStart = 0
                lp.marginEnd = if (index == 0) dp(4) else 0
                card.setPadding(dp(4), dp(4), dp(4), dp(4))
            } else {
                lp.width = LinearLayout.LayoutParams.MATCH_PARENT
                lp.height = 0
                lp.weight = 1f
                lp.marginStart = 0
                lp.marginEnd = 0
                lp.topMargin = if (index == 1) dp(4) else 0
                lp.bottomMargin = 0
            }
            card.layoutParams = lp
        }
        for ((info, frame) in listOf(infoYou to boardFrameYou, infoPartner to boardFramePartner)) {
            if (landscape) {
                info.gravity = Gravity.CENTER_VERTICAL
                info.layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 0.58f
                )
                frame.layoutParams = LinearLayout.LayoutParams(
                    0, LinearLayout.LayoutParams.MATCH_PARENT, 1f
                ).apply { marginStart = dp(3) }
            } else {
                info.gravity = Gravity.TOP
                info.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                frame.layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
                ).apply { topMargin = dp(2) }
            }
        }
    }

    private fun setupButtons() {
        findViewById<TextView>(R.id.btnRules).setOnClickListener { showRules() }
        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfigDialog(isNew = true) }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showConfigDialog(isNew = false) }
        btnUndo.setOnClickListener { onUndo() }
        btnHint.setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { onBack() }
    }

    // ---------------- 弹窗与操作 ----------------

    private fun showConfigDialog(isNew: Boolean) {
        val seats = BughouseSeat.values()
        val rows = seats.map { seat ->
            OptionRow(
                seatConfigLabel(seat),
                listOf("真人", "电脑"),
                if (game.isHumanSeat(seat)) 0 else 1
            )
        } + OptionRow(
            "电脑强度",
            listOf("快速 · 0.4 秒", "标准 · 0.8 秒", "强力 · 1.5 秒"),
            aiLevelIndex
        )
        val maxContentPx = if (resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) {
            dp(190)
        } else 0
        val title = if (isNew) "新局 · 双盘搭档棋" else "对局设置"
        dialogs.showOptionPanel(title, rows, maxContentHeightPx = maxContentPx) { selected ->
            val newSeats = LinkedHashSet<BughouseSeat>()
            for (i in seats.indices) {
                if (selected.getOrNull(i)?.index == 0) newSeats.add(seats[i])
            }
            val newLevel = (selected.getOrNull(seats.size)?.index ?: 1).coerceIn(0, 2)
            val seatsChanged = newSeats != game.humanSeats
            val levelChanged = newLevel != aiLevelIndex
            aiLevelIndex = newLevel
            persistConfig(newSeats)
            if (isNew) {
                startNewGame(newSeats)
            } else {
                if (seatsChanged) {
                    applyLiveSeatConfig(newSeats)
                } else {
                    refreshUi()
                }
                val continueText = if (game.matchResult == null) "，当前对局继续" else ""
                val msg = when {
                    seatsChanged && levelChanged -> "玩家配置已更新，电脑强度已调整$continueText"
                    seatsChanged -> "玩家配置已更新$continueText"
                    levelChanged -> "电脑强度已调整"
                    else -> null
                }
                if (msg != null) toast(msg)
            }
        }
    }

    /** 对局中调整真人/电脑座位：保留棋盘与历史，只切换控制权并重新调度电脑。 */
    private fun applyLiveSeatConfig(newSeats: Set<BughouseSeat>) {
        cancelThinking()
        dismissPromotionDialog()
        game.updateHumanSeats(newSeats)
        deprioritizeAiBoard = -1
        clearSelection(clearHint = true)
        persistState()
        refreshUi()
        if (game.matchResult == null) ensureAutomation()
    }

    private fun showRules() {
        val text = """
            双盘搭档棋是四人两盘的团队棋：
            · 主盘 A、副盘 B 各执白/黑，共 4 个座位；新局/设置里每个座位都能单独设为真人或电脑
            · 团队：主盘白方 + 副盘黑方 对阵 主盘黑方 + 副盘白方
            · 吃子会立刻传给搭档座位（另一盘、相反颜色）的俘虏区
            · 轮到某盘某方时，既可以走棋盘上的棋子，也可以点击该盘己方俘虏区棋子，再点空棋盘格空投
            · 空投只能落在空格，不能直接吃子；被将军时必须先解除己方将军
            · 兵不能空投到第 1 或第 8 横线；空投可以应将、将军甚至将死
            · 任意一盘被将死或困毙，整支队伍立即输掉比赛
            · 升变棋子被吃后仍按升变后的棋子传递（与 Crazyhouse 还原成兵不同）
            · 升变：兵走到对方底线时可选择后/车/象/马
            · 若双盘都没有可以成杀的子力且所有俘虏区为空，判和棋
        """.trimIndent()
        dialogs.showTextPanel("双盘搭档棋规则", text)
    }

    private fun showPromotionDialog(boardIdx: Int, candidates: List<BughouseMove.Normal>) {
        val labels = listOf("后(Q)", "车(R)", "象(B)", "马(N)")
        val promos = charArrayOf('Q', 'R', 'B', 'N')
        dismissPromotionDialog()
        val dialog = AlertDialog.Builder(this)
            .setTitle("选择升变棋子")
            .setItems(labels.toTypedArray()) { d, which ->
                d.dismiss()
                if (game.matchResult != null) {
                    showResultDialog()
                    return@setItems
                }
                val chosen = candidates.firstOrNull { it.move.promo == promos[which] } ?: candidates[0]
                doHumanMove(boardIdx, chosen)
            }
            .setNegativeButton("取消", null)
            .show()
        promotionDialog = dialog
        dialog.setOnDismissListener {
            if (promotionDialog === dialog) promotionDialog = null
        }
    }

    private fun dismissPromotionDialog() {
        val d = promotionDialog ?: return
        promotionDialog = null
        if (d.isShowing) d.dismiss()
    }

    private fun showResultDialog() {
        val result = game.matchResult ?: return
        // 结果已出时收起升变选择框，避免“再来一局”后旧升变弹窗还压在下面误落子。
        dismissPromotionDialog()
        val key = "${result.winnerTeam}|${result.finishedBoard}|${result.reason}|${game.moveLog.size}"
        if (resultDialogShownKey == key) return
        resultDialogShownKey = key
        val title: String
        val msg: String
        if (result.isDraw) {
            title = "和棋"
            msg = buildString {
                appendLine("双盘都已没有可以成杀的子力，且所有俘虏区为空。")
                appendLine()
                append("本局判和。")
            }
        } else {
            val reason = when (result.reason) {
                BughouseEndReason.CHECKMATE -> "将死"
                BughouseEndReason.STALEMATE_LOSS -> "困毙判负"
                BughouseEndReason.DEAD_POSITION -> "无子力可杀"
            }
            title = "${teamName(result.winnerTeam)}获胜！"
            msg = buildString {
                val winner = result.winningSeat?.let { seatLabel(it) }.orEmpty()
                appendLine(
                    if (winner.isNotEmpty()) "$winner 以「$reason」结束。"
                    else "${boardName(result.finishedBoard)}以「$reason」结束。"
                )
                appendLine("团队：主盘白方 + 副盘黑方 对阵 主盘黑方 + 副盘白方。")
                appendLine("双盘搭档棋任意一盘结束即整队定胜负。")
                appendLine()
                append("再来一局会沿用当前 4 个座位的真人/电脑配置。")
            }
        }
        AlertDialog.Builder(this)
            .setTitle(title)
            .setMessage(msg)
            .setPositiveButton("再来一局") { _, _ -> startNewGame(game.humanSeats) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun onBack() {
        if (dialogs.back()) return
        finish()
    }

    private fun onUndo() {
        if (hintRunning || thinkingBoard != -1) {
            toast("电脑正在思考，请稍候")
            return
        }
        if (game.matchResult != null) {
            toast("对局已结束，请开始新局")
            return
        }
        if (!game.canUndoHuman()) {
            toast("还没有可悔的棋")
            return
        }
        cancelThinking()
        if (game.undoHuman()) {
            deprioritizeAiBoard = -1
            clearSelection(clearHint = true)
            resultDialogShownKey = null
            persistState()
            refreshUi()
            ensureAutomation()
        }
    }

    private fun onHint() {
        if (hintRunning) {
            toast("正在思考，请稍候")
            return
        }
        if (game.matchResult != null) {
            toast("对局已结束")
            return
        }
        val boardIdx = hintTargetBoard()
        if (boardIdx < 0) {
            toast("当前没有等待真人行动的棋盘")
            return
        }
        val gen = generation
        clearSelection(clearHint = true)
        hintBoardIdx = boardIdx
        hintJob = lifecycleScope.launch {
            hintRunning = true
            refreshUi()
            try {
                // 等正在思考的 AI 先把那一步落完，避免拿过期局面/旧合法着法计算提示。
                while (gen == generation && thinkingBoard != -1) delay(20)
                if (gen != generation || game.matchResult != null || !game.isHumanTurn(boardIdx)) return@launch
                if (!engine.isRunning()) {
                    // 引擎资源缺失/初始化异常时不能让协程异常崩掉界面，直接退回内置保底提示。
                    try {
                        engine.start()
                    } catch (_: Exception) {
                    }
                }
                if (gen != generation || game.matchResult != null || !game.isHumanTurn(boardIdx)) return@launch
                val legal = game.legalMoves(boardIdx)
                val mv = chooseMoveForBoard(boardIdx, legal, 700L)
                if (gen != generation || game.matchResult != null || !game.isHumanTurn(boardIdx)) return@launch
                if (mv != null) {
                    interactionBoard = boardIdx
                    hintBoardIdx = boardIdx
                    hintMove = mv
                    toast("提示：${moveDescription(mv)}")
                } else {
                    hintBoardIdx = -1
                    toast("当前没有可提示的着法")
                }
            } finally {
                if (gen == generation) {
                    hintRunning = false
                    refreshUi()
                }
            }
        }
    }

    /** 提示优先针对玩家刚刚选中的真人回合棋盘，否则优先主盘，再退到副盘。 */
    private fun hintTargetBoard(): Int {
        if (interactionBoard in 0..1 && game.isHumanTurn(interactionBoard)) return interactionBoard
        if (game.isHumanTurn(0)) return 0
        if (game.isHumanTurn(1)) return 1
        return -1
    }

    // ---------------- 玩家走棋/空投 ----------------

    private fun onBoardTap(boardIdx: Int, row: Int, col: Int) {
        if (hintRunning) return
        if (game.matchResult != null) return
        if (!game.isHumanTurn(boardIdx)) return
        if (interactionBoard != boardIdx) clearSelection(clearHint = true)
        interactionBoard = boardIdx
        val state = game.boards[boardIdx].state
        val humanWhite = game.sideToMove(boardIdx).white

        if (selectedDropPiece != null) {
            val drops = currentLegal.filterIsInstance<BughouseMove.Drop>()
                .filter { it.type == selectedDropPiece && it.row == row && it.col == col }
            if (drops.isNotEmpty()) {
                doHumanMove(boardIdx, drops[0])
                return
            }
            selectedDropPiece = null
            currentLegal = emptyList()
        }

        val sel = selectedSquare
        if (sel != null) {
            val candidates = currentLegal.filterIsInstance<BughouseMove.Normal>()
                .filter {
                    it.move.fromRow == sel.first && it.move.fromCol == sel.second &&
                        it.move.toRow == row && it.move.toCol == col
                }
            if (candidates.size > 1) {
                showPromotionDialog(boardIdx, candidates)
                return
            }
            if (candidates.size == 1) {
                doHumanMove(boardIdx, candidates[0])
                return
            }
        }

        val piece = state.board[row][col]
        if (!ChessRule.isEmpty(piece) && ChessRule.isWhite(piece) == humanWhite) {
            selectedSquare = Pair(row, col)
            selectedDropPiece = null
            hintMove = null
            hintBoardIdx = -1
            currentLegal = game.legalMoves(boardIdx).filterIsInstance<BughouseMove.Normal>()
                .filter { it.move.fromRow == row && it.move.fromCol == col }
        } else {
            selectedSquare = null
            selectedDropPiece = null
            currentLegal = emptyList()
            interactionBoard = -1
        }
        refreshUi()
    }

    private fun onPocketTap(boardIdx: Int, white: Boolean, type: Char) {
        if (hintRunning || game.matchResult != null || !game.isHumanTurn(boardIdx)) return
        val seat = game.sideToMove(boardIdx)
        if (boardIdx !in 0..1 || white != seat.white) return
        if (interactionBoard != boardIdx) clearSelection(clearHint = true)
        interactionBoard = boardIdx
        if (selectedDropPiece == type) {
            clearSelection(clearHint = true)
            refreshUi()
            return
        }
        val drops = game.legalMoves(boardIdx).filterIsInstance<BughouseMove.Drop>().filter { it.type == type }
        if (drops.isEmpty()) {
            clearSelection(clearHint = false)
            toast("当前不能空投 ${glyph(type)}")
            refreshUi()
            return
        }
        selectedDropPiece = type
        selectedSquare = null
        hintMove = null
        hintBoardIdx = -1
        currentLegal = drops
        refreshUi()
    }

    private fun doHumanMove(boardIdx: Int, move: BughouseMove) {
        if (!game.playHumanMove(boardIdx, move)) {
            toast("该着法不合法")
            return
        }
        // 真人刚在这盘落子，下一轮若这盘轮到电脑，应优先应手而不是先去另一盘。
        deprioritizeAiBoard = 1 - boardIdx
        clearSelection(clearHint = true)
        resultDialogShownKey = null
        persistState()
        refreshUi()
        if (game.matchResult != null) {
            showResultDialog()
        } else {
            ensureAutomation()
        }
    }

    private fun clearSelection(clearHint: Boolean) {
        interactionBoard = -1
        selectedSquare = null
        selectedDropPiece = null
        currentLegal = emptyList()
        if (clearHint) {
            hintMove = null
            hintBoardIdx = -1
        }
    }

    // ---------------- AI 回合 ----------------

/**
 * 启动唯一常驻的 AI 调度循环。不再绑在“玩家每走一步”上：
 *  - 主盘轮到 AI 时优先尽快应手；
 *  - 搭档盘由双方 AI 独立推进（每步之间保留短暂间隔，避免保底 AI 瞬间刷完）；
 *  - 旋转/重建只会在新 Activity 的 onResume 里恢复同一个循环，不会额外凭空多走一步。
 */
    private fun ensureAutomation() {
        if (game.matchResult != null) return
        // 4 个座位全是真人时不需要启动引擎或空转调度循环。
        if (game.humanSeats.size >= BughouseSeat.values().size) return
        if (aiJob?.isActive == true) return
        val gen = generation
        aiJob = lifecycleScope.launch {
            if (!engine.isRunning()) {
                try {
                    engine.start()
                } catch (_: Exception) {
                    // 初始化异常与启动失败一样处理：提示一次并继续用内置保底 AI。
                }
                if (!engine.isRunning() && !engineWarned) {
                    engineWarned = true
                    toast("Fairy 引擎启动失败，已启用内置保底 AI")
                }
            }
            if (gen != generation) return@launch
            if (game.matchResult != null) {
                showResultDialog()
                return@launch
            }
            runAiLoop(gen)
        }
    }

    private suspend fun runAiLoop(gen: Int) {
        while (gen == generation && game.matchResult == null) {
            // 配置/规则面板打开时暂停双盘 AI，避免玩家在弹窗期间棋盘偷偷继续走子或突然弹出结算。
            if (hintRunning || dialogs.isOpen) {
                delay(30)
                continue
            }
            delay(AI_MOVE_GAP_MS)
            if (gen != generation || game.matchResult != null || hintRunning || dialogs.isOpen) continue
            val boardIdx = nextAiBoard()
            if (boardIdx < 0) continue
            if (!game.isAiTurn(boardIdx)) continue
            thinkingBoard = boardIdx
            refreshUi()
            try {
                val legal = game.legalMoves(boardIdx)
                if (legal.isEmpty()) continue
                val move = chooseMoveForBoard(boardIdx, legal, aiThinkMs())
                if (gen != generation) return
                if (game.matchResult != null) return
                if (move == null) continue
                val applied = game.applyAiMove(boardIdx, move)
                if (!applied) continue
                deprioritizeAiBoard = boardIdx
                persistState()
                val tr = game.lastTransfer
                if (game.matchResult != null) clearSelection(clearHint = true)
                refreshUi()
                if (tr != null) pulseBanner()
                if (game.matchResult != null) {
                    showResultDialog()
                    return
                }
            } finally {
                if (gen == generation) {
                    thinkingBoard = -1
                    refreshUi()
                }
            }
        }
    }

    private fun nextAiBoard(): Int {
        val aiTurns = BooleanArray(2) { game.isAiTurn(it) }
        val humanTeams = game.humanSeats.map { it.team }.toSet()
        val teamTurns = BooleanArray(2) { game.sideToMove(it).team in humanTeams }
        return BughouseAi.chooseMostUrgentAiBoard(game.boards, aiTurns, teamTurns, deprioritizeAiBoard)
    }

    /**
     * Fairy 负责单盘棋力，应用层团队 AI 负责它看不到的跨盘工作：
     * 1. 当前盘一步杀；
     * 2. 吃子传给搭档后让搭档立刻一步杀；
     * 3. 搭档被将且缺空投资源时，纠偏引擎的着法优先传子解围；
     * 4. 引擎不可用时退回保底 AI。
     */
    private suspend fun chooseMoveForBoard(
        boardIdx: Int,
        legal: List<BughouseMove>,
        thinkMs: Long
    ): BughouseMove? {
        val board = game.boards[boardIdx]
        val partnerBoard = game.boards[1 - boardIdx]
        BughouseAi.findTeamImmediateWin(board, legal, partnerBoard)?.let { return it }
        val candidates = try {
            requestEngineMoves(boardIdx, legal, thinkMs, 3)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // 引擎进程异常退出或通信超时不应让整局 AI 停摆，退回内置保底选着。
            emptyList()
        }
        // 引擎思考期间玩家可能在主盘落子并把俘虏传给本盘：重新读取当前双盘与合法着法，
        // 避免用旧的合法列表/旧搭档盘做应用层决策，也顺便捕捉新送来的空投一步杀。
        val nowBoard = game.boards[boardIdx]
        val nowPartner = game.boards[1 - boardIdx]
        val nowLegal = BughouseRule.legalMoves(nowBoard)
        if (nowLegal.isEmpty()) return null
        BughouseAi.findTeamImmediateWin(nowBoard, nowLegal, nowPartner)?.let { return it }
        val validCandidates = candidates.filter { it in nowLegal }
        BughouseAi.selectEngineMove(nowBoard, nowLegal, nowPartner, validCandidates)?.let {
            return it
        }
        return BughouseAi.chooseMove(nowBoard, nowLegal, nowPartner)
    }

    private suspend fun requestEngineMoves(
        boardIdx: Int,
        legal: List<BughouseMove>,
        thinkMs: Long,
        limit: Int
    ): List<BughouseMove> {
        if (!engine.isRunning()) return emptyList()
        val raw = engine.thinkCandidates(
            game.boards[boardIdx].engineFen(),
            PlayLevel.MoveTime(thinkMs),
            limit
        )
        val out = ArrayList<BughouseMove>()
        for (text in raw) {
            val parsed = BughouseRule.parseUciMove(text) ?: continue
            if (parsed in legal && parsed !in out) out.add(parsed)
        }
        return out
    }

    private fun aiThinkMs(): Long = when (aiLevelIndex) {
        0 -> 400L
        2 -> 1500L
        else -> 800L
    }

    private fun aiLevelLabel(): String = when (aiLevelIndex) {
        0 -> "快速"
        2 -> "强力"
        else -> "标准"
    }

    private fun cancelThinking() {
        generation++
        val wasHintRunning = hintRunning
        hintJob?.cancel()
        hintJob = null
        aiJob?.cancel()
        aiJob = null
        if ((thinkingBoard != -1 || hintRunning) && engine.isRunning()) engine.cancelThink()
        hintRunning = false
        if (wasHintRunning) {
            hintMove = null
            hintBoardIdx = -1
        }
        thinkingBoard = -1
    }

    private fun startNewGame(seats: Set<BughouseSeat>) {
        dismissPromotionDialog()
        cancelThinking()
        resultDialogShownKey = null
        deprioritizeAiBoard = -1
        game.reset(seats)
        clearSelection(clearHint = true)
        persistState()
        refreshUi()
        ensureAutomation()
    }

    private companion object {
        const val AI_MOVE_GAP_MS = 350L
    }

    // ---------------- 界面刷新 ----------------

    private fun refreshUi() {
        board0View.flipped = shouldFlipBoard(0)
        board1View.flipped = shouldFlipBoard(1)
        board0View.board = game.boards[0].state.board
        board1View.board = game.boards[1].state.board

        board0View.lastSquares = lastSquaresOf(game.boards[0].lastMove)
        board1View.lastSquares = lastSquaresOf(game.boards[1].lastMove)

        applyBoardInteraction(board0View, 0)
        applyBoardInteraction(board1View, 1)

        setCheckState(board0View, 0)
        setCheckState(board1View, 1)

        tvBoard0Tag.text = "主盘 A · 白:${roleName(BughouseSeat.A_WHITE)} / 黑:${roleName(BughouseSeat.A_BLACK)}"
        tvBoard1Tag.text = "副盘 B · 白:${roleName(BughouseSeat.B_WHITE)} / 黑:${roleName(BughouseSeat.B_BLACK)}"
        tvBoard0Turn.text = turnText(0)
        tvBoard1Turn.text = turnText(1)
        progress0.visibility = if (thinkingBoard == 0 || (hintRunning && hintBoardIdx == 0)) View.VISIBLE else View.GONE
        progress1.visibility = if (thinkingBoard == 1 || (hintRunning && hintBoardIdx == 1)) View.VISIBLE else View.GONE
        val totalSeats = BughouseSeat.values().size
        val humanCount = game.humanSeats.size
        tvSubtitle.text = if (humanCount == totalSeats) {
            "四人两盘团队赛 · 4 真人自由对弈"
        } else {
            "四人两盘团队赛 · $humanCount 真人 / ${totalSeats - humanCount} 电脑 · ${aiLevelLabel()}"
        }

        val humanTurnSeats = activeHumanTurnSeats()
        val banner = when {
            game.matchResult != null -> resultText()
            game.lastTransfer != null -> transferText(game.lastTransfer!!)
            humanTurnSeats.isNotEmpty() ->
                "真人行动：${humanTurnSeats.joinToString("、") { seatLabel(it) }} · 可走棋或点俘虏区空投"
            else -> "电脑正在推进两盘棋 · 吃子会跨盘传给搭档"
        }
        tvBanner.text = banner

        renderPockets()
        btnUndo.isEnabled = game.canUndoHuman() && !hintRunning && thinkingBoard == -1 &&
            game.matchResult == null
        btnHint.isEnabled = !hintRunning && humanTurnSeats.isNotEmpty() && game.matchResult == null
        board0View.invalidate()
        board1View.invalidate()
    }

    /** 单盘只有一位真人时把该真人转到下方；双真人同盘或全电脑时固定白方在下。 */
    private fun shouldFlipBoard(boardIdx: Int): Boolean {
        val humanOnBoard = game.humanSeats.filter { it.board == boardIdx }
        val anchor = humanOnBoard.singleOrNull() ?: return false
        return !anchor.white
    }

    private fun applyBoardInteraction(view: BughouseBoardView, boardIdx: Int) {
        val active = interactionBoard == boardIdx
        view.selected = if (active) selectedSquare else null
        view.legalTargets = if (active) {
            currentLegal.filterIsInstance<BughouseMove.Normal>()
        } else {
            emptyList()
        }
        view.dropTargets = if (active && selectedDropPiece != null) {
            currentLegal.filterIsInstance<BughouseMove.Drop>().map { Pair(it.row, it.col) }.toSet()
        } else {
            emptySet()
        }
        view.hintMove = if (game.matchResult == null && hintBoardIdx == boardIdx) hintMove else null
    }

    private fun activeHumanTurnSeats(): List<BughouseSeat> {
        if (game.matchResult != null) return emptyList()
        return (0..1).map { game.sideToMove(it) }.filter { game.isHumanSeat(it) }
    }

    private fun setCheckState(view: BughouseBoardView, boardIdx: Int) {
        val s = game.boards[boardIdx].state
        view.checkWhite = s.whiteToMove
        // 即使已经将死，也保留被将王的红框提示，便于回看终局原因。
        view.inCheck = ChessRule.inCheck(s, s.whiteToMove)
    }

    private fun renderPockets() {
        renderPocketBar(pocket0White, 0, true)
        renderPocketBar(pocket0Black, 0, false)
        renderPocketBar(pocket1White, 1, true)
        renderPocketBar(pocket1Black, 1, false)
    }

    private fun renderPocketBar(container: LinearLayout, boardIdx: Int, white: Boolean) {
        container.removeAllViews()
        val active = game.matchResult == null && game.sideToMove(boardIdx).white == white
        container.alpha = if (active) 1f else 0.5f

        val sideLabel = TextView(this).apply {
            text = if (white) "白" else "黑"
            setTextColor(Color.parseColor(if (white) "#FFF2D6" else "#B8D3F2"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
            setPadding(0, 0, dp(2), 0)
            includeFontPadding = false
        }
        container.addView(sideLabel)

        val pocket = game.boards[boardIdx].pocket(white)
        var any = false
        val sideSeat = BughouseSeat.of(boardIdx, white)
        val canDrop = active && game.isHumanSeat(sideSeat) && !hintRunning &&
            game.matchResult == null
        for (type in BughouseBoard.PIECE_ORDER) {
            val count = pocket[type] ?: 0
            if (count <= 0) continue
            any = true
            val selected = selectedDropPiece == type && interactionBoard == boardIdx &&
                white == game.sideToMove(boardIdx).white
            val chip = TextView(this).apply {
                text = "${glyph(type)}×$count"
                setTextColor(Color.parseColor("#FFF8E8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                gravity = Gravity.CENTER
                includeFontPadding = false
                setPadding(dp(4), 0, dp(4), 0)
                setBackgroundResource(
                    if (selected) R.drawable.bg_bughouse_chip_selected
                    else R.drawable.bg_bughouse_chip
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    dp(19)
                ).apply { marginEnd = dp(2) }
            }
            if (canDrop) {
                chip.setOnClickListener { onPocketTap(boardIdx, white, type) }
            }
            container.addView(chip)
        }
        if (!any) {
            val empty = TextView(this).apply {
                text = "—"
                setTextColor(Color.parseColor("#55708F"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                includeFontPadding = false
            }
            container.addView(empty)
        }
    }

    private fun turnText(boardIdx: Int): String {
        if (game.matchResult != null) return "已结束"
        if (hintRunning && hintBoardIdx == boardIdx) return "正在分析提示…"
        val seat = game.sideToMove(boardIdx)
        val thinking = thinkingBoard == boardIdx
        return when {
            game.isHumanSeat(seat) -> "${seat.colorName}方 · 真人行动"
            thinking -> "${seat.colorName}方电脑思考中…"
            else -> "${seat.colorName}方电脑行棋"
        }
    }

    private fun lastSquaresOf(move: BughouseMove?): Set<Pair<Int, Int>> = when (move) {
        null -> emptySet()
        is BughouseMove.Normal -> linkedSetOf(
            Pair(move.move.fromRow, move.move.fromCol),
            Pair(move.move.toRow, move.move.toCol)
        )
        is BughouseMove.Drop -> setOf(Pair(move.row, move.col))
    }

    private fun transferText(tr: BughouseTransfer): String =
        "${seatLabel(tr.from)} 吃下 ${glyph(tr.piece)} → 传给${seatLabel(tr.to)}"

    private fun resultText(): String {
        val r = game.matchResult ?: return ""
        if (r.isDraw) return "和棋 · 双盘均无可成杀子力"
        val reason = when (r.reason) {
            BughouseEndReason.CHECKMATE -> "将死"
            BughouseEndReason.STALEMATE_LOSS -> "困毙判负"
            BughouseEndReason.DEAD_POSITION -> "无子力可杀"
        }
        return "${teamName(r.winnerTeam)}获胜 · ${boardName(r.finishedBoard)} $reason"
    }

    private fun boardName(boardIdx: Int): String = if (boardIdx == 0) "主盘 A" else "副盘 B"

    private fun teamName(team: Int): String =
        if (team == 0) "主盘白方队" else "主盘黑方队"

    private fun seatLabel(seat: BughouseSeat): String =
        "${boardName(seat.board)} ${seat.colorName}方"

    private fun seatConfigLabel(seat: BughouseSeat): String = when (seat) {
        BughouseSeat.A_WHITE -> "主盘白方"
        BughouseSeat.A_BLACK -> "主盘黑方"
        BughouseSeat.B_WHITE -> "副盘白方"
        BughouseSeat.B_BLACK -> "副盘黑方"
    }

    private fun roleName(seat: BughouseSeat): String =
        if (game.isHumanSeat(seat)) "真人" else "电脑"

    private fun moveDescription(move: BughouseMove): String = when (move) {
        is BughouseMove.Normal -> {
            val from = saySquare(move.move.fromRow, move.move.fromCol)
            val to = saySquare(move.move.toRow, move.move.toCol)
            "走 $from→$to"
        }
        is BughouseMove.Drop ->
            "空投 ${glyph(move.type)} 到 ${saySquare(move.row, move.col)}"
    }

    private fun saySquare(row: Int, col: Int): String = ChessRule.squareName(row, col).lowercase()

    private fun pulseBanner() {
        tvBanner.animate().cancel()
        tvBanner.alpha = 0.25f
        tvBanner.animate().alpha(1f).setDuration(320).start()
        val target = game.lastTransfer?.to?.board?.let { if (it == 0) cardYou else cardPartner }
        target?.animate()?.cancel()
        target?.animate()?.scaleX(1.012f)?.scaleY(1.012f)?.setDuration(120)?.withEndAction {
            target.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }?.start()
    }

    private fun glyph(type: Char): String = when (type.uppercaseChar()) {
        'K' -> "♚"; 'Q' -> "♛"; 'R' -> "♜"; 'B' -> "♝"; 'N' -> "♞"; 'P' -> "♟"; else -> ""
    }

    // ---------------- 生命周期与杂项 ----------------

    private fun persistState() {
        GameStore.put(this, "bughouse", game.saveState())
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()

    override fun onPause() {
        super.onPause()
        persistState()
        // 退到后台/旋转时暂停常驻 AI 循环，回到前台由 onResume 恢复；不需要计时系统。
        cancelThinking()
    }

    override fun onDestroy() {
        dismissPromotionDialog()
        super.onDestroy()
        cancelThinking()
        engine.shutdownSync()
        engine.destroyScope()
    }
}