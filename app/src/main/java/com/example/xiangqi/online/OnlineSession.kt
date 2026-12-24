package com.example.xiangqi.online

import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import com.example.xiangqi.MainActivity
import com.example.xiangqi.EngineLevel
import com.example.xiangqi.core.engine.EngineRuntime
import com.example.xiangqi.games.chess.ChessActivity
import com.example.xiangqi.games.go.GoActivity
import com.example.xiangqi.games.gomoku.GomokuActivity
import com.example.xiangqi.games.shogi.ShogiActivity
import org.json.JSONObject
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** 联机支持的棋种（五子棋包含自由/标准/连珠三种规则）。 */
enum class OnlineGame(val id: String, val title: String, val defaultRule: Int) {
    XIANGQI("xiangqi", "中国象棋", 0),
    CHESS("chess", "国际象棋", 0),
    SHOGI("shogi", "日本将棋", 0),
    GO("go", "围棋", 0),
    GOMOKU_FREE("gomoku", "五子棋·自由", 0),
    GOMOKU_STANDARD("gomoku_standard", "五子棋·标准", 1),
    GOMOKU_RENJU("renju", "五子棋·连珠（禁手）", 2);

    fun defaultSize(): Int = when (this) {
        GO -> 19
        GOMOKU_FREE -> 15
        else -> 0
    }

    companion object {
        fun fromId(id: String?): OnlineGame? = values().firstOrNull { it.id == id }
    }
}

/** 联机房间/开局配置。 */
data class OnlineRoomConfig(
    val gameId: String,
    val rule: Int = 0,
    val size: Int = 0,
    val hintDepth: Int = EngineLevel.ADVANCED.depth
) {
    val game: OnlineGame get() = OnlineGame.fromId(gameId) ?: OnlineGame.XIANGQI
    val hintLabel: String get() = EngineLevel.values().firstOrNull { it.depth == hintDepth }?.label ?: "自定义($hintDepth)"

    fun toJson(): JSONObject = JSONObject()
        .put("game", gameId)
        .put("rule", rule)
        .put("size", size)
        .put("hint", hintDepth)

    companion object {
        fun fromJson(o: JSONObject): OnlineRoomConfig = OnlineRoomConfig(
            gameId = o.optString("game", OnlineGame.XIANGQI.id),
            rule = o.optInt("rule", 0),
            size = o.optInt("size", 0),
            hintDepth = o.optInt("hint", EngineLevel.ADVANCED.depth)
        )
    }
}

data class ChatLine(val fromMe: Boolean, val text: String, val time: String)

/** 联机对局消息回调；所有回调都在主线程调用。 */
interface OnlineListener {
    fun onHostReady() {}
    fun onPeerJoined() {}
    fun onRoomInfo(config: OnlineRoomConfig) {}
    fun onStart(config: OnlineRoomConfig, myFirst: Boolean) {}
    fun onState(idx: Int, state: String) {}
    /** 围棋动作：action = play / pass / toggle_dead / confirm_dead / resume_dead / undo */
    fun onGoAction(action: String, r: Int, c: Int, senderFirst: Boolean, steps: Int) {}
    fun onUndoRequest(id: Int) {}
    fun onUndoAnswer(id: Int, allow: Boolean) {}
    fun onHintRequest(id: Int, levelLabel: String) {}
    fun onHintAnswer(id: Int, allow: Boolean) {}
    /** 对方平台/AI 共享开关更新。 */
    fun onPeerAiUpdated() {}
    /** x86 请求使用本机 ARM AI 计算提示（仅 ARM 且已允许共享时会收到）。 */
    fun onPeerAiHintRequest(id: Int, gameId: String, depth: Int) {}
    /** 对方 ARM AI 返回的提示着法；ok=false 或 move 为空表示失败/不可用。 */
    fun onPeerAiHintAnswer(id: Int, ok: Boolean, move: String) {}
    fun onNewGameRequest(id: Int, depth: Int, label: String) {}
    fun onNewGameAnswer(id: Int, allow: Boolean) {}
    fun onNewGameStart(depth: Int, requesterFirst: Boolean) {}
    fun onChat(text: String) {}
    fun onResign(fromMe: Boolean) {}
    fun onPeerLeft() {}
    fun onNetError(message: String) {}
}

interface OnlineTransport {
    fun send(line: String)
    fun close()
}

data class OnlineAppInfo(val versionName: String, val debuggable: Boolean)

data class OnlinePeerInfo(val versionName: String, val debuggable: Boolean)

/** 对端平台与 AI 共享开关（旧版客户端无该信息时为 null）。 */
data class OnlinePeerAi(val platform: String, val switchEnabled: Boolean)

/**
 * 联机 AI 共享策略：
 * - 仅“ARM 端允许共享 + x86 端开启使用”同时满足时，x86 才能调用 ARM 端 AI；
 * - 双方都是 x86（或都是 ARM、旧版无平台信息）时一律不生效，走各自本地/内置兜底。
 */
object OnlineAiPolicy {
    const val X86 = "x86"
    const val ARM = "arm"

    fun normalizePlatform(raw: String?): String? = when (raw?.trim()?.lowercase()) {
        X86, "x86_64" -> X86
        ARM, "arm64", "arm64-v8a", "aarch64" -> ARM
        else -> null
    }

    fun canUsePeerAi(localPlatform: String, localSwitch: Boolean, peer: OnlinePeerAi?): Boolean {
        val local = normalizePlatform(localPlatform)
        val remote = normalizePlatform(peer?.platform)
        return local == X86 && localSwitch && remote == ARM && peer?.switchEnabled == true
    }

    fun canShareAiWithPeer(localPlatform: String, localSwitch: Boolean, peer: OnlinePeerAi?): Boolean {
        val local = normalizePlatform(localPlatform)
        val remote = normalizePlatform(peer?.platform)
        return local == ARM && localSwitch && remote == X86 && peer?.switchEnabled == true
    }
}

/**
 * 联机版本策略：
 * - 只有双方都是正式版（debuggable=false）时，才要求 versionName 完全一致；
 * - 任意一方是测试版（debuggable=true）时，不限制版本号；
 * - 正式版遇到未携带 ver/dbg 的旧客户端（例如 v1.3.0 及更早版本）一律拒绝，
 *   避免旧正式版绕过版本校验；本机为测试版时仍放行旧客户端。
 */
object OnlineVersionPolicy {
    fun isCompatible(local: OnlineAppInfo, remote: OnlinePeerInfo?): Boolean {
        if (local.debuggable) return true
        if (remote == null) return false
        if (remote.debuggable) return true
        val localVer = local.versionName.trim()
        val remoteVer = remote.versionName.trim()
        if (localVer.isEmpty() || remoteVer.isEmpty()) return false
        return localVer == remoteVer
    }

    fun mismatchMessage(local: OnlineAppInfo, remote: OnlinePeerInfo?): String {
        if (remote == null) {
            return "无法联机：本机是正式版，对方为旧版客户端或未提供版本信息"
        }
        val remoteVer = remote.versionName.trim().ifEmpty { "未知" }
        return "版本不一致：双方都是正式版时需要版本号一致（本机 ${local.versionName}，对方 $remoteVer）"
    }
}

private class StreamTransport(
    input: InputStream,
    output: OutputStream,
    private val closer: () -> Unit,
    private val onLine: (String) -> Unit,
    private val onClosed: () -> Unit
) : OnlineTransport {
    private val reader = BufferedReader(InputStreamReader(input, Charsets.UTF_8))
    private val writer = BufferedWriter(OutputStreamWriter(output, Charsets.UTF_8))
    private val writeLock = Any()

    @Volatile
    private var closed = false
    private val thread = Thread {
        try {
            while (!closed) {
                val line = reader.readLine() ?: break
                if (line.isNotEmpty()) onLine(line)
            }
        } catch (_: Exception) {
        } finally {
            if (!closed) onClosed()
        }
    }.apply {
        name = "OnlineReader"
        isDaemon = true
    }

    fun start() = thread.start()

    override fun send(line: String) {
        if (closed) return
        try {
            synchronized(writeLock) {
                writer.write(line)
                writer.newLine()
                writer.flush()
            }
        } catch (_: Exception) {
            // 写失败由读取端/关闭回调统一通知上层
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        try { closer() } catch (_: Exception) {}
    }
}

/**
 * 联机会话单例：负责建立局域网/蓝牙连接，发送/接收 JSON 行协议。
 * 同一时间只维护一条连接；游戏内消息由 Activity 通过 [OnlineGameController] 处理。
 */
object OnlineSession {
    const val LAN_PORT = 41687
    const val UDP_PORT = 41688
    const val BT_UUID_STR = "8f4d3b20-6c2e-4d9d-9b3d-7a1c2f6e8b90"
    const val EXTRA_ONLINE = "online_mode"
    const val EXTRA_GAME = "online_game"
    const val EXTRA_RULE = "gomoku_rule"
    const val EXTRA_SIZE = "online_size"
    const val EXTRA_HINT_DEPTH = "online_hint_depth"
    const val EXTRA_MY_FIRST = "online_my_first"

    private val main = Handler(Looper.getMainLooper())
    private val sendExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "OnlineWriter").apply { isDaemon = true }
    }
    private val btUuid: UUID = UUID.fromString(BT_UUID_STR)

    var listener: OnlineListener? = null
    @Volatile var connected: Boolean = false
        private set
    @Volatile var isHost: Boolean = false
        private set
    @Volatile var peerJoined: Boolean = false
        private set
    var roomConfig: OnlineRoomConfig? = null
        private set
    private var pendingConfig: OnlineRoomConfig? = null
    @Volatile private var localAppInfo: OnlineAppInfo = OnlineAppInfo("", true)
    @Volatile private var localAiSwitch: Boolean = false
    @Volatile private var peerAi: OnlinePeerAi? = null

    val chatLog = ArrayList<ChatLine>()

    private var transport: OnlineTransport? = null
    private var serverSocket: ServerSocket? = null
    private var bluetoothServer: BluetoothServerSocket? = null
    private var udpSocket: DatagramSocket? = null
    @Volatile private var udpRunning = false
    private var generation = 0
    private var hostThread: Thread? = null
    private var udpThread: Thread? = null
    private var nextId = 1

    fun attachListener(l: OnlineListener?) {
        listener = l
    }

    fun clearListener(l: OnlineListener) {
        if (listener === l) listener = null
    }

    fun configurePendingRoom(config: OnlineRoomConfig) {
        pendingConfig = config
    }

    fun configureLocalAppInfo(info: OnlineAppInfo) {
        localAppInfo = info
    }

    private fun localPlatform(): String =
        if (EngineRuntime.isX86()) OnlineAiPolicy.X86 else OnlineAiPolicy.ARM

    /** 大厅初始化时设置本机开关（不主动发消息）。 */
    fun configureLocalAiSwitch(enabled: Boolean) {
        localAiSwitch = enabled
    }

    /** 大厅里切换开关：更新本机状态，已连接时立即同步给对端。 */
    fun setLocalAiSwitch(enabled: Boolean) {
        if (localAiSwitch == enabled) return
        localAiSwitch = enabled
        if (connected) sendRaw(appendLocalAppInfo(JSONObject().put("t", "ai_cfg")).toString())
    }

    fun isLocalAiSwitchOn(): Boolean = localAiSwitch
    fun peerPlatform(): String? = peerAi?.let { OnlineAiPolicy.normalizePlatform(it.platform) }
    fun isPeerAiSwitchOn(): Boolean = peerAi?.switchEnabled == true

    /** 本机 x86 且开关开启、对端确为 ARM 且允许共享时，才可使用对方 AI。 */
    fun canUsePeerAi(): Boolean = OnlineAiPolicy.canUsePeerAi(localPlatform(), localAiSwitch, peerAi)

    /** 本机确为 ARM 且开关开启、对端确为 x86 时，才允许代算提示。 */
    fun canShareAiWithPeer(): Boolean = OnlineAiPolicy.canShareAiWithPeer(localPlatform(), localAiSwitch, peerAi)

    private fun appendLocalAppInfo(o: JSONObject): JSONObject =
        o.put("ver", localAppInfo.versionName)
            .put("dbg", localAppInfo.debuggable)
            .put("plat", localPlatform())
            .put("ai", localAiSwitch)

    private fun updatePeerAi(o: JSONObject) {
        if (!o.has("plat")) return
        val platform = OnlineAiPolicy.normalizePlatform(o.optString("plat", "")) ?: return
        peerAi = OnlinePeerAi(platform, o.optBoolean("ai", false))
    }

    private fun peerInfoOf(o: JSONObject): OnlinePeerInfo? {
        if (!o.has("ver") || !o.has("dbg")) return null
        val version = o.optString("ver", "").trim()
        if (version.isEmpty()) return null
        return OnlinePeerInfo(version, o.optBoolean("dbg", false))
    }

    /** 版本不一致时通知本机并稍等片刻再关闭连接，确保 reject 消息能发到对面。 */
    private fun rejectByVersion(remote: OnlinePeerInfo?, sendReject: Boolean) {
        val gen = generation
        if (sendReject) {
            val reject = JSONObject().put("t", "reject").put("reason", "version")
            sendRaw(appendLocalAppInfo(reject).toString())
        }
        val message = OnlineVersionPolicy.mismatchMessage(localAppInfo, remote)
        connected = false
        peerJoined = false
        roomConfig = null
        peerAi = null
        listener?.onNetError(message)
        main.postDelayed({
            if (gen != generation) return@postDelayed
            closeTransport()
            stopHostServers()
        }, 300)
    }

    /** 会话是否仍在进行（连接存在）。 */
    fun isActive(): Boolean = connected

    // ---------------- 连接 ----------------

    private fun prepareNewConnection() {
        generation++
        stopHostServers()
        closeTransport()
        connected = false
        peerJoined = false
        roomConfig = null
        peerAi = null
        chatLog.clear()
        isHost = false
        nextId = 1
    }

    private fun stopHostServers() {
        try { serverSocket?.close() } catch (_: Exception) {}
        serverSocket = null
        try { bluetoothServer?.close() } catch (_: Exception) {}
        bluetoothServer = null
        stopUdpResponder()
    }

    private fun closeTransport() {
        val t = transport
        transport = null
        try { t?.close() } catch (_: Exception) {}
    }

    /** 主动关闭会话并清理所有资源。 */
    fun close() {
        generation++
        stopHostServers()
        closeTransport()
        connected = false
        peerJoined = false
        roomConfig = null
        peerAi = null
        isHost = false
        chatLog.clear()
    }

    fun startHostLan() {
        prepareNewConnection()
        isHost = true
        val gen = generation
        val t = Thread {
            try {
                val ss = ServerSocket()
                ss.reuseAddress = true
                ss.bind(InetSocketAddress(LAN_PORT))
                serverSocket = ss
                startUdpResponder(gen)
                post { if (gen == generation) listener?.onHostReady() }
                val socket = ss.accept()
                try { ss.close() } catch (_: Exception) {}
                serverSocket = null
                stopUdpResponder()
                if (gen != generation) {
                    try { socket.close() } catch (_: Exception) {}
                    return@Thread
                }
                socket.tcpNoDelay = true
                post { if (gen == generation) attachTcp(socket, true, gen) }
            } catch (e: Exception) {
                post {
                    if (gen == generation) {
                        stopHostServers()
                        listener?.onNetError("创建局域网房间失败：${e.message ?: e.javaClass.simpleName}")
                    }
                }
            }
        }
        hostThread = t
        t.name = "OnlineHostLan"
        t.isDaemon = true
        t.start()
    }

    fun startJoinLan(host: String, port: Int = LAN_PORT) {
        prepareNewConnection()
        isHost = false
        val gen = generation
        Thread {
            try {
                val socket = Socket()
                socket.connect(InetSocketAddress(host, port), 6000)
                socket.tcpNoDelay = true
                post { if (gen == generation) attachTcp(socket, false, gen) }
            } catch (e: Exception) {
                post {
                    if (gen == generation) listener?.onNetError("连接失败：${e.message ?: e.javaClass.simpleName}")
                }
            }
        }.apply { name = "OnlineJoinLan"; isDaemon = true }.start()
    }

    fun bluetoothAdapter(): BluetoothAdapter? = try {
        BluetoothAdapter.getDefaultAdapter()
    } catch (_: Exception) {
        null
    }

    fun startHostBluetooth() {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            listener?.onNetError("本机不支持蓝牙")
            return
        }
        if (!try {
                @Suppress("DEPRECATION")
                adapter.isEnabled
            } catch (_: SecurityException) {
                false
            }) {
            listener?.onNetError("请先开启蓝牙并给本应用蓝牙权限")
            return
        }
        prepareNewConnection()
        isHost = true
        val gen = generation
        Thread {
            try {
                val server = adapter.listenUsingRfcommWithServiceRecord("XiangqiOnline", btUuid)
                bluetoothServer = server
                post { if (gen == generation) listener?.onHostReady() }
                val socket = server.accept()
                try { server.close() } catch (_: Exception) {}
                bluetoothServer = null
                if (gen != generation) {
                    try { socket.close() } catch (_: Exception) {}
                    return@Thread
                }
                post { if (gen == generation) attachBluetooth(socket, true, gen) }
            } catch (e: Exception) {
                post {
                    if (gen == generation) {
                        stopHostServers()
                        listener?.onNetError("创建蓝牙房间失败：${e.message ?: "请检查蓝牙是否开启及权限"}")
                    }
                }
            }
        }.apply { name = "OnlineHostBt"; isDaemon = true }.start()
    }

    fun startJoinBluetooth(address: String) {
        val adapter = bluetoothAdapter()
        if (adapter == null) {
            listener?.onNetError("本机不支持蓝牙")
            return
        }
        prepareNewConnection()
        isHost = false
        val gen = generation
        Thread {
            try {
                adapter.cancelDiscovery()
            } catch (_: Exception) {}
            try {
                val device = adapter.getRemoteDevice(address)
                val socket = device.createRfcommSocketToServiceRecord(btUuid)
                socket.connect()
                post { if (gen == generation) attachBluetooth(socket, false, gen) }
            } catch (e: Exception) {
                post {
                    if (gen == generation) listener?.onNetError("蓝牙连接失败：${e.message ?: "请确认双方已配对且房主已创建蓝牙房间"}")
                }
            }
        }.apply { name = "OnlineJoinBt"; isDaemon = true }.start()
    }

    private fun attachTcp(socket: Socket, host: Boolean, gen: Int) {
        val input = socket.getInputStream()
        val output = socket.getOutputStream()
        attachStreams(input, output, { socket.close() }, host, gen)
    }

    private fun attachBluetooth(socket: BluetoothSocket, host: Boolean, gen: Int) {
        val input = socket.inputStream
        val output = socket.outputStream
        attachStreams(input, output, { socket.close() }, host, gen)
    }

    private fun attachStreams(input: InputStream, output: OutputStream, closer: () -> Unit, host: Boolean, gen: Int) {
        if (gen != generation) {
            try { closer() } catch (_: Exception) {}
            return
        }
        isHost = host
        connected = true
        val t = StreamTransport(
            input, output, closer,
            onLine = { line -> post { if (gen == generation) handleLine(line) } },
            onClosed = { post { if (gen == generation) handleTransportClosed() } }
        )
        transport = t
        t.start()
        if (host) sendRoom() else {
            // 客户端连接后等待房主 room 消息；若对方先发 joined 等忽略
        }
    }

    private fun handleTransportClosed() {
        if (!connected) return
        connected = false
        peerJoined = false
        transport = null
        peerAi = null
        stopHostServers()
        listener?.onPeerLeft()
    }

    private fun sendRoom() {
        val cfg = pendingConfig ?: return
        val room = JSONObject().put("t", "room").also {
            it.put("game", cfg.gameId)
            it.put("rule", cfg.rule)
            it.put("size", cfg.size)
            it.put("hint", cfg.hintDepth)
        }
        sendRaw(appendLocalAppInfo(room).toString())
    }

    /** 房主开始对局：发送配置 + 随机先后手结果（hostFirst）。 */
    fun sendStart(config: OnlineRoomConfig, hostFirst: Boolean) {
        roomConfig = config
        val start = JSONObject()
            .put("t", "start")
            .put("game", config.gameId)
            .put("rule", config.rule)
            .put("size", config.size)
            .put("hint", config.hintDepth)
            .put("hostFirst", hostFirst)
        sendRaw(appendLocalAppInfo(start).toString())
    }

    // ---------------- UDP 局域网发现 ----------------

    private fun startUdpResponder(gen: Int) {
        stopUdpResponder()
        udpRunning = true
        val t = Thread {
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket(null)
                socket.reuseAddress = true
                socket.bind(InetSocketAddress(UDP_PORT))
                socket.soTimeout = 500
                udpSocket = socket
                val buf = ByteArray(1024)
                while (udpRunning && gen == generation) {
                    try {
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val text = String(packet.data, packet.offset, packet.length, Charsets.UTF_8)
                        if (!text.startsWith("XIANGQI_DISCOVER")) continue
                        val cfg = pendingConfig ?: continue
                        val resp = JSONObject()
                            .put("t", "room_adv")
                            .put("game", cfg.gameId)
                            .put("rule", cfg.rule)
                            .put("size", cfg.size)
                            .put("hint", cfg.hintDepth)
                            .put("port", LAN_PORT)
                            .toString().toByteArray(Charsets.UTF_8)
                        socket.send(DatagramPacket(resp, resp.size, packet.address, packet.port))
                    } catch (_: java.net.SocketTimeoutException) {
                    } catch (_: Exception) {
                        if (!udpRunning) break
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
            }
        }
        udpThread = t
        t.name = "OnlineUdpResponder"
        t.isDaemon = true
        t.start()
    }

    private fun stopUdpResponder() {
        udpRunning = false
        try { udpSocket?.close() } catch (_: Exception) {}
        udpSocket = null
    }

    /** 局域网广播搜索房主；结果通过主线程回调。 */
    fun discoverLan(onFound: (ip: String, config: OnlineRoomConfig, port: Int) -> Unit, onDone: () -> Unit) {
        Thread {
            val seen = HashSet<String>()
            var socket: DatagramSocket? = null
            try {
                socket = DatagramSocket()
                socket.broadcast = true
                socket.soTimeout = 350
                val msg = "XIANGQI_DISCOVER".toByteArray(Charsets.UTF_8)
                val targets = ArrayList<InetAddress>()
                targets.add(InetAddress.getByName("255.255.255.255"))
                try {
                    val ifs = NetworkInterface.getNetworkInterfaces()
                    while (ifs != null && ifs.hasMoreElements()) {
                        val ni = ifs.nextElement()
                        if (!ni.isUp || ni.isLoopback) continue
                        val addrs = ni.interfaceAddresses
                        for (ia in addrs) {
                            val b = ia.broadcast
                            if (b != null && b !in targets) targets.add(b)
                        }
                    }
                } catch (_: Exception) {}
                for (addr in targets) {
                    try { socket.send(DatagramPacket(msg, msg.size, addr, UDP_PORT)) } catch (_: Exception) {}
                }
                val endAt = System.currentTimeMillis() + 1800
                while (System.currentTimeMillis() < endAt) {
                    try {
                        val buf = ByteArray(1024)
                        val p = DatagramPacket(buf, buf.size)
                        socket.receive(p)
                        val o = JSONObject(String(p.data, p.offset, p.length, Charsets.UTF_8))
                        if (o.optString("t") != "room_adv") continue
                        val cfg = OnlineRoomConfig(
                            gameId = o.optString("game", OnlineGame.XIANGQI.id),
                            rule = o.optInt("rule", 0),
                            size = o.optInt("size", 0),
                            hintDepth = o.optInt("hint", EngineLevel.ADVANCED.depth)
                        )
                        val port = o.optInt("port", LAN_PORT)
                        val ip = p.address?.hostAddress ?: continue
                        val key = "$ip:$port:${cfg.gameId}"
                        if (seen.add(key)) {
                            post { onFound(ip, cfg, port) }
                        }
                    } catch (_: java.net.SocketTimeoutException) {
                    } catch (_: Exception) {
                    }
                }
            } catch (_: Exception) {
            } finally {
                try { socket?.close() } catch (_: Exception) {}
                post { onDone() }
            }
        }.apply { name = "OnlineUdpDiscover"; isDaemon = true }.start()
    }

    // ---------------- 消息发送 ----------------

    private fun sendRaw(line: String) {
        val t = transport ?: return
        sendExecutor.execute { t.send(line) }
    }

    private fun nextId(): Int = nextId++

    fun sendState(idx: Int, state: String) {
        sendRaw(JSONObject().put("t", "state").put("idx", idx).put("s", state).toString())
    }

    fun sendGoAction(action: String, r: Int = 0, c: Int = 0, senderFirst: Boolean, steps: Int = 0) {
        sendRaw(JSONObject()
            .put("t", "go")
            .put("a", action)
            .put("r", r)
            .put("c", c)
            .put("f", senderFirst)
            .put("n", steps)
            .toString())
    }

    fun requestUndo(): Int {
        val id = nextId()
        sendRaw(JSONObject().put("t", "undo_req").put("id", id).toString())
        return id
    }

    fun answerUndo(id: Int, allow: Boolean) {
        sendRaw(JSONObject().put("t", "undo_ans").put("id", id).put("ok", allow).toString())
    }

    fun requestHint(levelLabel: String): Int {
        val id = nextId()
        sendRaw(JSONObject().put("t", "hint_req").put("id", id).put("label", levelLabel).toString())
        return id
    }

    fun answerHint(id: Int, allow: Boolean) {
        sendRaw(JSONObject().put("t", "hint_ans").put("id", id).put("ok", allow).toString())
    }

    /** x86 请求对端 ARM 端用自己的 AI 引擎代算一手提示。 */
    fun requestAiHint(gameId: String, depth: Int): Int {
        val id = nextId()
        val req = JSONObject()
            .put("t", "ai_hint_req")
            .put("id", id)
            .put("game", gameId)
            .put("depth", depth)
        sendRaw(appendLocalAppInfo(req).toString())
        return id
    }

    fun answerAiHint(id: Int, allow: Boolean, move: String?) {
        val ans = JSONObject().put("t", "ai_hint_ans").put("id", id).put("ok", allow)
        val clean = move?.trim()?.take(64)
        if (!clean.isNullOrEmpty()) ans.put("move", clean)
        sendRaw(appendLocalAppInfo(ans).toString())
    }

    fun requestNewGame(depth: Int, label: String): Int {
        val id = nextId()
        sendRaw(JSONObject().put("t", "new_req").put("id", id).put("depth", depth).put("label", label).toString())
        return id
    }

    fun answerNewGame(id: Int, allow: Boolean) {
        sendRaw(JSONObject().put("t", "new_ans").put("id", id).put("ok", allow).toString())
    }

    fun sendNewGameStart(depth: Int, requesterFirst: Boolean) {
        sendRaw(JSONObject()
            .put("t", "new_start")
            .put("depth", depth)
            .put("requesterFirst", requesterFirst)
            .toString())
    }

    fun sendChat(text: String) {
        val clean = text.trim().take(300)
        if (clean.isEmpty()) return
        chatLog.add(ChatLine(true, clean, nowTime()))
        sendRaw(JSONObject().put("t", "chat").put("text", clean).toString())
    }

    fun sendResign() {
        sendRaw(JSONObject().put("t", "resign").toString())
        listener?.onResign(true)
    }

    private fun nowTime(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    // ---------------- 消息接收 ----------------

    private fun handleLine(line: String) {
        val o = try { JSONObject(line) } catch (_: Exception) { return }
        when (o.optString("t")) {
            "room" -> {
                val remote = peerInfoOf(o)
                if (!OnlineVersionPolicy.isCompatible(localAppInfo, remote)) {
                    rejectByVersion(remote, sendReject = true)
                    return
                }
                updatePeerAi(o)
                val cfg = OnlineRoomConfig(
                    gameId = o.optString("game", OnlineGame.XIANGQI.id),
                    rule = o.optInt("rule", 0),
                    size = o.optInt("size", 0),
                    hintDepth = o.optInt("hint", EngineLevel.ADVANCED.depth)
                )
                roomConfig = cfg
                peerJoined = true
                sendRaw(appendLocalAppInfo(JSONObject().put("t", "joined")).toString())
                listener?.onRoomInfo(cfg)
                listener?.onPeerAiUpdated()
            }
            "joined" -> {
                val remote = peerInfoOf(o)
                if (!OnlineVersionPolicy.isCompatible(localAppInfo, remote)) {
                    rejectByVersion(remote, sendReject = true)
                    return
                }
                updatePeerAi(o)
                peerJoined = true
                listener?.onPeerAiUpdated()
                listener?.onPeerJoined()
            }
            "ai_cfg" -> {
                updatePeerAi(o)
                listener?.onPeerAiUpdated()
            }
            "reject" -> {
                if (o.optString("reason") == "version") {
                    rejectByVersion(peerInfoOf(o), sendReject = false)
                }
            }
            "start" -> {
                updatePeerAi(o)
                val cfg = OnlineRoomConfig(
                    gameId = o.optString("game", OnlineGame.XIANGQI.id),
                    rule = o.optInt("rule", 0),
                    size = o.optInt("size", 0),
                    hintDepth = o.optInt("hint", EngineLevel.ADVANCED.depth)
                )
                roomConfig = cfg
                val hostFirst = o.optBoolean("hostFirst", true)
                val myFirst = if (isHost) hostFirst else !hostFirst
                listener?.onStart(cfg, myFirst)
            }
            "state" -> listener?.onState(o.optInt("idx", 0), o.optString("s", ""))
            "go" -> listener?.onGoAction(
                o.optString("a", ""), o.optInt("r", 0), o.optInt("c", 0),
                o.optBoolean("f", true), o.optInt("n", 0)
            )
            "undo_req" -> listener?.onUndoRequest(o.optInt("id", 0))
            "undo_ans" -> listener?.onUndoAnswer(o.optInt("id", 0), o.optBoolean("ok", false))
            "hint_req" -> listener?.onHintRequest(o.optInt("id", 0), o.optString("label", ""))
            "hint_ans" -> listener?.onHintAnswer(o.optInt("id", 0), o.optBoolean("ok", false))
            "ai_hint_req" -> {
                updatePeerAi(o)
                listener?.onPeerAiHintRequest(
                    o.optInt("id", 0),
                    o.optString("game", ""),
                    o.optInt("depth", EngineLevel.ADVANCED.depth)
                )
            }
            "ai_hint_ans" -> listener?.onPeerAiHintAnswer(
                o.optInt("id", 0),
                o.optBoolean("ok", false),
                o.optString("move", "")
            )
            "new_req" -> listener?.onNewGameRequest(o.optInt("id", 0), o.optInt("depth", EngineLevel.ADVANCED.depth), o.optString("label", ""))
            "new_ans" -> listener?.onNewGameAnswer(o.optInt("id", 0), o.optBoolean("ok", false))
            "new_start" -> listener?.onNewGameStart(o.optInt("depth", EngineLevel.ADVANCED.depth), o.optBoolean("requesterFirst", true))
            "chat" -> {
                val text = o.optString("text", "").trim()
                if (text.isNotEmpty()) {
                    chatLog.add(ChatLine(false, text, nowTime()))
                    listener?.onChat(text)
                }
            }
            "resign" -> listener?.onResign(false)
        }
    }

    private fun post(block: () -> Unit) {
        main.post { block() }
    }

    // ---------------- 工具 ----------------

    fun localLanIps(): List<String> {
        val out = ArrayList<String>()
        try {
            val ifs = NetworkInterface.getNetworkInterfaces()
            while (ifs != null && ifs.hasMoreElements()) {
                val ni = ifs.nextElement()
                if (!ni.isUp || ni.isLoopback) continue
                val addrs = ni.inetAddresses
                while (addrs.hasMoreElements()) {
                    val a = addrs.nextElement()
                    if (a is Inet4Address && !a.isLoopbackAddress && a.isSiteLocalAddress) {
                        a.hostAddress?.let { out.add(it) }
                    }
                }
            }
        } catch (_: Exception) {}
        return out.distinct()
    }

    fun isOnlineIntent(intent: Intent?): Boolean = intent?.getBooleanExtra(EXTRA_ONLINE, false) == true

    /** 按房间配置打开对应棋种界面（自动携带联机参数）。 */
    fun launchGame(context: Context, config: OnlineRoomConfig, myFirst: Boolean) {
        val g = config.game
        val intent: Intent = when (g) {
            OnlineGame.XIANGQI -> Intent(context, MainActivity::class.java)
            OnlineGame.CHESS -> Intent(context, ChessActivity::class.java)
            OnlineGame.SHOGI -> Intent(context, ShogiActivity::class.java)
            OnlineGame.GO -> Intent(context, GoActivity::class.java)
            OnlineGame.GOMOKU_FREE, OnlineGame.GOMOKU_STANDARD, OnlineGame.GOMOKU_RENJU ->
                Intent(context, GomokuActivity::class.java).putExtra(EXTRA_RULE, config.rule)
        }
        intent.putExtra(EXTRA_ONLINE, true)
        intent.putExtra(EXTRA_GAME, g.id)
        intent.putExtra(EXTRA_RULE, config.rule)
        intent.putExtra(EXTRA_SIZE, config.size)
        intent.putExtra(EXTRA_HINT_DEPTH, config.hintDepth)
        intent.putExtra(EXTRA_MY_FIRST, myFirst)
        context.startActivity(intent)
    }
}