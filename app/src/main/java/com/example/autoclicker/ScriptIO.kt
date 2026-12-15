package com.example.autoclicker

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast

object ScriptIO {
    fun copy(act: Activity, text: String) {
        if (text.isBlank()) {
            Toast.makeText(act, "Скрипт пустой", Toast.LENGTH_SHORT).show()
            return
        }
        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("script", text))
        Toast.makeText(act, "Скрипт скопирован", Toast.LENGTH_SHORT).show()
    }

    fun export(act: Activity, text: String, defaultName: String) {
        if (text.isBlank()) {
            Toast.makeText(act, "Скрипт пустой", Toast.LENGTH_SHORT).show()
            return
        }
        val d = act.resources.displayMetrics.density
        val input = EditText(act)
        input.setSingleLine(true)
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.hint = "Название файла"
        input.setText(if (defaultName.isBlank()) "script" else defaultName)
        input.setSelection(input.text.length)
        val box = FrameLayout(act)
        box.setPadding((20 * d).toInt(), (8 * d).toInt(), (20 * d).toInt(), 0)
        box.addView(input)

        AlertDialog.Builder(act)
            .setTitle("Сохранить скрипт")
            .setMessage("Файл .txt будет сохранён в «Загрузки».")
            .setView(box)
            .setNegativeButton("Отмена", null)
            .setNeutralButton("Поделиться") { _, _ -> share(act, text, input.text.toString()) }
            .setPositiveButton("Сохранить") { _, _ -> save(act, text, input.text.toString()) }
            .show()
    }

    const val REQ_OPEN = 4711

    private fun normalize(t: String): String =
        t.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF")

    fun insertAtCursor(edit: EditText, text: String) {
        val e = edit.text
        val a = edit.selectionStart
        val b = edit.selectionEnd
        if (a < 0 || b < 0) {
            e.append(text)
        } else {
            e.replace(minOf(a, b), maxOf(a, b), text)
        }
    }

    fun importMenu(act: Activity, edit: EditText) {
        AlertDialog.Builder(act)
            .setTitle("Вставить скрипт")
            .setItems(arrayOf("Из буфера обмена", "Из файла…")) { _, which ->
                if (which == 0) pasteClipboard(act, edit) else pickFile(act)
            }
            .show()
    }

    private fun pasteClipboard(act: Activity, edit: EditText) {
        val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val clip = cm.primaryClip
        val text = if (clip != null && clip.itemCount > 0) clip.getItemAt(0).coerceToText(act).toString() else ""
        if (text.isEmpty()) {
            Toast.makeText(act, "Буфер обмена пуст", Toast.LENGTH_SHORT).show()
            return
        }
        insertAtCursor(edit, normalize(text))
        Toast.makeText(act, "Вставлено строк: ${text.count { it == '\n' } + 1}", Toast.LENGTH_SHORT).show()
    }

    private fun pickFile(act: Activity) {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
        i.addCategory(Intent.CATEGORY_OPENABLE)
        i.type = "*/*"
        act.startActivityForResult(i, REQ_OPEN)
    }

    fun handleResult(act: Activity, edit: EditText, requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != REQ_OPEN || resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return
        val text = try {
            act.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        } catch (e: Exception) {
            null
        }
        if (text == null) {
            Toast.makeText(act, "Не удалось прочитать файл", Toast.LENGTH_LONG).show()
            return
        }
        if (text.length > 2000000) {
            Toast.makeText(act, "Файл слишком большой", Toast.LENGTH_LONG).show()
            return
        }
        insertAtCursor(edit, normalize(text))
        Toast.makeText(act, "Вставлено из файла", Toast.LENGTH_SHORT).show()
    }

    private fun cleanName(raw: String): String {
        val n = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").trim('.', ' ')
        return if (n.isEmpty()) "script" else n
    }

    private fun save(act: Activity, text: String, raw: String) {
        val file = cleanName(raw) + ".txt"
        try {
            val values = ContentValues()
            values.put(MediaStore.Downloads.DISPLAY_NAME, file)
            values.put(MediaStore.Downloads.MIME_TYPE, "text/plain")
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            val uri = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("не удалось создать файл")
            act.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
            Toast.makeText(act, "Сохранено в «Загрузки»: $file", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(act, "Не удалось сохранить: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun share(act: Activity, text: String, raw: String) {
        val send = Intent(Intent.ACTION_SEND)
        send.type = "text/plain"
        send.putExtra(Intent.EXTRA_SUBJECT, cleanName(raw))
        send.putExtra(Intent.EXTRA_TEXT, text)
        act.startActivity(Intent.createChooser(send, "Поделиться скриптом"))
    }
}
