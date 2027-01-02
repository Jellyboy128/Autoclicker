package com.example.autoclicker

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private var shownTheme = -1
    private val bg: Int get() = Color.parseColor("#E1F5FE")
    private val accent: Int get() = Color.parseColor("#81D4FA")
    private val dark: Int get() = Color.parseColor("#01579B")

    private lateinit var spinner: Spinner
    private lateinit var nameEdit: EditText
    private lateinit var scriptEdit: EditText
    private lateinit var logView: TextView
    private lateinit var editor: CodeEditor
    private var names: List<String> = emptyList()
    private var loadedName: String? = null

    companion object {
        // открытый сохранённый скрипт, пока черновик ждёт выпадающий список
        private var draftLoaded: String? = null
    }

    private val sample = """// Пример: листаем экран вверх и вниз
repeat(forever) {
  swipe(540, 1700, 540, 700, 300);
  sleep(800);
  swipe(540, 700, 540, 1700, 300);
  sleep(800);
}
"""

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun openRecorder() {
        fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
        val s = ClickService.instance
        when {
            !ShizukuMode.enabled(this) -> toast("Для записи включите Shizuku mode в настройках")
            !ShizukuMode.active() -> toast("Shizuku не активен. Подключите его в настройках")
            s == null -> toast("Сначала включите службу")
            !s.showRecorder() -> toast("Сначала остановите скрипт")
            else -> toast("Панель записи открыта: перейдите в игру и нажмите ▶")
        }
    }

    private fun btn(label: String, onClick: () -> Unit): Button {
        val b = Button(this)
        b.text = label
        b.isAllCaps = false
        b.setBackgroundColor(accent)
        b.setTextColor(dark)
        b.setOnClickListener { onClick() }
        return b
    }

    private fun row(vararg bs: Button): LinearLayout {
        val r = LinearLayout(this)
        r.orientation = LinearLayout.HORIZONTAL
        for (b in bs) {
            val lp = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            lp.setMargins(dp(3), dp(3), dp(3), dp(3))
            r.addView(b, lp)
        }
        return r
    }

    private fun label(text: String): TextView {
        val t = TextView(this)
        t.text = text
        t.setTextColor(dark)
        t.setPadding(0, dp(12), 0, dp(4))
        return t
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Theme.load(this)
        shownTheme = Theme.cur.id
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
        title.text = "Autoclicker_Btw"
        title.textSize = 22f
        title.setTextColor(dark)
        header.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val gear = btn("⚙") { startActivity(Intent(this, SettingsActivity::class.java)) }
        gear.minWidth = 0
        gear.minimumWidth = 0
        header.addView(gear)
        root.addView(header)

        val loopSwitch = Switch(this)
        loopSwitch.text = "Зациклить весь скрипт"
        loopSwitch.setTextColor(dark)
        loopSwitch.isChecked = Store.loop(this)
        loopSwitch.setOnCheckedChangeListener { _, v -> Store.setLoop(this, v) }
        root.addView(loopSwitch)

        root.addView(label("Сохранённые скрипты"))
        spinner = Spinner(this)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (pos in names.indices) {
                    val n = names[pos]
                    val dt = Theme.draftText
                    if (dt != null && System.currentTimeMillis() - Theme.draftAt < 3000) {
                        nameEdit.setText(Theme.draftName ?: n)
                        scriptEdit.setText(dt)
                        loadedName = draftLoaded?.takeIf { it in names }
                    } else {
                        nameEdit.setText(n)
                        scriptEdit.setText(Store.load(this@MainActivity, n))
                        Draft.clear(this@MainActivity)
                        loadedName = n
                    }
                    Theme.draftText = null
                    Store.setActive(this@MainActivity, n)
                }
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        root.addView(spinner)

        root.addView(label("Имя скрипта"))
        nameEdit = EditText(this)
        nameEdit.setSingleLine(true)
        nameEdit.setTextColor(dark)
        root.addView(nameEdit)

        val scriptHeader = LinearLayout(this)
        scriptHeader.orientation = LinearLayout.HORIZONTAL
        scriptHeader.gravity = Gravity.CENTER_VERTICAL
        scriptHeader.addView(label("Скрипт"), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val copyIcon = MiniIcon(this, MiniIcon.COPY)
        copyIcon.setOnClickListener { ScriptIO.copy(this, scriptEdit.text.toString()) }
        val saveIcon = MiniIcon(this, MiniIcon.SAVE)
        saveIcon.setOnClickListener {
            ScriptIO.export(this, scriptEdit.text.toString(), nameEdit.text.toString())
        }
        val iconLp1 = LinearLayout.LayoutParams(dp(28), dp(28))
        iconLp1.setMargins(0, dp(6), 0, dp(4))
        val iconLp2 = LinearLayout.LayoutParams(dp(28), dp(28))
        iconLp2.setMargins(dp(3), dp(6), 0, dp(4))
        scriptHeader.addView(copyIcon, iconLp1)
        scriptHeader.addView(saveIcon, iconLp2)
        val loadIcon = MiniIcon(this, MiniIcon.LOAD)
        loadIcon.setOnClickListener { ScriptIO.importMenu(this, scriptEdit) }
        val iconLp3 = LinearLayout.LayoutParams(dp(28), dp(28))
        iconLp3.setMargins(dp(3), dp(6), 0, dp(4))
        scriptHeader.addView(loadIcon, iconLp3)
        root.addView(scriptHeader)
        editor = CodeEditor(this)
        scriptEdit = editor.edit
        scriptEdit.setText(sample)
        root.addView(editor.view)

        root.addView(row(
            btn("Сохранить") { save() },
            btn("Проверить") { check() }
        ))
        root.addView(row(
            btn("Новый") {
                nameEdit.setText("")
                scriptEdit.setText("")
                loadedName = null
            },
            btn("Удалить") { delete() }
        ))

        root.addView(label("Журнал и ошибки"))
        logView = TextView(this)
        logView.typeface = Typeface.MONOSPACE
        logView.textSize = 12f
        logView.setTextColor(dark)
        logView.setBackgroundColor(Color.WHITE)
        logView.setPadding(dp(10), dp(10), dp(10), dp(10))
        logView.minLines = 5
        logView.setTextIsSelectable(true)
        root.addView(logView)
        root.addView(btn("Очистить журнал") {
            Store.clearLog(this)
            showLog()
        })

        root.addView(label("Служба"))
        val service = android.widget.LinearLayout(this)
        val access = btn("Открыть специальные\nвозможности") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        val record = btn("Запись\nдействий") { openRecorder() }
        for ((i, b) in listOf(access, record).withIndex()) {
            val lp = android.widget.LinearLayout.LayoutParams(0, -1, 1f)
            if (i == 1) lp.marginStart = dp(8)
            service.addView(b, lp)
        }
        root.addView(service)
        root.addView(btn("Показать панель") {
            val s = ClickService.instance
            if (s != null) {
                s.showPanel()
            } else if (ShizukuMode.active()) {
                AutoService.ensure(this)
            } else {
                Toast.makeText(this, "Сначала включите службу", Toast.LENGTH_LONG).show()
            }
        })
        
        if (savedInstanceState == null) openIncoming(intent, true)
        val draftText = Draft.text(this)
        if (draftText != null && Theme.draftText == null) {
            val draftName = Draft.name(this)
            val savedText = if (draftName.isNotEmpty()) Store.load(this, draftName) else ""
            if (draftText != savedText && draftText.isNotBlank()) {
                if (Store.names(this).isEmpty()) {
                    nameEdit.setText(draftName)
                    scriptEdit.setText(draftText)
                } else {
                    draftLoaded = Draft.loaded(this)
                    Theme.draftText = draftText
                    Theme.draftName = draftName
                    Theme.draftAt = System.currentTimeMillis()
                }
                Toast.makeText(this, "Восстановлен несохранённый скрипт", Toast.LENGTH_SHORT).show()
            }
        }
        NewYear.main(this, root, header)
        setContentView(SuggestBar.attach(this, scroll, scriptEdit))
        refresh(null)
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        openIncoming(intent, false)
    }

    private fun displayName(uri: android.net.Uri): String {
        var raw: String? = null
        try {
            contentResolver.query(
                uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null
            )?.use { c ->
                if (c.moveToFirst()) raw = c.getString(0)
            }
        } catch (e: Exception) {
        }
        val full: String = raw ?: uri.lastPathSegment?.substringAfterLast('/') ?: "script"
        val base = if (full.contains('.')) full.substringBeforeLast('.') else full
        return base.trim().ifEmpty { "script" }
    }

    private fun openIncoming(i: Intent?, fromCreate: Boolean) {
        if (i == null || i.action != Intent.ACTION_VIEW) return
        val uri = i.data ?: return
        i.action = null
        val raw = try {
            contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (e: Exception) {
            null
        }
        if (raw == null) {
            Toast.makeText(this, "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
            return
        }
        if (raw.length > 2000000) {
            Toast.makeText(this, "Файл слишком большой", Toast.LENGTH_LONG).show()
            return
        }
        if (raw.contains('\u0000')) {
            Toast.makeText(this, "Это не файл скрипта", Toast.LENGTH_LONG).show()
            return
        }
        val (text, inside) = ScriptIO.parse(raw)
        var name = displayName(uri)
        // Telegram отдаёт вместо названия номер из своего кэша, например 4_5875224019195668842
        if (ScriptIO.isCacheName(name)) name = inside ?: ""
        draftLoaded = null
        Draft.clear(this)
        loadedName = null
        if (fromCreate && Store.names(this).isNotEmpty()) {
            // выпадающий список сам выставит выбор чуть позже, поэтому отдаём текст через черновик
            Theme.draftText = text
            Theme.draftName = name
            Theme.draftAt = System.currentTimeMillis()
        } else {
            nameEdit.setText(name)
            scriptEdit.setText(text)
        }
        val msg = if (name.isEmpty()) "Telegram не передал название, впишите его сами" else "Открыт файл: $name"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
    
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        ScriptIO.handleResult(this, scriptEdit, requestCode, resultCode, data)
    }

    override fun onResume() {
        super.onResume()
        AutoService.ensure(this)
        if (Theme.cur.id != shownTheme || Store.names(this) != names) {
            Theme.draftText = scriptEdit.text.toString()
            Theme.draftName = nameEdit.text.toString()
            draftLoaded = loadedName
            Theme.draftAt = System.currentTimeMillis()
            recreate()
            return
        }
        showLog()
        editor.rehighlight()
        getSharedPreferences("autoclicker", MODE_PRIVATE).registerOnSharedPreferenceChangeListener(logListener)
    }

    private val logListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == "log") showLog()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) Draft.clear(this)
    }

    override fun onPause() {
        super.onPause()
        if (!isFinishing) {
            val dt = scriptEdit.text.toString()
            val dn = nameEdit.text.toString()
            if (dt.isBlank() || dt == sample || dt == Store.load(this, dn)) {
                Draft.clear(this)
            } else {
                Draft.save(this, dn, dt, loadedName)
            }
        }
        getSharedPreferences("autoclicker", MODE_PRIVATE).unregisterOnSharedPreferenceChangeListener(logListener)
    }

    private fun showLog() {
        val s = Store.log(this)
        logView.text = if (s.isEmpty()) "(пусто)" else s
    }

    private fun refresh(select: String?) {
        names = Store.names(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)
        val i = names.indexOf(select ?: Store.active(this))
        if (i >= 0) spinner.setSelection(i)
    }

    private fun check(): Boolean {
        return try {
            val prog = Parser(Lexer(scriptEdit.text.toString()).lex()).parseProgram()
            Store.addLog(this, "Проверка: ошибок нет (команд верхнего уровня: ${prog.size})")
            true
        } catch (e: ScriptError) {
            Store.addLog(this, "Ошибка, строка ${e.line}: ${e.message}")
            false
        } finally {
            showLog()
        }
    }

    private fun save() {
        val n = nameEdit.text.toString().trim()
        if (n.isEmpty()) {
            Toast.makeText(this, "Введите имя скрипта", Toast.LENGTH_SHORT).show()
            return
        }
        if (n != loadedName && Store.names(this).contains(n)) {
            android.app.AlertDialog.Builder(this)
                .setTitle("Скрипт уже существует")
                .setMessage("Скрипт с именем «$n» уже существует. Вы уверены, что хотите сохранить? Данные старого скрипта будут потеряны безвозвратно.")
                .setNegativeButton("Отменить", null)
                .setPositiveButton("Перезаписать") { _, _ -> doSave(n) }
                .show()
            return
        }
        doSave(n)
    }

    private fun doSave(n: String) {
        Store.save(this, n, scriptEdit.text.toString())
        Draft.clear(this)
        Store.setActive(this, n)
        loadedName = n
        refresh(n)
        check()
        Toast.makeText(this, "Сохранено", Toast.LENGTH_SHORT).show()
    }

    private fun delete() {
        // удаляем только тот скрипт, который реально открыт; поле имени не важно
        val n = loadedName?.takeIf { Store.names(this).contains(it) }
        if (n == null && nameEdit.text.isBlank() && scriptEdit.text.isBlank()) return
        android.app.AlertDialog.Builder(this)
            .setTitle(if (n != null) "Удалить скрипт?" else "Очистить поля?")
            .setMessage(
                if (n != null) "Скрипт «$n» будет удалён безвозвратно."
                else "Этот скрипт ещё не сохранён. Сохранённые скрипты не пострадают."
            )
            .setNegativeButton("Отмена", null)
            .setPositiveButton(if (n != null) "Удалить" else "Очистить") { _, _ -> doDelete(n) }
            .show()
    }

    private fun doDelete(n: String?) {
        if (n != null) Store.delete(this, n)
        Draft.clear(this)
        loadedName = null
        nameEdit.setText("")
        scriptEdit.setText("")
        if (n != null) refresh(null)
    }
}
