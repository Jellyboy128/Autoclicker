package com.example.autoclicker

import android.app.Activity
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

object SuggestPrefs {
    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun enabled(c: Context): Boolean = p(c).getBoolean("suggest_on", true)

    fun set(c: Context, v: Boolean) {
        p(c).edit().putBoolean("suggest_on", v).apply()
    }
}

object SuggestBar {
    // имя, что вставить, на сколько символов вернуть курсор назад
    private class Item(val name: String, val insert: String, val back: Int)

    private val items = listOf(
        Item("click", "click();", 2),
        Item("window", "window(\"\") {\n  \n}", 9),
        Item("size", "size();", 2),
        Item("form", "form();", 2),
        Item("columns", "columns();", 2),
        Item("button", "button();", 2),
        Item("slider", "slider();", 2),
        Item("select", "select();", 2),
        Item("text", "text();", 2),
        Item("logbox", "logbox();", 2),
        Item("sleep", "sleep();", 2),
        Item("combo", "combo() {\n  \n}", 8),
        Item("multitap", "multitap {\n  \n}", 2),
        Item("swipe", "swipe();", 2),
        Item("if", "if () {\n  \n}", 8),
        Item("else", "else {\n  \n}", 2),
        Item("repeat", "repeat() {\n  \n}", 8),
        Item("while", "while () {\n  \n}", 8),
        Item("time", "time() {\n  \n}", 8),
        Item("break", "break();", 0),
        Item("stop", "stop();", 0),
        Item("findColor", "findColor()", 1),
        Item("findImage", "findImage()", 1),
        Item("storage", "storage {\n  \n}", 2),
        Item("exists", "exists()", 1),
        Item("save", "save();", 2),
        Item("load", "load();", 2),
        Item("move", "move();", 2),
        Item("delete", "delete();", 2),
        Item("clear", "clear();", 0),
        Item("capture", "capture();", 1),
        Item("func", "func ", 0),
        Item("pixel", "pixel()", 1),
        Item("readNumber", "readNumber()", 1),
        Item("random", "random()", 1),
        Item("point", "point();", 2),
        Item("color", "color();", 2),
        Item("set", "set();", 2),
        Item("snap", "snap();", 0),
        Item("fps", "fps();", 2),
        Item("log", "log();", 2),
        Item("vibrate", "vibrate();", 2),
        Item("notify", "notify();", 2),
        Item("beep", "beep();", 2),
        Item("wait", "wait();", 2),
        Item("tap", "tap();", 2),
        Item("forever", "forever", 0),
        Item("single", "single", 0),
        Item("found", "found", 0),
        Item("foundColor", "foundColor", 0)
    )

    private fun dp(c: Context, v: Int): Int = (v * c.resources.displayMetrics.density).toInt()

    private fun wordStart(e: CharSequence, pos: Int): Int {
        var s = pos
        while (s > 0 && (e[s - 1].isLetterOrDigit() || e[s - 1] == '_')) s--
        return s
    }

    fun attach(act: Activity, content: View, edit: EditText): View {
        val dark = Color.parseColor("#01579B")

        val frame = FrameLayout(act)
        frame.addView(
            content,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val strip = HorizontalScrollView(act)
        strip.isHorizontalScrollBarEnabled = false
        strip.setBackgroundColor(Color.parseColor("#B3E5FC"))
        strip.elevation = dp(act, 4).toFloat()
        strip.visibility = View.GONE

        val row = LinearLayout(act)
        row.orientation = LinearLayout.HORIZONTAL
        row.gravity = Gravity.CENTER_VERTICAL
        row.setPadding(dp(act, 8), dp(act, 4), dp(act, 8), dp(act, 4))
        strip.addView(
            row,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
        )

        val lp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            dp(act, 44),
            Gravity.BOTTOM
        )
        frame.addView(strip, lp)

        frame.setOnApplyWindowInsetsListener { _, insets ->
            val b = insets.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.navigationBars()).bottom
            lp.bottomMargin = b
            strip.layoutParams = lp
            insets
        }

        fun hide() {
            strip.visibility = View.GONE
        }

        fun refresh() {
            if (!SuggestPrefs.enabled(act)) {
                hide()
                return
            }
            val e = edit.text
            val pos = edit.selectionStart
            if (pos < 0 || pos != edit.selectionEnd || !edit.hasFocus()) {
                hide()
                return
            }
            val s = wordStart(e, pos)
            if (s == pos || !e[s].isLetter()) {
                hide()
                return
            }
            val str = e.toString()
            val lineStart = str.lastIndexOf('\n', pos - 1) + 1
            val before = str.substring(lineStart, pos)
            val quotes = before.count { it == '"' || it == '\u201C' || it == '\u201D' }
            if (before.contains("//") || quotes % 2 == 1) {
                hide()
                return
            }
            val word = str.substring(s, pos).lowercase()
            val hasParen = pos < e.length && e[pos] == '('
            val found = items.filter {
                it.name.lowercase().startsWith(word) && !(hasParen && it.name.lowercase() == word)
            }.take(8)
            if (found.isEmpty()) {
                hide()
                return
            }

            row.removeAllViews()
            for (item in found) {
                val tv = TextView(act)
                tv.text = item.name
                tv.textSize = 15f
                tv.setTextColor(dark)
                tv.setPadding(dp(act, 12), dp(act, 6), dp(act, 12), dp(act, 6))
                val bg = GradientDrawable()
                bg.setColor(Color.parseColor("#81D4FA"))
                bg.cornerRadius = dp(act, 14).toFloat()
                tv.background = bg
                tv.isFocusable = false
                tv.setOnClickListener {
                    val ed = edit.text
                    val p = edit.selectionStart
                    if (p >= 0) {
                        val st = wordStart(ed, p)
                        val w = ed.substring(st, p).lowercase()
                        if (w.isNotEmpty() && item.name.lowercase().startsWith(w)) {
                            val paren = p < ed.length && ed[p] == '('
                              var text = if (paren && item.insert.contains("(")) item.name else item.insert
                            var cur = if (text == item.insert) text.length - item.back else text.length
                            if (text == item.insert && text.contains('\n')) {
                                val on = AutoPrefs.enabled(act)
                                val sp = " ".repeat(if (on) AutoPrefs.size(act) else 2)
                                val all = ed.toString()
                                val ls = all.lastIndexOf('\n', st - 1) + 1
                                val base = if (on) all.substring(ls, st).takeWhile { it == ' ' || it == '\t' } else ""
                                val nl = text.indexOf('\n')
                                text = text.substring(0, nl) + "\n" + base + sp + "\n" + base + "}"
                                if (item.name == "else") cur = nl + 1 + base.length + sp.length
                            }
                            ed.replace(st, p, text)
                            edit.setSelection(st + cur)
                        } else {
                            refresh()
                        }
                    }
                }
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
                params.marginEnd = dp(act, 6)
                row.addView(tv, params)
            }
            strip.scrollTo(0, 0)
            strip.visibility = View.VISIBLE
        }

        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) {
                refresh()
            }
        })
        edit.onFocusChangeListener = View.OnFocusChangeListener { _, f -> if (!f) hide() }

        return frame
    }
}
