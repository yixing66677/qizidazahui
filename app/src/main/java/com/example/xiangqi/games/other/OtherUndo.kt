package com.example.xiangqi.games.other

import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.example.xiangqi.R
import com.example.xiangqi.i18n.Toast

/**
 * 「其他棋种 / 小众牌类」统一的撤回栈：
 * 每次玩家操作前保存一份与持久化格式一致的完整状态快照，撤回时恢复快照并取消正在进行的 AI 计算。
 * 仅保存在内存中，重开 App 后失效（与翻棋的撤回行为保持一致）。
 */
internal class SnapshotUndo(private val limit: Int = 80) {
    private val stack = ArrayDeque<String>()

    val canUndo: Boolean get() = stack.isNotEmpty()

    fun clear() {
        stack.clear()
    }

    fun record(snapshot: String) {
        if (snapshot.isBlank()) return
        if (stack.lastOrNull() == snapshot) return
        stack.addLast(snapshot)
        while (stack.size > limit) stack.removeFirst()
    }

    fun pop(): String? = stack.removeLastOrNull()
}

/** 绑定共用底部栏里的「撤回」按钮。 */
internal fun AppCompatActivity.bindUndoButton(onUndo: () -> Unit) {
    findViewById<TextView>(R.id.btnUndo).setOnClickListener { onUndo() }
}

internal fun AppCompatActivity.toastUndoEmpty() {
    Toast.makeText(this, "没有可撤回的步骤", Toast.LENGTH_SHORT).show()
}