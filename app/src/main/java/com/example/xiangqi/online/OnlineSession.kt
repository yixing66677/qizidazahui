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
        stopHostServers()
        listener?.onPeerLeft()
    }

    private fun sendRoom() {
        val cfg = pendingConfig ?: return
        sendRaw(JSONObject().put("t", "room").also {
            it.put("game", cfg.gameId)
            it.put("rule", cfg.rule)
            it.put("size", cfg.size)
            it.put("hint", cfg.hintDepth)
        }.toString())
    }

    /** 房主开始对局：发送配置 + 随机先后手结果（hostFirst）。 */
    fun sendStart(config: OnlineRoomConfig, hostFirst: Boolean) {
        roomConfig = config
        sendRaw(JSONObject()
            .put("t", "start")
            .put("game", config.gameId)
            .put("rule", config.rule)
            .put("size", config.size)
            .put("hint", config.hintDepth)
            .put("hostFirst", hostFirst)
            .toString())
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
                val cfg = OnlineRoomConfig(
                    gameId = o.optString("game", OnlineGame.XIANGQI.id),
                    rule = o.optInt("rule", 0),
                    size = o.optInt("size", 0),
                    hintDepth = o.optInt("hint", EngineLevel.ADVANCED.depth)
                )
                roomConfig = cfg
                peerJoined = true
                sendRaw(JSONObject().put("t", "joined").toString())
                listener?.onRoomInfo(cfg)
            }
            "joined" -> {
                peerJoined = true
                listener?.onPeerJoined()
            }
            "start" -> {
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