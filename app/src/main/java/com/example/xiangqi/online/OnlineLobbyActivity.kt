package com.example.xiangqi.online

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.xiangqi.EngineLevel
import com.example.xiangqi.R
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.games.gomoku.GomokuRule
import com.example.xiangqi.i18n.I18nAlertDialog
import com.example.xiangqi.i18n.Toast
import com.example.xiangqi.labelForDepth
import java.util.Random

/** 联机大厅：选择局域网/蓝牙，创建或加入房间，选择棋种和提示等级后开局。 */
class OnlineLobbyActivity : AppCompatActivity(), OnlineListener {

    private enum class Transport { LAN, BLUETOOTH }
    private enum class Phase { IDLE, HOSTING, CONNECTING, PEER_READY, JOINED_WAIT }

    private data class FoundRoom(val ip: String, val config: OnlineRoomConfig, val port: Int)

    private var transport = Transport.LAN
    private var hostMode = true
    private var game = OnlineGame.XIANGQI
    private var hintDepth = EngineLevel.ADVANCED.depth
    private var goSize = 19
    private var gomokuSize = 15
    private var phase = Phase.IDLE
    private var statusText = "选择连接方式与棋种后，创建或加入房间。"
    private var remoteConfig: OnlineRoomConfig? = null
    private var launchedGame = false
    private var localAiSwitch = true
    private val isX86: Boolean get() = EngineRuntime.isX86()
    private lateinit var btnAiShare: TextView
    private lateinit var aiShareHint: TextView
    private var foundRooms = ArrayList<FoundRoom>()
    private var pendingBtAction: (() -> Unit)? = null

    private lateinit var root: LinearLayout
    private lateinit var btnLan: TextView
    private lateinit var btnBt: TextView
    private lateinit var btnHostRole: TextView
    private lateinit var btnJoinRole: TextView
    private lateinit var btnGame: TextView
    private lateinit var btnHint: TextView
    private lateinit var btnSize: TextView
    private lateinit var btnHostCreate: TextView
    private lateinit var btnStart: TextView
    private lateinit var btnCancel: TextView
    private lateinit var joinBox: LinearLayout
    private lateinit var lanJoinBox: LinearLayout
    private lateinit var btJoinBox: LinearLayout
    private lateinit var etIp: EditText
    private lateinit var btnDiscover: TextView
    private lateinit var btnConnectLan: TextView
    private lateinit var btnRefreshBt: TextView
    private lateinit var btnBtSettingsHost: TextView
    private lateinit var statusView: TextView
    private lateinit var btSettingsJoin: TextView

    private val density: Float
        get() = resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density + 0.5f).toInt()

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result.values.all { it }
        val action = pendingBtAction
        pendingBtAction = null
        if (granted) action?.invoke() else toast("需要蓝牙权限才能使用蓝牙联机")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val pkgInfo = packageManager.getPackageInfo(packageName, 0)
        val debuggable = (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        OnlineSession.configureLocalAppInfo(OnlineAppInfo(pkgInfo.versionName.orEmpty(), debuggable))
        localAiSwitch = getSharedPreferences(AI_PREFS, MODE_PRIVATE)
            .getBoolean(aiPrefKey(), true)
        OnlineSession.configureLocalAiSwitch(localAiSwitch)
        OnlineSession.attachListener(this)
        buildUi()
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (!launchedGame) OnlineSession.close()
                finish()
            }
        })
        refreshUi()
    }

    override fun onDestroy() {
        super.onDestroy()
        OnlineSession.clearListener(this)
        if (isFinishing && !launchedGame) {
            OnlineSession.close()
        }
    }

    // ---------------- UI ----------------

    private fun buildUi() {
        val scroll = ScrollView(this).apply {
            setBackgroundResource(R.drawable.bg_wood_root)
            isFillViewport = true
            clipToPadding = false
        }
        ViewCompat.setOnApplyWindowInsetsListener(scroll) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(20f))
        }
        scroll.addView(root)
        setContentView(scroll)

        root.addView(TextView(this).apply {
            text = "联机模式"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
            gravity = Gravity.CENTER
            setPadding(0, dp(4f), 0, dp(4f))
        })
        root.addView(TextView(this).apply {
            text = "两台手机连接同一局域网，或通过蓝牙配对直连对弈"
            setTextColor(0xFFE8D9B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(10f))
        })

        root.addView(sectionLabel("连接方式"))
        val modeRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnLan = toggleButton("局域网") { switchTransport(Transport.LAN) }
        btnBt = toggleButton("蓝牙") { switchTransport(Transport.BLUETOOTH) }
        modeRow.addView(btnLan, weightParams(marginEnd = dp(8f)))
        modeRow.addView(btnBt, weightParams())
        root.addView(modeRow)

        root.addView(sectionLabel("本机角色"))
        val roleRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnHostRole = toggleButton("创建房间") { switchRole(true) }
        btnJoinRole = toggleButton("加入房间") { switchRole(false) }
        roleRow.addView(btnHostRole, weightParams(marginEnd = dp(8f)))
        roleRow.addView(btnJoinRole, weightParams())
        root.addView(roleRow)

        root.addView(sectionLabel("棋种与提示等级"))
        btnGame = wideButton("") { pickGame() }
        btnHint = wideButton("") { pickHintLevel() }
        btnSize = wideButton("") { pickSize() }
        root.addView(btnGame, wideParams(top = 0))
        root.addView(btnHint, wideParams(top = dp(8f)))
        root.addView(btnSize, wideParams(top = dp(8f)))

        root.addView(sectionLabel("AI 引擎共享"))
        btnAiShare = wideButton("") { toggleAiShare() }
        root.addView(btnAiShare, wideParams())
        aiShareHint = TextView(this).apply {
            setTextColor(0xFFE8D9B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setLineSpacing(0f, 1.15f)
            setPadding(dp(4f), dp(6f), dp(4f), 0)
        }
        root.addView(aiShareHint, wideParams())

        btnHostCreate = wideButton("创建局域网房间") { onHostCreateClicked() }
        root.addView(btnHostCreate, wideParams(top = dp(14f)))

        btnBtSettingsHost = wideButton("打开系统蓝牙设置（配对/开启可被发现）") { openBluetoothSettings() }
        root.addView(btnBtSettingsHost, wideParams(top = dp(8f)))

        btnStart = wideButton("开始对局（随机先后手）") { startMatchAsHost() }
        root.addView(btnStart, wideParams(top = dp(10f)))

        // 加入房间区域
        joinBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(joinBox, wideParams(top = dp(12f)))

        lanJoinBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        joinBox.addView(lanJoinBox)
        lanJoinBox.addView(TextView(this).apply {
            text = "房主 IP 地址（局域网）"
            setTextColor(0xFFE8D9B8.toInt())
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(4f))
        })
        etIp = EditText(this).apply {
            hint = "例如 192.168.1.23"
            setHintTextColor(0xFFB9A98A.toInt())
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            setBackgroundResource(R.drawable.bg_search_input)
        }
        lanJoinBox.addView(etIp, wideParams())
        val lanJoinActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnDiscover = actionButton("自动发现") { discoverRooms() }
        btnConnectLan = actionButton("连接房主") { connectLanFromInput() }
        lanJoinActions.addView(btnDiscover, weightParams(marginEnd = dp(8f)))
        lanJoinActions.addView(btnConnectLan, weightParams())
        lanJoinBox.addView(lanJoinActions, wideParams(top = dp(8f)))

        btJoinBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        joinBox.addView(btJoinBox)
        btnRefreshBt = wideButton("选择已配对设备并连接") { chooseBtDevice() }
        btJoinBox.addView(btnRefreshBt, wideParams(top = dp(6f)))
        btSettingsJoin = wideButton("打开系统蓝牙设置（配对）") { openBluetoothSettings() }
        btJoinBox.addView(btSettingsJoin, wideParams(top = dp(8f)))

        btnCancel = wideButton("取消 / 断开连接") { cancelConnection() }
        root.addView(btnCancel, wideParams(top = dp(10f)))

        statusView = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setLineSpacing(0f, 1.2f)
            setPadding(dp(4f), dp(12f), dp(4f), dp(8f))
        }
        root.addView(statusView, wideParams())

        val btnBack = wideButton("返回主菜单") {
            if (!launchedGame) OnlineSession.close()
            finish()
        }
        root.addView(btnBack, wideParams(top = dp(8f)))
    }

    private fun sectionLabel(text: String): TextView = TextView(this).apply {
        this.text = text
        setTextColor(0xFFFFD98A.toInt())
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        setPadding(0, dp(12f), 0, dp(6f))
    }

    private fun scrimBase(tv: TextView) {
        tv.gravity = Gravity.CENTER
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        tv.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        tv.setPadding(dp(10f), dp(12f), dp(10f), dp(12f))
        tv.isClickable = true
        tv.isFocusable = true
    }

    private fun toggleButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        scrimBase(this)
        setOnClickListener { onClick() }
    }

    private fun actionButton(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        scrimBase(this)
        setBackgroundResource(R.drawable.btn_action)
        setTextColor(Color.WHITE)
        setOnClickListener { onClick() }
    }

    private fun wideButton(label: String, onClick: () -> Unit): TextView = actionButton(label, onClick).apply {
        layoutParams = wideParams()
    }

    private fun wideParams(top: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
        }

    private fun weightParams(marginEnd: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            this.marginEnd = marginEnd
        }

    private fun setToggle(tv: TextView, selected: Boolean) {
        tv.setBackgroundResource(if (selected) R.drawable.btn_action_yellow else R.drawable.btn_action)
        tv.setTextColor(if (selected) 0xFF1B1B1B.toInt() else Color.WHITE)
    }

    private fun refreshUi() {
        setToggle(btnLan, transport == Transport.LAN)
        setToggle(btnBt, transport == Transport.BLUETOOTH)
        setToggle(btnHostRole, hostMode)
        setToggle(btnJoinRole, !hostMode)

        val cfg = currentConfig()
        btnGame.text = "棋种：${cfg.game.title}"
        btnHint.text = "提示等级：${labelForDepth(this, hintDepth)}"
        val showSize = game == OnlineGame.GO || game == OnlineGame.GOMOKU_FREE
        btnSize.visibility = if (showSize) View.VISIBLE else View.GONE
        btnSize.text = if (game == OnlineGame.GO) "围棋棋盘：${goSize} 路" else "自由五子棋棋盘：${gomokuSize} 路"

        btnHostCreate.visibility = if (hostMode && phase == Phase.IDLE) View.VISIBLE else View.GONE
        btnHostCreate.text = if (transport == Transport.LAN) "创建局域网房间" else "创建蓝牙房间"
        btnBtSettingsHost.visibility = if (transport == Transport.BLUETOOTH) View.VISIBLE else View.GONE
        btnStart.visibility = if (hostMode && phase == Phase.PEER_READY) View.VISIBLE else View.GONE

        joinBox.visibility = if (!hostMode && phase == Phase.IDLE) View.VISIBLE else View.GONE
        lanJoinBox.visibility = if (transport == Transport.LAN) View.VISIBLE else View.GONE
        btJoinBox.visibility = if (transport == Transport.BLUETOOTH) View.VISIBLE else View.GONE

        btnCancel.visibility = if (phase != Phase.IDLE) View.VISIBLE else View.GONE
        statusView.text = statusText
        refreshAiSwitchUi()
    }

    private fun aiPrefKey(): String =
        if (isX86) "x86_use_arm_ai" else "arm_allow_x86_ai"

    private fun toggleAiShare() {
        localAiSwitch = !localAiSwitch
        getSharedPreferences(AI_PREFS, MODE_PRIVATE).edit()
            .putBoolean(aiPrefKey(), localAiSwitch).apply()
        OnlineSession.setLocalAiSwitch(localAiSwitch)
        refreshUi()
        if (localAiSwitch && phase != Phase.IDLE) {
            val peer = OnlineSession.peerPlatform()
            if (isX86 && peer == OnlineAiPolicy.X86) {
                toast("对方也是 x86 平台，该开关不会生效，将回退本机引擎/内置 AI")
            } else if (!isX86 && peer == OnlineAiPolicy.ARM) {
                toast("对方也是 ARM 平台，该开关只对 x86 对端生效")
            }
        }
    }

    private fun refreshAiSwitchUi() {
        val peer = OnlineSession.peerPlatform()
        val peerAi = OnlineSession.isPeerAiSwitchOn()
        if (isX86) {
            btnAiShare.text = "使用 ARM 平台用户的 AI 引擎：${if (localAiSwitch) "开启" else "关闭"}"
            setToggle(btnAiShare, localAiSwitch)
            aiShareHint.text = when {
                phase == Phase.IDLE || peer == null ->
                    "开启后，若对端是 ARM 且对方允许共享，联机提示会调用对方的 AI 引擎计算；" +
                        "对方未允许、对方也是 x86 或调用失败时，自动回退本机引擎/内置 AI。"
                peer == OnlineAiPolicy.X86 ->
                    "对端也是 x86 平台：此开关不生效，提示只能使用本机引擎/内置 AI 兜底。"
                peer == OnlineAiPolicy.ARM && !localAiSwitch ->
                    "对端是 ARM，但你已关闭此开关：提示使用本机引擎/内置 AI。"
                peer == OnlineAiPolicy.ARM && !peerAi ->
                    "对端是 ARM，但对方未允许共享：提示使用本机引擎/内置 AI。"
                else ->
                    "对端是 ARM 且已允许共享：联机提示将调用对方的 AI 引擎计算。"
            }
        } else {
            btnAiShare.text = "允许 x86 平台用户使用我的 AI 引擎：${if (localAiSwitch) "开启" else "关闭"}"
            setToggle(btnAiShare, localAiSwitch)
            aiShareHint.text = when {
                phase == Phase.IDLE || peer == null ->
                    "开启后，若对端是 x86 且你同意其提示请求，对方可调用本机 AI 引擎计算着法；" +
                        "本机只计算并返回提示，不会自动走子。对方也是 ARM 时此开关不生效。"
                peer == OnlineAiPolicy.ARM ->
                    "对端也是 ARM 平台：此开关不生效。"
                !localAiSwitch ->
                    "对端是 x86，但你已关闭此开关：对方不能使用本机 AI。"
                else ->
                    "对端是 x86 且你已允许：对方可在你同意提示请求后调用本机 AI 引擎计算。"
            }
        }
    }

    private fun currentConfig(): OnlineRoomConfig {
        val rule = when (game) {
            OnlineGame.GOMOKU_STANDARD -> 1
            OnlineGame.GOMOKU_RENJU -> 2
            else -> 0
        }
        val size = when (game) {
            OnlineGame.GO -> goSize
            OnlineGame.GOMOKU_FREE -> gomokuSize
            else -> 0
        }
        return OnlineRoomConfig(game.id, rule, size, hintDepth)
    }

    private fun configSummary(cfg: OnlineRoomConfig): String {
        val extras = ArrayList<String>()
        if (cfg.game == OnlineGame.GO) extras.add("${cfg.size} 路")
        if (cfg.game == OnlineGame.GOMOKU_FREE) extras.add("${cfg.size} 路")
        val suffix = if (extras.isEmpty()) "" else "（${extras.joinToString("，")}）"
        return "${cfg.game.title}$suffix · 提示等级：${cfg.hintLabel}"
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    // ---------------- 选项 ----------------

    private fun pickGame() {
        if (phase != Phase.IDLE) { toast("请先取消当前连接再更换棋种"); return }
        val games = OnlineGame.values()
        val titles = games.map { g ->
            if (g == OnlineGame.GO) "围棋" else if (g == OnlineGame.GOMOKU_FREE) "五子棋（自由规则）" else g.title
        }.toTypedArray()
        val checked = games.indexOf(game).coerceAtLeast(0)
        I18nAlertDialog.Builder(this)
            .setTitle("选择联机棋种")
            .setSingleChoiceItems(titles, checked) { d, which ->
                game = games[which]
                d.dismiss()
                refreshUi()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickHintLevel() {
        if (phase != Phase.IDLE) { toast("请先取消当前连接再更换提示等级"); return }
        val levels = EngineLevel.values()
        val labels = levels.map { labelForDepth(this, it.depth) }.toTypedArray()
        val checked = levels.indexOfFirst { it.depth == hintDepth }.coerceAtLeast(0)
        I18nAlertDialog.Builder(this)
            .setTitle("提示等级")
            .setSingleChoiceItems(labels, checked) { d, which ->
                hintDepth = levels[which].depth
                d.dismiss()
                refreshUi()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun pickSize() {
        if (phase != Phase.IDLE) { toast("请先取消当前连接再更换棋盘大小"); return }
        if (game == OnlineGame.GO) {
            val options = intArrayOf(9, 13, 19)
            val labels = options.map { "${it} 路" }.toTypedArray()
            val checked = options.indexOf(goSize).coerceAtLeast(0)
            I18nAlertDialog.Builder(this)
                .setTitle("围棋棋盘大小")
                .setSingleChoiceItems(labels, checked) { d, which ->
                    goSize = options[which]
                    d.dismiss()
                    refreshUi()
                }
                .setNegativeButton("取消", null)
                .show()
        } else if (game == OnlineGame.GOMOKU_FREE) {
            val options = GomokuRule.FREE_SIZES.toIntArray()
            val labels = options.map { "${it} 路" }.toTypedArray()
            val checked = options.indexOf(gomokuSize).coerceAtLeast(0)
            I18nAlertDialog.Builder(this)
                .setTitle("自由五子棋棋盘大小")
                .setSingleChoiceItems(labels, checked) { d, which ->
                    gomokuSize = options[which]
                    d.dismiss()
                    refreshUi()
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    // ---------------- 模式切换 ----------------

    private fun switchTransport(t: Transport) {
        if (transport == t) return
        if (phase != Phase.IDLE) cancelSession(silent = true)
        transport = t
        statusText = defaultStatus()
        refreshUi()
    }

    private fun switchRole(host: Boolean) {
        if (hostMode == host) return
        if (phase != Phase.IDLE) cancelSession(silent = true)
        hostMode = host
        statusText = defaultStatus()
        refreshUi()
    }

    private fun defaultStatus(): String = when {
        hostMode && transport == Transport.LAN -> "创建局域网房间后，把本机 IP 告诉对方；对方可点“自动发现”或手动输入 IP 加入。"
        hostMode && transport == Transport.BLUETOOTH -> "请先确保双方手机蓝牙已开启并完成配对，再创建蓝牙房间等待对方选择本机连接。"
        !hostMode && transport == Transport.LAN -> "输入房主屏幕上显示的 IP 地址，或点“自动发现”搜索同一局域网内的房间。"
        else -> "先与房主完成蓝牙配对，然后选择房主的设备进行连接。"
    }

    // ---------------- 房主 ----------------

    private fun onHostCreateClicked() {
        if (phase != Phase.IDLE) return
        val cfg = currentConfig()
        OnlineSession.configurePendingRoom(cfg)
        if (transport == Transport.LAN) {
            statusText = "正在创建局域网房间…"
            phase = Phase.HOSTING
            refreshUi()
            OnlineSession.startHostLan()
        } else {
            requireBluetoothPermission { startBluetoothHost() }
        }
    }

    private fun startBluetoothHost() {
        val adapter = OnlineSession.bluetoothAdapter()
        if (adapter == null) { toast("本机不支持蓝牙"); return }
        val enabled = try { @Suppress("DEPRECATION") adapter.isEnabled } catch (_: SecurityException) { false }
        if (!enabled) {
            I18nAlertDialog.Builder(this)
                .setTitle("蓝牙未开启")
                .setMessage("请先开启蓝牙；若尚未配对，请在系统蓝牙设置中完成配对。")
                .setPositiveButton("打开蓝牙设置") { _, _ -> openBluetoothSettings() }
                .setNegativeButton("取消", null)
                .show()
            return
        }
        statusText = "正在等待对手通过蓝牙连接…\n请让对方在系统蓝牙中与本机配对，再在对方手机点“选择已配对设备并连接”。"
        phase = Phase.HOSTING
        refreshUi()
        OnlineSession.startHostBluetooth()
    }

    private fun startMatchAsHost() {
        val cfg = currentConfig()
        if (phase != Phase.PEER_READY || !OnlineSession.connected || !OnlineSession.peerJoined) {
            toast("还没有对手加入房间")
            return
        }
        val hostFirst = Random().nextBoolean()
        OnlineSession.sendStart(cfg, hostFirst)
        launchedGame = true
        OnlineSession.launchGame(this, cfg, hostFirst)
        finish()
    }

    // ---------------- 加入方 ----------------

    private fun connectLanFromInput() {
        val ip = etIp.text?.toString()?.trim().orEmpty()
        if (ip.isEmpty()) { toast("请先输入房主 IP 地址"); return }
        connectLan(ip, OnlineSession.LAN_PORT)
    }

    private fun connectLan(ip: String, port: Int) {
        phase = Phase.CONNECTING
        statusText = "正在连接 $ip:$port …"
        refreshUi()
        OnlineSession.startJoinLan(ip, port)
    }

    private fun discoverRooms() {
        foundRooms = ArrayList()
        statusText = "正在搜索局域网内的房间…（约 2 秒）"
        refreshUi()
        OnlineSession.discoverLan(onFound = { ip, cfg, port ->
            foundRooms.add(FoundRoom(ip, cfg, port))
        }, onDone = {
            if (phase != Phase.IDLE) {
                refreshUi()
                return@discoverLan
            }
            if (foundRooms.isEmpty()) {
                statusText = "未发现局域网房间，请确认两台手机在同一 Wi-Fi，或手动输入房主 IP。"
                refreshUi()
                toast("未发现房间，可手动输入房主 IP")
            } else {
                val labels = foundRooms.map { "${it.ip}:${it.port}\n${configSummary(it.config)}" }.toTypedArray()
                statusText = "发现 ${foundRooms.size} 个房间，请选择要加入的房间。"
                refreshUi()
                I18nAlertDialog.Builder(this)
                    .setTitle("发现的房间")
                    .setItems(labels) { d, which ->
                        val f = foundRooms[which]
                        d.dismiss()
                        etIp.setText(f.ip)
                        phase = Phase.CONNECTING
                        statusText = "正在连接 ${f.ip}:${f.port} …"
                        refreshUi()
                        OnlineSession.startJoinLan(f.ip, f.port)
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        })
    }

    private fun chooseBtDevice() {
        requireBluetoothPermission {
            val adapter = OnlineSession.bluetoothAdapter()
            if (adapter == null) { toast("本机不支持蓝牙"); return@requireBluetoothPermission }
            val enabled = try { @Suppress("DEPRECATION") adapter.isEnabled } catch (_: SecurityException) { false }
            if (!enabled) {
                I18nAlertDialog.Builder(this)
                    .setTitle("蓝牙未开启")
                    .setMessage("请先开启蓝牙并完成设备配对。")
                    .setPositiveButton("打开蓝牙设置") { _, _ -> openBluetoothSettings() }
                    .setNegativeButton("取消", null)
                    .show()
                return@requireBluetoothPermission
            }
            val devices: List<BluetoothDevice> = try {
                adapter.bondedDevices?.toList().orEmpty()
            } catch (_: SecurityException) {
                emptyList()
            }
            if (devices.isEmpty()) {
                toast("没有已配对的蓝牙设备，请先在系统蓝牙中与房主配对")
                return@requireBluetoothPermission
            }
            val labels = devices.map { d ->
                val name = try { d.name } catch (_: SecurityException) { null } ?: "未知设备"
                "$name\n${d.address}"
            }.toTypedArray()
            I18nAlertDialog.Builder(this)
                .setTitle("选择房主的蓝牙设备")
                .setItems(labels) { d, which ->
                    val dev = devices[which]
                    val name = try { dev.name } catch (_: SecurityException) { null } ?: dev.address
                    d.dismiss()
                    phase = Phase.CONNECTING
                    statusText = "正在通过蓝牙连接 $name …"
                    refreshUi()
                    OnlineSession.startJoinBluetooth(dev.address)
                }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun openBluetoothSettings() {
        try {
            startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
        } catch (_: Exception) {
            toast("无法打开系统蓝牙设置")
        }
    }

    private fun requireBluetoothPermission(action: () -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val need = listOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
                .filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (need.isNotEmpty()) {
                pendingBtAction = action
                btPermissionLauncher.launch(need.toTypedArray())
                return
            }
        }
        action()
    }

    private fun cancelConnection() {
        cancelSession(silent = false)
    }

    private fun cancelSession(silent: Boolean) {
        OnlineSession.close()
        phase = Phase.IDLE
        remoteConfig = null
        if (!silent) statusText = "已取消连接，可重新创建或加入房间。"
        refreshUi()
    }

    // ---------------- OnlineListener（大厅阶段） ----------------

    override fun onHostReady() {
        if (isFinishing) return
        phase = Phase.HOSTING
        if (transport == Transport.LAN) {
            val ips = OnlineSession.localLanIps()
            val ipText = if (ips.isEmpty()) "未获取到本机 IP，请确认已连接 Wi-Fi" else ips.joinToString(" / ")
            statusText = "房间已创建，等待对手加入…\n本机 IP：$ipText\n端口：${OnlineSession.LAN_PORT}\n对方点“自动发现”或在“加入房间”里输入上述 IP。"
        } else {
            statusText = "蓝牙房间已创建，等待对手连接…\n请让对方先与本机配对，再在对方手机选择本机。"
        }
        refreshUi()
    }

    override fun onPeerJoined() {
        if (isFinishing) return
        phase = Phase.PEER_READY
        statusText = "对手已加入房间！点击“开始对局（随机先后手）”，系统会 50% 随机分配先手/后手。"
        refreshUi()
        toast("对手已加入房间")
    }

    override fun onRoomInfo(config: OnlineRoomConfig) {
        if (isFinishing) return
        remoteConfig = config
        phase = Phase.JOINED_WAIT
        statusText = "已连接房主\n房主设置：${configSummary(config)}\n等待房主开始对局（开始时随机分配先后手）…"
        refreshUi()
    }

    override fun onStart(config: OnlineRoomConfig, myFirst: Boolean) {
        if (isFinishing || launchedGame) return
        launchedGame = true
        OnlineSession.launchGame(this, config, myFirst)
        finish()
    }

    override fun onPeerAiUpdated() {
        if (isFinishing) return
        refreshUi()
    }

    override fun onPeerLeft() {
        if (isFinishing || launchedGame) return
        if (phase == Phase.IDLE) return
        phase = Phase.IDLE
        remoteConfig = null
        statusText = "对手已断开连接，可重新创建或加入房间。"
        refreshUi()
    }

    override fun onNetError(message: String) {
        if (isFinishing || launchedGame) return
        phase = Phase.IDLE
        statusText = message
        refreshUi()
        toast(message)
    }

    companion object {
        private const val AI_PREFS = "online_ai_share"
    }
}