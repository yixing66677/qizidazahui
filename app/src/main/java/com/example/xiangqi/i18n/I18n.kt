package com.example.xiangqi.i18n

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.text.Spanned
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.EditText
import android.widget.TextView
import androidx.appcompat.app.AppCompatDelegate
import com.example.xiangqi.R
import org.json.JSONArray
import org.json.JSONObject

/**
 * 运行时中英文本地化层。
 *
 * 英文模式下把界面里硬编码的中文动态翻译为英文，无需逐一改写上百个 Activity。
 * 词条资源位于 assets/i18n_en.json：
 *  - exact：整句精确翻译
 *  - rules：带参数的模板规则（正则 + 英文模板）
 *  - phrases：短语兜底替换
 */
object I18n {

    private const val ASSET_NAME = "i18n_en.json"
    private val CJK = Regex("[\\u4e00-\\u9fff]")
    private val TOKEN = Regex("@@(\\d+)@@")

    private data class Rule(val regex: Regex, val template: String)

    @Volatile private var loaded = false
    private var exact: Map<String, String> = emptyMap()
    private var rules: List<Rule> = emptyList()
    private var phrases: List<Pair<String, String>> = emptyList()

    @Synchronized
    fun init(context: Context) {
        if (loaded) return
        try {
            val text = context.applicationContext.assets.open(ASSET_NAME).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val root = JSONObject(text)
            val ex = HashMap<String, String>()
            root.optJSONObject("exact")?.let { obj ->
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    val v = obj.optString(k, "")
                    if (k.isNotEmpty() && v.isNotEmpty()) ex[k] = v
                }
            }
            val rs = ArrayList<Rule>()
            root.optJSONArray("rules")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val p = o.optString("p", "")
                    val t = o.optString("t", "")
                    if (p.isNotEmpty() && t.isNotEmpty()) {
                        try {
                            rs.add(Rule(Regex(p, RegexOption.DOT_MATCHES_ALL), t))
                        } catch (_: Exception) {
                        }
                    }
                }
            }
            val ph = ArrayList<Pair<String, String>>()
            root.optJSONArray("phrases")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONArray(i) ?: continue
                    val k = o.optString(0, "")
                    val v = o.optString(1, "")
                    if (k.isNotEmpty() && v.isNotEmpty()) ph.add(k to v)
                }
            }
            exact = ex
            rules = rs
            phrases = ph
        } catch (_: Exception) {
            exact = emptyMap()
            rules = emptyList()
            phrases = emptyList()
        }
        loaded = true
    }

    /** 当前应用语言是否为英文。 */
    fun isEnglish(context: Context): Boolean {
        val locales = AppCompatDelegate.getApplicationLocales()
        if (!locales.isEmpty) return locales[0]?.language == "en"
        val sys = context.resources.configuration.locales
        return sys.size() > 0 && sys[0]?.language == "en"
    }

    private fun hasCjk(s: CharSequence?): Boolean {
        if (s.isNullOrEmpty()) return false
        for (i in 0 until s.length) {
            val c = s[i]
            if (c in '\u4e00'..'\u9fff') return true
        }
        return false
    }

    /** 供界面代码、Toast、弹窗和 Canvas 绘制使用的翻译入口。中文模式原样返回。 */
    fun tr(context: Context?, text: String?): String {
        if (text.isNullOrEmpty() || context == null) return text ?: ""
        init(context)
        if (!isEnglish(context)) return text
        return translateToEnglish(text)
    }

    /**
     * 无论当前界面是中文还是英文，都返回对应的英文译名。
     * 用于搜索别名：中文界面输入英文名（如 chess）也能搜到“中国象棋”。
     */
    fun en(context: Context?, text: String?): String {
        if (text.isNullOrEmpty() || context == null) return text ?: ""
        init(context)
        return translateToEnglish(text)
    }

    private fun translateToEnglish(text: String): String {
        if (!hasCjk(text)) return text
        val leadLen = text.indexOfFirst { !it.isWhitespace() }
        if (leadLen < 0) return text
        val trailStart = text.indexOfLast { !it.isWhitespace() } + 1
        val core = text.substring(leadLen, trailStart)
        val translated = translateCore(core, 0)
        return text.substring(0, leadLen) + translated + text.substring(trailStart)
    }

    fun tr(context: Context?, text: CharSequence?): CharSequence? {
        if (text == null || context == null) return text
        if (!isEnglish(context) || !hasCjk(text)) return text
        return tr(context, text.toString())
    }

    private fun translateCore(input: String, depth: Int): String {
        if (input.isEmpty() || !hasCjk(input)) return input
        exact[input]?.let { return it }
        if (depth < 4) {
            for (rule in rules) {
                val m = rule.regex.matchEntire(input) ?: continue
                return applyTemplate(rule.template, m, depth)
            }
        }
        var out = input
        var changed = true
        var iter = 0
        while (changed && iter < 3 && hasCjk(out)) {
            changed = false
            iter++
            for ((k, v) in phrases) {
                if (out.contains(k)) {
                    out = out.replace(k, v)
                    changed = true
                }
            }
        }
        return out
    }

    private fun applyTemplate(template: String, m: MatchResult, depth: Int): String {
        val sb = StringBuilder()
        var last = 0
        for (mt in TOKEN.findAll(template)) {
            sb.append(template, last, mt.range.first)
            val idx = mt.groupValues[1].toIntOrNull() ?: -1
            val raw = if (idx >= 0 && idx < m.groupValues.size - 1) m.groupValues[idx + 1] else ""
            sb.append(if (hasCjk(raw)) translateCore(raw, depth + 1) else raw)
            last = mt.range.last + 1
        }
        sb.append(template, last, template.length)
        return sb.toString()
    }

    /** 给 Activity 的 decorView 安装自动翻译监听。 */
    fun installActivity(activity: Activity) {
        val decor = activity.window?.decorView ?: return
        installRoot(decor, activity)
    }

    /** 给 Dialog 的窗口安装自动翻译监听。 */
    fun attachDialog(dialog: Dialog) {
        val decor = dialog.window?.decorView ?: return
        installRoot(decor, dialog.context)
    }

    private fun installRoot(root: View, context: Context) {
        if (root.getTag(R.id.i18n_root_installed) == true) return
        root.setTag(R.id.i18n_root_installed, true)
        if (isEnglish(context)) translateTree(root, context)
        root.viewTreeObserver.addOnPreDrawListener(object : ViewTreeObserver.OnPreDrawListener {
            override fun onPreDraw(): Boolean {
                if (isEnglish(context)) translateTree(root, context)
                return true
            }
        })
    }

    private fun translateTree(v: View, context: Context) {
        if (v.visibility != View.VISIBLE) return
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) translateTree(v.getChildAt(i), context)
        }
        if (v is TextView) translateTextView(v, context)
    }

    private fun translateTextView(tv: TextView, context: Context) {
        if (tv is EditText) {
            val hint = tv.hint
            if (hasCjk(hint)) {
                val t = tr(context, hint) ?: hint
                if (t.toString() != hint.toString()) tv.hint = t
            }
            return
        }
        val cur = tv.text ?: return
        if (!hasCjk(cur)) return
        val src = cur.toString()
        val dst = tr(context, src)
        if (dst != src) {
            tv.setTag(R.id.i18n_last_source, src)
            tv.text = dst
        }
    }
}