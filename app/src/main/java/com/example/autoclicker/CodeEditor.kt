package com.example.autoclicker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.InputType
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.TextView

// 0 = яркая заливка, 1 = цвет текста, 2 = стандарт
object HlPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun get(c: Context): Int = p(c).getInt("hl_mode", 1)

    fun set(c: Context, v: Int) {
        p(c).edit().putInt("hl_mode", v).apply()
    }

    fun enabled(c: Context): Boolean = p(c).getBoolean("hl_on", true)

    fun setEnabled(c: Context, v: Boolean) {
        p(c).edit().putBoolean("hl_on", v).apply()
    }
}

object Highlighter {
    private val cKeyword = Color.parseColor("#7B1FA2")
    private val cCommand = Color.parseColor("#0277BD")
    private val cNumber = Color.parseColor("#E65100")
    private val cString = Color.parseColor("#2E7D32")
    private val cComment = Color.parseColor("#90A4AE")
    private val cSpecial = Color.parseColor("#C2185B")

    private val keywords = setOf("if", "else", "repeat", "forever", "point", "color", "while", "set", "multitap", "combo", "window", "storage", "time", "single")
    private val commands = setOf(
        "vibrate", "notify", "beep", "click", "tap", "sleep", "wait", "swipe", "log", "stop", "break", "fps", "pixel", "func", "findcolor", "findimage", "readnumber", "capture", "random", "snap",
        "save", "load", "move", "delete", "clear", "exists",
        "size", "form", "columns", "button", "slider", "select", "text", "logbox"
    )
    private val specials = setOf("found", "foundx", "foundy", "foundcolor", "true", "false")

    private val defRegex = Regex(
        """color\s*\(\s*([\p{L}0-9_]+)\s*,\s*["\u201C\u201D](#[0-9a-fA-F]{6})["\u201C\u201D]""",
        RegexOption.IGNORE_CASE
    )

    private fun color(e: Editable, a: Int, b: Int, col: Int) {
        if (b > a) e.setSpan(ForegroundColorSpan(col), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    private fun swatch(e: Editable, a: Int, b: Int, rgb: Int, mode: Int) {
        if (b <= a) return
        val lum = (0.299 * Color.red(rgb) + 0.587 * Color.green(rgb) + 0.114 * Color.blue(rgb)) / 255.0
        if (mode == 0) {
            val fill = if (lum > 0.92) {
                Color.rgb(
                    (Color.red(rgb) * 0.88).toInt(),
                    (Color.green(rgb) * 0.88).toInt(),
                    (Color.blue(rgb) * 0.88).toInt()
                )
            } else {
                rgb
            }
            val fg = if (lum > 0.55) Color.BLACK else Color.WHITE
            e.setSpan(BackgroundColorSpan(fill), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            e.setSpan(ForegroundColorSpan(fg), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            if (lum > 0.8) {
                e.setSpan(BackgroundColorSpan(Color.parseColor("#78909C")), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            e.setSpan(ForegroundColorSpan(rgb), a, b, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    private fun parseHex(str: String): Int? {
        if (str.length != 7 || str[0] != '#') return null
        return try {
            Color.parseColor(str)
        } catch (ex: IllegalArgumentException) {
            null
        }
    }

    // имена цветов, заданные через color(имя, "#RRGGBB")
    fun defsOf(s: String, mode: Int): Map<String, Int> {
        val defs = HashMap<String, Int>()
        if (mode == 2) return defs
        for (m in defRegex.findAll(s)) {
            val rgb = parseHex(m.groupValues[2])
            if (rgb != null) defs[m.groupValues[1].lowercase()] = rgb
        }
        return defs
    }

    fun clear(e: Editable, a: Int, b: Int) {
        for (sp in e.getSpans(a, b, ForegroundColorSpan::class.java)) e.removeSpan(sp)
        for (sp in e.getSpans(a, b, BackgroundColorSpan::class.java)) e.removeSpan(sp)
        for (sp in e.getSpans(a, b, StyleSpan::class.java)) e.removeSpan(sp)
    }

    private fun lineStart(s: String, i: Int): Int = if (i <= 0) 0 else s.lastIndexOf('\n', i - 1) + 1

    private fun lineEnd(s: String, i: Int): Int {
        if (i >= s.length) return s.length
        val k = s.indexOf('\n', i)
        return if (k < 0) s.length else k + 1
    }

    private fun extent(e: Editable, a: Int, b: Int): IntArray {
        var lo = a
        var hi = b
        for (sp in e.getSpans(a, b, ForegroundColorSpan::class.java)) {
            lo = minOf(lo, e.getSpanStart(sp))
            hi = maxOf(hi, e.getSpanEnd(sp))
        }
        for (sp in e.getSpans(a, b, BackgroundColorSpan::class.java)) {
            lo = minOf(lo, e.getSpanStart(sp))
            hi = maxOf(hi, e.getSpanEnd(sp))
        }
        for (sp in e.getSpans(a, b, StyleSpan::class.java)) {
            lo = minOf(lo, e.getSpanStart(sp))
            hi = maxOf(hi, e.getSpanEnd(sp))
        }
        return intArrayOf(lo, hi)
    }

    // полная раскраска сразу (для небольших текстов, например пример в настройках)
    fun apply(e: Editable, mode: Int) {
        clear(e, 0, e.length)
        val s = e.toString()
        scanRange(e, s, mode, defsOf(s, mode), 0, s.length)
    }

    // перекрашивает только строки, затронутые правкой [from, to)
    fun applyAround(e: Editable, s: String, mode: Int, defs: Map<String, Int>, from: Int, to: Int) {
        var a = lineStart(s, from.coerceIn(0, s.length))
        var b = lineEnd(s, to.coerceIn(0, s.length))
        for (round in 0..1) {
            val ext = extent(e, a, b)
            a = lineStart(s, ext[0].coerceIn(0, s.length))
            b = lineEnd(s, ext[1].coerceIn(0, s.length))
        }
        clear(e, a, b)
        scanRange(e, s, mode, defs, a, b)
    }

    // красит символы [from, to); границы должны совпадать с границами строк
    fun scanRange(e: Editable, s: String, mode: Int, defs: Map<String, Int>, from: Int, to: Int) {
        var i = from
        while (i < to) {
            val c = s[i]
            if (c == '/' && i + 1 < s.length && s[i + 1] == '/') {
                var j = i
                while (j < s.length && s[j] != '\n') j++
                color(e, i, j, cComment)
                i = j
            } else if (c == '"' || c == '\u201C' || c == '\u201D') {
                var j = i + 1
                while (j < s.length && s[j] != '"' && s[j] != '\u201C' && s[j] != '\u201D' && s[j] != '\n') j++
                val closed = j < s.length && s[j] != '\n'
                val end = if (closed) j + 1 else j
                val rgb = if (closed && mode != 2) parseHex(s.substring(i + 1, j)) else null
                if (rgb != null) swatch(e, i, end, rgb, mode) else color(e, i, end, cString)
                i = end
            } else if (c.isDigit()) {
                var j = i
                while (j < s.length && s[j].isDigit()) j++
                color(e, i, j, cNumber)
                i = j
            } else if (c.isLetter() || c == '_') {
                var j = i
                while (j < s.length && (s[j].isLetterOrDigit() || s[j] == '_')) j++
                val w = s.substring(i, j).lowercase()
                val named = defs[w]
                if (w in keywords) {
                    color(e, i, j, cKeyword)
                    e.setSpan(StyleSpan(Typeface.BOLD), i, j, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                } else if (w in commands) {
                    color(e, i, j, cCommand)
                } else if (w in specials) {
                    color(e, i, j, cSpecial)
                } else if (named != null) {
                    swatch(e, i, j, named, mode)
                }
                i = j
            } else {
                i++
            }
        }
    }
}

private class Gutter(ctx: Context, private val ed: EditText) : View(ctx) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = ctx.resources.displayMetrics.density
    private var digits = 1

    init {
        setBackgroundColor(Color.parseColor("#ECEFF1"))
    }

    fun refresh() {
        val n = maxOf(1, ed.lineCount.toString().length)
        if (n != digits) {
            digits = n
            requestLayout()
        }
        invalidate()
    }

    private fun setupPaint() {
        paint.textSize = ed.textSize
        paint.typeface = Typeface.MONOSPACE
    }

    override fun onMeasure(w: Int, h: Int) {
        setupPaint()
        val width = (paint.measureText("0") * digits + 10 * d).toInt()
        setMeasuredDimension(width, getDefaultSize(suggestedMinimumHeight, h))
    }

    override fun onDraw(c: Canvas) {
        val lay = ed.layout ?: return
        setupPaint()
        paint.color = Color.parseColor("#78909C")
        paint.textAlign = Paint.Align.RIGHT
        val x = width - 4 * d
        for (i in 0 until lay.lineCount) {
            val y = ed.getLineBounds(i, null).toFloat()
            if (y > height - ed.paddingBottom) break
            c.drawText((i + 1).toString(), x, y, paint)
        }
    }
}

class CodeEditor(private val ctx: Context) {
    val edit = EditText(ctx)
    val view: View

    private val ui = Handler(Looper.getMainLooper())
    private val chunkTask = Runnable { step() }
    private var chunking = false
    private var chunkPos = 0
    private var defsNow: Map<String, Int> = emptyMap()
    private var chStart = 0
    private var chCount = 0
    private val peekLines: Int get() = CollapsePrefs.get(ctx)
    private var collapsed = false
    private lateinit var rowRef: LinearLayout
    private val rowBox = LinearLayout(ctx)
    private val rowLp = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )
    private val dots = TextView(ctx)
    private val strip = ChevronStrip(ctx)

    init {
        val d = ctx.resources.displayMetrics.density

        edit.inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        edit.setHorizontallyScrolling(true)
        edit.typeface = Typeface.MONOSPACE
        edit.textSize = 14f
        edit.gravity = Gravity.TOP or Gravity.START
        edit.minLines = 10
        edit.setTextColor(Color.parseColor("#263238"))
        edit.background = null
        edit.setPadding((8 * d).toInt(), (10 * d).toInt(), (12 * d).toInt(), (10 * d).toInt())

        val gutter = Gutter(ctx, edit)

        val hsv = HorizontalScrollView(ctx)
        hsv.isFillViewport = true
        hsv.addView(
            edit,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val row = LinearLayout(ctx)
        row.orientation = LinearLayout.HORIZONTAL
        row.isBaselineAligned = false
        row.setBackgroundColor(Color.WHITE)
        row.addView(
            gutter,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
        )
        row.addView(
            hsv,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        rowRef = row
        rowBox.orientation = LinearLayout.VERTICAL
        rowBox.addView(row, rowLp)
        dots.text = "..."
        dots.typeface = Typeface.MONOSPACE
        dots.textSize = 13f
        dots.includeFontPadding = false
        dots.gravity = Gravity.CENTER_VERTICAL
        dots.setTextColor(Color.parseColor("#78909C"))
        dots.setBackgroundColor(Color.WHITE)
        dots.setPadding((52 * d).toInt(), 0, 0, 0)
        dots.visibility = View.GONE
        rowBox.addView(
            dots,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (16 * d).toInt())
        )
        strip.setOnClickListener { setCollapsed(!collapsed) }
        rowBox.addView(
            strip,
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, (22 * d).toInt())
        )
        view = rowBox

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}

            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {
                chStart = st
                chCount = c
            }

            override fun afterTextChanged(e: Editable?) {
                if (e != null) onEdited(e)
                gutter.refresh()
                if (collapsed) edit.post { setCollapsed(true) }
            }
        })
        edit.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> gutter.refresh() }
        edit.addTextChangedListener(AutoEdit(ctx, edit))
    }

    private var savedSel = 0

    private fun collapsedPx(): Int {
        val n = minOf(maxOf(edit.lineCount, 1), peekLines)
        val lay = edit.layout
        val body = if (lay != null) lay.getLineBottom(n - 1) else edit.lineHeight * n
        return body + edit.paddingTop + 2
    }

    fun setCollapsed(c: Boolean) {
        val was = collapsed
        collapsed = c
        strip.up = !c
        strip.invalidate()
        if (c) {
            if (!was) savedSel = maxOf(edit.selectionStart, 0)
            edit.clearFocus()
            edit.isFocusable = false
            edit.isFocusableInTouchMode = false
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(edit.windowToken, 0)
            edit.setSelection(0)
            edit.scrollTo(0, 0)
            val px = collapsedPx()
            val more = edit.lineCount > peekLines
            edit.setPadding(edit.paddingLeft, edit.paddingTop, edit.paddingRight, 0)
            rowLp.height = px
            dots.visibility = if (more) View.VISIBLE else View.GONE
        } else {
            edit.isFocusable = true
            edit.isFocusableInTouchMode = true
            edit.setPadding(
                edit.paddingLeft, edit.paddingTop, edit.paddingRight,
                (10 * ctx.resources.displayMetrics.density).toInt()
            )
            rowLp.height = LinearLayout.LayoutParams.WRAP_CONTENT
            dots.visibility = View.GONE
            if (was) edit.setSelection(savedSel.coerceIn(0, edit.text.length))
        }
        rowRef.layoutParams = rowLp
    }

    fun rehighlight() {
        startFull(edit.text)
        if (collapsed) edit.post { setCollapsed(true) }
    }

    private fun onEdited(e: Editable) {
        if (!HlPrefs.enabled(ctx)) return
        if (chunking) {
            // идёт раскраска порциями: начинаем заново, чтобы ни одна строка не осталась без цвета
            startFull(e)
            return
        }
        val mode = HlPrefs.get(ctx)
        val s = e.toString()
        val defs = Highlighter.defsOf(s, mode)
        if (defs != defsNow || chCount > 1500) {
            startFull(e)
            return
        }
        Highlighter.applyAround(e, s, mode, defs, chStart, chStart + chCount)
    }

    private fun startFull(e: Editable) {
        ui.removeCallbacks(chunkTask)
        if (!HlPrefs.enabled(ctx)) {
            chunking = false
            Highlighter.clear(e, 0, e.length)
            return
        }
        defsNow = Highlighter.defsOf(e.toString(), HlPrefs.get(ctx))
        chunkPos = 0
        chunking = true
        ui.post(chunkTask)
    }

    private fun step() {
        val e = edit.text
        val s = e.toString()
        if (chunkPos >= s.length) {
            chunking = false
            return
        }
        val mode = HlPrefs.get(ctx)
        var end = chunkPos
        var lines = 0
        while (end < s.length && lines < 60) {
            val k = s.indexOf('\n', end)
            end = if (k < 0) s.length else k + 1
            lines++
        }
        Highlighter.clear(e, chunkPos, end)
        Highlighter.scanRange(e, s, mode, defsNow, chunkPos, end)
        chunkPos = end
        if (chunkPos < s.length) ui.post(chunkTask) else chunking = false
    }
}

object AutoPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("auto_edit_on", true)

    fun setEnabled(c: Context, v: Boolean) {
        p(c).edit().putBoolean("auto_edit_on", v).apply()
    }

    fun size(c: Context): Int = p(c).getInt("indent_size", 2).coerceIn(1, 3)

    fun setSize(c: Context, v: Int) {
        p(c).edit().putInt("indent_size", v.coerceIn(1, 3)).apply()
    }
}

class AutoEdit(private val ctx: Context, private val edit: EditText) : TextWatcher {
    private var busy = false
    private var pos = -1

    override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}

    override fun onTextChanged(s: CharSequence?, st: Int, before: Int, count: Int) {
        pos = -1
        if (busy || s == null || !edit.hasFocus()) return
        if (before == 0 && count == 1 && st < s.length) pos = st
    }

    override fun afterTextChanged(e: Editable?) {
        if (e == null || busy || pos < 0) return
        val p = pos
        pos = -1
        if (!AutoPrefs.enabled(ctx) || p >= e.length) return
        busy = true
        try {
            handle(e, p, e[p])
        } finally {
            busy = false
        }
    }

    private fun handle(e: Editable, p: Int, c: Char) {
        val s = e.toString()
        val next: Char? = if (p + 1 < s.length) s[p + 1] else null
        val size = AutoPrefs.size(ctx)
        when (c) {
            '(', '{' -> {
                val close = if (c == '(') ')' else '}'
                if (next == null || next.isWhitespace() || next == ')' || next == '}' || next == ';' || next == ',') {
                    e.insert(p + 1, close.toString())
                    edit.setSelection(p + 1)
                }
            }
            ')', '}' -> {
                if (next == c) {
                    e.delete(p, p + 1)
                    edit.setSelection(p + 1)
                } else if (c == '}') {
                    val ls = s.lastIndexOf('\n', p - 1) + 1
                    val prefix = s.substring(ls, p)
                    if (prefix.isNotEmpty() && prefix.all { it == ' ' }) {
                        val k = minOf(size, prefix.length)
                        e.delete(p - k, p)
                        edit.setSelection(p - k + 1)
                    }
                }
            }
            '\n' -> {
                val ls = s.lastIndexOf('\n', p - 1) + 1
                val prev = s.substring(ls, p)
                val indent = prev.takeWhile { it == ' ' || it == '\t' }
                val opens = prev.substringBefore("//").trimEnd().endsWith("{")
                val extra = if (opens) " ".repeat(size) else ""
                if (opens && next == '}') {
                    e.insert(p + 1, indent + extra + "\n" + indent)
                    edit.setSelection(p + 1 + indent.length + extra.length)
                } else if (indent.isNotEmpty() || extra.isNotEmpty()) {
                    e.insert(p + 1, indent + extra)
                    edit.setSelection(p + 1 + indent.length + extra.length)
                }
            }
        }
    }
}
