package com.example.xiangqi.core.engine

import android.content.Context
import android.util.Log
import com.example.xiangqi.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * 全局后端推理客户端。
 *
 * 只要用户在 App 里配置了后端地址（http/https），所有原生引擎棋种都不再启动
 * 手机本地引擎，而是通过本类把局面发给电脑后端算棋。
 */
object RemoteEngineClient {

    private const val TAG = "RemoteEngine"
    const val DEFAULT_BACKEND_PORT = 8765

    data class FairyState(
        val fen: String,
        val legal: List<String>,
        val outcome: String? = null,
        val checkers: String? = null
    )

    private var stateKey: String? = null
    private var cachedState: FairyState? = null

    /** 规范化：去空白、去末尾斜杠。 */
    fun normalize(url: String): String = url.trim().trimEnd('/')

    /** 地址是否合法（只能是 http:// 或 https:// 开头）。 */
    fun isValidUrl(url: String): Boolean {
        val u = normalize(url)
        return u.startsWith("http://") || u.startsWith("https://")
    }

    fun backendUrl(context: Context): String = normalize(Prefs.loadBackendUrl(context))

    /** 是否配置了后端；只有合法 http/https 地址才算启用。 */
    fun isEnabled(context: Context): Boolean = isValidUrl(backendUrl(context))

    private fun levelJson(level: PlayLevel): JSONObject = when (level) {
        is PlayLevel.Depth -> JSONObject().put("type", "depth").put("value", level.depth)
        is PlayLevel.MoveTime -> JSONObject().put("type", "movetime").put("value", level.millis)
    }

    private fun request(
        base: String,
        path: String,
        body: JSONObject?,
        timeoutMs: Int = 60_000
    ): JSONObject {
        val root = normalize(base)
        val url = URL(root + path)
        val conn = (url.openConnection() as HttpURLConnection).apply {
            connectTimeout = 5_000
            readTimeout = timeoutMs
            requestMethod = if (body == null) "GET" else "POST"
            useCaches = false
            if (body != null) {
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=utf-8")
            }
            setRequestProperty("Accept", "application/json")
        }
        try {
            if (body != null) {
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
            val json = try {
                JSONObject(text)
            } catch (e: Exception) {
                throw IOException("后端返回格式错误（HTTP $code）")
            }
            if (code !in 200..299 || !json.optBoolean("ok", true)) {
                throw IOException(json.optString("error", "HTTP $code"))
            }
            return json
        } finally {
            conn.disconnect()
        }
    }

    /** 点击“测试连接”时调用：返回成功摘要，失败抛出异常。 */
    fun testConnection(base: String): String {
        val root = normalize(base)
        if (!isValidUrl(root)) throw IOException("地址必须以 http:// 或 https:// 开头")
        val json = request(root, "/api/health", null, timeoutMs = 8_000)
        val engines = json.optJSONObject("engines")
        if (engines != null) {
            val names = engines.keys()
            var ok = 0
            var total = 0
            val missing = ArrayList<String>()
            while (names.hasNext()) {
                val k = names.next()
                total++
                if (engines.optBoolean(k, false)) ok++ else missing.add(k)
            }
            return if (ok == total) "连接成功：$ok/$total 个引擎就绪"
            else "连接成功：$ok/$total 个引擎就绪，缺少：${missing.joinToString(",")}"
        }
        return "连接成功"
    }

    private fun moveJson(context: Context, engine: String, body: JSONObject, timeoutMs: Int = 120_000): JSONObject? {
        if (!isEnabled(context)) return null
        return try {
            request(backendUrl(context), "/api/move", body.put("engine", engine), timeoutMs)
        } catch (e: Exception) {
            Log.w(TAG, "后端推理失败 engine=$engine: ${e.message}")
            null
        }
    }

    suspend fun pikafish(
        context: Context,
        fen: String,
        moves: List<String>,
        depth: Int,
        multipv: Int,
        threads: Int
    ): List<String>? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
            .put("fen", fen)
            .put("moves", JSONArray(moves))
            .put("depth", depth)
            .put("multipv", multipv.coerceIn(1, 5))
            .put("threads", threads.coerceIn(1, 16))
        val timeout = (60_000 + depth * 6000).coerceIn(60_000, 240_000)
        val json = moveJson(context, "pikafish", body, timeoutMs = timeout) ?: return@withContext null
        val arr = json.optJSONArray("moves")
        val out = ArrayList<String>()
        if (arr != null) for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotBlank() && s != "(none)" && s !in out) out.add(s)
        }
        val mv = json.optString("move", "")
        if (out.isEmpty() && mv.isNotBlank() && mv != "(none)") out.add(mv)
        out
    }

    /** Stockfish（国际象棋）/ YaneuraOu（将棋）/ Fairy-Stockfish（变体）通用走法请求。 */
    suspend fun uciMove(
        context: Context,
        engine: String,
        position: String,
        level: PlayLevel,
        variant: String? = null
    ): String? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
        when (engine) {
            "fairy" -> {
                body.put("variant", variant ?: "chess")
                body.put("position", position.trim())
            }
            "stockfish", "yaneuraou" -> body.put("position", position.trim())
            else -> body.put("position", position.trim())
        }
        body.put("level", levelJson(level))
        val timeout = when (level) {
            is PlayLevel.Depth -> 30_000 + level.depth * 8_000
            is PlayLevel.MoveTime -> 30_000 + level.millis.toInt()
        }
        val json = moveJson(context, engine, body, timeoutMs = timeout.coerceIn(30_000, 180_000)) ?: return@withContext null
        val mv = json.optString("move", "").trim()
        if (mv.isBlank() || mv == "(none)") null else mv
    }

    suspend fun fairyState(context: Context, variant: String, moves: List<String>): FairyState? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val key = variant + "\u0001" + moves.joinToString(" ")
        synchronized(this@RemoteEngineClient) {
            if (key == stateKey && cachedState != null) return@withContext cachedState
        }
        val body = JSONObject()
            .put("engine", "fairy")
            .put("variant", variant)
            .put("moves", JSONArray(moves))
        val json = try {
            request(backendUrl(context), "/api/state", body, timeoutMs = 20_000)
        } catch (e: Exception) {
            Log.w(TAG, "Fairy 局面解析失败: ${e.message}")
            return@withContext null
        }
        val fen = json.optString("fen", "")
        if (fen.isBlank()) return@withContext null
        val arr = json.optJSONArray("legal")
        val legal = ArrayList<String>()
        if (arr != null) for (i in 0 until arr.length()) {
            val s = arr.optString(i, "")
            if (s.isNotBlank()) legal.add(s)
        }
        val outcome = json.optString("outcome", "").trim().takeIf { it.isNotEmpty() }
        val checkers = json.optString("checkers", "").trim().takeIf { it.isNotEmpty() }
        val st = FairyState(fen, legal, outcome, checkers)
        synchronized(this@RemoteEngineClient) {
            stateKey = key
            cachedState = st
        }
        st
    }

    suspend fun rapfi(context: Context, position: String, rule: Int, level: PlayLevel): String? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
            .put("position", position)
            .put("rule", rule)
            .put("level", levelJson(level))
            .put("threads", 2)
        val timeout = when (level) {
            is PlayLevel.MoveTime -> level.millis + 25_000L
            is PlayLevel.Depth -> 30_000L
        }
        val json = moveJson(context, "rapfi", body, timeoutMs = timeout.toInt().coerceIn(20_000, 120_000)) ?: return@withContext null
        json.optString("move", "").trim().takeIf { it.isNotBlank() }
    }

    suspend fun edax(context: Context, position: String, level: PlayLevel): String? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
            .put("position", position)
            .put("level", levelJson(level))
        val json = moveJson(context, "edax", body, timeoutMs = 75_000) ?: return@withContext null
        json.optString("move", "").trim().takeIf { it.isNotBlank() }
    }

    suspend fun katago(context: Context, position: String, level: PlayLevel): String? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
            .put("position", position)
            .put("level", levelJson(level))
        // 首次加载模型 + CPU 推演，给足超时
        val json = moveJson(context, "katago", body, timeoutMs = 180_000) ?: return@withContext null
        json.optString("move", "").trim().takeIf { it.isNotBlank() }
    }

    suspend fun scan(context: Context, variant: String, posString: String, moveSeconds: Double): String? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val body = JSONObject()
            .put("variant", variant)
            .put("position", posString)
            .put("level", JSONObject().put("type", "movetime").put("value", (moveSeconds * 1000).toLong()))
        val json = moveJson(context, "scan", body, timeoutMs = 45_000) ?: return@withContext null
        json.optString("move", "").trim().takeIf { it.isNotBlank() }
    }

    suspend fun connect4(context: Context, history: List<Int>): Int? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        val arr = JSONArray()
        history.forEach { arr.put(it) }
        val body = JSONObject().put("history", arr)
        val json = moveJson(context, "connect4", body, timeoutMs = 25_000) ?: return@withContext null
        if (json.has("column")) json.optInt("column", -1).takeIf { it in 0..6 } else null
    }

    suspend fun connect6(
        context: Context,
        aiIsBlack: Boolean,
        blacks: List<Pair<Int, Int>>,
        whites: List<Pair<Int, Int>>
    ): List<Pair<Int, Int>>? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        fun arr(list: List<Pair<Int, Int>>) = JSONArray().also { a ->
            list.forEach { (r, c) -> a.put(JSONArray().put(r).put(c)) }
        }
        val body = JSONObject()
            .put("aiIsBlack", aiIsBlack)
            .put("blackStones", arr(blacks))
            .put("whiteStones", arr(whites))
        val json = moveJson(context, "connect6", body, timeoutMs = 40_000) ?: return@withContext null
        val pos = json.optJSONArray("positions") ?: return@withContext null
        val out = ArrayList<Pair<Int, Int>>()
        for (i in 0 until pos.length()) {
            val p = pos.optJSONArray(i) ?: continue
            val r = p.optInt(0, -1)
            val c = p.optInt(1, -1)
            if (r in 0 until 19 && c in 0 until 19) out.add(r to c)
        }
        out.ifEmpty { null }
    }

    /** 日本立直麻将：后端 Mortal v3（ONNX）决策。 */
    suspend fun mahjongRiichi(context: Context, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        try {
            request(backendUrl(context), "/api/mahjong/riichi", body, timeoutMs = 20_000)
        } catch (e: Exception) {
            Log.w(TAG, "立直麻将后端推理失败: ${e.message}")
            null
        }
    }

    /** 国标麻将：后端 IJCAI-2026 冠军 kdens3 决策。 */
    suspend fun mahjongMcr(context: Context, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        try {
            request(backendUrl(context), "/api/mahjong/mcr", body, timeoutMs = 30_000)
        } catch (e: Exception) {
            Log.w(TAG, "国标麻将后端推理失败: ${e.message}")
            null
        }
    }

    /** 斗地主：后端 DouZero（ONNX）决策。 */
    suspend fun douDizhuAction(context: Context, body: JSONObject): JSONObject? = withContext(Dispatchers.IO) {
        if (!isEnabled(context)) return@withContext null
        try {
            request(backendUrl(context), "/api/ddz/action", body, timeoutMs = 20_000)
        } catch (e: Exception) {
            Log.w(TAG, "斗地主后端推理失败: ${e.message}")
            null
        }
    }

    private fun Long.clampToInt(): Int = coerceIn(0L, 100_000L).toInt()
}