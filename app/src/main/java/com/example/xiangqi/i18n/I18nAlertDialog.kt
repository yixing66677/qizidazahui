package com.example.xiangqi.i18n

import android.content.Context
import android.content.DialogInterface
import android.view.View
import androidx.appcompat.app.AlertDialog as AppCompatAlertDialog

/**
 * AlertDialog 兼容包装：与 androidx.appcompat.app.AlertDialog 同名，通过 import 别名替换。
 * 创建/显示后自动给弹窗窗口挂上英文运行时翻译监听。
 */
class I18nAlertDialog private constructor() {
    companion object {
        const val BUTTON_POSITIVE = DialogInterface.BUTTON_POSITIVE
        const val BUTTON_NEGATIVE = DialogInterface.BUTTON_NEGATIVE
        const val BUTTON_NEUTRAL = DialogInterface.BUTTON_NEUTRAL
    }

    class Builder(private val context: Context) {
        private val real = AppCompatAlertDialog.Builder(context)

        private fun t(text: CharSequence?): CharSequence? {
            if (text == null) return null
            return I18n.tr(context, text)
        }

        private fun tRes(resId: Int): CharSequence = I18n.tr(context, context.getString(resId))

        fun setTitle(title: CharSequence?): Builder {
            real.setTitle(t(title)); return this
        }

        fun setTitle(resId: Int): Builder {
            real.setTitle(tRes(resId)); return this
        }

        fun setMessage(message: CharSequence?): Builder {
            real.setMessage(t(message)); return this
        }

        fun setMessage(resId: Int): Builder {
            real.setMessage(tRes(resId)); return this
        }

        fun setPositiveButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): Builder {
            real.setPositiveButton(t(text), listener); return this
        }

        fun setPositiveButton(resId: Int, listener: DialogInterface.OnClickListener?): Builder {
            real.setPositiveButton(tRes(resId), listener); return this
        }

        fun setNegativeButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): Builder {
            real.setNegativeButton(t(text), listener); return this
        }

        fun setNegativeButton(resId: Int, listener: DialogInterface.OnClickListener?): Builder {
            real.setNegativeButton(tRes(resId), listener); return this
        }

        fun setNeutralButton(text: CharSequence?, listener: DialogInterface.OnClickListener?): Builder {
            real.setNeutralButton(t(text), listener); return this
        }

        fun setNeutralButton(resId: Int, listener: DialogInterface.OnClickListener?): Builder {
            real.setNeutralButton(tRes(resId), listener); return this
        }

        fun setItems(items: Array<out CharSequence>, listener: DialogInterface.OnClickListener?): Builder {
            real.setItems(Array(items.size) { i -> t(items[i]) }, listener); return this
        }

        fun setItems(items: List<CharSequence>, listener: DialogInterface.OnClickListener?): Builder {
            real.setItems(Array(items.size) { i -> t(items[i]) }, listener); return this
        }

        fun setSingleChoiceItems(items: Array<out CharSequence>, checkedItem: Int, listener: DialogInterface.OnClickListener?): Builder {
            real.setSingleChoiceItems(Array(items.size) { i -> t(items[i]) }, checkedItem, listener); return this
        }

        fun setMultiChoiceItems(items: Array<out CharSequence>, checkedItems: BooleanArray?, listener: DialogInterface.OnMultiChoiceClickListener?): Builder {
            real.setMultiChoiceItems(Array(items.size) { i -> t(items[i]) }, checkedItems, listener); return this
        }

        fun setView(view: View): Builder {
            real.setView(view); return this
        }

        fun setView(layoutResId: Int): Builder {
            real.setView(layoutResId); return this
        }

        fun setCancelable(cancelable: Boolean): Builder {
            real.setCancelable(cancelable); return this
        }

        fun setOnCancelListener(listener: DialogInterface.OnCancelListener?): Builder {
            real.setOnCancelListener(listener); return this
        }

        fun setOnDismissListener(listener: DialogInterface.OnDismissListener?): Builder {
            real.setOnDismissListener(listener); return this
        }

        fun create(): AppCompatAlertDialog {
            val d = real.create()
            d.setOnShowListener { I18n.attachDialog(d) }
            return d
        }

        fun show(): AppCompatAlertDialog {
            val d = real.show()
            I18n.attachDialog(d)
            return d
        }
    }
}