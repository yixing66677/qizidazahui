package com.example.xiangqi.games.draughts

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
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

/** 跳棋通用对局页：覆盖国际/西洋/俄罗斯/巴西/弗里斯兰/反跳棋/Killer 七种规则。 */
class DraughtsActivity : AppCompatActivity() {

    companion object {
        const val EXTRA_VARIANT = "draughts_variant"
        fun start(context: Context, id: String) {
            context.startActivity(Intent(context, DraughtsActivity::class.java).putExtra(EXTRA_VARIANT, id))
        }
    }

    private lateinit var boardView: DraughtsBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: View
    private lateinit var tvTitle: TextView
    private lateinit var game: DraughtsGameManager
    private lateinit var ai: DraughtsAi
    private var scan: ScanEngine? = null
    private lateinit var dialogs: DialogManager
    private var variantId = "draughts100"
    private var storeKey = "draughts_draughts100"
    private var busy = false
    private var generation = 0
    private var selected: Pair<Int, Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        variantId = intent.getStringExtra(EXTRA_VARIANT) ?: "draughts100"
        val variant = DraughtsVariant.entries.firstOrNull { it.id == variantId } ?: DraughtsVariant.INTERNATIONAL
        storeKey = "draughts_${variant.id}"
        game = DraughtsGameManager(variant)
        ai = DraughtsAi(game.rules)
        if (ScanEngine.scanVariantOf(variant) != null) scan = ScanEngine(this)
        setContentView(R.layout.activity_draughts)

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }

        boardView = findViewById(R.id.boardView)
        boardView.side0IsDark = variant == DraughtsVariant.ENGLISH
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        tvTitle = findViewById(R.id.tvVariantTitle)
        tvTitle.text = "${variant.title}  ·  ${variant.n}×${variant.n}"
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }

        game.onChange = { refreshBoard(); persistState() }
        boardView.onSquareTap = { r, c -> onSquareTap(r, c) }

        val saved = GameStore.get(this, storeKey)
        if (saved == null || !game.loadState(saved)) game.reset()

        findViewById<TextView>(R.id.btnNewGame).setOnClickListener { showConfigDialog(true) }
        findViewById<TextView>(R.id.btnSettings).setOnClickListener { showConfigDialog(false) }
        btnUndo.setOnClickListener { onUndo() }
        findViewById<TextView>(R.id.btnMenu).setOnClickListener {
            if (dialogs.topIsMenu()) dialogs.back() else dialogs.showMenuPanel(
                hidden = setOf(MenuAction.FLIP, MenuAction.SETUP, MenuAction.SYSTEM)
            ) { handleMenuAction(it) }
        }
        findViewById<TextView>(R.id.btnHint).setOnClickListener { onHint() }
        findViewById<TextView>(R.id.btnBack).setOnClickListener { if (!dialogs.back()) finish() }
        refreshBoard()
        lifecycleScope.launch { runComputerIfNeeded(generation) }
    }

    private fun showConfigDialog(isNewGame: Boolean) {
        val firstName = if (game.variant == DraughtsVariant.ENGLISH) "红方" else "白方"
        val secondName = if (game.variant == DraughtsVariant.ENGLISH) "白方" else "黑方"
        val rows = listOf(
            OptionRow("$firstName（先手·下方）", listOf("棋手", "电脑"), if (game.blackIsComputer) 1 else 0),
            OptionRow("$secondName（后手·上方）", listOf("棋手", "电脑"), if (game.whiteIsComputer) 1 else 0)
        )
        dialogs.showOptionPanel(if (isNewGame) "新局" else "对局设置", rows) { sel ->
            val newBlack = sel[0].index == 1
            val newWhite = sel[1].index == 1
            if (isNewGame) {
                cancelThinking()
                game.blackIsComputer = newBlack
                game.whiteIsComputer = newWhite
                selected = null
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
        selected = null
        game.undoForHuman()
        refreshBoard()
    }

    private fun onHint() {
        if (busy) { toast("正在计算，请稍候"); return }
        if (game.result() != 0) { toast("本局已结束"); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val side = game.side
            val depth = if (game.variant.n == 10) 8 else 10
            val remoteOnly = ScanEngine.scanVariantOf(game.variant) != null && RemoteEngineClient.isEnabled(this@DraughtsActivity)
            // Scan 可能不跟踪弗里斯兰“同一王三连步”限制；若引擎着法不合法则退回本地规则 AI
            val allowed = game.legalMoves()
            val scanMv = scan?.bestMove(game.variant, game.rules, game.board, side, 1.0)
            val mv = if (scanMv != null && game.isMoveAllowed(scanMv)) scanMv
            else if (scanMv != null || !remoteOnly) withContext(Dispatchers.Default) { ai.bestMove(game.board, side, depth, allowed) }
            else null
            if (gen != generation) return@launch
            setBusy(false)
            if (mv == null) {
                if (remoteOnly) toast("后端推理失败或未返回着法，请检查后端服务")
                else toast("暂时没有可提示的合法着法")
                return@launch
            }
            selected = mv.fr to mv.fc
            boardView.selected = selected
            boardView.targets = setOf(mv.tr to mv.tc)
            boardView.invalidate()
            toast("提示：(${mv.fr + 1},${mv.fc + 1}) → (${mv.tr + 1},${mv.tc + 1})")
        }
    }

    private fun onSquareTap(r: Int, c: Int) {
        if (busy || game.result() != 0 || game.isComputerTurn()) return
        val sel = selected
        if (sel != null) {
            val legal = game.legalMoves()
            val hits = legal.filter {
                it.fr == sel.first && it.fc == sel.second && it.tr == r && it.tc == c
            }
            if (hits.size > 1) {
                chooseCaptureRoute(hits)
                return
            }
            val hit = hits.firstOrNull()
            if (hit != null) {
                selected = null
                game.play(hit)
                refreshBoard()
                finishOrContinue()
                return
            }
        }
        val p = game.board[r][c]
        if (p != 0 && game.rules.sideOf(p) == game.side) {
            selected = r to c
            val targets = game.legalMoves().filter { it.fr == r && it.fc == c }.map { it.tr to it.tc }.toSet()
            boardView.selected = selected
            boardView.targets = targets
            boardView.invalidate()
            if (targets.isEmpty()) toast("这颗棋子当前不能走（有强制吃子时必须先吃子）")
        } else {
            selected = null
            boardView.selected = null; boardView.targets = emptySet()
            boardView.invalidate()
        }
    }

    /** 多条合法吃子路线落到同一格时（常见于飞王绕行/多路连吃），让玩家明确选择吃子顺序。 */
    private fun chooseCaptureRoute(hits: List<DraughtsMove>) {
        val labels = hits.mapIndexed { i, mv ->
            val path = mv.captures.joinToString("→") { "(${it.first + 1},${it.second + 1})" }
            "路线 ${i + 1}：吃 ${mv.captures.size} 子（$path）"
        }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("请选择吃子路线（落点相同，被吃棋子不同）")
            .setItems(labels) { _, which ->
                val hit = hits.getOrNull(which) ?: return@setItems
                selected = null
                boardView.selected = null
                boardView.targets = emptySet()
                game.play(hit)
                refreshBoard()
                finishOrContinue()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun finishOrContinue() {
        val res = game.result()
        if (res != 0) { handleResult(res); return }
        if (game.isComputerTurn()) lifecycleScope.launch { runComputerIfNeeded(generation) }
    }

    private suspend fun runComputerIfNeeded(gen: Int) {
        if (gen != generation) return
        val res0 = game.result()
        if (res0 != 0) { handleResult(res0); return }
        if (busy || !game.isComputerTurn()) return
        setBusy(true)
        while (gen == generation) {
            if (game.result() != 0) break
            if (!game.isComputerTurn()) break
            val side = game.side
            val depth = if (game.variant.n == 10) 8 else 10
            val remoteOnly = ScanEngine.scanVariantOf(game.variant) != null && RemoteEngineClient.isEnabled(this@DraughtsActivity)
            // Scan 可能不跟踪弗里斯兰“同一王三连步”限制；若引擎着法不合法则退回本地规则 AI
            val allowed = game.legalMoves()
            val scanMv = scan?.bestMove(game.variant, game.rules, game.board, side, 1.0)
            val mv = if (scanMv != null && game.isMoveAllowed(scanMv)) scanMv
            else if (scanMv != null || !remoteOnly) withContext(Dispatchers.Default) { ai.bestMove(game.board, side, depth, allowed) }
            else null
            if (gen != generation) break
            if (mv == null) {
                if (remoteOnly) toast("后端推理失败或未返回着法，请检查后端服务")
                break
            }
            selected = null
            if (!game.play(mv)) {
                // 允许的着法应该一定成功；失败时再用同一合法着法走可信路径，避免卡死电脑回合
                if (!game.playTrusted(mv)) {
                    toast("电脑着法不符合本地规则，已停止本次思考")
                    break
                }
            }
            refreshBoard()
        }
        if (gen == generation) {
            setBusy(false)
            val res = game.result()
            if (res != 0) handleResult(res)
        }
    }

    private fun handleResult(res: Int) {
        val firstName = if (game.variant == DraughtsVariant.ENGLISH) "红方" else "白方"
        val secondName = if (game.variant == DraughtsVariant.ENGLISH) "白方" else "黑方"
        toast(if (res == 1) "${firstName}获胜！" else "${secondName}获胜！")
    }

    private fun handleMenuAction(action: MenuAction) {
        when (action) {
            MenuAction.SAVE -> {
                val name = GameSaves.save(this, storeKey, game.saveState())
                toast("已保存对局：$name")
            }
            MenuAction.LOAD -> doLoadGame()
            MenuAction.RECORD -> {
                val list = game.historyList()
                val text = if (list.isEmpty()) "本局暂无走棋记录" else list.mapIndexed { i, (s, m) ->
                    val cap = if (m.captures.isEmpty()) "" else " 吃${m.captures.size}"
                    val firstLetter = if (game.variant == DraughtsVariant.ENGLISH) "红" else "白"
                    val secondLetter = if (game.variant == DraughtsVariant.ENGLISH) "白" else "黑"
                    "${i + 1}. ${if (s == 0) firstLetter else secondLetter} (${m.fr + 1},${m.fc + 1})→(${m.tr + 1},${m.tc + 1})$cap"
                }.joinToString("\n")
                dialogs.showTextPanel(getString(R.string.menu_record), text)
            }
            MenuAction.ABOUT -> {
                val engineDesc = if (scan != null) "Scan 3.1（HUB 协议，真实评估网络数据）" else "内置 Alpha-Beta 跳棋引擎（8×8 规则，Scan 仅支持 10×10）"
                dialogs.showTextPanel("软件信息",
                    "${game.variant.title}\n${game.variant.n}×${game.variant.n} 棋盘\nAI：$engineDesc\n（支持强制吃子、飞王、连跳规则）")
            }
            MenuAction.EXIT -> finishAffinity()
            else -> Unit
        }
    }

    private fun doLoadGame() {
        val list = GameSaves.list(this, storeKey)
        if (list.isEmpty()) { toast("暂无已保存的棋局"); return }
        dialogs.showListPanel(getString(R.string.menu_load), list) { id ->
            val s = GameSaves.load(this, storeKey, id)
            if (s != null && game.loadState(s)) {
                generation++; busy = false; selected = null
                thinkingIndicator.visibility = View.GONE
                refreshBoard(); persistState()
                toast("已载入棋局")
                lifecycleScope.launch { runComputerIfNeeded(generation) }
            } else toast("载入失败")
        }
    }

    private fun persistState() = GameStore.put(this, storeKey, game.saveState())

    private fun refreshBoard() {
        boardView.board = game.board
        boardView.selected = selected
        boardView.lastMove = game.lastMove
        if (selected == null) boardView.targets = emptySet()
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