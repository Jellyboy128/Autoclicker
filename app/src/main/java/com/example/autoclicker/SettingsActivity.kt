package com.example.autoclicker

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.Editable
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private val bg: Int get() = Color.parseColor("#E1F5FE")
    private val accent: Int get() = Color.parseColor("#81D4FA")
    private val dark: Int get() = Color.parseColor("#01579B")

    private lateinit var desc: TextView
    private lateinit var preview: TextView

    private val sample = "color(c1, \"#61D224\");\n" +
        "color(c2, \"#308EF5\");\n" +
        "if (findColor(c1 || c2, e1, e2)) {\n" +
        "  click(found);\n" +
        "}"

    private val descriptions = arrayOf(
        "Яркая заливка: цветовой код и имя цвета заливаются этим цветом, а буквы сверху автоматически чёрные или белые. Самый заметный вариант.",
        "Цвет текста: цветовой код и имя цвета просто окрашиваются в свой цвет, без заливки. Очень светлые цвета получают тёмную подложку, чтобы их было видно.",
        "Стандарт: как раньше, без подсветки цветов. Коды цветов остаются обычными зелёными строками, имена цветов не подсвечиваются."
    )

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun btn(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setBackgroundColor(accent)
        b.setTextColor(dark)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun label(text: String, size: Float = 14f): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = size
        t.setTextColor(dark)
        t.setPadding(0, dp(12), 0, dp(4))
        return t
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyMode(p: Int) {
        HlPrefs.set(this, p)
        desc.text = descriptions[p]
        val ed = Editable.Factory.getInstance().newEditable(sample)
        Highlighter.apply(ed, p)
        preview.text = ed
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        val scroll = ScrollView(this)
        scroll.setBackgroundColor(bg)
        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.setPadding(dp(16), dp(56), dp(16), dp(24))
        scroll.addView(root)

        val header = LinearLayout(this)
        header.orientation = LinearLayout.HORIZONTAL
        header.gravity = Gravity.CENTER_VERTICAL
        val title = TextView(this)
        title.text = "Настройки"
        title.textSize = 22f
        title.setTextColor(dark)
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        header.addView(btn("← Назад") { finish() })
        root.addView(header)

        root.addView(label("Оформление", 18f))
        val themeRow = LinearLayout(this)
        themeRow.orientation = LinearLayout.HORIZONTAL
        for (p in Theme.all) {
            val card = LinearLayout(this)
            card.orientation = LinearLayout.VERTICAL
            card.gravity = Gravity.CENTER_HORIZONTAL
            card.setPadding(dp(4), dp(4), dp(4), dp(4))
            card.addView(
                ThemeSwatch(this, p, p.id == Theme.cur.id),
                LinearLayout.LayoutParams(dp(64), dp(40))
            )
            val nm = TextView(this)
            nm.text = p.name
            nm.textSize = 11f
            nm.setTextColor(dark)
            nm.gravity = Gravity.CENTER
            card.addView(nm)
            card.setOnClickListener {
                Theme.set(this, p.id)
                ClickService.instance?.let { s ->
                    s.hidePanel()
                    s.showPanel()
                }
                recreate()
            }
            themeRow.addView(card, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(themeRow)
        root.addView(label("Редактор", 18f))
        val hintsSwitch = android.widget.Switch(this)
        hintsSwitch.text = "Подсказки команд при вводе"
        hintsSwitch.setTextColor(dark)
        hintsSwitch.isChecked = SuggestPrefs.enabled(this)
        hintsSwitch.setOnCheckedChangeListener { _, v -> SuggestPrefs.set(this, v) }
        root.addView(hintsSwitch)
        val hintsDesc = TextView(this)
        hintsDesc.text = "Когда вы печатаете слово, над клавиатурой появляется узкая полоса с подходящими командами. Нажмите на команду, чтобы вставить её."
        hintsDesc.textSize = 13f
        hintsDesc.setTextColor(dark)
        hintsDesc.setPadding(0, dp(4), 0, dp(8))
        root.addView(hintsDesc)
        root.addView(label("Подсветка цветов в редакторе", 16f))

        val seek = SeekBar(this)
        seek.max = 2
        seek.progress = HlPrefs.get(this)
        seek.progressTintList = ColorStateList.valueOf(dark)
        seek.thumbTintList = ColorStateList.valueOf(dark)
        root.addView(seek)

        val names = LinearLayout(this)
        names.orientation = LinearLayout.HORIZONTAL
        val gravities = intArrayOf(Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END)
        val texts = arrayOf("Яркая заливка", "Цвет текста", "Стандарт")
        for (i in 0..2) {
            val t = TextView(this)
            t.text = texts[i]
            t.textSize = 12f
            t.setTextColor(dark)
            t.gravity = gravities[i]
            names.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        root.addView(names)

        desc = TextView(this)
        desc.setTextColor(dark)
        desc.setPadding(0, dp(10), 0, dp(10))
        root.addView(desc)

        root.addView(label("Пример"))
        preview = TextView(this)
        preview.typeface = Typeface.MONOSPACE
        preview.textSize = 13f
        preview.setTextColor(Color.parseColor("#263238"))
        preview.setBackgroundColor(Color.WHITE)
        preview.setPadding(dp(12), dp(12), dp(12), dp(12))
        root.addView(preview)

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                applyMode(p)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        applyMode(seek.progress)

        root.addView(label("Помощь", 16f))
        root.addView(btn("? Справка и команды") { Help.show(this) })

        root.addView(label("Ссылки", 16f))
        root.addView(btn("Telegram-канал") { openUrl("https://t.me/Autoclicker_btw") })
        root.addView(btn("YouTube-канал") {
            openUrl("https://youtube.com/@jellyboy128?si=G0Ob9ThWurAPgzB5")
        })

        setContentView(scroll)
    }
}
