package com.example.xiangqi.core.engine

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * KataGo 引擎，使用 GTP 协议。
 *
 * 启动：`katago gtp -model <权重.bin.gz> -config <workDir>/gtp.cfg`。config 由本类写入 workDir
 * （扁平 key，此 build 要求显式提供，见真机验证）。think 的 position 为 GTP 命令序列
 * （boardsize/clear_board/play.../genmove），引擎对 genmove 返回 `= <坐标>`。
 */
class GtpEngine(
    private val context: Context,
    private val process: EngineProcess,
    private val modelAsset: String,
    private val logTag: String = "GtpEngine"
) : GameEngine {

    private var proc: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val lifecycleLock = Mutex()
    private val thinkLock = Mutex()

    @Volatile private var running = false
    @Volatile private var startFailed = false
    @Volatile private var nameStr = "KataGo"
    @Volatile private var threadsOverride: Int? = null
    @Volatile private var moveDeferred: CompletableDeferred<String>? = null

    private fun threads(): Int = threadsOverride ?: 2
    fun currentThreads(): Int = threads()

    private fun remoteOn(): Boolean = RemoteEngineClient.isEnabled(context)

    override fun isRunning() = running || remoteOn()
    /** 本地引擎启动失败且没有配置后端：此时提示/电脑走棋应明确不可用，而不是反复等超时。 */
    fun isUnavailable(): Boolean = startFailed && !remoteOn()
    override fun engineName() = nameStr
    override fun setThreads(n: Int) { threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors()) }

    private val configText
        get() = buildString {
            appendLine("rules = chinese")
            appendLine("maxVisits = 100000")
            appendLine("numSearchThreads = ${threads()}")
            appendLine("ponderingEnabled = false")
            appendLine("logAllGTPCommunication = false")
            appendLine("logSearchInfo = false")
            appendLine("allowResignation = true")
            appendLine("resignThreshold = -0.90")
            // KataGo v1.19：缓存目录显式放到工作目录内，避免默认 ~/.katago 在 Android 上不可写
            appendLine("homeDataDir = ${File(process.workDir, "home").absolutePath}")
        }

    override suspend fun start() = lifecycleLock.withLock {
        if (remoteOn()) {
            running = true
            startFailed = false
            nameStr = "后端 · KataGo"
            Log.i(logTag, "检测到全局后端地址，跳过本地 KataGo，改走后端推理")
            return@withLock
        }
        withContext(Dispatchers.IO) {
            if (running) return@withContext
            startFailed = false
            val p = try {
                process.prepare(context)
                File(process.workDir, "gtp.cfg").writeText(configText)
                val model = process.fileInWork(modelAsset).absolutePath
                val cfg = File(process.workDir, "gtp.cfg").absolutePath
                val cmd = listOf(process.binaryFile.absolutePath, "gtp", "-model", model, "-config", cfg)
                ProcessBuilder(cmd).directory(process.workDir).redirectErrorStream(true).start()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                running = false
                startFailed = true
                proc = null
                toEngine = null
                Log.e(logTag, "KataGo 启动失败", e)
                return@withContext
            }
            proc = p
            toEngine = BufferedWriter(OutputStreamWriter(p.outputStream))
            running = true
            readerJob = scope.launch { readLoop(p) }
            Log.i(logTag, "KataGo 已启动 threads=${threads()}")
        }
    }

    private suspend fun readLoop(p: Process) {
        val reader = BufferedReader(InputStreamReader(p.inputStream))
        try {
            while (true) {
                val line = reader.readLine() ?: break
                handleLine(line)
            }
        } catch (_: Exception) {
        } finally {
            if (proc === p) running = false
        }
    }

    private fun handleLine(raw: String) {
        val line = raw.trim()
        when {
            line.startsWith("=") && !line.startsWith("==") -> {
                val value = line.substring(1).trim()
                Log.i(logTag, "engine< $line")
                if (value.isNotEmpty()) moveDeferred?.complete(value)   // genmove 返回坐标
            }
            line.startsWith("?") -> {
                Log.e(logTag, "engine error: $line")
            }
            else -> { /* 启动横幅/日志忽略 */ }
        }
    }

    private fun send(cmd: String) {
        synchronized(writeLock) {
            try { toEngine?.apply { write(cmd); newLine(); flush() } } catch (_: Exception) {}
        }
    }

    override suspend fun think(position: String, level: PlayLevel): String? = thinkLock.withLock {
        if (remoteOn()) {
            return@withLock RemoteEngineClient.katago(context, position, level)
        }
        if (!running) return@withLock null
        val deferred = CompletableDeferred<String>()
        moveDeferred = deferred
        // 按水平设置搜索 visits（CPU 下越大越慢）
        val sec = when (level) {
            is PlayLevel.Depth -> depthToSec(level.depth)
            is PlayLevel.MoveTime -> (level.millis / 1000L).coerceIn(1, 120).toInt()
        }
        // GTP 标准限时：每手 sec 秒（KataGo 支持，运行时生效，无需重启）
        send("time_settings 0 $sec 1")
        for (line in position.split("\n")) {
            if (line.isNotEmpty()) send(line)
        }
        val result = withTimeoutOrNull(sec * 1000L + 30_000L) { deferred.await() }
        if (result == null) Log.w(logTag, "think 未返回走法")
        result
    }

    /** 水平深度 → 每手思考秒数（简单快、超神强但慢）。 */
    private fun depthToSec(depth: Int): Int = when {
        depth <= 6 -> 1
        depth <= 10 -> 3
        depth <= 14 -> 6
        depth <= 18 -> 12
        depth <= 24 -> 25
        else -> 50
    }

    override suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn() && proc == null) {
                running = false
                return@withContext
            }
            if (proc == null && !running) return@withContext
            try { send("quit") } catch (_: Exception) {}
            moveDeferred?.complete("")
            val exited = withTimeoutOrNull(3_000) {
                while (proc?.isAlive == true) delay(50)
                true
            }
            if (exited == null) process.destroyProcess(proc)
            readerJob?.cancel()
            running = false
            proc = null
            toEngine = null
        }
    }

    override suspend fun restart() {
        quit()
        start()
    }

    override fun shutdownSync() {
        if (remoteOn() && proc == null) {
            moveDeferred?.complete("")
            running = false
            return
        }
        try { send("quit") } catch (_: Exception) {}
        moveDeferred?.complete("")
        readerJob?.cancel()
        process.destroyProcess(proc)
        running = false
        proc = null
        toEngine = null
    }

    fun destroyScope() {
        scope.cancel()
    }
}
