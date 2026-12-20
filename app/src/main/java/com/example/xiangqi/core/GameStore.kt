package com.example.xiangqi.core

import android.content.Context

/**
 * 通用对局存档（按棋种 key 存一个状态字符串到 SharedPreferences）。
 * 各棋种 GameManager 提供 saveState()/loadState()，Activity 负责调用存取。
 */
object GameStore {
    private const val FILE = "board_states"

    fun get(ctx: Context, key: String): String? =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(key, null)

    fun put(ctx: Context, key: String, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(key, value).apply()
    }

    fun clear(ctx: Context, key: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().remove(key).apply()
    }
}
