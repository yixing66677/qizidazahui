package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 简化四人麻将：你坐庄在下方，三家本地 AI；支持摸牌、吃、碰、杠、胡、过与番型计分。 */
class MahjongActivity : AppCompatActivity() {

    private val game = MahjongGame()
    private lateinit var tvAI1: TextView
    private lateinit var tvAI2: TextView
    private lateinit var tvAI3: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvInfo: TextView
    private lateinit var tvLast: TextView
    private lateinit var lastTileSmall: MahjongTileView
    private lateinit var handRow: FlowLayout
    private lateinit var btnDiscard: TextView
    private lateinit var btnChi: TextView
    private lateinit var btnPong: TextView
    private lateinit var btnKong: TextView
    private lateinit var btnWin: TextView
    private lateinit var btnSkip: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnRestart: TextView
    private var selectedIndex: Int? = null
    private var generation = 0
    private var aiRunning = false
    private var ended = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        root.background = getDrawable(R.drawable.bg_table_felt)
        PopularUi.applyInsets(this, root)

        // 横屏牌桌：左侧三家 AI 与牌局信息，右侧手牌与操作按钮
        val table = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT)
        }
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PopularUi.dp(this@MahjongActivity, 6), PopularUi.dp(this@MahjongActivity, 3), PopularUi.dp(this@MahjongActivity, 6), PopularUi.dp(this@MahjongActivity, 3))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.46f)
            background = getDrawable(R.drawable.bg_wood_root)
        }
        tvAI1 = aiLabel(); tvAI2 = aiLabel(); tvAI3 = aiLabel()
        left.addView(tvAI1); left.addView(tvAI2); left.addView(tvAI3)
        tvStatus = PopularUi.label(this, "", 15f, Color.WHITE, true).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        tvLast = PopularUi.label(this, "", 14f, Color.parseColor("#FFE082"), true).apply {
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        lastTileSmall = MahjongTileView(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                PopularUi.dp(this@MahjongActivity, 28), PopularUi.dp(this@MahjongActivity, 37)
            ).apply { setMargins(0, PopularUi.dp(this@MahjongActivity, 1), PopularUi.dp(this@MahjongActivity, 5), PopularUi.dp(this@MahjongActivity, 1)) }
        }
        val lastBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        lastBox.addView(lastTileSmall); lastBox.addView(tvLast)
        tvInfo = PopularUi.label(this, "", 12f, Color.parseColor("#FFE8D9B8")).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        }
        left.addView(tvStatus); left.addView(lastBox); left.addView(tvInfo)

        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.54f)
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
            isVerticalScrollBarEnabled = false
            isFillViewport = true
            setPadding(PopularUi.dp(this@MahjongActivity, 6), 0, PopularUi.dp(this@MahjongActivity, 6), 0)
        }
        handRow = FlowLayout(this).apply {
            verticalSpacing = PopularUi.dp(this@MahjongActivity, 8)
            centerRows = true
            setPadding(PopularUi.dp(this@MahjongActivity, 3), PopularUi.dp(this@MahjongActivity, 9),
                PopularUi.dp(this@MahjongActivity, 3), PopularUi.dp(this@MahjongActivity, 2))
        }
        scroll.addView(handRow, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT))
        right.addView(scroll)

        val row1 = PopularUi.row(this)
        btnDiscard = PopularUi.button(this, "打出") { onDiscardClick() }
        btnChi = PopularUi.button(this, "吃") { onChiClick() }
        btnPong = PopularUi.button(this, "碰") { onPongClick() }
        btnKong = PopularUi.button(this, "杠") { onKongClick() }
        btnWin = PopularUi.button(this, "胡") { onWinClick() }
        row1.addView(btnDiscard); row1.addView(btnChi); row1.addView(btnPong); row1.addView(btnKong); row1.addView(btnWin)
        right.addView(row1)

        val row2 = PopularUi.row(this)
        btnSkip = PopularUi.button(this, "过") { onSkipClick() }
        btnHint = PopularUi.button(this, "提示") { onHintClick() }
        btnRestart = PopularUi.button(this, "重开") { newGame() }
        row2.addView(btnSkip); row2.addView(btnHint); row2.addView(btnRestart)
        right.addView(row2)
        table.addView(left); table.addView(right)
        root.addView(table)

        setContentView(root)
        val saved = GameStore.get(this, "mahjong_simple")
        if (saved != null && game.loadState(saved)) {
            generation++
            aiRunning = false
            selectedIndex = null
            ended = game.phase == 2
            refreshAll()
            if (game.phase == 1) runAiIfNeeded()
        } else {
            newGame()
        }
    }

    private fun persist() {
        if (!::tvStatus.isInitialized) return
        GameStore.put(this, "mahjong_simple", game.saveState())
    }

    override fun onPause() {
        super.onPause()
        persist()
    }

    private fun aiLabel(): TextView = PopularUi.label(this, "", 11f, Color.parseColor("#FFF3E0")).apply {
        gravity = Gravity.START
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
    }

    private fun newGame() {
        generation++
        aiRunning = false
        ended = false
        selectedIndex = null
        game.newGame()
        refreshAll()
        if (game.phase == 1) toast("庄家开局：已摸一张牌，请出牌")
        else handleEnd()
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun seatName(seat: Int): String = when (seat) {
        0 -> "你"; 1 -> "电脑A"; 2 -> "电脑B"; else -> "电脑C"
    }

    private fun meldsText(seat: Int): String {
        val m = game.melds[seat]
        if (m.isEmpty()) return "—"
        return m.joinToString(" ") { meld -> meld.joinToString("") { MahjongRules.tileName(it) } }
    }

    private fun riverText(seat: Int): String {
        val r = game.rivers[seat]
        if (r.isEmpty()) return "—"
        val cut = r.takeLast(10)
        return cut.joinToString(" ") { MahjongRules.tileName(it) } + if (r.size > 10) "…" else ""
    }

    private fun onDiscardClick() {
        if (game.phase != 1) return
        if (game.awaitHumanClaim) { toast("请先选择：吃 / 碰 / 杠 / 胡 / 过"); return }
        if (!game.humanMustDiscard) { toast("现在不是你的出牌回合"); return }
        val idx = selectedIndex
        if (idx == null || idx !in game.hands[0].indices) { toast("请先点选一张要打出的牌"); return }
        val tile = game.hands[0][idx]
        game.humanDiscard(tile)
        selectedIndex = null
        refreshAll()
        if (game.phase == 2) handleEnd() else runAiIfNeeded()
    }

    private fun onPongClick() {
        if (game.phase != 1 || !game.awaitHumanClaim || !game.claimPong) return
        game.humanPong()
        selectedIndex = null
        refreshAll()
        if (game.phase == 2) handleEnd()
    }

    private fun onChiClick() {
        if (game.phase != 1 || !game.awaitHumanClaim || game.claimChiOptions.isEmpty()) return
        val options = game.claimChiOptions
        fun choose(opt: List<Int>) {
            game.humanChi(opt)
            selectedIndex = null
            refreshAll()
            if (game.phase == 2) handleEnd()
        }
        if (options.size == 1) choose(options[0])
        else {
            val labels = options.map { it.joinToString(" ") { t -> MahjongRules.tileName(t) } }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择吃牌组合").setItems(labels) { _, which ->
                choose(options[which])
            }.show()
        }
    }

    private fun onKongClick() {
        if (game.phase != 1) return
        if (game.awaitHumanClaim) {
            if (!game.claimKong) return
            game.humanKong()
            selectedIndex = null
            refreshAll()
            if (game.phase == 2) handleEnd()
            return
        }
        if (!game.humanMustDiscard || !game.humanCanSelfKong) return
        val options = game.humanSelfKongOptions()
        if (options.isEmpty()) { toast("没有可杠的牌"); return }
        fun choose(opt: MahjongKongOption) {
            game.humanSelfKong(opt.tile)
            selectedIndex = null
            refreshAll()
            if (game.phase == 2) handleEnd()
        }
        if (options.size == 1) {
            choose(options[0])
        } else {
            val labels = options.map {
                (if (it.added) "加杠 " else "暗杠 ") + MahjongRules.tileName(it.tile)
            }.toTypedArray()
            AlertDialog.Builder(this).setTitle("选择杠牌").setItems(labels) { _, which ->
                choose(options[which])
            }.show()
        }
    }

    private fun onWinClick() {
        if (game.phase != 1) return
        if (game.awaitHumanClaim && game.claimWin) {
            game.humanClaimWin(); ended = false
        } else if (game.humanCanSelfWin) {
            game.humanSelfWin(); ended = false
        } else return
        refreshAll()
        handleEnd()
    }

    private fun visibleCounts(): IntArray {
        val v = IntArray(34)
        for (s in 0..3) {
            for (t in game.rivers[s]) if (t in 0..33) v[t]++
            for (m in game.melds[s]) for (t in m) if (t in 0..33) v[t]++
        }
        return v
    }

    private fun mahjongContext(seat: Int): MahjongContext = MahjongContext(
        seat = seat,
        rivers = (0..3).map { ArrayList(game.rivers[it]) },
        melds = (0..3).map { s -> game.melds[s].map { ArrayList(it) } },
        wallRemaining = game.wall.size,
        closedSeats = (0..3).map { !game.everOpenMeld[it] }
    )

    private fun onHintClick() {
        if (game.phase != 1) { toast("本局已结束，点「重开」再来一局"); return }
        if (game.awaitHumanClaim) {
            val tile = game.lastDiscard
            val claim = MahjongAi.chooseClaim(
                hand = game.hands[0],
                meldCount = game.melds[0].size,
                tile = tile,
                canPong = game.claimPong,
                canKong = game.claimKong,
                chiOptions = game.claimChiOptions,
                visible = visibleCounts(),
                context = mahjongContext(0)
            )
            val rec = when {
                game.claimWin -> "胡（接炮）"
                claim.action == MahjongClaimAction.KONG && game.claimKong -> "杠"
                claim.action == MahjongClaimAction.PONG && game.claimPong -> "碰"
                claim.action == MahjongClaimAction.CHI && claim.chiOption != null && game.claimChiOptions.isNotEmpty() ->
                    "吃（${claim.chiOption.joinToString(" ") { MahjongRules.tileName(it) }}）"
                else -> "过"
            }
            val msg = "提示：建议选「$rec」"
            tvStatus.text = msg
            toast(msg)
            return
        }
        if (!game.humanMustDiscard) { toast("现在不是你的出牌/操作时机，请稍候"); return }
        if (game.humanCanSelfWin) {
            val msg = "提示：可以按「胡」自摸，不要拆牌"
            tvStatus.text = msg
            toast(msg)
            return
        }
        val hand = game.hands[0]
        if (hand.isEmpty()) return
        val tile = MahjongAi.chooseDiscard(hand, game.melds[0].size, visibleCounts(), mahjongContext(0))
        var idx = hand.indexOf(tile)
        if (idx < 0) idx = 0
        selectedIndex = idx
        val msg = "提示：建议打出「${MahjongRules.tileName(hand[idx])}」（已帮你选中，可直接按「打出」或改选）"
        refreshAll()
        tvStatus.text = msg
        toast(msg)
    }

    private fun onSkipClick() {
        if (!game.awaitHumanClaim) return
        game.skipHumanClaim()
        selectedIndex = null
        refreshAll()
        if (game.phase == 2) handleEnd() else runAiIfNeeded()
    }

    private fun runAiIfNeeded() {
        if (aiRunning || game.phase != 1 || game.current == 0 || game.awaitHumanClaim || game.humanMustDiscard) return
        aiRunning = true
        val gen = generation
        lifecycleScope.launch {
            while (gen == generation && game.phase == 1 && game.current != 0 && !game.awaitHumanClaim) {
                delay(450)
                if (gen != generation || game.phase != 1 || game.current == 0 || game.awaitHumanClaim) break
                val seat = game.current
                if (!game.aiMustDiscard) {
                    if (!game.aiDrawAndCheck(seat)) { refreshAll(); break }
                }
                val visible = IntArray(34)
                for (s in 0..3) {
                    for (t in game.rivers[s]) visible[t]++
                    for (m in game.melds[s]) for (t in m) visible[t]++
                }
                val tile = MahjongAi.chooseDiscard(
                    game.hands[seat], game.melds[seat].size, visible, mahjongContext(seat)
                )
                game.aiDiscard(seat, tile)
                refreshAll()
                if (game.phase == 2 || game.awaitHumanClaim) break
            }
            if (gen != generation) return@launch
            aiRunning = false
            refreshAll()
            if (game.phase == 2) handleEnd() else if (game.current != 0 && !game.awaitHumanClaim) runAiIfNeeded()
        }
    }

    private fun endText(): String {
        if (game.isDrawGame) return "流局：牌墙摸完，平局"
        val who = if (game.winner == 0) "你胡牌了，获胜！" else "${seatName(game.winner)} 胡牌，你输了"
        val sc = game.winScore ?: return who
        val how = if (game.winSelfDraw) "自摸" else "接炮"
        return "$who（$how · ${sc.summary}）"
    }

    private fun handleEnd() {
        if (ended) return
        ended = true
        val text = endText()
        tvStatus.text = text
        toast(text)
    }

    private fun refreshAll() {
        tvAI1.text = "电脑A · 手牌 ${game.hands[1].size} · 副露 ${meldsText(1)} · 弃牌 ${riverText(1)}"
        tvAI2.text = "电脑B · 手牌 ${game.hands[2].size} · 副露 ${meldsText(2)} · 弃牌 ${riverText(2)}"
        tvAI3.text = "电脑C · 手牌 ${game.hands[3].size} · 副露 ${meldsText(3)} · 弃牌 ${riverText(3)}"

        tvInfo.text = "牌墙剩余 ${game.wall.size} 张 · 你的副露：${meldsText(0)} · 弃牌：${riverText(0)}"
        tvLast.text = if (game.lastDiscard >= 0 && game.lastDiscarder >= 0) {
            "${seatName(game.lastDiscarder)} 打出：${MahjongRules.tileName(game.lastDiscard)}"
        } else ""
        if (game.lastDiscard in 0..33) {
            lastTileSmall.visibility = View.VISIBLE
            lastTileSmall.setTile(game.lastDiscard, false)
        } else {
            lastTileSmall.visibility = View.GONE
        }

        tvStatus.text = when {
            game.phase == 2 -> endText()
            game.awaitHumanClaim -> {
                val opts = ArrayList<String>()
                if (game.claimWin) opts.add("胡")
                if (game.claimKong) opts.add("杠")
                if (game.claimPong) opts.add("碰")
                if (game.claimChiOptions.isNotEmpty()) opts.add("吃")
                opts.add("过")
                "你可以对 ${MahjongRules.tileName(game.lastDiscard)} 操作：${opts.joinToString(" / ")}"
            }
            game.humanMustDiscard -> when {
                game.humanCanSelfWin -> "你可以按「胡」自摸，或选一张牌打出"
                game.humanCanSelfKong && game.humanSelfKongOptions().isNotEmpty() ->
                    "轮到你出牌：可点「杠」暗杠/加杠，或点选一张牌后按「打出」"
                else -> "轮到你出牌：点选一张牌后按「打出」"
            }
            else -> "${seatName(game.current)} 思考中…"
        }

        val active = game.phase == 1 && game.humanMustDiscard && !game.awaitHumanClaim
        if (!active) selectedIndex = null
        refreshHand(active)

        btnDiscard.isEnabled = active && selectedIndex != null
        btnChi.isEnabled = game.phase == 1 && game.awaitHumanClaim && game.claimChiOptions.isNotEmpty()
        btnPong.isEnabled = game.phase == 1 && game.awaitHumanClaim && game.claimPong
        btnKong.isEnabled = game.phase == 1 && (
            (game.awaitHumanClaim && game.claimKong) ||
                (game.humanMustDiscard && !game.awaitHumanClaim && game.humanCanSelfKong &&
                    game.humanSelfKongOptions().isNotEmpty())
            )
        btnWin.isEnabled = game.phase == 1 && ((game.awaitHumanClaim && game.claimWin) ||
            (!game.awaitHumanClaim && game.humanCanSelfWin && game.humanMustDiscard))
        btnSkip.isEnabled = game.phase == 1 && game.awaitHumanClaim
        for (b in listOf(btnDiscard, btnChi, btnPong, btnKong, btnWin, btnSkip)) b.alpha = if (b.isEnabled) 1f else 0.4f
        persist()
    }

    private fun refreshHand(active: Boolean) {
        handRow.removeAllViews()
        val hand = game.hands[0]
        if (selectedIndex != null && selectedIndex !in hand.indices) selectedIndex = null
        val land = PopularUi.isLandscape(this)
        val tw = if (land) 40 else 46
        val th = if (land) 53 else 61
        val lift = PopularUi.dp(this@MahjongActivity, if (land) 7 else 8).toFloat()
        for (i in hand.indices) {
            val tile = hand[i]
            val sel = selectedIndex == i
            val view = MahjongTileView(this).apply {
                setTile(tile, sel)
                layoutParams = LinearLayout.LayoutParams(
                    PopularUi.dp(this@MahjongActivity, tw), PopularUi.dp(this@MahjongActivity, th)
                ).apply { setMargins(PopularUi.dp(this@MahjongActivity, 1), 0, PopularUi.dp(this@MahjongActivity, 1), 0) }
                translationY = if (sel) -lift else 0f
                alpha = if (active) 1f else 0.9f
                isClickable = active
                setOnClickListener {
                    if (game.phase == 1 && game.humanMustDiscard && !game.awaitHumanClaim) {
                        selectedIndex = if (selectedIndex == i) null else i
                        refreshAll()
                    }
                }
            }
            handRow.addView(view)
        }
    }
}