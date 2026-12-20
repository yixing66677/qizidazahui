package com.example.xiangqi.games.malaysian

import android.content.Context
import android.content.Intent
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 马来西亚象棋 Main Chator 对局页：真实规则（含待升变兵退回大对角线升变）+ 内置 Alpha-Beta AI。 */
class MalaysianActivity : AppCompatActivity() {

    companion object {
        fun start(context: Context) {
            context.startActivity(Intent(context, MalaysianActivity::class.java))
        }
    }

    private lateinit var boardView: MalaysianBoardView
    private lateinit var overlayContainer: FrameLayout
    private lateinit var btnUndo: TextView
    private lateinit var thinkingIndicator: View
    private lateinit var tvTitle: TextView
    private val game = MalaysianGameManager()
    private val ai = MalaysianAi(game.rules)
    private lateinit var dialogs: DialogManager
    private var storeKey = "malaysian_main_chator"
    private var busy = false
    private var generation = 0
    private var selected: Pair<Int, Int>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_malaysian)
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        boardView = findViewById(R.id.boardView)
        overlayContainer = findViewById(R.id.overlayContainer)
        btnUndo = findViewById(R.id.btnUndo)
        thinkingIndicator = findViewById(R.id.thinkingIndicator)
        tvTitle = findViewById(R.id.tvVariantTitle)
        dialogs = DialogManager(this, overlayContainer)
        overlayContainer.isClickable = true
        overlayContainer.setOnClickListener { dialogs.back() }
        tvTitle.text = "马来西亚象棋 · Main Chator"

        game.onChange = { refreshBoard(); persistState() }
        boardView.onSquareTap = { r, c -> onSquareTap(r, c) }

        val saved = GameStore.get(this, storeKey)
        if (saved == null || !game.loadState(saved)) game.reset()
        if (game.result != 0) game.reset()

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
        val rows = listOf(
            OptionRow("白方（你先手，底部）", listOf("棋手", "电脑"), if (game.whiteIsComputer) 1 else 0),
            OptionRow("黑方（后手，顶部）", listOf("棋手", "电脑"), if (game.blackIsComputer) 1 else 0)
        )
        dialogs.showOptionPanel(if (isNewGame) "新局" else "对局设置", rows) { sel ->
            val newWhite = sel[0].index == 1
            val newBlack = sel[1].index == 1
            if (isNewGame) {
                cancelThinking()
                game.whiteIsComputer = newWhite
                game.blackIsComputer = newBlack
                selected = null
                game.reset()
            } else {
                if (newWhite != game.whiteIsComputer || newBlack != game.blackIsComputer) cancelThinking()
                game.whiteIsComputer = newWhite
                game.blackIsComputer = newBlack
            }
            persistState()
            refreshBoard()
            lifecycleScope.launch { runComputerIfNeeded(generation) }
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
        if (game.result != 0) { toast("本局已结束"); return }
        if (game.isComputerTurn()) { toast("轮到电脑，无需提示"); return }
        lifecycleScope.launch {
            val gen = generation
            setBusy(true)
            val side = game.side
            val mv = withContext(Dispatchers.Default) { ai.bestMove(game.board, side, 6) }
            if (gen != generation) return@launch
            setBusy(false)
            if (mv == null) { toast("暂时没有可提示的合法着法"); return@launch }
            selected = mv.fr to mv.fc
            boardView.selected = selected
            boardView.targets = setOf(mv.tr to mv.tc)
            boardView.invalidate()
            toast("提示：${sqName(mv.fr, mv.fc)} → ${sqName(mv.tr, mv.tc)}")
        }
    }

    private fun sqName(r: Int, c: Int): String = "${('a' + c)}${8 - r}"

    private fun onSquareTap(r: Int, c: Int) {
        if (busy || game.result != 0 || game.isComputerTurn()) return
        val sel = selected
        if (sel != null) {
            val legal = game.legalMoves()
            val hit = legal.firstOrNull { it.fr == sel.first && it.fc == sel.second && it.tr == r && it.tc == c }
            if (hit != null) {
                selected = null
                val movingType = game.rules.typeOf(game.board[hit.fr][hit.fc])
                val wasPending = movingType == MalaysianRules.PENDING
                val moverSide = game.side
                game.play(hit)
                refreshBoard()
                if (game.result != 0) { handleResult(); return }
                val np = game.board[hit.tr][hit.tc]
                if (wasPending && game.rules.typeOf(np) != MalaysianRules.PENDING) {
                    toast("待升变兵到达大对角线，升变为${pieceName(game.rules.typeOf(np))}")
                } else if (game.rules.typeOf(np) == MalaysianRules.PENDING) {
                    toast("兵到达底线，但不在大对角线上：变为待升变兵，需退回对角线升变")
                } else if (movingType == MalaysianRules.PAWN &&
                    ((moverSide == 0 && hit.tr == 0) || (moverSide == 1 && hit.tr == 7))) {
                    toast("兵升变为${pieceName(game.rules.typeOf(np))}")
                }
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
            if (targets.isEmpty()) toast("这颗棋子当前不能走")
        } else {
            selected = null
            boardView.selected = null; boardView.targets = emptySet()
            boardView.invalidate()
        }
    }

    private fun pieceName(tp: Int): String = when (tp) {
        MalaysianRules.KING -> "王（Raja）"
        MalaysianRules.QUEEN -> "后（Mantri）"
        MalaysianRules.BISHOP -> "象（Gajah）"
        MalaysianRules.KNIGHT -> "马（Kuda）"
        MalaysianRules.ROOK -> "车（Chemor）"
        MalaysianRules.PAWN -> "兵（Bidaq）"
        else -> "棋子"
    }

    private fun finishOrContinue() {
        if (game.result != 0) { handleResult(); return }
        if (game.isComputerTurn()) lifecycleScope.launch { runComputerIfNeeded(generation) }
    }

    private suspend fun runComputerIfNeeded(gen: Int) {
        if (gen != generation) return
        if (game.result != 0) { handleResult(); return }
        if (busy || !game.isComputerTurn()) return
        setBusy(true)
        while (gen == generation) {
            if (game.result != 0) break
            if (!game.isComputerTurn()) break
            val side = game.side
            val mv = withContext(Dispatchers.Default) { ai.bestMove(game.board, side, 6) }
            if (gen != generation) break
            if (mv == null) break
            selected = null
            game.play(mv)
            refreshBoard()
        }
        if (gen == generation) {
            setBusy(false)
            if (game.result != 0) handleResult()
        }
    }

    private fun handleResult() {
        when (game.result) {
            1 -> toast("白方获胜！")
            2 -> toast("黑方获胜！")
            3 -> toast("和棋！（无子可走且未被将军）")
        }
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
                    "${i + 1}. ${if (s == 0) "白" else "黑"} ${sqName(m.fr, m.fc)}-${sqName(m.tr, m.tc)}"
                }.joinToString("\n")
                dialogs.showTextPanel(getString(R.string.menu_record), text)
            }
            MenuAction.ABOUT -> dialogs.showTextPanel("软件信息",
                "马来西亚象棋（Main Chator）\n8×8 棋盘，王一步、后/象现代走法、车直线、马走日、兵直走斜吃\n无易位、无吃过路兵、无兵起手双步\n" +
                    "升变：兵到底线后若不在两条大对角线上，会变成“待升变兵”（显示“升”），只能沿该直行逐格退回对角线目标格后升变为该直行初始棋子\n" +
                    "AI：内置 Alpha-Beta 搜索引擎")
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