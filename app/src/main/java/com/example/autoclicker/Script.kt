package com.example.autoclicker

class ScriptError(var line: Int, message: String) : Exception(message)
class StopSignal : RuntimeException(null, null, false, false)
class BreakSignal : RuntimeException(null, null, false, false)

// один палец внутри Multitap: когда начать (мс), откуда, куда и сколько держать
class Finger(val start: Long, val x1: Int, val y1: Int, val x2: Int, val y2: Int, val ms: Long)

// палец, который остаётся на экране, пока выполняется Combo
interface Pen {
    fun move(x: Int, y: Int, ms: Long)
}

// loop = true: это ветка с repeat/while, пальца у неё нет, пока она сама не нажмёт
class Job(val start: Long, val x: Int, val y: Int, val loop: Boolean = false, val run: (Pen) -> Unit)

interface Env {
    fun combo(job: Job)
    fun combos(jobs: List<Job>, totalMs: Long)
    fun multi(fingers: List<Finger>, totalMs: Long)
    fun click(x: Int, y: Int)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long)
    fun sleep(ms: Long)
    fun pixel(x: Int, y: Int): String
    fun find(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray?
    fun findAll(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Array<IntArray?>
    fun findImage(name: String, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray?
    fun readNumber(font: String, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Int
    fun capture(name: String, x1: Int, y1: Int, x2: Int, y2: Int, keep: Boolean)
    fun exists(path: String): Boolean
    fun saveImage(from: String, to: String)
    fun moveImage(from: String, to: String)
    fun deleteImage(path: String)
    fun memPut(name: String, value: String?)
    fun memGet(name: String): String?
    fun memClear()
    fun log(msg: String)
    fun vibrate(ms: Long)
    fun signal(text: String)
    fun beep(name: String?)
    fun setShotRate(perSec: Int)
    fun snap()
}

class Pt(val x: Int, val y: Int)
class WindowStmt(line: Int, val spec: WindowSpec) : Stmt(line)

enum class T { IDENT, NUM, STR, SYM, EOF }
class Tok(val type: T, val text: String, val line: Int)

class Lexer(private val s: String) {
    private fun isQuote(c: Char) = c == '"' || c == '\u201C' || c == '\u201D'

    fun lex(): List<Tok> {
        val out = ArrayList<Tok>()
        var i = 0
        var line = 1
        while (i < s.length) {
            val c = s[i]
            when {
                c == '\n' -> { line++; i++ }
                c.isWhitespace() -> i++
                c == '/' && i + 1 < s.length && s[i + 1] == '/' -> {
                    while (i < s.length && s[i] != '\n') i++
                }
                c.isDigit() || (c == '-' && i + 1 < s.length && s[i + 1].isDigit() &&
                    (out.isEmpty() || (out.last().type == T.SYM && out.last().text != ")"))) -> {
                    val st = i
                    i++
                    while (i < s.length && s[i].isDigit()) i++
                    out.add(Tok(T.NUM, s.substring(st, i), line))
                }
                c.isLetter() || c == '_' -> {
                    val st = i
                    while (i < s.length && (s[i].isLetterOrDigit() || s[i] == '_')) i++
                    out.add(Tok(T.IDENT, s.substring(st, i), line))
                }
                isQuote(c) -> {
                    i++
                    val st = i
                    while (i < s.length && !isQuote(s[i]) && s[i] != '\n') i++
                    if (i >= s.length || !isQuote(s[i])) throw ScriptError(line, "Не закрыта кавычка")
                    out.add(Tok(T.STR, s.substring(st, i), line))
                    i++
                }
                else -> {
                    val two = if (i + 1 < s.length) s.substring(i, i + 2) else ""
                        if (two == "==" || two == "!=" || two == "&&" || two == "||" || two == "<=" || two == ">=") {
                        out.add(Tok(T.SYM, two, line))
                        i += 2
                    } else if ("(){};,!<>+-*/%".indexOf(c) >= 0) {
                        out.add(Tok(T.SYM, c.toString(), line))
                        i++
                    } else {
                        val hint = when (c) {
                            '=' -> "Одиночный «=» не используется. Для сравнения пишите «==»"
                            '&' -> "Одиночный «&» не используется. «И» пишется как «&&»"
                            '|' -> "Одиночный «|» не используется. «Или» пишется как «||»"
                            else -> "Неизвестный символ «$c»"
                        }
                        throw ScriptError(line, hint)
                    }
                }
            }
        }
        out.add(Tok(T.EOF, "", line))
        return out
    }
}

sealed class Expr(val line: Int)
class Num(line: Int, val v: Int) : Expr(line)
class Str(line: Int, val s: String) : Expr(line)
class Var(line: Int, val name: String) : Expr(line)
class Not(line: Int, val e: Expr) : Expr(line)
class Bin(line: Int, val op: String, val l: Expr, val r: Expr) : Expr(line)
class Func(line: Int, val name: String, val args: List<Expr>) : Expr(line)

sealed class Stmt(val line: Int)
class Call(line: Int, val name: String, val args: List<Expr>) : Stmt(line)
class Repeat(line: Int, val count: Expr?, val body: List<Stmt>, val timeMs: Expr? = null) : Stmt(line)
class Timed(line: Int, val ms: Expr, val mode: String, val body: List<Stmt>) : Stmt(line)
class While(line: Int, val cond: Expr, val body: List<Stmt>) : Stmt(line)
class If(line: Int, val cond: Expr, val then: List<Stmt>, val els: List<Stmt>) : Stmt(line)
class Multi(line: Int, val body: List<Stmt>) : Stmt(line)
class Combo(line: Int, val args: List<Expr>, val body: List<Stmt>) : Stmt(line)
class PointDef(line: Int, val name: String, val x: Expr, val y: Expr) : Stmt(line)
class ColorDef(line: Int, val name: String, val value: Expr) : Stmt(line)
class Storage(line: Int, val ops: List<Call>) : Stmt(line)
class SetStmt(line: Int, val name: String, val value: Expr) : Stmt(line)
class FuncDef(line: Int, val name: String, val body: List<Stmt>) : Stmt(line)
class Invoke(line: Int, val name: String) : Stmt(line)

class Parser(private val toks: List<Tok>) {
    private var p = 0
    private var depth = 0
    private var header = true
    private var inCombo = false
    private var inMulti = false

    // имена своих функций собираются заранее: вызывать можно и до описания
    private val userFuncs: Set<String> = toks.indices.filter {
        it + 1 < toks.size && toks[it].type == T.IDENT && toks[it].text.lowercase() == "func" && toks[it + 1].type == T.IDENT
    }.map { toks[it + 1].text.lowercase() }.toSet()
    private val defined = HashSet<String>()

    private fun peek(): Tok = toks[p]
    private fun next(): Tok {
        val t = toks[p]
        if (t.type != T.EOF) {
            p++
            lastLine = t.line
        }
        return t
    }
    private fun isSym(s: String) = peek().type == T.SYM && peek().text == s
    private fun isWord(w: String) = peek().type == T.IDENT && peek().text.lowercase() == w
    private var lastLine = 1

    private fun expectSym(s: String) {
        if (!isSym(s)) {
            val bad = peek()
            if (s == ")" && bad.line > lastLine) {
                throw ScriptError(lastLine, "Не хватает закрывающей «)» в конце этой строки")
            }
            throw ScriptError(bad.line, missing(s, bad))
        }
        next()
    }

    private var inArgs = 0

    private val knownCommands = setOf("click", "tap", "sleep", "wait", "swipe", "log", "fps", "snap", "capture", "stop", "break", "time", "vibrate", "notify", "beep")
    private val reserved_words = setOf("found", "foundx", "foundy", "foundcolor", "true", "false", "forever")
    private val storageOps = setOf("save", "load", "move", "delete", "clear")
    private val knownFuncs = setOf("pixel", "findcolor", "findimage", "readnumber", "random", "exists")
    private val allNames = listOf(
        "click", "tap", "sleep", "wait", "swipe", "log", "fps", "snap", "capture", "stop", "break", "vibrate", "notify", "beep",
        "window", "multitap", "combo", "if", "else", "repeat", "while", "point", "color", "set", "pixel", "findColor", "findImage", "readNumber", "random", "storage", "exists", "time"
    )

    private fun show(t: Tok): String = if (t.type == T.EOF) "конец скрипта" else "«${t.text}»"

    private fun missing(s: String, t: Tok): String {
        val open = t.type == T.EOF || (t.type == T.SYM && (t.text == "{" || t.text == "}" || t.text == ";"))
        val word = t.type == T.NUM || t.type == T.STR || t.type == T.IDENT
        if (s == ")") {
            if (open) return "Не хватает закрывающей «)»"
            if (word && inArgs > 0) return "Пропущена запятая «,» между аргументами (перед ${show(t)})"
            if (word) return "Пропущен оператор («&&», «||», «==» и т. п.) перед ${show(t)}"
            return "Ожидалась «)», найдено ${show(t)}"
        }
        return "Ожидалась «$s», найдено ${show(t)}"
    }

    private fun strayMsg(t: Tok): String = when {
        t.type == T.SYM && t.text == ")" -> "Лишняя закрывающая «)»"
        t.type == T.SYM && t.text == "}" -> "Лишняя «}»: у неё нет парной «{»"
        t.type == T.SYM && t.text == "{" -> "Неожиданная «{»: блок должен идти после if, while, repeat или else"
        t.type == T.SYM && t.text == "," -> "Лишняя запятая «,»"
        t.type == T.SYM && t.text == ";" -> "Лишняя «;»"
        t.type == T.NUM || t.type == T.STR ->
            "Здесь ожидалась команда, а найдено ${show(t)}. Возможно, лишний аргумент или пропущена «)» выше"
        else -> "Неожиданно: ${show(t)}"
    }

    private fun lev(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            }
        }
        return d[a.length][b.length]
    }

    private fun unknownName(kind: String, word: String): String {
        val w = word.lowercase()
        var best: String? = null
        var bd = 3
        for (n in allNames) {
            val dd = lev(w, n.lowercase())
            if (dd < bd) {
                bd = dd
                best = n
            }
        }
        val tip = if (best != null && bd <= maxOf(1, w.length / 3)) " Возможно, вы имели в виду «$best»?" else ""
        return "Неизвестная $kind «$word».$tip"
    }

    fun parseProgram(): List<Stmt> {
        val out = ArrayList<Stmt>()
        while (peek().type != T.EOF) {
            val s = parseStmt()
            if (!(s is WindowStmt || s is FuncDef || s is PointDef || s is ColorDef || (s is Call && s.name == "fps"))) header = false
            out.add(s)
        }
        return out
    }

    private fun parseBlock(): List<Stmt> {
        if (!isSym("{")) {
            val bad = peek()
            if (bad.type == T.SYM && bad.text == ")") throw ScriptError(bad.line, "Лишняя закрывающая «)»")
            throw ScriptError(bad.line, "Ожидалась «{» (начало блока), найдено ${show(bad)}")
        }
        val openLine = next().line
        depth++
        val out = ArrayList<Stmt>()
        while (!isSym("}")) {
            if (peek().type == T.EOF) {
                throw ScriptError(openLine, "Не закрыта «{» из этой строки: до конца скрипта нет парной «}»")
            }
            out.add(parseStmt())
        }
        expectSym("}")
        depth--
        return out
    }

    private fun parseArgs(): List<Expr> {
        val args = ArrayList<Expr>()
        inArgs++
        if (!isSym(")")) {
            args.add(parseExpr())
            while (isSym(",")) {
                next()
                args.add(parseExpr())
            }
        }
        expectSym(")")
        inArgs--
        return args
    }

    private fun parseMulti(t: Tok): Stmt {
        if (!isSym("{")) throw ScriptError(t.line, "После «multitap» нужна «{»")
        val openLine = next().line
        val allowed = setOf("click", "tap", "swipe", "sleep", "wait", "combo", "repeat", "while")
        val out = ArrayList<Stmt>()
        inMulti = true
        while (!isSym("}")) {
            val w = peek()
            if (w.type == T.EOF) throw ScriptError(openLine, "Не закрыта «{» у multitap")
            if (w.type == T.IDENT && w.text.lowercase() !in allowed) {
                throw ScriptError(w.line, "Внутри multitap нельзя использовать «${w.text}». Можно только combo, repeat, while, click, tap, swipe, sleep и wait")
            }
            out.add(parseStmt())
        }
        next()
        inMulti = false
        if (isSym(";")) next()
        return Multi(t.line, out)
    }

    private var hasWindow = false

    // одно значение внутри window: число, строка в кавычках или имя
    private fun windowArgs(): List<Tok> {
        expectSym("(")
        val out = ArrayList<Tok>()
        while (!isSym(")")) {
            var t = next()
            if (t.type == T.SYM && t.text == "-" && peek().type == T.NUM) t = Tok(T.NUM, "-" + next().text, t.line)
            if (t.type != T.NUM && t.type != T.STR && t.type != T.IDENT) {
                throw ScriptError(t.line, "Внутри window можно писать только числа, текст в кавычках и имена, а найдено ${show(t)}")
            }
            out.add(t)
            if (isSym(",")) next() else break
        }
        expectSym(")")
        if (isSym(";")) next()
        return out
    }

    private fun parseWindow(w: Tok): Stmt {
        if (depth > 0) throw ScriptError(w.line, "window нельзя ставить внутри других блоков")
        if (hasWindow) throw ScriptError(w.line, "В скрипте может быть только одно окно window")
        hasWindow = true
        val head = windowArgs()
        val spec = WindowSpec(head.getOrNull(0)?.text ?: "Меню", head.getOrNull(1)?.text ?: "")
        if (!isSym("{")) throw ScriptError(w.line, "После window(...) нужна «{»")
        next()
        val used = HashSet<String>()
        while (!isSym("}")) {
            val c = next()
            if (c.type == T.EOF) throw ScriptError(w.line, "Не закрыта «{» у window")
            val cmd = c.text.lowercase()
            val a = windowArgs()
            fun bad(msg: String): Nothing = throw ScriptError(c.line, "$cmd: $msg")
            fun num(i: Int): Int = a.getOrNull(i)?.takeIf { it.type == T.NUM }?.text?.toIntOrNull()
                ?: bad("на месте ${i + 1} нужно число")
            fun str(i: Int): String = a.getOrNull(i)?.text ?: bad("не хватает значения на месте ${i + 1}")
            fun name(): String {
                val t = a.getOrNull(1)?.takeIf { it.type == T.IDENT } ?: bad("вторым нужно имя переменной")
                val n = t.text.lowercase()
                if (n in setOf("found", "foundx", "foundy", "foundcolor", "true", "false", "forever")) bad("имя «$n» занято")
                if (!used.add(n)) bad("переменная «$n» уже используется в этом окне")
                return n
            }
            when (cmd) {
                "size" -> {
                    spec.width = num(0)
                    spec.height = num(1)
                    if (a.size > 2) spec.size = num(2)
                    if (spec.size !in 1..5) bad("размер кнопок от 1 до 5")
                }
                "form" -> {
                    spec.form = num(0)
                    if (spec.form !in 1..5) bad("форма от 1 до 5")
                    if (spec.form == 5) spec.picture = str(1).removeSuffix(".png")
                }
                "columns" -> {
                    spec.columns = num(0)
                    if (spec.columns !in 1..10) bad("от 1 до 10 кнопок в ряду")
                }
                "button" -> {
                    var on = 0
                    var tap = false
                    for (o in a.drop(2)) when (o.text.lowercase()) {
                        "on", "1" -> on = 1
                        "off", "0" -> on = 0
                        "tap" -> tap = true
                        "switch" -> tap = false
                        else -> bad("после имени можно on, off, switch или tap")
                    }
                    spec.items.add(WItem("button", str(0), name(), intArrayOf(if (tap) 0 else on), tap = tap, line = c.line))
                }
                "slider" -> {
                    val min = num(2)
                    val max = num(3)
                    if (min >= max) bad("минимум должен быть меньше максимума")
                    val def = if (a.size > 4) num(4).coerceIn(min, max) else min
                    spec.items.add(WItem("slider", str(0), name(), intArrayOf(min, max, def), line = c.line))
                }
                "select" -> {
                    val options = a.drop(2).map { it.text }
                    if (options.size < 2) bad("нужно хотя бы два варианта")
                    spec.items.add(WItem("select", str(0), name(), intArrayOf(1), options, line = c.line))
                }
                "text" -> {
                    // строки помечаем кавычкой, чтобы отличать их от имён
                    val rest = a.drop(1).map { if (it.type == T.IDENT) it.text.lowercase() else "\"" + it.text }
                    spec.items.add(WItem("text", str(0), extra = rest, line = c.line))
                }
                "logbox" -> spec.items.add(WItem("logbox", nums = intArrayOf(num(0), num(1)), line = c.line))
                else -> throw ScriptError(c.line, "Внутри window нет команды «${c.text}». Есть: size, form, columns, button, slider, select, text, logbox")
            }
        }
        next()
        if (isSym(";")) next()
        for (i in spec.items) {
            if (i.kind == "logbox" && (i.nums[0] > spec.width || i.nums[0] < 1 || i.nums[1] < 1)) {
                throw ScriptError(i.line, "logbox: ширина ${i.nums[0]} не помещается в окно шириной ${spec.width}")
            }
        }
        return WindowStmt(w.line, spec)
    }

    private fun parseStorage(): Stmt {
        if (!isSym("{")) throw ScriptError(peek().line, "После «storage» нужна «{»")
        val open = next().line
        val ops = ArrayList<Call>()
        while (!isSym("}")) {
            val w = next()
            if (w.type == T.EOF) throw ScriptError(open, "Не закрыта «{» у storage")
            val op = w.text.lowercase()
            if (w.type != T.IDENT || op !in storageOps) {
                throw ScriptError(w.line, "Внутри storage можно только save, load, move, delete, clear")
            }
            expectSym("(")
            val args = parseArgs()
            if (isSym(";")) next()
            ops.add(Call(w.line, op, args))
        }
        next()
        if (isSym(";")) next()
        return Storage(open, ops)
    }

    private fun parseStmt(): Stmt {
        val t = next()
        if (t.type == T.EOF) throw ScriptError(t.line, "Неожиданный конец скрипта")
        if (t.type != T.IDENT) throw ScriptError(t.line, strayMsg(t))
        val banned = setOf("click", "tap", "repeat", "while", "multitap", "combo", "snap", "capture", "fps", "storage", "time")
        if (inCombo && t.text.lowercase() in banned) {
            throw ScriptError(t.line, "Внутри combo нельзя использовать «${t.text}»")
        }
        // циклы внутри multitap: что можно писать в их теле (в combo свои правила)
        val inLoop = setOf("click", "tap", "swipe", "sleep", "wait", "combo", "repeat", "while", "if", "set", "log", "break", "stop", "vibrate", "notify", "beep")
        if (inMulti && !inCombo && t.text.lowercase() !in inLoop) {
            throw ScriptError(t.line, "В цикле внутри multitap нельзя использовать «${t.text}»")
        }
        return when (t.text.lowercase()) {
            "func" -> {
                if (depth > 0 || inMulti || inCombo) throw ScriptError(t.line, "func пишется только снаружи всех блоков { }")
                val nt = next()
                if (nt.type != T.IDENT) throw ScriptError(t.line, "func: нужно имя, например func farm { }")
                val name = nt.text.lowercase()
                val taken = allNames.any { it.lowercase() == name } || name in storageOps || name == "func" || name in reserved_words
                if (taken) throw ScriptError(nt.line, "func: имя «${nt.text}» занято, придумайте другое")
                if (!defined.add(name)) throw ScriptError(nt.line, "Функция «${nt.text}» уже есть")
                if (isSym("(")) {
                    next()
                    expectSym(")")
                }
                val body = parseBlock()
                if (isSym(";")) next()
                FuncDef(t.line, name, body)
            }
            "combo" -> {
                expectSym("(")
                val args = parseArgs()
                inCombo = true
                val body = parseBlock()
                inCombo = false
                if (isSym(";")) next()
                Combo(t.line, args, body)
            }
            "repeat" -> {
                expectSym("(")
                var timeMs: Expr? = null
                val count: Expr? = if (isWord("time")) {
                    val tw = next()
                    if (inMulti) throw ScriptError(tw.line, "repeat(time(...)) пока нельзя использовать внутри multitap")
                    expectSym("(")
                    timeMs = parseExpr()
                    expectSym(")")
                    null
                } else if (isWord("forever")) {
                    next()
                    null
                } else {
                    parseExpr()
                }
                expectSym(")")
                Repeat(t.line, count, parseBlock(), timeMs)
            }
            "time" -> {
                expectSym("(")
                val ms = parseExpr()
                var mode = ""
                if (isSym(",")) {
                    next()
                    val m = next()
                    mode = m.text.lowercase()
                    if (mode != "single" && mode != "forever") {
                        throw ScriptError(m.line, "time: после запятой можно только single или forever")
                    }
                }
                expectSym(")")
                val body = parseBlock()
                if (isSym(";")) next()
                Timed(t.line, ms, mode, body)
            }
            "while" -> {
                expectSym("(")
                val c = parseExpr()
                expectSym(")")
                While(t.line, c, parseBlock())
            }
            "if" -> {
                expectSym("(")
                val c = parseExpr()
                expectSym(")")
                val th = parseBlock()
                var el: List<Stmt> = emptyList()
                if (isWord("else")) {
                    next()
                    el = if (isWord("if")) listOf(parseStmt()) else parseBlock()
                }
                If(t.line, c, th, el)
            }
            "multitap" -> parseMulti(t)
            "window" -> parseWindow(t)
            "storage" -> parseStorage()
            "point" -> {
                expectSym("(")
                val nt = next()
                if (nt.type != T.IDENT && nt.type != T.STR) {
                    throw ScriptError(nt.line, "point: сначала имя точки, например point(кнопка, 540, 1200)")
                }
                expectSym(",")
                val px = parseExpr()
                expectSym(",")
                val py = parseExpr()
                expectSym(")")
                if (isSym(";")) next()
                PointDef(t.line, nt.text.lowercase(), px, py)
            }
            "set" -> {
                expectSym("(")
                val sn = next()
                if (sn.type != T.IDENT && sn.type != T.STR) {
                    throw ScriptError(sn.line, "set: сначала имя, например set(n, 0)")
                }
                expectSym(",")
                val sv = parseExpr()
                expectSym(")")
                if (isSym(";")) next()
                SetStmt(t.line, sn.text.lowercase(), sv)
            }
            "color" -> {
                expectSym("(")
                val cn = next()
                if (cn.type != T.IDENT && cn.type != T.STR) {
                    throw ScriptError(cn.line, "color: сначала имя цвета, например color(красный, \"#FF0000\")")
                }
                expectSym(",")
                val cv = parseExpr()
                expectSym(")")
                if (isSym(";")) next()
                ColorDef(t.line, cn.text.lowercase(), cv)
            }
            else -> {
                val cmd = t.text.lowercase()
                if (cmd == "else") {
                    throw ScriptError(t.line, "«else» без «if». Он должен стоять сразу после закрывающей «}» блока if")
                }
                if (cmd in knownFuncs) {
                    throw ScriptError(t.line, "«${t.text}» это функция, а не команда: она возвращает значение. Используйте её в условии, в set(...) или в log(...)")
                }
                if (cmd in storageOps) throw ScriptError(t.line, "«${t.text}» пишется только внутри storage { }")
                if (cmd in userFuncs) {
                    if (inCombo || inMulti) throw ScriptError(t.line, "Свою функцию нельзя вызывать внутри combo и multitap")
                    if (!isSym("(")) throw ScriptError(t.line, "После «${t.text}» нужны «()»")
                    next()
                    expectSym(")")
                    if (isSym(";")) next()
                    return Invoke(t.line, cmd)
                }
                if (cmd !in knownCommands) throw ScriptError(t.line, unknownName("команда", t.text))
                if (!isSym("(")) throw ScriptError(t.line, "После «${t.text}» нужна «(»")
                next()
                val args = parseArgs()
                if (isSym(";")) next()
                val name = t.text.lowercase()
                if (name == "fps" && (depth > 0 || !header)) {
                    throw ScriptError(t.line, "fps() должна стоять в самом начале скрипта")
                }
                Call(t.line, name, args)
            }
        }
    }

    private fun parseExpr(): Expr = parseOr()

    private fun parseOr(): Expr {
        var l = parseAnd()
        while (isSym("||")) {
            val op = next()
            l = Bin(op.line, "||", l, parseAnd())
        }
        return l
    }

    private fun parseAnd(): Expr {
        var l = parseCmp()
        while (isSym("&&")) {
            val op = next()
            l = Bin(op.line, "&&", l, parseCmp())
        }
        return l
    }

    private fun parseCmp(): Expr {
        val l = parseAdd()
        if (isSym("==") || isSym("!=") || isSym("<") || isSym(">") || isSym("<=") || isSym(">=")) {
            val op = next()
            return Bin(op.line, op.text, l, parseAdd())
        }
        return l
    }

    private fun parseAdd(): Expr {
        var l = parseMul()
        while (isSym("+") || isSym("-")) {
            val op = next()
            l = Bin(op.line, op.text, l, parseMul())
        }
        return l
    }

    private fun parseMul(): Expr {
        var l = parseUnary()
        while (isSym("*") || isSym("/") || isSym("%")) {
            val op = next()
            l = Bin(op.line, op.text, l, parseUnary())
        }
        return l
    }

    private fun parseUnary(): Expr {
        if (isSym("-")) {
            val m = next()
            return Bin(m.line, "-", Num(m.line, 0), parseUnary())
        }
        if (isSym("!")) {
            val t = next()
            return Not(t.line, parseUnary())
        }
        return parsePrimary()
    }

    private fun parsePrimary(): Expr {
        val t = next()
        return when (t.type) {
            T.NUM -> Num(t.line, t.text.toIntOrNull() ?: throw ScriptError(t.line, "Слишком большое число"))
            T.STR -> Str(t.line, t.text)
            T.IDENT -> if (isSym("(")) {
                if (t.text.lowercase() !in knownFuncs) throw ScriptError(t.line, unknownName("функция", t.text))
                next()
                Func(t.line, t.text.lowercase(), parseArgs())
            } else {
                if (t.text.lowercase() in knownFuncs) throw ScriptError(t.line, "После «${t.text}» нужна «(»")
                Var(t.line, t.text.lowercase())
            }
            T.SYM -> if (t.text == "(") {
                val e = parseExpr()
                expectSym(")")
                e
            } else {
                throw ScriptError(
                    t.line,
                    if (t.text == ")") "Здесь нужно значение, а найдено «)»: возможно, пустые скобки или лишняя запятая"
                    else "Здесь нужно значение (число, имя или функция), а найдено «${t.text}»"
                )
            }
            T.EOF -> throw ScriptError(t.line, "Неожиданный конец скрипта")
        }
    }
}

class Interpreter(
    private val env: Env,
    // имена общие для всех Combo, а found у каждого свой
    private val points: MutableMap<String, Pt> = java.util.concurrent.ConcurrentHashMap(),
    private val colors: MutableMap<String, String> = java.util.concurrent.ConcurrentHashMap(),
    private val vars: MutableMap<String, Any> = java.util.concurrent.ConcurrentHashMap()
) {
    private var pen: Pen? = null
    private class CR(val ok: Boolean, val pos: IntArray?, val col: String?)

    private var loopDepth = 0
    // когда сработает каждый time; живёт до следующего «Старта»
    private val timers = HashMap<Timed, Long>()
    private fun now(): Long = System.nanoTime() / 1_000_000
    private var foundX = -1
    private var foundY = -1
    private var foundColor = ""
    private val reserved = setOf("found", "foundx", "foundy", "foundcolor", "true", "false", "forever")

    private val funcs = HashMap<String, List<Stmt>>()
    private var callDepth = 0

    private fun invoke(s: Invoke) {
        val body = funcs[s.name] ?: return
        if (callDepth >= 50) throw ScriptError(s.line, "Функция «${s.name}» вызывает саму себя без конца")
        val saved = loopDepth
        loopDepth = 1 // break внутри функции выходит только из неё
        callDepth++
        try {
            exec(body)
        } catch (b: BreakSignal) {
        } finally {
            callDepth--
            loopDepth = saved
        }
    }

    fun runOnce(prog: List<Stmt>) {
        loopDepth = 0
        callDepth = 0
        for (s in prog) if (s is FuncDef) funcs[s.name] = s.body
        for (s in prog) if (s is PointDef || s is ColorDef) execOne(s)
        exec(prog)
    }

    // ---- связь с окном window() ----

    fun initWindow(spec: WindowSpec) {
        for (i in spec.items) {
            if (i.name.isNotEmpty()) vars[i.name] = if (i.kind == "slider") i.nums[2] else i.nums[0]
        }
    }

    fun uiGet(name: String): Int = when (val v = vars[name]) {
        is Int -> v
        is Boolean -> if (v) 1 else 0
        else -> 0
    }

    fun uiSet(name: String, v: Int) = synchronized(points) { store(name, v, 0) }

    fun uiShow(name: String): String = synchronized(points) {
        points[name]?.let { "${it.x}, ${it.y}" } ?: colors[name] ?: vars[name]?.toString() ?: "?"
    }

    private fun exec(list: List<Stmt>) {
        for (s in list) execOne(s)
    }

    private fun timed(s: Timed) {
        val ms = toInt(eval(s.ms), s.line, "time").toLong()
        if (s.mode == "forever" && ms <= 0) throw ScriptError(s.line, "time: для forever нужно время больше 0")
        val t = now()
        var due = timers.getOrPut(s) { t + ms }
        if (t < due) return
        when (s.mode) {
            "single" -> timers[s] = Long.MAX_VALUE
            "forever" -> {
                // пропущенные интервалы не копятся
                while (due <= t) due += ms
                timers[s] = due
            }
        }
        exec(s.body)
    }

    private fun execOne(s: Stmt) {
        if (Thread.interrupted()) throw InterruptedException()
        try {
            when (s) {
                is Call -> call(s)
                is Storage -> for (op in s.ops) storage(op)
                is WindowStmt -> {} // окно открывается при запуске скрипта
                is FuncDef -> {} // выполняется только по вызову
                is Invoke -> invoke(s)
                is Multi -> multi(s)
                is Combo -> env.combo(job(s, 0L))
                is PointDef -> {
                    points[s.name] = Pt(toInt(eval(s.x), s.line, "point"), toInt(eval(s.y), s.line, "point"))
                }
                is ColorDef -> {
                    val cv = eval(s.value)
                    if (cv !is String || !Regex("#[0-9a-fA-F]{6}").matches(cv)) {
                        throw ScriptError(s.line, "color: нужен цвет вида \"#RRGGBB\"")
                    }
                    colors[s.name] = cv
                }
                is SetStmt -> {
                    assign(s.name, eval(s.value), s.line)
                }
                is Repeat -> {
                    val cnt = s.count
                    val n: Int? = if (cnt == null) null else toInt(eval(cnt), s.line, "repeat")
                    val tm = s.timeMs
                    val end: Long? = if (tm == null) null else now() + toInt(eval(tm), s.line, "time")
                    loopDepth++
                    try {
                        var i = 0
                        while ((n == null || i < n) && (end == null || now() < end)) {
                            if (Thread.interrupted()) throw InterruptedException()
                            try {
                                exec(s.body)
                            } catch (b: BreakSignal) {
                                break
                            }
                            i++
                        }
                    } finally {
                        loopDepth--
                    }
                }
                is While -> {
                    loopDepth++
                    try {
                        while (toBool(eval(s.cond), s.line)) {
                            if (Thread.interrupted()) throw InterruptedException()
                            try {
                                exec(s.body)
                            } catch (b: BreakSignal) {
                                break
                            }
                        }
                    } finally {
                        loopDepth--
                    }
                }
                is If -> if (toBool(eval(s.cond), s.line)) exec(s.then) else exec(s.els)
                is Timed -> timed(s)
            }
        } catch (e: ScriptError) {
            if (e.line == 0) e.line = s.line
            throw e
        }
    }

    private fun assign(name: String, v: Any, line: Int) {
        if (name in reserved) throw ScriptError(line, "set: имя «$name» занято, выберите другое")
        synchronized(points) { store(name, v, line) }
    }

    private fun store(name: String, v: Any, line: Int) {
        when (v) {
            is Pt -> { points[name] = v; colors.remove(name); vars.remove(name) }
            is String -> {
                if (!Regex("#[0-9a-fA-F]{6}").matches(v)) {
                    throw ScriptError(line, "set: строка должна быть цветом вида \"#RRGGBB\"")
                }
                colors[name] = v
                points.remove(name)
                vars.remove(name)
            }
            is Int, is Boolean -> { vars[name] = v; points.remove(name); colors.remove(name) }
            else -> throw ScriptError(line, "set: это значение нельзя сохранить")
        }
    }

    private fun arith(e: Bin): Int {
        val a = toInt(eval(e.l), e.line, "вычисление")
        val b = toInt(eval(e.r), e.line, "вычисление")
        return when (e.op) {
            "+" -> a + b
            "-" -> a - b
            "*" -> a * b
            else -> {
                if (b == 0) throw ScriptError(e.line, "деление на ноль")
                if (e.op == "/") a / b else a % b
            }
        }
    }

    private fun flat(v: Any): List<Any> = if (v is Pt) listOf(v.x, v.y) else listOf(v)

    // Собираем все действия блока и отдаём разом; sleep сдвигает начало следующих
    private fun multi(m: Multi) {
        val list = ArrayList<Finger>()
        val jobs = ArrayList<Job>()
        var at = 0L
        for (c in m.body) {
            if (c is Combo) { jobs.add(job(c, at)); continue }
            if (c is Repeat || c is While) { jobs.add(branch(c, at)); continue }
            c as Call
            val a = c.args.flatMap { flat(eval(it)) }
            fun n(i: Int) = toInt(a[i], c.line, c.name)
            fun need(k: Int) {
                if (a.size != k) throw ScriptError(c.line, "${c.name}() ожидает аргументов: $k")
            }
            when (c.name) {
                "click", "tap" -> { need(2); list.add(Finger(at, n(0), n(1), n(0), n(1), 10L)) }
                "swipe" -> { need(5); list.add(Finger(at, n(0), n(1), n(2), n(3), maxOf(1, n(4)).toLong())) }
                else -> { need(1); at += maxOf(0, n(0)) }
            }
        }
        if (jobs.isEmpty()) {
            env.multi(list, at)
            return
        }
        // рядом есть combo или цикл: обычные касания идут вместе с ними
        for (g in list) jobs.add(Job(g.start, g.x1, g.y1) { p ->
            if (g.x1 == g.x2 && g.y1 == g.y2) Thread.sleep(g.ms) else p.move(g.x2, g.y2, g.ms)
        })
        env.combos(jobs, at)
    }

    // копия интерпретатора для параллельной ветки: имена общие, found свой
    private fun fork(): Interpreter {
        val child = Interpreter(env, points, colors, vars)
        child.foundX = foundX
        child.foundY = foundY
        child.foundColor = foundColor
        return child
    }

    // repeat или while внутри multitap крутится в своей ветке, независимо от остальных
    private fun branch(s: Stmt, start: Long): Job {
        val child = fork()
        return Job(start, 0, 0, true) { _ -> child.execOne(s) }
    }

    private fun job(c: Combo, start: Long): Job {
        val a = c.args.flatMap { flat(eval(it)) }
        if (a.size != 2) throw ScriptError(c.line, "combo() ожидает точку или 2 числа")
        val child = fork()
        return Job(start, toInt(a[0], c.line, "combo"), toInt(a[1], c.line, "combo")) { p ->
            child.pen = p
            try {
                child.exec(c.body)
            } catch (b: BreakSignal) {
                // break завершает только этот Combo
            }
        }
    }

    private fun storage(c: Call) {
        fun bad(m: String): Nothing = throw ScriptError(c.line, "${c.name}: $m")
        val files = c.args.filterIsInstance<Str>().map { it.s.removeSuffix(".png") }
        val names = c.args.filterIsInstance<Var>().map { it.name }
        if (c.name == "clear") {
            if (c.args.isNotEmpty()) bad("пишется без аргументов: clear()")
            env.memClear()
            return
        }
        val isFiles = files.size == c.args.size
        if (c.args.isEmpty() || (!isFiles && names.size != c.args.size)) {
            bad("либо имена переменных без кавычек, либо картинки в кавычках")
        }
        try {
            when (c.name) {
                "save" -> if (isFiles) {
                    if (files.size > 2) bad("save(\"картинка\") или save(\"картинка\", \"папка/имя\")")
                    env.saveImage(files[0], files.getOrNull(1) ?: "_capture/${files[0]}")
                } else {
                    for (e in c.args) env.memPut((e as Var).name, pack(eval(e)))
                }
                "load" -> {
                    if (isFiles) bad("загружает только переменные, картинки findImage берёт сам")
                    for (n in names) {
                        val s = env.memGet(n) ?: continue
                        assign(n, unpack(s), c.line)
                    }
                }
                "move" -> {
                    if (!isFiles || files.size != 2) bad("move(\"откуда\", \"куда\")")
                    env.moveImage(files[0], files[1])
                }
                "delete" -> if (isFiles) files.forEach { env.deleteImage(it) }
                    else names.forEach { env.memPut(it, null) }
            }
        } catch (e: ScriptError) {
            if (e.line == 0) e.line = c.line
            throw e
        }
    }

    private fun pack(v: Any): String = when (v) {
        is Pt -> "p:${v.x},${v.y}"
        is String -> "c:$v"
        is Boolean -> "b:$v"
        else -> "i:$v"
    }

    private fun unpack(s: String): Any {
        val v = s.substring(2)
        return when (s[0]) {
            'p' -> Pt(v.substringBefore(',').toInt(), v.substringAfter(',').toInt())
            'c' -> v
            'b' -> v == "true"
            else -> v.toInt()
        }
    }

    private fun call(c: Call) {
        val keep = c.name == "capture" && (c.args.lastOrNull() as? Var)?.name == "save"
        val a = (if (keep) c.args.dropLast(1) else c.args).flatMap { flat(eval(it)) }
        fun n(i: Int) = toInt(a[i], c.line, c.name)
        fun need(k: Int) {
            if (a.size != k) throw ScriptError(c.line, "${c.name}() ожидает аргументов: $k")
        }
        when (c.name) {
            "click", "tap" -> { need(2); env.click(n(0), n(1)) }
            "sleep", "wait" -> { need(1); env.sleep(n(0).toLong()) }
            "swipe" -> {
                val p = pen
                if (p == null) {
                    need(5)
                    env.swipe(n(0), n(1), n(2), n(3), n(4).toLong())
                } else {
                    need(3)
                    p.move(n(0), n(1), maxOf(1, n(2)).toLong())
                }
            }
            "log" -> env.log(a.joinToString(" "))
            "vibrate" -> { need(1); env.vibrate(n(0).toLong()) }
            "notify" -> {
                if (a.isEmpty()) throw ScriptError(c.line, "notify(\"текст\"): нужен текст")
                env.signal(a.joinToString(" "))
            }
            "beep" -> {
                val usage = "beep() или beep(\"имя звука\")"
                if (a.size > 1) throw ScriptError(c.line, usage)
                val name = a.firstOrNull()?.let { it as? String ?: throw ScriptError(c.line, usage) }
                try {
                    env.beep(name)
                } catch (e: ScriptError) {
                    throw ScriptError(c.line, e.message ?: usage)
                }
            }
            "fps" -> {
                need(1)
                if (n(0) < 1 || n(0) > 60) {
                    throw ScriptError(c.line, "fps: допустимо от 1 до 60 (кадров в секунду)")
                }
                env.setShotRate(n(0))
            }
            "snap" -> { need(0); env.snap() }
            "capture" -> {
                val usage = "capture(\"имя\", левый, правый): имя в кавычках, потом две точки или 4 числа"
                val name = a.firstOrNull() as? String ?: throw ScriptError(c.line, usage)
                if (a.size != 5) throw ScriptError(c.line, usage)
                try {
                    env.capture(name.removeSuffix(".png"), n(1), n(2), n(3), n(4), keep)
                } catch (e: ScriptError) {
                    throw ScriptError(c.line, e.message ?: usage)
                }
            }
            "stop" -> throw StopSignal()
            "break" -> throw (if (loopDepth > 0 || pen != null) BreakSignal() else StopSignal())
            else -> throw ScriptError(c.line, "Неизвестная команда: ${c.name}")
        }
    }

    private fun lookup(e: Var): Any = synchronized(points) { find(e) }

    private fun find(e: Var): Any = points[e.name] ?: colors[e.name] ?: vars[e.name] ?: when (e.name) {
        "found" -> Pt(foundX, foundY)
        "foundx" -> foundX
        "foundy" -> foundY
        "foundcolor" -> foundColor
        "true" -> true
        "false" -> false
        else -> throw ScriptError(e.line, "Неизвестное имя: ${e.name}")
    }

    private fun eval(e: Expr): Any = when (e) {
        is Num -> e.v
        is Str -> e.s
        is Var -> lookup(e)
        is Not -> !toBool(eval(e.e), e.line)
        is Bin -> when (e.op) {
            "&&" -> toBool(eval(e.l), e.line) && toBool(eval(e.r), e.line)
            "||" -> toBool(eval(e.l), e.line) || toBool(eval(e.r), e.line)
            "==" -> same(eval(e.l), eval(e.r))
            "<" -> cmp(e) < 0
            ">" -> cmp(e) > 0
            "<=" -> cmp(e) <= 0
            ">=" -> cmp(e) >= 0
            "+", "-", "*", "/", "%" -> arith(e)
            else -> !same(eval(e.l), eval(e.r))
        }
        is Func -> func(e)
    }

    private fun func(f: Func): Any {
        return when (f.name) {
            "pixel" -> {
                val a = f.args.flatMap { flat(eval(it)) }
                if (a.size != 2) throw ScriptError(f.line, "pixel(x, y) ожидает точку или 2 числа")
                env.pixel(toInt(a[0], f.line, "pixel"), toInt(a[1], f.line, "pixel"))
            }
            "random" -> randomFn(f)
            "findcolor" -> findColorFn(f)
            "findimage" -> findImageFn(f)
            "readnumber" -> readNumberFn(f)
            "exists" -> {
                val p = (f.args.singleOrNull() as? Str)?.s
                    ?: throw ScriptError(f.line, "exists(\"имя\"): одна картинка или \"папка/\" в кавычках")
                env.exists(p.removeSuffix(".png"))
            }
            else -> throw ScriptError(f.line, "Неизвестная функция: ${f.name}")
        }
    }

    // ---- findColor с логикой цветов ----

    private fun isColorExpr(e: Expr): Boolean = when (e) {
        is Str -> true
        is Var -> colors.containsKey(e.name)
        is Not -> isColorExpr(e.e)
        is Bin -> (e.op == "&&" || e.op == "||") && isColorExpr(e.l) && isColorExpr(e.r)
        else -> false
    }

    private fun leafColor(e: Expr): String? = when (e) {
        is Str -> e.s.uppercase()
        is Var -> colors[e.name]?.uppercase()
        else -> null
    }

    private fun collect(e: Expr, out: MutableList<String>) {
        if (e is Not) {
            collect(e.e, out)
        } else if (e is Bin) {
            collect(e.l, out)
            collect(e.r, out)
        } else {
            val c = leafColor(e) ?: throw ScriptError(e.line, "findColor: ожидался цвет")
            if (!out.contains(c)) out.add(c)
        }
    }

    private fun evalColor(e: Expr, list: List<String>, hits: Array<IntArray?>): CR {
        if (e is Not) {
            return CR(!evalColor(e.e, list, hits).ok, null, null)
        }
        if (e is Bin) {
            val a = evalColor(e.l, list, hits)
            if (e.op == "||") {
                return if (a.ok) a else evalColor(e.r, list, hits)
            }
            if (!a.ok) return CR(false, null, null)
            val b = evalColor(e.r, list, hits)
            if (!b.ok) return CR(false, null, null)
            return if (a.pos != null) a else CR(true, b.pos, b.col)
        }
        val c = leafColor(e) ?: throw ScriptError(e.line, "findColor: ожидался цвет")
        val h = hits[list.indexOf(c)]
        return CR(h != null, h, c)
    }

    private fun findColorFn(f: Func): Boolean {
        var ci = 0
        while (ci < f.args.size && isColorExpr(f.args[ci])) ci++
        if (ci == 0) {
            throw ScriptError(
                f.line,
                "findColor: сначала цвет или условие из цветов, например findColor(\"#FF0000\" || \"#00FF00\", левый, правый)"
            )
        }
        val rest = f.args.subList(ci, f.args.size).flatMap { flat(eval(it)) }
        if (rest.size != 4 && rest.size != 5) {
            throw ScriptError(f.line, "findColor: после цветов нужна область (две точки или 4 числа) и необязательный допуск")
        }
        fun rn(i: Int) = toInt(rest[i], f.line, "findColor")
        val tol = if (rest.size == 5) rn(4) else 10

        var root: Expr = f.args[0]
        for (k in 1 until ci) root = Bin(f.line, "||", root, f.args[k])

        val list = ArrayList<String>()
        collect(root, list)
        val hits = try {
            env.findAll(list, rn(0), rn(1), rn(2), rn(3), tol)
        } catch (ex: IllegalArgumentException) {
            throw ScriptError(f.line, "Неверный цвет в findColor, нужен вид \"#RRGGBB\"")
        }
        val res = evalColor(root, list, hits)
        if (res.ok) {
            val p = res.pos
            if (p != null) {
                foundX = p[0]
                foundY = p[1]
            }
            val cc = res.col
            if (cc != null) foundColor = cc
        }
        return res.ok
    }

    private fun findImageFn(f: Func): Boolean {
        val usage = "findImage(\"имя\", левый, правый): имя картинки в кавычках, потом две точки или 4 числа и необязательный допуск"
        val name = (f.args.firstOrNull() as? Str)?.s ?: throw ScriptError(f.line, usage)
        val a = f.args.drop(1).flatMap { flat(eval(it)) }
        if (a.size != 4 && a.size != 5) throw ScriptError(f.line, usage)
        fun n(i: Int) = toInt(a[i], f.line, "findImage")
        val p = try {
            env.findImage(name.removeSuffix(".png"), n(0), n(1), n(2), n(3), if (a.size == 5) n(4) else 20)
        } catch (e: ScriptError) {
            throw ScriptError(f.line, e.message ?: usage)
        } ?: return false
        foundX = p[0]
        foundY = p[1]
        return true
    }

    private fun readNumberFn(f: Func): Int {
        val usage = "readNumber(левый, правый): две точки или 4 числа, потом можно допуск и имя шрифта в кавычках"
        val a = f.args.filter { it !is Str }.flatMap { flat(eval(it)) }
        val names = f.args.filterIsInstance<Str>()
        if ((a.size != 4 && a.size != 5) || names.size > 1) throw ScriptError(f.line, usage)
        fun n(i: Int) = toInt(a[i], f.line, "readNumber")
        return try {
            env.readNumber(names.firstOrNull()?.s ?: "", n(0), n(1), n(2), n(3), if (a.size == 5) n(4) else 40)
        } catch (e: ScriptError) {
            throw ScriptError(f.line, e.message ?: usage)
        }
    }

    private val rnd = java.util.Random()

    private fun between(a: Int, b: Int): Int {
        val lo = minOf(a, b)
        val hi = maxOf(a, b)
        return lo + rnd.nextInt(hi - lo + 1)
    }

    private fun randomFn(f: Func): Any {
        val a = f.args.flatMap { flat(eval(it)) }
        fun n(i: Int) = toInt(a[i], f.line, "random")
        return when (a.size) {
            2 -> between(n(0), n(1))
            4 -> Pt(between(n(0), n(2)), between(n(1), n(3)))
            else -> throw ScriptError(
                f.line,
                "random: нужно 2 числа (число от a до b) или 4 числа / 2 точки (случайная точка в области)"
            )
        }
    }

    private fun cmp(e: Bin): Int =
        toInt(eval(e.l), e.line, "сравнение").compareTo(toInt(eval(e.r), e.line, "сравнение"))

    private fun same(a: Any, b: Any): Boolean =
        if (a is String && b is String) a.equals(b, ignoreCase = true) else a == b

    private fun toInt(v: Any, line: Int, name: String): Int =
        v as? Int ?: throw ScriptError(line, "$name: ожидалось число")

    private fun toBool(v: Any, line: Int): Boolean =
        v as? Boolean ?: throw ScriptError(line, "Условие должно быть вида «да/нет»")
}
