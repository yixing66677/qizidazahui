package com.example.xiangqi.games.popular

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.R
import com.example.xiangqi.core.GameStore
import kotlin.random.Random

/** 21点（Blackjack）：玩家对战庄家 AI。横屏采用左右分栏，避免竖排堆叠把状态区挤没。 */
class BlackjackActivity : AppCompatActivity() {

    private var deck: MutableList<Int> = ArrayList()
    private val player = ArrayList<Int>()
    private val dealer = ArrayList<Int>()
    private var ended = true
    private var statusText = ""
    private var hintLine = ""
    private lateinit var tvDealerVal: TextView
    private lateinit var tvPlayerVal: TextView
    private lateinit var tvStatus: TextView
    private lateinit var dealerRow: LinearLayout
    private lateinit var playerRow: LinearLayout
    private lateinit var btnHit: TextView
    private lateinit var btnStand: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = PopularUi.root(this)
        PopularUi.applyInsets(this, root)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }

        // 左侧：庄家区 + 玩家区，各占一半高度，牌放在可横向滚动的区域里居中显示
        val left = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)
        }

        val dealerSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tvDealerVal = PopularUi.label(this, "庄家", 14f, Color.parseColor("#FFE8D9B8"), true)
        dealerSection.addView(tvDealerVal)
        dealerRow = cardRow()
        dealerSection.addView(makeCardScroll(dealerRow))
        left.addView(dealerSection)

        val playerSection = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        tvPlayerVal = PopularUi.label(this, "你", 14f, Color.parseColor("#FFE8D9B8"), true)
        playerSection.addView(tvPlayerVal)
        playerRow = cardRow()
        playerSection.addView(makeCardScroll(playerRow))
        left.addView(playerSection)
        body.addView(left)

        // 右侧：大状态区 + 操作按钮，不再和两排牌抢垂直空间
        val right = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(PopularUi.dp(context, 6), 0, PopularUi.dp(context, 1), 0)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 0.42f)
        }
        tvStatus = PopularUi.label(this, "", 17f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        right.addView(tvStatus)

        val row1 = PopularUi.row(this)
        btnHit = PopularUi.button(this, "要牌") { hit() }
        btnStand = PopularUi.button(this, "停牌") { stand() }
        row1.addView(btnHit); row1.addView(btnStand)
        right.addView(row1)

        val row2 = PopularUi.row(this)
        val btnNew = PopularUi.button(this, "重开") { newRound() }
        val btnHint = PopularUi.button(this, "提示") { onHint() }
        row2.addView(btnNew)
        row2.addView(btnHint)
        right.addView(row2)
        body.addView(right)

        root.addView(body)
        setContentView(root)
        if (!restoreState()) newRound() else refresh()
    }

    private fun saveState() {
        val cards: (List<Int>) -> String = { it.joinToString(",") }
        val text = listOf(
            cards(deck), cards(player), cards(dealer),
            if (ended) "1" else "0", statusText.replace("|", "/").replace("\n", " "),
            hintLine.replace("|", "/").replace("\n", " ")
        ).joinToString("|")
        GameStore.put(this, "blackjack", text)
    }

    private fun parseCards(s: String): List<Int>? {
        if (s.isBlank()) return emptyList()
        return s.split(",").map { it.toIntOrNull() ?: return null }
    }

    private fun restoreState(): Boolean {
        val raw = GameStore.get(this, "blackjack") ?: return false
        val p = raw.split("|")
        if (p.size < 6) return false
        val d = parseCards(p[0]) ?: return false
        val pl = parseCards(p[1]) ?: return false
        val de = parseCards(p[2]) ?: return false
        if (d.any { it !in 0..51 } || pl.any { it !in 0..51 } || de.any { it !in 0..51 }) return false
        deck = d.toMutableList()
        player.clear(); player.addAll(pl)
        dealer.clear(); dealer.addAll(de)
        ended = p[3] == "1"
        statusText = p[4]
        hintLine = p[5]
        return true
    }

    override fun onPause() {
        super.onPause()
        if (::dealerRow.isInitialized) saveState()
    }

    private fun cardRow(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(PopularUi.dp(this@BlackjackActivity, 4), 0, PopularUi.dp(this@BlackjackActivity, 4), 0)
        layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.MATCH_PARENT
        )
    }

    private fun makeCardScroll(row: LinearLayout): HorizontalScrollView = HorizontalScrollView(this).apply {
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        isFillViewport = true
        isHorizontalScrollBarEnabled = false
        overScrollMode = HorizontalScrollView.OVER_SCROLL_NEVER
        addView(row)
    }

    private fun newDeck() {
        deck = (0 until 52).toMutableList()
        deck.shuffle(Random.Default)
    }

    private fun draw(): Int = deck.removeAt(deck.size - 1)

    private fun value(hand: List<Int>): Int {
        var sum = 0; var aces = 0
        for (c in hand) {
            val r = c / 4
            when {
                r == 0 -> { sum += 11; aces++ }
                r >= 10 -> sum += 10
                else -> sum += r + 1
            }
        }
        while (sum > 21 && aces > 0) { sum -= 10; aces-- }
        return sum
    }

    private fun newRound() {
        newDeck()
        player.clear(); dealer.clear()
        repeat(2) { player.add(draw()); dealer.add(draw()) }
        ended = false
        hintLine = ""
        statusText = "要牌还是停牌？"
        val p = value(player); val d = value(dealer)
        if (p == 21 || d == 21) {
            ended = true
            statusText = when {
                p == 21 && d == 21 -> "双方都是 Blackjack，平局"
                p == 21 -> "Blackjack！你赢了"
                else -> "庄家 Blackjack，你输了"
            }
        }
        refresh()
        saveState()
    }

    private fun onHint() {
        if (ended) {
            Toast.makeText(this, "本局已结束，点「重开」再来一局", Toast.LENGTH_SHORT).show()
            return
        }
        if (player.isEmpty() || dealer.isEmpty()) return
        val msg = BlackjackStrategy.explain(player, dealer[0])
        hintLine = "提示：$msg"
        refresh()
        Toast.makeText(this, hintLine, Toast.LENGTH_LONG).show()
    }

    private fun hit() {
        if (ended) return
        hintLine = ""
        player.add(draw())
        val v = value(player)
        if (v > 21) { ended = true; statusText = "爆牌了（$v 点），你输了"; refresh(); saveState() }
        else if (v == 21) stand()
        else { refresh(); saveState() }
    }

    private fun stand() {
        if (ended) return
        hintLine = ""
        while (value(dealer) < 17) dealer.add(draw())
        ended = true
        val p = value(player); val d = value(dealer)
        statusText = when {
            d > 21 -> "庄家爆牌（$d 点），你赢了"
            p > d -> "你 $p 点 vs 庄家 $d 点，你赢了"
            p < d -> "你 $p 点 vs 庄家 $d 点，你输了"
            else -> "双方都是 $p 点，平局"
        }
        refresh()
        saveState()
    }

    private fun refresh() {
        dealerRow.removeAllViews()
        for (i in dealer.indices) {
            val hide = !ended && i == 1 && dealer.size >= 2
            dealerRow.addView(cardView(if (hide) -1 else dealer[i]))
        }
        playerRow.removeAllViews()
        for (c in player) playerRow.addView(cardView(c))
        tvDealerVal.text = if (ended) "庄家 · ${value(dealer)} 点" else "庄家 · ${value(dealer.take(1))} + 暗牌"
        tvPlayerVal.text = "你 · ${value(player)} 点"
        tvStatus.text = if (hintLine.isBlank()) statusText else "$statusText\n$hintLine"
        btnHit.isEnabled = !ended
        btnStand.isEnabled = !ended
        btnHit.alpha = if (btnHit.isEnabled) 1f else 0.4f
        btnStand.alpha = if (btnStand.isEnabled) 1f else 0.4f
    }

    private fun cardView(card: Int): CardArtView {
        val dp = { v: Int -> PopularUi.dp(this, v) }
        return CardArtView(this).apply {
            if (card < 0) {
                setFaceDown(true)
            } else {
                // 牌堆编号：点数 0..12=A..K，花色 0♠ 1♥ 2♦ 3♣；转换后复用正版牌面素材
                val rank = card / 4 + 1
                val suit = card % 4
                setCard(GameArt.standardRank(rank), GameArt.standardSuit(suit))
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(61)).apply { setMargins(dp(3), 0, dp(3), 0) }
        }
    }
}