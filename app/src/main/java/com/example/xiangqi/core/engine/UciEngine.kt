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
import java.io.InputStreamReader
import java.io.OutputStreamWriter

/**
 * 通用 UCI/USI 引擎实现（Stockfish / YaneuraOu 等遵循 UCI 或 USI 的引擎均可用）。
 *
 * @param process   通用进程/文件管理
 * @param variant   UCI 变体名（如 "shogi"）；null 表示标准国际象棋
 * @param evalFile  工作目录下的评估权重文件名（需 setoption EvalFile）；null 表示引擎内置无需指定
 * @param usi       true 表示将棋 USI 协议：握手发 "usi" 等 "usiok"，且不发 UCI_Variant
 * @param evalDir   YaneuraOu USI 的评估目录（需 setoption EvalDir 传绝对路径，如 "eval"）；Fairy 将棋传 null
 */
class UciEngine(
    private val context: Context,
    private val process: EngineProcess,
    private val variant: String? = null,
    private val evalFile: String? = null,
    private val positionCmd: String = "fen",
    private val logTag: String = "UciEngine",
    private val usi: Boolean = false,
    private val evalDir: String? = null,
    /** true 时 think 的 position 参数解释为 startpos 后的着法序列（空格分隔）。 */
    private val moveHistoryMode: Boolean = false,
    /** 后端推理引擎名（stockfish / yaneuraou / fairy）；为 null 时不支持后端。 */
    private val remoteEngine: String? = null
) : GameEngine {

    private fun remoteOn(): Boolean = remoteEngine != null && RemoteEngineClient.isEnabled(context)

    private var proc: Process? = null
    private var toEngine: BufferedWriter? = null
    private var readerJob: Job? = null
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writeLock = Any()
    private val lifecycleLock = Mutex()
    /** 串行化 think，避免并发请求把走法/回调搞混。 */
    private val thinkLock = Mutex()

    @Volatile private var running = false
    @Volatile private var nameStr = "UCI"
    @Volatile private var threadsOverride: Int? = null

    @Volatile private var bestmoveDeferred: CompletableDeferred<String>? = null
    private val pvLock = Any()
    private var pvMap: MutableMap<Int, String>? = null
    private val whitespaceRegex = Regex("\\s+")
    private val multiPvRegex = Regex("\\bmultipv\\s+(\\d+)")
    @Volatile private var uciokDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var readyokDeferred: CompletableDeferred<Unit>? = null
    @Volatile private var fenDeferred: CompletableDeferred<String>? = null
    @Volatile private var checkersDeferred: CompletableDeferred<String>? = null
    @Volatile private var scoreDeferred: CompletableDeferred<String>? = null
    @Volatile private var perftDeferred: CompletableDeferred<List<String>>? = null
    private val perftBuf = ArrayList<String>()

    data class TerminalProbe(val score: String?, val checkers: String?)

    override fun isRunning() = running || remoteOn()
    fun isUsingRemote() = remoteOn()
    override fun engineName() = nameStr

    override fun setThreads(n: Int) {
        threadsOverride = n.coerceIn(1, Runtime.getRuntime().availableProcessors())
    }

    fun currentThreads(): Int =
        threadsOverride ?: (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 8)

    override suspend fun start() = lifecycleLock.withLock {
        if (remoteOn()) {
            running = true
            nameStr = "后端 · $remoteEngine"
            Log.i(logTag, "检测到全局后端地址，跳过本地引擎，改走后端推理 engine=$remoteEngine")
            return@withLock
        }
        withContext(Dispatchers.IO) {
            if (running) return@withContext
            val p = try {
                process.prepare(context)
                process.startProcess()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                running = false
                proc = null
                toEngine = null
                Log.e(logTag, "引擎进程启动失败", e)
                return@withContext
            }
            proc = p
            toEngine = BufferedWriter(OutputStreamWriter(p.outputStream))
            running = true
            readerJob = scope.launch { readLoop(p) }

            uciokDeferred = CompletableDeferred()
            send(if (usi) "usi" else "uci")
            withTimeoutOrNull(15_000) { uciokDeferred?.await() }

            if (usi) {
                // YaneuraOu(USI)：评估目录/EvalDir 必须传绝对路径；
                // Fairy 将棋(USI)：握手自动选 shogi，改用 EvalFile 指向将棋权重，不发 YaneuraOu 专属选项。
                val evalDirAbs = evalDir?.let { process.fileInWork(it).absolutePath }
                val evalFileAbs = evalFile?.let { process.fileInWork(it).absolutePath }
                for (cmd in EngineRuntime.usiStartupOptions(evalDirAbs, evalFileAbs)) send(cmd)
            } else {
                if (variant != null) send("setoption name UCI_Variant value $variant")
                if (evalFile != null) send("setoption name EvalFile value ${process.fileInWork(evalFile).absolutePath}")
            }
            send("setoption name Threads value ${currentThreads()}")

            readyokDeferred = CompletableDeferred()
            send("isready")
            withTimeoutOrNull(30_000) { readyokDeferred?.await() }
            Log.i(logTag, "握手完成 name=$nameStr variant=$variant threads=${currentThreads()}")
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
            line.startsWith("bestmove") ->
                bestmoveDeferred?.complete(line.split(whitespaceRegex).getOrNull(1) ?: "(none)")
            line.startsWith("id name") -> nameStr = line.removePrefix("id name").trim()
            line == "uciok" || line == "usiok" -> uciokDeferred?.complete(Unit)
            line == "readyok" -> readyokDeferred?.complete(Unit)
            line.startsWith("Fen: ") -> fenDeferred?.complete(line.removePrefix("Fen: ").trim())
            line.startsWith("Checkers: ") -> checkersDeferred?.complete(line.removePrefix("Checkers: ").trim())
            line.startsWith("info ") -> {
                if (line.contains(" score ")) {
                    scoreDeferred?.complete(line.substringAfter(" score ").trim())
                }
                val pvAt = line.indexOf(" pv ")
                if (pvAt >= 0) {
                    val pvText = line.substring(pvAt + 4).trim()
                    val first = pvText.substringBefore(' ', "")
                    if (first.isNotBlank()) {
                        val idx = multiPvRegex.find(line)
                            ?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1
                        synchronized(pvLock) { pvMap?.set(idx, first.lowercase()) }
                    }
                }
            }
            else -> {
                val pd = perftDeferred ?: return
                if (line.startsWith("Nodes searched")) {
                    perftDeferred = null
                    pd.complete(perftBuf.toList())
                    perftBuf.clear()
                } else {
                    val idx = line.indexOf(':')
                    if (idx > 0) {
                        val left = line.substring(0, idx).trim()
                        val right = line.substring(idx + 1).trim()
                        if (right.toLongOrNull() != null && left.matches(Regex("[A-Za-z0-9+@,-]+"))) {
                            perftBuf.add(left)
                        }
                    }
                }
            }
        }
    }

    /** 通用变体辅助：读取当前历史走法对应局面的 FEN。 */
    suspend fun getFen(moves: List<String>): String? = thinkLock.withLock {
        if (remoteOn()) {
            if (remoteEngine != "fairy") return@withLock null
            return@withLock RemoteEngineClient.fairyState(context, variant ?: "chess", moves)?.fen
        }
        if (!running) return@withLock null
        val d = CompletableDeferred<String>()
        fenDeferred = d
        send(if (moves.isEmpty()) "position startpos" else "position startpos moves ${moves.joinToString(" ")}")
        send("d")
        withTimeoutOrNull(4000) { d.await() }
    }

    /** 通用变体辅助：通过 go perft 1 列出当前局面的全部合法着法（UCI 坐标）。 */
    suspend fun legalMoves(moves: List<String>): List<String>? = thinkLock.withLock {
        if (remoteOn()) {
            if (remoteEngine != "fairy") return@withLock null
            return@withLock RemoteEngineClient.fairyState(context, variant ?: "chess", moves)?.legal
        }
        if (!running) return@withLock null
        perftBuf.clear()
        val d = CompletableDeferred<List<String>>()
        perftDeferred = d
        send(if (moves.isEmpty()) "position startpos" else "position startpos moves ${moves.joinToString(" ")}")
        send("go perft 1")
        val res = withTimeoutOrNull(6000) { d.await() }
        perftDeferred = null
        res
    }

    /**
     * 终局探测：当前局面无合法着法时，读取引擎分值（cp 0 / mate）与将军来源（Checkers）。
     * 用于区分 Shatar 的普通将死、Niol 与困毙；本地引擎和远程后端走同一接口。
     */
    suspend fun terminalInfo(moves: List<String>): TerminalProbe? = thinkLock.withLock {
        if (remoteOn()) {
            if (remoteEngine != "fairy") return@withLock null
            val st = RemoteEngineClient.fairyState(context, variant ?: "chess", moves) ?: return@withLock null
            return@withLock TerminalProbe(st.outcome, st.checkers)
        }
        if (!running) return@withLock null
        val scoreD = CompletableDeferred<String>()
        val checkersD = CompletableDeferred<String>()
        val bestD = CompletableDeferred<String>()
        scoreDeferred = scoreD
        checkersDeferred = checkersD
        bestmoveDeferred = bestD
        send(if (moves.isEmpty()) "position startpos" else "position startpos moves ${moves.joinToString(" ")}")
        send("d")
        send("go depth 1")
        val score = withTimeoutOrNull(2500) { scoreD.await() }
        val checkers = withTimeoutOrNull(500) { checkersD.await() }
        val finished = withTimeoutOrNull(1800) { bestD.await() } != null
        if (!finished) send("stop")
        scoreDeferred = null
        checkersDeferred = null
        if (bestmoveDeferred === bestD) bestmoveDeferred = null
        if (score == null && checkers == null) null else TerminalProbe(score, checkers)
    }

    private fun send(cmd: String) {
        synchronized(writeLock) {
            try { toEngine?.apply { write(cmd); newLine(); flush() } } catch (_: Exception) {}
        }
    }

    override suspend fun think(position: String, level: PlayLevel): String? = thinkLock.withLock {
        if (remoteOn()) {
            val engine = remoteEngine ?: return@withLock null
            return@withLock RemoteEngineClient.uciMove(
                context, engine, position, level, if (engine == "fairy") variant else null
            )
        }
        if (!running) return@withLock null
        val deferred = CompletableDeferred<String>()
        bestmoveDeferred = deferred
        if (moveHistoryMode) {
            val mv = position.trim()
            send(if (mv.isEmpty()) "position startpos" else "position startpos moves $mv")
        } else {
            send("position $positionCmd $position")
        }
        when (level) {
            is PlayLevel.Depth -> send("go depth ${level.depth}")
            is PlayLevel.MoveTime -> send("go movetime ${level.millis}")
        }
        val timeout = when (level) {
            is PlayLevel.Depth -> 5_000L + level.depth * 8_000L
            is PlayLevel.MoveTime -> level.millis + 15_000L
        }
        var result = withTimeoutOrNull(timeout) { deferred.await() }
        if (result == null) {
            send("stop")
            result = withTimeoutOrNull(8_000) { deferred.await() }
        }
        result
    }

    /**
     * 和 [think] 相同，但向引擎请求 MultiPV，返回按 MultiPV 排名排列的候选着法（第一手为引擎最佳着法）。
     * 主要给 Bughouse 应用层做团队重排；远程后端暂未提供多候选接口时退化为单个最佳着法。
     */
    suspend fun thinkCandidates(position: String, level: PlayLevel, limit: Int = 3): List<String> = thinkLock.withLock {
        val n = limit.coerceIn(1, 5)
        if (remoteOn()) {
            val engine = remoteEngine ?: return@withLock emptyList()
            val mv = RemoteEngineClient.uciMove(
                context, engine, position, level, if (engine == "fairy") variant else null
            )
            return@withLock if (mv.isNullOrBlank() || mv == "(none)") emptyList() else listOf(mv)
        }
        if (!running) return@withLock emptyList()
        val deferred = CompletableDeferred<String>()
        bestmoveDeferred = deferred
        val map = LinkedHashMap<Int, String>()
        synchronized(pvLock) { pvMap = map }
        var result: String? = null
        try {
            send("setoption name MultiPV value $n")
            if (moveHistoryMode) {
                val mv = position.trim()
                send(if (mv.isEmpty()) "position startpos" else "position startpos moves $mv")
            } else {
                send("position $positionCmd $position")
            }
            when (level) {
                is PlayLevel.Depth -> send("go depth ${level.depth}")
                is PlayLevel.MoveTime -> send("go movetime ${level.millis}")
            }
            val timeout = when (level) {
                is PlayLevel.Depth -> 5_000L + level.depth * 8_000L
                is PlayLevel.MoveTime -> level.millis + 15_000L
            }
            result = withTimeoutOrNull(timeout) { deferred.await() }
            if (result == null) {
                send("stop")
                result = withTimeoutOrNull(8_000) { deferred.await() }
            }
        } finally {
            synchronized(pvLock) { pvMap = null }
            if (running) send("setoption name MultiPV value 1")
        }
        val pvs = synchronized(pvLock) {
            map.entries.sortedBy { it.key }.map { it.value }
        }
        val out = ArrayList<String>()
        if (!result.isNullOrBlank() && result != "(none)") out.add(result)
        for (m in pvs) {
            if (m != "(none)" && m !in out) out.add(m)
        }
        out
    }

    override fun cancelThink() {
        if (remoteOn()) return
        send("stop")
    }

    override suspend fun quit() = lifecycleLock.withLock {
        withContext(Dispatchers.IO) {
            if (remoteOn() && proc == null) {
                running = false
                return@withContext
            }
            if (proc == null && !running) return@withContext
            try { send("quit") } catch (_: Exception) {}
            bestmoveDeferred?.complete("(none)")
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
            bestmoveDeferred?.complete("(none)")
            running = false
            return
        }
        try { send("quit") } catch (_: Exception) {}
        bestmoveDeferred?.complete("(none)")
        readerJob?.cancel()
        process.destroyProcess(proc)
        running = false
        proc = null
        toEngine = null
    }

    /** 释放内部协程作用域。 */
    fun destroyScope() {
        scope.cancel()
    }
}
