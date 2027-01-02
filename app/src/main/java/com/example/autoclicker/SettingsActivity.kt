package com.example.autoclicker

import rikka.shizuku.Shizuku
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
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class SettingsActivity : Activity() {
    private val bg: Int get() = Color.parseColor("#E1F5FE")
    private val accent: Int get() = Color.parseColor("#81D4FA")
    private val active: Int get() = Color.parseColor("#0288D1")
    private val dark: Int get() = Color.parseColor("#01579B")

    private lateinit var content: LinearLayout
    private val tabButtons = ArrayList<Button>()
    private var tab = 0

    private val sample = "color(c1, \"#61D224\");\n" +
        "color(c2, \"#308EF5\");\n" +
        "if (findColor(c1 || c2, e1, e2)) {\n" +
        "  click(found);\n" +
        "}"

    private val descriptions = arrayOf(
        "Яркая заливка: цветовой код и имя цвета заливаются этим цветом, а буквы сверху автоматически чёрные или белые. Очень светлые цвета (например белый) получают чуть серую заливку, чтобы их было видно. Самый заметный вариант.",
        "Цвет текста: цветовой код и имя цвета просто окрашиваются в свой цвет, без заливки. Очень светлые цвета (например белый) получают серую подложку, чтобы их было видно.",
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

    private fun note(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.textSize = 13f
        t.setTextColor(dark)
        t.setPadding(0, dp(4), 0, dp(8))
        return t
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: ActivityNotFoundException) {
            Toast.makeText(this, "Не удалось открыть ссылку", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        tab = savedInstanceState?.getInt("tab") ?: 0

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
        val shizuku = android.widget.Switch(this)
        shizuku.text = "Shizuku mode "
        shizuku.textSize = 13f
        shizuku.setTextColor(dark)
        shizuku.isChecked = ShizukuMode.enabled(this)
        shizuku.setOnClickListener { ShizukuMode.onSwitch(this, shizuku) }
        val shizukuBox = LinearLayout(this)
        shizukuBox.orientation = LinearLayout.VERTICAL
        shizukuBox.gravity = Gravity.CENTER_HORIZONTAL
        shizukuStatus = TextView(this)
        shizukuStatus.textSize = 10f
        shizukuBox.addView(shizukuStatus)
        shizukuBox.addView(shizuku)
        header.addView(shizukuBox)
        // переключили из плавающей панели: обновляем галочку здесь
        modeListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            shizuku.isChecked = ShizukuMode.enabled(this)
            updateShizukuStatus()
        }
        getSharedPreferences("shizuku", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(modeListener)
        updateShizukuStatus()
        // Следим, когда Shizuku запустился, остановился или выдал доступ
        Shizuku.addBinderReceivedListenerSticky(binderReceived)
        Shizuku.addBinderDeadListener(binderDead)
        Shizuku.addRequestPermissionResultListener(permissionResult)
        header.addView(btn("← Назад") { finish() })
        root.addView(header)

        val tabs = LinearLayout(this)
        tabs.orientation = LinearLayout.HORIZONTAL
        val names = arrayOf("Редактор", "Оформление", "Помощь")
        for (i in names.indices) {
            val b = btn(names[i]) { selectTab(i) }
            b.textSize = 13f
            b.setPadding(dp(4), 0, dp(4), 0)
            tabButtons.add(b)
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(2), dp(10), dp(2), dp(6))
            tabs.addView(b, lp)
        }
        root.addView(tabs)

        content = LinearLayout(this)
        content.orientation = LinearLayout.VERTICAL
        root.addView(content)

        NewYear.settings(this, root)
        setContentView(scroll)
        selectTab(tab)
    }

    private lateinit var shizukuStatus: TextView
    private var modeListener: android.content.SharedPreferences.OnSharedPreferenceChangeListener? = null
    private val binderReceived = Shizuku.OnBinderReceivedListener { updateShizukuStatus() }
    private val binderDead = Shizuku.OnBinderDeadListener { updateShizukuStatus() }
    private val permissionResult = Shizuku.OnRequestPermissionResultListener { _, _ -> updateShizukuStatus() }

    private fun updateShizukuStatus() {
        val ok = ShizukuMode.active()
        shizukuStatus.text = if (ok) "Shizuku активен" else "Shizuku не активен"
        shizukuStatus.setTextColor(if (ok) 0xFF2E7D32.toInt() else 0xFFC62828.toInt())
    }

    override fun onResume() {
        super.onResume()
        updateShizukuStatus()
    }

    override fun onDestroy() {
        Shizuku.removeBinderReceivedListener(binderReceived)
        Shizuku.removeBinderDeadListener(binderDead)
        Shizuku.removeRequestPermissionResultListener(permissionResult)
        getSharedPreferences("shizuku", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(modeListener)
        super.onDestroy()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt("tab", tab)
    }

    private fun selectTab(i: Int) {
        tab = i
        for (k in tabButtons.indices) {
            val sel = k == i
            tabButtons[k].setBackgroundColor(if (sel) active else accent)
            tabButtons[k].setTextColor(if (sel) Color.WHITE else dark)
        }
        content.removeAllViews()
        when (i) {
            0 -> buildEditor()
            1 -> buildThemes()
            else -> buildHelp()
        }
    }

    // ---- вкладка «Оформление» ----

    private fun buildThemes() {
        content.addView(label("Цветовая тема", 16f))
        content.addView(note("Выберите оформление приложения. Цвета меняются сразу."))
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
        content.addView(themeRow)

        content.addView(label("Показ касаний", 16f))
        val touchSwitch = Switch(this)
        touchSwitch.text = "Показывать, куда нажимает скрипт"
        touchSwitch.setTextColor(dark)
        touchSwitch.isChecked = TouchPrefs.enabled(this)
        touchSwitch.setOnCheckedChangeListener { _, v -> TouchPrefs.set(this, v) }
        content.addView(touchSwitch)
        content.addView(
            note("На экране появляется белый кружок в месте нажатия, а при свайпе кружок скользит по пути. Удобно для отладки. Кружки прячутся на время проверки цвета. Когда скрипт работает без присмотра, лучше выключить: функция немного нагружает телефон.")
        )
    }

    // ---- вкладка «Редактор» ----

    private fun buildEditor() {
        content.addView(label("Подсказки при вводе", 16f))
        val hintsSwitch = Switch(this)
        hintsSwitch.text = "Подсказки команд при вводе"
        hintsSwitch.setTextColor(dark)
        hintsSwitch.isChecked = SuggestPrefs.enabled(this)
        hintsSwitch.setOnCheckedChangeListener { _, v -> SuggestPrefs.set(this, v) }
        content.addView(hintsSwitch)
        content.addView(
            note("Когда вы печатаете слово, над клавиатурой появляется узкая полоса с подходящими командами. Нажмите на команду, чтобы вставить её.")
        )

        content.addView(label("Подсветка цветов в редакторе", 16f))

        val seek = SeekBar(this)
        seek.max = 2
        seek.progress = HlPrefs.get(this)
        seek.progressTintList = ColorStateList.valueOf(dark)
        seek.thumbTintList = ColorStateList.valueOf(dark)
        content.addView(seek)

        val labels = LinearLayout(this)
        labels.orientation = LinearLayout.HORIZONTAL
        val gravities = intArrayOf(Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END)
        val texts = arrayOf("Яркая заливка", "Цвет текста", "Стандарт")
        for (i in 0..2) {
            val t = TextView(this)
            t.text = texts[i]
            t.textSize = 12f
            t.setTextColor(dark)
            t.gravity = gravities[i]
            labels.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        content.addView(labels)

        val desc = TextView(this)
        desc.setTextColor(dark)
        desc.setPadding(0, dp(10), 0, dp(10))
        content.addView(desc)

        content.addView(label("Пример"))
        val preview = TextView(this)
        preview.typeface = Typeface.MONOSPACE
        preview.textSize = 13f
        preview.setTextColor(Color.parseColor("#263238"))
        preview.setBackgroundColor(Color.WHITE)
        preview.setPadding(dp(12), dp(12), dp(12), dp(12))
        content.addView(preview)

        fun applyMode(p: Int) {
            HlPrefs.set(this, p)
            desc.text = descriptions[p]
            val ed = Editable.Factory.getInstance().newEditable(sample)
            Highlighter.apply(ed, p)
            preview.text = ed
        }

        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                applyMode(p)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        applyMode(seek.progress)

        content.addView(label("Свёрнутый редактор", 16f))
        val peekLabel = TextView(this)
        peekLabel.setTextColor(dark)
        peekLabel.setPadding(0, dp(2), 0, dp(4))
        content.addView(peekLabel)

        val peekSeek = SeekBar(this)
        peekSeek.max = 9
        peekSeek.progress = CollapsePrefs.get(this) - 1
        peekSeek.progressTintList = ColorStateList.valueOf(dark)
        peekSeek.thumbTintList = ColorStateList.valueOf(dark)
        content.addView(peekSeek)

        val peekEnds = LinearLayout(this)
        peekEnds.orientation = LinearLayout.HORIZONTAL
        val peekMin = TextView(this)
        peekMin.text = "1"
        peekMin.textSize = 12f
        peekMin.setTextColor(dark)
        peekMin.gravity = Gravity.START
        val peekMax = TextView(this)
        peekMax.text = "10"
        peekMax.textSize = 12f
        peekMax.setTextColor(dark)
        peekMax.gravity = Gravity.END
        peekEnds.addView(peekMin, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        peekEnds.addView(peekMax, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        content.addView(peekEnds)
        content.addView(
            note("Сколько строк показывать, когда скрипт свёрнут стрелкой под редактором. Если в скрипте строк меньше, он показывается целиком.")
        )

        fun showPeek(n: Int) {
            peekLabel.text = "Строк в свёрнутом виде: $n"
        }
        showPeek(peekSeek.progress + 1)

        peekSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                CollapsePrefs.set(this@SettingsActivity, p + 1)
                showPeek(p + 1)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
        content.addView(label("Авто-отступ и скобки", 16f))
        val autoSwitch = Switch(this)
        autoSwitch.text = "Авто-отступ и закрытие скобок"
        autoSwitch.setTextColor(dark)
        autoSwitch.isChecked = AutoPrefs.enabled(this)
        content.addView(autoSwitch)

        val indentLabel = TextView(this)
        indentLabel.setTextColor(dark)
        indentLabel.setPadding(0, dp(8), 0, dp(4))
        content.addView(indentLabel)

        val indentSeek = SeekBar(this)
        indentSeek.max = 2
        indentSeek.progress = AutoPrefs.size(this) - 1
        indentSeek.progressTintList = ColorStateList.valueOf(dark)
        indentSeek.thumbTintList = ColorStateList.valueOf(dark)
        content.addView(indentSeek)

        val indentEnds = LinearLayout(this)
        indentEnds.orientation = LinearLayout.HORIZONTAL
        val indentGravities = intArrayOf(Gravity.START, Gravity.CENTER_HORIZONTAL, Gravity.END)
        for (i in 0..2) {
            val t = TextView(this)
            t.text = (i + 1).toString()
            t.textSize = 12f
            t.setTextColor(dark)
            t.gravity = indentGravities[i]
            indentEnds.addView(t, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        content.addView(indentEnds)

        content.addView(label("Пример отступа"))
        val indentPreview = TextView(this)
        indentPreview.typeface = Typeface.MONOSPACE
        indentPreview.textSize = 13f
        indentPreview.setTextColor(Color.parseColor("#263238"))
        indentPreview.setBackgroundColor(Color.WHITE)
        indentPreview.setPadding(dp(12), dp(12), dp(12), dp(12))
        content.addView(indentPreview)

        content.addView(
            note("Сама закрывает скобки ( и { и делает отступы: новая строка повторяет отступ предыдущей, а внутри { } он увеличивается. Ползунок задаёт размер отступа.")
        )

        fun showIndent(n: Int) {
            val w = if (n == 1) "пробел" else "пробела"
            indentLabel.text = "Размер отступа: $n $w"
            val sp = " ".repeat(n)
            indentPreview.text = "repeat(forever) {\n" + sp + "if (x) {\n" + sp + sp + "click(a);\n" + sp + "}\n}"
        }
        fun showAutoState(on: Boolean) {
            val a = if (on) 1f else 0.4f
            indentSeek.isEnabled = on
            indentSeek.alpha = a
            indentLabel.alpha = a
            indentEnds.alpha = a
            indentPreview.alpha = a
        }
        showIndent(indentSeek.progress + 1)
        showAutoState(autoSwitch.isChecked)

        autoSwitch.setOnCheckedChangeListener { _, v ->
            AutoPrefs.setEnabled(this, v)
            showAutoState(v)
        }
        indentSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                AutoPrefs.setSize(this@SettingsActivity, p + 1)
                showIndent(p + 1)
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })

        content.addView(label("Подсветка редактора", 16f))
        val hlSwitch = Switch(this)
        hlSwitch.text = "Подсветка редактора"
        hlSwitch.setTextColor(dark)
        hlSwitch.isChecked = HlPrefs.enabled(this)
        hlSwitch.setOnCheckedChangeListener { _, v -> HlPrefs.setEnabled(this, v) }
        content.addView(hlSwitch)
        content.addView(
            note("Выключите, если большой скрипт тормозит при редактировании: код станет обычным текстом без цветов.")
        )
    }

    // ---- вкладка «Помощь» ----

    private fun buildHelp() {
        content.addView(label("Справка", 16f))
        content.addView(note("Список всех команд и короткий туториал."))
        content.addView(btn("? Справка и команды") { Help.show(this) })

        content.addView(label("Ссылки", 16f))
        content.addView(btn("Telegram-канал") { openUrl("https://t.me/Autoclicker_btw") })
        content.addView(btn("YouTube-канал") {
            openUrl("https://youtube.com/@jellyboy128?si=G0Ob9ThWurAPgzB5")
        })
    }
}
