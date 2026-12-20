package com.example.xiangqi.i18n

import android.content.Context
import android.widget.Toast as AndroidToast

/** 与 android.widget.Toast 同名同签名的本地化包装，英文模式下自动翻译提示文案。 */
object Toast {
    const val LENGTH_SHORT = AndroidToast.LENGTH_SHORT
    const val LENGTH_LONG = AndroidToast.LENGTH_LONG

    fun makeText(context: Context, text: CharSequence?, duration: Int): AndroidToast {
        return AndroidToast.makeText(context, I18n.tr(context, text) ?: text ?: "", duration)
    }

    fun makeText(context: Context, resId: Int, duration: Int): AndroidToast {
        val raw = try { context.getString(resId) } catch (_: Exception) { "" }
        return AndroidToast.makeText(context, I18n.tr(context, raw), duration)
    }
}