package com.example.xiangqi.games.draughts

import android.content.Context
import com.example.xiangqi.core.engine.EngineProcess
import com.example.xiangqi.core.engine.RemoteEngineClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Scan 3.1 跳棋引擎 HUB 协议封装。
 * 仅支持 10×10 的 normal / killer / frisian / losing 四套规则；
 * 8×8 的西洋/俄罗斯/巴西跳棋不在 Scan 支持范围内，继续使用内置 Alpha-Beta AI。
 */
class ScanEngine(context: Context) {

    private val engine = EngineProcess(
        "libscan.so",
        listOf("scan.ini", "data/eval", "data/eval_killer", "data/eval_frisian", "data/eval_losing"),
        "scan"
    )
    @Volatile private var prepared = false

    companion object {
        fun scanVariantOf(v: DraughtsVariant): String? = when (v) {
            DraughtsVariant.INTERNATIONAL -> "normal"
            DraughtsVariant.KILLER -> "killer"
            DraughtsVariant.FRISIAN -> "frisian"
            DraughtsVariant.LOSING -> "losing"
            else -> null
        }

        /** 标准 10×10 跳棋格号 1..50 -> 本工程棋盘 (r,c)（列方向做了镜像以匹配深色格奇偶）。 */
        fun stdToRC(std: Int): Pair<Int, Int> {
            val d = (std - 1).coerceIn(0, 49)
            val r = d / 5
            val k = d % 5
            val colScan = if (r % 2 == 0) 1 + 2 * k else 2 * k
            return r to (9 - colScan)
        }

        fun rcToStd(r: Int, c: Int): Int {
            val colScan = 9 - c
            val k = if (r % 2 == 0) (colScan - 1) / 2 else colScan / 2
            return r * 5 + k + 1
        }
    }

    suspend fun bestMove(variant: DraughtsVariant, rules: DraughtsRules, board: Array<IntArray>, side: Int, moveSeconds: Double = 1.0): DraughtsMove? =
        withContext(Dispatchers.IO) {
            val scanVar = scanVariantOf(variant) ?: return@withContext null
            val ctx = appContext ?: return@withContext null
            val posStr = buildPosString(board, side)
            if (RemoteEngineClient.isEnabled(ctx)) {
                val remote = RemoteEngineClient.scan(ctx, scanVar, posStr, moveSeconds)
                return@withContext remote?.let { parseMove(it, rules, board, side) }
            }
            var proc: Process? = null
            try {
                if (!prepared) {
                    engine.prepare(ctx)
                    prepared = true
                }
                val pb = ProcessBuilder(engine.binaryFile.absolutePath, "hub")
                pb.directory(engine.workDir)
                pb.redirectErrorStream(true)
                proc = pb.start()
                val input = proc.inputStream
                val out = proc.outputStream.bufferedWriter(Charsets.UTF_8)
                val buffer = StringBuilder()

                fun send(s: String) { out.write(s); out.newLine(); out.flush() }

                fun nextLine(deadline: Long): String? {
                    while (System.currentTimeMillis() < deadline) {
                        while (input.available() > 0) {
                            val b = input.read()
                            if (b < 0) return null
                            if (b == '\n'.code) {
                                val s = buffer.toString().trimEnd('\r')
                                buffer.setLength(0)
                                return s
                            }
                            buffer.append(b.toChar())
                        }
                        Thread.sleep(5)
                    }
                    return null
                }

                send("hub")
                // 等待初始握手结束（"wait"）
                var handshakeOk = false
                val hsDeadline = System.currentTimeMillis() + 8000
                while (System.currentTimeMillis() < hsDeadline) {
                    val line = nextLine(hsDeadline) ?: break
                    if (line.trim() == "wait") { handshakeOk = true; break }
                }
                if (!handshakeOk) return@withContext null

                send("set-param name=variant value=$scanVar")
                send("set-param name=book value=false")
                send("set-param name=threads value=1")
                send("init")
                var ready = false
                val initDeadline = System.currentTimeMillis() + 20000
                while (System.currentTimeMillis() < initDeadline) {
                    val line = nextLine(initDeadline) ?: break
                    if (line.trim() == "ready") { ready = true; break }
                }
                if (!ready) return@withContext null

                val pos = buildPosString(board, side)
                send("pos pos=$pos")
                send("level move-time=$moveSeconds")
                send("go think")

                var moveStr: String? = null
                val searchDeadline = System.currentTimeMillis() + (moveSeconds * 1000).toLong() + 15000
                while (System.currentTimeMillis() < searchDeadline) {
                    val line = nextLine(searchDeadline) ?: break
                    if (line.startsWith("done")) {
                        val m = Regex("move=(\\S+)").find(line)
                        moveStr = m?.groupValues?.get(1)
                        break
                    }
                }
                try { send("quit") } catch (_: Exception) {}
                try { proc.destroy() } catch (_: Exception) {}
                proc = null
                if (moveStr.isNullOrBlank() || moveStr == "none" || moveStr == "pass") return@withContext null
                parseMove(moveStr, rules, board, side)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            } finally {
                try { proc?.destroy() } catch (_: Exception) {}
            }
        }

    private var appContext: Context? = context.applicationContext

    private fun buildPosString(board: Array<IntArray>, side: Int): String {
        val sb = StringBuilder(51)
        sb.append(if (side == 0) 'W' else 'B')
        for (std in 1..50) {
            val (r, c) = stdToRC(std)
            val p = board[r][c]
            sb.append(when (p) {
                1 -> 'w'
                2 -> 'W'
                3 -> 'b'
                4 -> 'B'
                else -> 'e'
            })
        }
        return sb.toString()
    }

    private fun parseMove(s: String, rules: DraughtsRules, board: Array<IntArray>, side: Int): DraughtsMove? {
        val nums = Regex("\\d+").findAll(s).mapNotNull { it.value.toIntOrNull() }
            .filter { it in 1..50 }.toList()
        if (nums.size < 2) return null
        val seq = nums.map { stdToRC(it) }
        val start = seq.first()
        val legal = rules.legalMoves(board, side)

        // 格式 A：起点-终点，x 后数字是被吃格（若没有后续数字则只按起终点匹配）。
        val capA = seq.drop(2).toSet()
        legal.firstOrNull {
            it.fr == start.first && it.fc == start.second &&
                it.tr == seq[1].first && it.tc == seq[1].second &&
                (nums.size == 2 || it.captures.toSet() == capA)
        }?.let { return it }

        if (nums.size >= 3) {
            val end = seq.last()
            // 格式 B：起点 x 落点1 x 落点2 ...（标准跳棋记法，逐段经过的敌子即为被吃子）。
            val derived = ArrayList<Pair<Int, Int>>()
            var ok = true
            for (i in 0 until seq.size - 1) {
                val (ar, ac) = seq[i]
                val (br, bc) = seq[i + 1]
                val dr = (br - ar).coerceIn(-1, 1)
                val dc = (bc - ac).coerceIn(-1, 1)
                if (dr == 0 && dc == 0) { ok = false; break }
                var r = ar + dr
                var c = ac + dc
                var found: Pair<Int, Int>? = null
                while (r != br || c != bc) {
                    if (r !in board.indices || c !in board[0].indices) { ok = false; break }
                    val p = board[r][c]
                    if (p != 0 && rules.sideOf(p) != side) { found = r to c; break }
                    r += dr; c += dc
                }
                if (!ok || found == null) { ok = false; break }
                derived.add(found)
            }
            if (ok) {
                legal.firstOrNull {
                    it.fr == start.first && it.fc == start.second &&
                        it.tr == end.first && it.tc == end.second &&
                        it.captures.size == derived.size && it.captures.toSet() == derived.toSet()
                }?.let { return it }
                // 飞王等情况下中间被吃格难以仅由落点反推时，至少保证起终点一致且吃子数量一致。
                if (derived.size == nums.size - 1) {
                    legal.firstOrNull {
                        it.fr == start.first && it.fc == start.second &&
                            it.tr == end.first && it.tc == end.second &&
                            it.captures.size == nums.size - 1
                    }?.let { return it }
                }
            }
            // 格式 C：起点 x 被吃格... x 终点。
            val capC = seq.subList(1, seq.lastIndex).toSet()
            legal.firstOrNull {
                it.fr == start.first && it.fc == start.second &&
                    it.tr == end.first && it.tc == end.second &&
                    it.captures.toSet() == capC
            }?.let { return it }
        }
        return null
    }
}