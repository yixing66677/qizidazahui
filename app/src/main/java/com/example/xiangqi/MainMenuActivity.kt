package com.example.xiangqi

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.example.xiangqi.i18n.Toast
import androidx.activity.result.contract.ActivityResultContracts
import com.example.xiangqi.i18n.I18nAlertDialog as AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.core.engine.RemoteEngineClient
import java.util.concurrent.Executors

/**
 * 主菜单：棋种选择入口。
 *
 * 中国象棋直接进入对局界面；其余棋种随后续阶段逐个接入，未接入者先给出占位提示。
 */
class MainMenuActivity : AppCompatActivity() {

    private var musicVol: Float = 0.5f
    private var sfxVol: Float = 0.8f
    private val pickAudio = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) playBgm(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main_menu)

        // 避免底部按钮与系统导航栏重叠（保留原 16dp 内边距）
        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.main)) { v, insets ->
            val bars = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val base = (16 * resources.displayMetrics.density).toInt()
            v.setPadding(bars.left + base, bars.top + base, bars.right + base, bars.bottom + base)
            insets
        }

        // 主界面：动态生成所有"配备 AI 引擎"的棋种入口（2 列宫格）
        buildAiGameMenu()

        // 其他棋种：暂无成熟开源 AI 引擎的棋类入口
        findViewById<TextView>(R.id.btnOtherGames).setOnClickListener {
            startActivity(Intent(this, com.example.xiangqi.games.OtherGamesActivity::class.java))
        }

        // 其他游戏：斗地主、麻将、21点等热门休闲游戏入口
        findViewById<TextView>(R.id.btnPopularGames).setOnClickListener {
            startActivity(Intent(this, com.example.xiangqi.games.popular.PopularGamesActivity::class.java))
        }

        // 切换语言（英文资源待启用后生效）
        findViewById<TextView>(R.id.btnLang).setOnClickListener { toggleLanguage() }

        // 公告
        findViewById<TextView>(R.id.btnNotice).setOnClickListener { showNotice() }

        // 全局后端推理入口（主界面右上角）
        findViewById<TextView>(R.id.btnBackend).setOnClickListener { showBackendDialog() }
        refreshBackendButton()

        // 音乐 / 音量（左侧小块）
        musicVol = Prefs.loadMusicVol(this)
        sfxVol = Prefs.loadSfxVol(this)
        BgmPlayer.setVolume(musicVol)
        findViewById<TextView>(R.id.btnBgm).setOnClickListener {
            try { pickAudio.launch(arrayOf("audio/*")) } catch (e: Exception) { toast("无法打开文件选择器") }
        }
        findViewById<TextView>(R.id.btnVolume).setOnClickListener { showVolumeDialog() }
    }

    override fun onResume() {
        super.onResume()
        refreshBackendButton()
    }

    private fun refreshBackendButton() {
        val btn = findViewById<TextView>(R.id.btnBackend)
        val url = RemoteEngineClient.backendUrl(this)
        if (RemoteEngineClient.isValidUrl(url)) {
            btn.text = "后端已接入\n${url.removePrefix("http://").removePrefix("https://")}"
            btn.textSize = 14f
        } else {
            btn.text = "接入后端"
            btn.textSize = 17f
        }
    }

    private fun showBackendDialog() {
        val density = resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(14), dp(22), dp(10))
        }
        ll.addView(TextView(this).apply {
            text = "填写后端推理地址（http:// 或 https://），留空则使用手机本地 AI 引擎。\n" +
                "填写后：中国象棋、国际象棋、将棋、围棋、五子棋/连珠、黑白棋、Fairy 变体、Scan 跳棋、四子棋、六子棋都改走电脑后端，不再启动本地引擎。"
            textSize = 13f
            setTextColor(Color.parseColor("#333333"))
        })
        val input = EditText(this).apply {
            hint = "例如 http://192.168.1.55:8765"
            setText(Prefs.loadBackendUrl(this@MainMenuActivity))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            textSize = 15f
            setPadding(dp(10), dp(12), dp(10), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10); bottomMargin = dp(8) }
        }
        ll.addView(input)
        val status = TextView(this).apply {
            text = "提示：电脑运行 backend\\启动后端.bat，手机和电脑连同一个 Wi-Fi。"
            textSize = 12f
            setTextColor(Color.parseColor("#666666"))
            setPadding(0, 0, 0, dp(10))
        }
        ll.addView(status)

        fun btn(label: String): TextView = TextView(this).apply {
            text = label
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            background = getDrawable(R.drawable.btn_action)
            setPadding(dp(4), dp(10), dp(4), dp(10))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(2); marginEnd = dp(2)
            }
        }
        val row1 = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val btnTest = btn("测试连接")
        val btnSave = btn("保存")
        row1.addView(btnTest); row1.addView(btnSave)
        ll.addView(row1)
        val row2 = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(6) }
        }
        val btnClear = btn("清空地址")
        val btnCancel = btn("关闭")
        row2.addView(btnClear); row2.addView(btnCancel)
        ll.addView(row2)

        val dialog = AlertDialog.Builder(this)
            .setTitle("接入后端推理")
            .setView(ll)
            .setCancelable(true)
            .show()

        fun validOrNull(): String? {
            val raw = input.text.toString().trim()
            if (raw.isEmpty()) return ""
            val u = RemoteEngineClient.normalize(raw)
            if (!RemoteEngineClient.isValidUrl(u)) {
                status.text = "地址格式不对：必须以 http:// 或 https:// 开头"
                status.setTextColor(Color.RED)
                return null
            }
            val parsed = runCatching { Uri.parse(u) }.getOrNull()
            if (parsed == null || parsed.host.isNullOrBlank()) {
                status.text = "地址格式不对：请填写 IP 或域名，例如 http://192.168.1.55:8765"
                status.setTextColor(Color.RED)
                return null
            }
            return u
        }

        btnTest.setOnClickListener {
            val u = validOrNull() ?: return@setOnClickListener
            if (u.isEmpty()) {
                status.text = "地址为空：保存后将使用手机本地 AI"
                status.setTextColor(Color.parseColor("#666666"))
                return@setOnClickListener
            }
            btnTest.isEnabled = false
            status.text = "正在连接后端…"
            status.setTextColor(Color.parseColor("#666666"))
            Executors.newSingleThreadExecutor().execute {
                var msg = ""
                var ok = false
                try {
                    msg = RemoteEngineClient.testConnection(u)
                    ok = true
                } catch (e: Exception) {
                    msg = "连接失败：${e.message ?: e.javaClass.simpleName}"
                    ok = false
                }
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    btnTest.isEnabled = true
                    status.text = msg
                    status.setTextColor(if (ok) Color.parseColor("#1B7F3B") else Color.RED)
                }
            }
        }

        btnSave.setOnClickListener {
            val u = validOrNull() ?: return@setOnClickListener
            Prefs.saveBackendUrl(this, u)
            refreshBackendButton()
            if (u.isEmpty()) {
                toast("已清空后端地址，原生引擎棋种恢复使用本地 AI")
            } else {
                toast("已保存后端地址，原生引擎棋种将走后端推理")
            }
            dialog.dismiss()
        }

        btnClear.setOnClickListener {
            input.setText("")
            Prefs.saveBackendUrl(this, "")
            refreshBackendButton()
            status.text = "已清空后端地址，已恢复使用本地 AI"
            status.setTextColor(Color.parseColor("#1B7F3B"))
            toast("已清空后端地址")
        }

        btnCancel.setOnClickListener { dialog.dismiss() }
    }

    /** 主界面 AI 棋种宫格：按 GameCatalog.aiGames 动态生成，两列一行。 */
    private fun buildAiGameMenu() {
        val grid = findViewById<LinearLayout>(R.id.menuGrid)
        grid.removeAllViews()
        val density = resources.displayMetrics.density

        for (rowItems in com.example.xiangqi.core.GameCatalog.aiGames.chunked(2)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            for (info in rowItems) {
                row.addView(createGameTile(info, density))
            }
            if (rowItems.size == 1) {
                // 最后一行只剩一个入口时补一个等宽空位，保持两列对齐
                row.addView(android.view.View(this), LinearLayout.LayoutParams(0, 1, 1f).apply {
                    setMargins((5 * density).toInt(), 0, (5 * density).toInt(), 0)
                })
            }
            grid.addView(row)
        }
    }

    private fun createGameTile(
        info: com.example.xiangqi.core.GameInfo,
        density: Float
    ): LinearLayout {
        fun dp(v: Int) = (v * density).toInt()
        val tile = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(dp(5), dp(5), dp(5), dp(5))
            }
            background = getDrawable(R.drawable.btn_action)
            gravity = android.view.Gravity.CENTER
            setPadding(dp(6), dp(10), dp(6), dp(10))
            isClickable = true
            isFocusable = true
        }
        tile.addView(TextView(this).apply {
            text = info.name
            setTextColor(android.graphics.Color.WHITE)
            textSize = 17f
            gravity = android.view.Gravity.CENTER
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            maxLines = 2
        })
        tile.addView(TextView(this).apply {
            text = if (info.implemented) info.engine else "${info.engine} · 待接入"
            setTextColor(android.graphics.Color.parseColor("#FFEFE3C2"))
            textSize = 11f
            gravity = android.view.Gravity.CENTER
            setPadding(0, dp(3), 0, 0)
            maxLines = 1
        })
        tile.setOnClickListener {
            if (info.implemented) {
                launchImplementedGame(info.id)
            } else {
                com.example.xiangqi.games.GamePlaceholderActivity.start(this, info.id)
            }
        }
        return tile
    }

    /** 已接入棋种：跳转到对应的对局界面。 */
    private fun launchImplementedGame(id: String) {
        // Fairy-Stockfish 系列变体统一进入通用变体对局页
        if (com.example.xiangqi.games.variant.FairyVariants.find(id) != null) {
            com.example.xiangqi.games.variant.VariantGameActivity.start(this, id)
            return
        }
        val target: Class<*>? = when (id) {
            "xiangqi" -> MainActivity::class.java
            "chess" -> com.example.xiangqi.games.chess.ChessActivity::class.java
            "shogi" -> com.example.xiangqi.games.shogi.ShogiActivity::class.java
            "go" -> com.example.xiangqi.games.go.GoActivity::class.java
            "reversi" -> com.example.xiangqi.games.reversi.ReversiActivity::class.java
            "gomoku" -> com.example.xiangqi.games.gomoku.GomokuActivity::class.java
            "gomoku_standard" -> {
                com.example.xiangqi.games.gomoku.GomokuActivity.start(this, 1)
                return
            }
            "renju" -> {
                com.example.xiangqi.games.gomoku.GomokuActivity.start(this, 2)
                return
            }
            "connect4" -> com.example.xiangqi.games.connect4.Connect4Activity::class.java
            "connect6" -> com.example.xiangqi.games.connect6.Connect6Activity::class.java
            "backgammon" -> com.example.xiangqi.games.backgammon.BackgammonActivity::class.java
            "malaysian" -> com.example.xiangqi.games.malaysian.MalaysianActivity::class.java
            "draughts100", "draughts64", "russian_draughts", "brazilian_draughts",
            "frisian_draughts", "losing_draughts", "killer_draughts" -> {
                com.example.xiangqi.games.draughts.DraughtsActivity.start(this, id)
                return
            }
            else -> null
        }
        if (target != null) {
            startActivity(Intent(this, target))
        } else {
            com.example.xiangqi.games.GamePlaceholderActivity.start(this, id)
        }
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun playBgm(uri: Uri) {
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            Prefs.saveMusicUri(this, uri)
            BgmPlayer.play(this, uri)
            toast("背景音乐已设置")
        } catch (e: Exception) {
            toast("背景音乐加载失败")
        }
    }

    private fun showVolumeDialog() {
        val ll = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 36, 48, 12)
        }
        ll.addView(TextView(this).apply { text = "背景音乐音量"; textSize = 16f })
        val sbMusic = SeekBar(this).apply {
            max = 100
            progress = (musicVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    musicVol = p / 100f
                    BgmPlayer.setVolume(musicVol)
                    Prefs.saveVolumes(this@MainMenuActivity, musicVol, sfxVol)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ll.addView(sbMusic)
        ll.addView(TextView(this).apply { text = "游戏音效音量"; textSize = 16f; setPadding(0, 24, 0, 0) })
        val sbSfx = SeekBar(this).apply {
            max = 100
            progress = (sfxVol * 100).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    sfxVol = p / 100f
                    Prefs.saveVolumes(this@MainMenuActivity, musicVol, sfxVol)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        ll.addView(sbSfx)
        AlertDialog.Builder(this)
            .setTitle("音量设置")
            .setView(ll)
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showNotice() {
        val scroll = android.widget.ScrollView(this)
        val tv = TextView(this).apply {
            text = NOTICE_TEXT
            setTextColor(android.graphics.Color.parseColor("#222222"))
            setPadding(48, 24, 48, 24)
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15f)
        }
        scroll.addView(tv)
        AlertDialog.Builder(this)
            .setTitle("公告")
            .setView(scroll)
            .setPositiveButton("关闭", null)
            .show()
    }

    private fun toggleLanguage() {
        val toEn = !com.example.xiangqi.i18n.I18n.isEnglish(this)
        val tag = if (toEn) "en" else "zh"
        androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
            androidx.core.os.LocaleListCompat.forLanguageTags(tag)
        )
        Toast.makeText(
            this,
            if (toEn) "Switched to English" else "已切换为中文",
            Toast.LENGTH_SHORT
        ).show()
    }

    companion object {
        private const val NOTICE_TEXT =
            "本App能够实现多棋种AI对战，离不开以下开源AI引擎开发者的无私贡献，在此向各位引擎作者致以诚挚的感谢！\n\n" +
            "- 五子棋：Rapfi\n" +
            "- 围棋：KataGo\n" +
            "- 黑白棋（奥赛罗）：Edax\n" +
            "- 国际象棋：Stockfish\n" +
            "- 中国象棋：Pikafish\n" +
            "- 将棋：YaneuraOu\n\n" +
            "后续将继续接入：Fairy-Stockfish（国际象棋/东亚象棋变体）、Scan（国际跳棋家族）、" +
            "Cake（西洋跳棋）、GNU Backgammon（双陆棋）、Connect4 Solver（四子棋）、Cloudict（六子棋）等开源引擎。\n\n" +
            "本程序仅对上述开源引擎进行编译与集成，引擎版权归原作者所有，遵循对应开源许可协议。\n\n" +
            "作者QQ：3313266044"
    }
}
