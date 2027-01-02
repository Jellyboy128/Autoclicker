package com.example.autoclicker

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

// Папки картинок: Documents/Autoclicker/<имя скрипта>/ и общая _Трофеи
object ImageStore {
    const val INBOX = "_Трофеи"
    const val TEMP = "_Временные"
    const val SOUNDS = "_Звуки"
    private const val ROOT = "Autoclicker"

    private fun p(c: Context) = c.getSharedPreferences("autoclicker", Context.MODE_PRIVATE)

    fun clean(name: String): String =
        name.replace(Regex("[\\\\/:*?\"<>|\\n]"), "_").trim().trim('.')

    private fun child(c: Context, dir: Uri, name: String): Uri? {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir))
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
        c.contentResolver.query(list, cols, null, null, null)?.use {
            while (it.moveToNext()) {
                if (it.getString(1).equals(name, ignoreCase = true)) {
                    return DocumentsContract.buildDocumentUriUsingTree(dir, it.getString(0))
                }
            }
        }
        return null
    }

    private fun folder(c: Context, parent: Uri, name: String): Uri =
        child(c, parent, name)
            ?: DocumentsContract.createDocument(c.contentResolver, parent, Document.MIME_TYPE_DIR, name)!!

    // null, если папку ещё не выбрали, удалили или отозвали доступ
    fun root(c: Context): Uri? {
        val s = p(c).getString("img_root", null) ?: return null
        val uri = Uri.parse(s)
        return try {
            c.contentResolver.query(uri, arrayOf(Document.COLUMN_DOCUMENT_ID), null, null, null)
                ?.use { if (it.moveToFirst()) uri else null }
        } catch (e: Exception) {
            null
        }
    }

    fun setTree(c: Context, tree: Uri) {
        c.contentResolver.takePersistableUriPermission(
            tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        val id = DocumentsContract.getTreeDocumentId(tree)
        val picked = DocumentsContract.buildDocumentUriUsingTree(tree, id)
        val own = id.substringAfterLast('/').substringAfterLast(':').equals(ROOT, ignoreCase = true)
        val root = if (own) picked else folder(c, picked, ROOT)
        folder(c, root, INBOX)
        folder(c, root, SOUNDS)
        p(c).edit().putString("img_root", root.toString()).apply()
    }

    // звук по имени, с расширением или без него
    fun sound(c: Context, name: String): Uri? {
        val r = root(c) ?: return null
        val d = folder(c, r, SOUNDS) // создаётся, если Autoclicker выбрали раньше
        val file = children(c, d).firstOrNull { (n, isDir) ->
            !isDir && (n.equals(name, true) || n.substringBeforeLast('.').equals(name, true))
        } ?: return null
        return child(c, d, file.first)
    }

    fun exists(c: Context, dir: String, name: String): Boolean {
        val r = root(c) ?: return false
        val d = child(c, r, clean(dir)) ?: return false
        val p = name.split('/')
        return walk(c, d, p.dropLast(1) + "${p.last()}.png") != null
    }

    fun load(c: Context, dir: String, name: String): Bitmap? {
        val r = root(c) ?: return null
        val d = child(c, r, clean(dir)) ?: return null
        val file = child(c, d, "$name.png") ?: return null
        val opts = BitmapFactory.Options()
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        return c.contentResolver.openInputStream(file)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    private fun parts(path: String): List<String> {
        val p = path.trim('/').split('/').map { clean(it) }
        require(p.all { it.isNotEmpty() }) { "неверный путь «$path»" }
        return p
    }

    private fun children(c: Context, dir: Uri): List<Pair<String, Boolean>> {
        val list = DocumentsContract.buildChildDocumentsUriUsingTree(dir, DocumentsContract.getDocumentId(dir))
        val cols = arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE)
        val out = ArrayList<Pair<String, Boolean>>()
        c.contentResolver.query(list, cols, null, null, null)?.use {
            while (it.moveToNext()) out.add(it.getString(0) to (it.getString(1) == Document.MIME_TYPE_DIR))
        }
        return out.sortedBy { it.first }
    }

    private fun walk(c: Context, from: Uri, names: List<String>): Uri? =
        names.fold(from as Uri?) { d, n -> d?.let { child(c, it, n) } }

    // сначала сама папка, потом подпапки по уровням
    private fun deep(c: Context, top: Uri, file: String): Uri? {
        val queue = ArrayDeque(listOf(top))
        while (queue.isNotEmpty()) {
            val d = queue.removeFirst()
            child(c, d, file)?.let { return it }
            for ((n, isDir) in children(c, d)) if (isDir) child(c, d, n)?.let { queue.add(it) }
        }
        return null
    }

    private fun locate(c: Context, script: String, path: String): Uri? {
        val r = root(c) ?: return null
        val p = parts(path)
        val file = p.last() + ".png"
        for (top in listOf(clean(script), INBOX)) {
            val base = child(c, r, top) ?: continue
            val found = if (p.size == 1) deep(c, base, file) else walk(c, base, p.dropLast(1) + file)
            if (found != null) return found
        }
        return null
    }

    fun lookup(c: Context, script: String, path: String): Bitmap? {
        val file = locate(c, script, path) ?: return null
        val opts = BitmapFactory.Options()
        opts.inPreferredConfig = Bitmap.Config.ARGB_8888
        return c.contentResolver.openInputStream(file)?.use { BitmapFactory.decodeStream(it, null, opts) }
    }

    fun list(c: Context, script: String, path: String): List<String> {
        val r = root(c) ?: return emptyList()
        val d = walk(c, r, listOf(clean(script)) + parts(path)) ?: return emptyList()
        return children(c, d).filter { !it.second && it.first.endsWith(".png", true) }.map { it.first.dropLast(4) }
    }

    fun put(c: Context, script: String, path: String, bmp: Bitmap) {
        require(clean(script).isNotEmpty()) { "сначала сохраните скрипт под именем" }
        val p = parts(path)
        val dir = p.dropLast(1).fold(folder(c, root(c)!!, clean(script))) { d, n -> folder(c, d, n) }
        val file = child(c, dir, "${p.last()}.png")
            ?: DocumentsContract.createDocument(c.contentResolver, dir, "image/png", "${p.last()}.png")!!
        c.contentResolver.openOutputStream(file, "wt")!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    // только внутри папки своего скрипта
    private fun own(c: Context, script: String, path: String): Uri? {
        val r = root(c) ?: return null
        val p = parts(path)
        val base = child(c, r, clean(script)) ?: return null
        if (path.endsWith("/")) return walk(c, base, p)
        val file = p.last() + ".png"
        return if (p.size == 1) deep(c, base, file) else walk(c, base, p.dropLast(1) + file)
    }

    fun move(c: Context, script: String, from: String, to: String) {
        val src = own(c, script, from) ?: throw IllegalArgumentException("нет картинки «$from»")
        val bmp = c.contentResolver.openInputStream(src)!!.use { BitmapFactory.decodeStream(it) }
        put(c, script, to, bmp)
        val dst = walk(c, root(c)!!, listOf(clean(script)) + parts(to).dropLast(1) + "${parts(to).last()}.png")
        if (dst != src) DocumentsContract.deleteDocument(c.contentResolver, src)
    }

    fun delete(c: Context, script: String, path: String) {
        val target = own(c, script, path) ?: return
        DocumentsContract.deleteDocument(c.contentResolver, target)
    }

    fun clearTemp(c: Context) {
        val r = root(c) ?: return
        val dir = child(c, r, TEMP) ?: return
        DocumentsContract.deleteDocument(c.contentResolver, dir)
    }

    fun save(c: Context, dir: String, name: String, bmp: Bitmap) {
        val p = name.split('/')
        val d = p.dropLast(1).fold(folder(c, root(c)!!, clean(dir))) { at, n -> folder(c, at, n) }
        val file = child(c, d, "${p.last()}.png")
            ?: DocumentsContract.createDocument(c.contentResolver, d, "image/png", "${p.last()}.png")!!
        c.contentResolver.openOutputStream(file, "wt")!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}

class FolderActivity : Activity() {
    companion object {
        var onDone: (() -> Unit)? = null
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        i.putExtra(
            DocumentsContract.EXTRA_INITIAL_URI,
            DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:Documents")
        )
        startActivityForResult(i, 1)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val tree = data?.data
        if (resultCode == RESULT_OK && tree != null) {
            try {
                ImageStore.setTree(this, tree)
            } catch (e: Exception) {
                Toast.makeText(this, "Не удалось открыть эту папку", Toast.LENGTH_LONG).show()
            }
        }
        finish()
    }

    override fun onDestroy() {
        super.onDestroy()
        if (isFinishing) {
            onDone?.invoke()
            onDone = null
        }
    }
}

// Окно сохранения выделенных областей поверх замороженного экрана
class ImageSavePanel(
    private val ctx: Context,
    private val wm: WindowManager,
    private val frame: FrameLayout,
    private val crops: List<Bitmap>
) {
    private val d = ctx.resources.displayMetrics.density
    private fun dp(v: Int) = (v * d).toInt()
    private val dark get() = Color.parseColor("#01579B")

    fun show() {
        if (ImageStore.root(ctx) != null) {
            build()
            return
        }
        Toast.makeText(ctx, "Один раз выберите папку «Документы»", Toast.LENGTH_LONG).show()
        frame.visibility = View.GONE
        FolderActivity.onDone = {
            frame.visibility = View.VISIBLE
            if (ImageStore.root(ctx) != null) build()
        }
        ctx.startActivity(Intent(ctx, FolderActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    // клавиатура появляется только в окне с фокусом
    private fun focusable(on: Boolean) {
        val lp = frame.layoutParams as WindowManager.LayoutParams
        lp.flags = if (on) {
            lp.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv()
        } else {
            lp.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
        }
        wm.updateViewLayout(frame, lp)
    }

    private fun text(s: String): TextView {
        val t = TextView(ctx)
        t.text = s
        t.setTextColor(dark)
        t.textSize = 14f
        return t
    }

    private fun button(s: String, onClick: () -> Unit): TextView {
        val b = text(s)
        b.setPadding(dp(16), dp(10), dp(16), dp(10))
        b.setBackgroundColor(Color.parseColor("#81D4FA"))
        b.setOnClickListener { onClick() }
        return b
    }

    private fun build() {
        val shade = FrameLayout(ctx)
        shade.setBackgroundColor(Color.parseColor("#99000000"))
        shade.isClickable = true

        val card = LinearLayout(ctx)
        card.orientation = LinearLayout.VERTICAL
        card.setPadding(dp(14), dp(14), dp(14), dp(14))
        val bg = GradientDrawable()
        bg.setColor(Color.parseColor("#B3E5FC"))
        bg.cornerRadius = dp(16).toFloat()
        card.background = bg

        val list = LinearLayout(ctx)
        list.orientation = LinearLayout.VERTICAL

        val names = ArrayList<EditText>()
        for ((i, crop) in crops.withIndex()) {
            val row = LinearLayout(ctx)
            row.gravity = Gravity.CENTER_VERTICAL
            val img = ImageView(ctx)
            img.setImageBitmap(crop)
            row.addView(img, LinearLayout.LayoutParams(dp(56), dp(56)))
            val e = EditText(ctx)
            e.setSingleLine(true)
            e.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            e.setTextColor(dark)
            e.setText("img${i + 1}")
            e.setSelectAllOnFocus(true)
            val ep = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            ep.leftMargin = dp(8)
            row.addView(e, ep)
            names.add(e)
            list.addView(row)
        }

        list.addView(text("Куда сохранить:"))
        val group = RadioGroup(ctx)
        val dirs = listOf(ImageStore.INBOX) + Store.names(ctx)
        val active = Store.active(ctx)
        for ((i, dir) in dirs.withIndex()) {
            val r = RadioButton(ctx)
            r.id = i + 1
            r.text = if (i == 0) "$dir (общая)" else dir
            r.setTextColor(dark)
            group.addView(r)
        }
        group.check(dirs.indexOf(active).coerceAtLeast(0) + 1)
        list.addView(group)

        val scroll = ScrollView(ctx)
        scroll.addView(list)
        val maxH = (ctx.resources.displayMetrics.heightPixels * 0.4f).toInt()
        val want = dp(64) * crops.size + dp(40) * (dirs.size + 1)
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, minOf(want, maxH)))

        fun close() {
            val imm = ctx.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(frame.windowToken, 0)
            frame.removeView(shade)
            focusable(false)
        }

        var confirmed = ""

        fun saveImages() {
            val dir = dirs[group.checkedRadioButtonId - 1]
            // «/» в имени означает подпапку: _Шрифты/5
            val list2 = names.map { e ->
                e.text.toString().split('/').map { ImageStore.clean(it) }.filter { it.isNotEmpty() }.joinToString("/")
            }
            val key = dir + list2.joinToString("/")
            try {
                if (list2.any { it.isEmpty() } || list2.map { it.lowercase() }.toSet().size != list2.size) {
                    Toast.makeText(ctx, "Имена должны быть заполнены и не повторяться", Toast.LENGTH_SHORT).show()
                } else if (key != confirmed && list2.any { ImageStore.exists(ctx, dir, it) }) {
                    confirmed = key
                    Toast.makeText(ctx, "Такое имя уже есть. Нажмите ещё раз, чтобы заменить", Toast.LENGTH_LONG).show()
                } else {
                    for ((i, n) in list2.withIndex()) ImageStore.save(ctx, dir, n, crops[i])
                    val where = "Documents/Autoclicker/" + ImageStore.clean(dir)
                    Store.addLog(ctx, "Картинки сохранены в $where: " + list2.joinToString(", "))
                    Toast.makeText(ctx, "Сохранено: $where", Toast.LENGTH_SHORT).show()
                    close()
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "Не удалось сохранить: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }

        // имя вида 1507 или золото/1507: картинка режется на образцы цифр для readNumber
        fun cutDigits() {
            val dir = dirs[group.checkedRadioButtonId - 1]
            try {
                val jobs = names.mapIndexedNotNull { i, e ->
                    val parts = e.text.toString().trim().split('/').map { ImageStore.clean(it) }
                    val number = parts.last()
                    if (number.isEmpty() || number.any { it !in '0'..'9' }) null
                    else Triple(i, parts.dropLast(1).filter { it.isNotEmpty() && it != "_Шрифты" }, number)
                }
                if (jobs.isEmpty()) {
                    Toast.makeText(ctx, "Напишите в имени число, которое на картинке, например 1507", Toast.LENGTH_LONG).show()
                } else if (dir == ImageStore.INBOX) {
                    Toast.makeText(ctx, "Для цифр выберите папку скрипта, а не общую", Toast.LENGTH_LONG).show()
                } else {
                    val done = ArrayList<String>()
                    var failed = ""
                    var folder = "_Шрифты"
                    for ((i, font, number) in jobs) {
                        val pieces = DigitCut.cut(crops[i], number.length)
                        if (pieces == null) {
                            failed = number
                            continue
                        }
                        folder = (listOf("_Шрифты") + font.ifEmpty { listOf("основной") }).joinToString("/")
                        for ((k, piece) in pieces.withIndex()) ImageStore.save(ctx, dir, "$folder/${number[k]}", piece)
                        done.add(number)
                    }
                    if (failed.isNotEmpty()) {
                        Toast.makeText(ctx, "Не смог разделить «$failed» на цифры. Обведите число плотнее, на ровном фоне", Toast.LENGTH_LONG).show()
                    } else {
                        val missing = ('0'..'9').filter { !ImageStore.exists(ctx, dir, "$folder/$it") }
                        val rest = if (missing.isEmpty()) "Все цифры есть" else "Ещё нет: " + missing.joinToString(" ")
                        Store.addLog(ctx, "Образцы цифр из " + done.joinToString(", ") + ". " + rest)
                        Toast.makeText(ctx, "Нарезано. $rest", Toast.LENGTH_LONG).show()
                        close()
                    }
                }
            } catch (e: Exception) {
                Toast.makeText(ctx, "Не удалось сохранить: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }
        // кружок «резать на цифры»: нажали — включено, ещё раз — выключено
        var cutting = false
        val cutMode = RadioButton(ctx)
        cutMode.text = "Порезать на цифры"
        cutMode.setTextColor(dark)
        cutMode.setOnClickListener {
            cutting = !cutting
            cutMode.isChecked = cutting
        }
        card.addView(cutMode)

        val buttons = LinearLayout(ctx)
        buttons.gravity = Gravity.END or Gravity.CENTER_VERTICAL
        buttons.addView(button("Отмена") { close() })
        val ok = IconButton(ctx, IconButton.SAVE)
        ok.setOnClickListener { if (cutting) cutDigits() else saveImages() }
        val okp = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        okp.leftMargin = dp(8)
        buttons.addView(ok, okp)
        card.addView(buttons)

        val cp = FrameLayout.LayoutParams(dp(320), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        cp.topMargin = dp(48)
        shade.addView(card, cp)
        frame.addView(shade)
        focusable(true)
    }
}
