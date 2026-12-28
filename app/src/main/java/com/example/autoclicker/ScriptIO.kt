package com.example.autoclicker

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentProvider
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.Toast
import java.io.File
import java.io.FileNotFoundException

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
            .setMessage("Файл .macro будет сохранён в «Загрузки».")
            .setView(box)
            .setNegativeButton("Отмена", null)
            .setNeutralButton("Поделиться") { _, _ -> share(act, text, input.text.toString()) }
            .setPositiveButton("Сохранить") { _, _ -> save(act, text, input.text.toString()) }
            .show()
    }

    const val REQ_OPEN = 4711

    private fun normalize(t: String): String =
        t.replace("\r\n", "\n").replace('\r', '\n').removePrefix("\uFEFF")

    private const val NAME_TAG = "// @name: "

    // текст скрипта без служебной строки и название из неё (если есть)
    fun parse(raw: String): Pair<String, String?> {
        val t = normalize(raw)
        if (!t.startsWith(NAME_TAG)) return t to null
        val name = t.substringBefore('\n').removePrefix(NAME_TAG).trim()
        return t.substringAfter('\n', "") to name.ifEmpty { null }
    }

    fun isCacheName(name: String): Boolean =
        name.matches(Regex("-?\\d+_-?\\d+( ?\\(\\d+\\))?"))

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
        insertAtCursor(edit, parse(text).first)
        Toast.makeText(act, "Вставлено из файла", Toast.LENGTH_SHORT).show()
    }

    private fun cleanName(raw: String): String {
        val n = raw.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").trim('.', ' ')
        return if (n.isEmpty()) "script" else n
    }

    private fun save(act: Activity, text: String, raw: String) {
        val name = cleanName(raw)
        val file = "$name.macro"
        try {
            val values = ContentValues()
            values.put(MediaStore.Downloads.DISPLAY_NAME, file)
            values.put(MediaStore.Downloads.MIME_TYPE, "application/octet-stream")
            values.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            val uri = act.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("не удалось создать файл")
            act.contentResolver.openOutputStream(uri)?.use { it.write((NAME_TAG + name + "\n" + text).toByteArray(Charsets.UTF_8)) }
            Toast.makeText(act, "Сохранено в «Загрузки»: $file", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(act, "Не удалось сохранить: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    private fun share(act: Activity, text: String, raw: String) {
        val name = cleanName(raw)
        try {
            val dir = File(act.cacheDir, "share")
            dir.mkdirs()
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, "$name.macro")
            file.writeText(NAME_TAG + name + "\n" + text, Charsets.UTF_8)
            val uri = Uri.Builder().scheme("content")
                .authority(act.packageName + ".share")
                .appendPath(file.name).build()
            val send = Intent(Intent.ACTION_SEND)
            send.type = "application/octet-stream"
            send.putExtra(Intent.EXTRA_STREAM, uri)
            send.clipData = ClipData.newRawUri(file.name, uri)
            send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            act.startActivity(Intent.createChooser(send, "Поделиться скриптом"))
        } catch (e: Exception) {
            Toast.makeText(act, "Не удалось поделиться: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

// отдаёт другим приложениям только файл из папки share, и только по временному разрешению
class ShareProvider : ContentProvider() {
    private fun file(uri: Uri): File? {
        val ctx = context ?: return null
        val name = uri.lastPathSegment ?: return null
        val f = File(File(ctx.cacheDir, "share"), File(name).name)
        return if (f.isFile) f else null
    }

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "application/octet-stream"

    override fun query(
        uri: Uri, projection: Array<out String>?, selection: String?,
        selectionArgs: Array<out String>?, sortOrder: String?
    ): Cursor? {
        val f = file(uri) ?: return null
        val cols: Array<String> = projection?.map { it }?.toTypedArray()
            ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        cursor.addRow(cols.map<String, Any?> {
            when (it) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        })
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val f = file(uri) ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(
        uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?
    ): Int = 0
}
