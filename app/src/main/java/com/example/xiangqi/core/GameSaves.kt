package com.example.xiangqi.core

import android.content.Context
import android.text.format.DateFormat
import org.json.JSONArray
import org.json.JSONObject
import java.util.Date

/**
 * 各棋种“保存/载入棋局”存档管理（按棋种隔离，存于 SharedPreferences）。
 * 每条存档 = id + 名称 + 该棋种 GameManager.saveState() 生成的状态串。
 */
object GameSaves {

    private const val FILE = "game_saves"

    /** 保存一条棋局快照，返回生成的名称。 */
    fun save(context: Context, gameKey: String, state: String): String {
        val prefs = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val arr = JSONArray(prefs.getString(gameKey, "[]"))
        val name = "棋局 " + DateFormat.format("yyyy-MM-dd HH:mm:ss", Date()).toString()
        val obj = JSONObject()
        obj.put("id", System.currentTimeMillis().toString())
        obj.put("name", name)
        obj.put("state", state)
        arr.put(obj)
        prefs.edit().putString(gameKey, arr.toString()).apply()
        return name
    }

    /** 返回 (id, 显示名) 列表，最新保存的在前。 */
    fun list(context: Context, gameKey: String): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        try {
            val arr = JSONArray(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(gameKey, "[]"))
            for (i in arr.length() - 1 downTo 0) {
                val o = arr.getJSONObject(i)
                out.add(o.getString("id") to o.getString("name"))
            }
        } catch (_: Exception) {
        }
        return out
    }

    /** 按 id 读取存档状态串；不存在返回 null。 */
    fun load(context: Context, gameKey: String, id: String): String? {
        try {
            val arr = JSONArray(context.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(gameKey, "[]"))
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                if (o.getString("id") == id) return o.getString("state")
            }
        } catch (_: Exception) {
        }
        return null
    }
}