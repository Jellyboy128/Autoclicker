package com.example.autoclicker

class ScriptError(var line: Int, message: String) : Exception(message)
class StopSignal : RuntimeException(null, null, false, false)
class BreakSignal : RuntimeException(null, null, false, false)

interface Env {
    fun click(x: Int, y: Int)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, ms: Long)
    fun sleep(ms: Long)
    fun pixel(x: Int, y: Int): String
    fun find(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): IntArray?
    fun findAll(colors: List<String>, x1: Int, y1: Int, x2: Int, y2: Int, tol: Int): Array<IntArray?>
    fun log(msg: String)
    fun setShotRate(perSec: Int)
    fun snap()
}

class Pt(val x: Int, val y: Int)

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
                    val sb = StringBuilder()
                    while (i < s.length && (s[i].isAlnum() || s[i] == '_')) {
                        sb.append(s[i])
                        i++
                    }
                    val text = sb.toString()
                    when (text) {
                        "click" -> out.add(Tok(T.SYM, text, line))
                        "tap" -> out.add(Tok(T.SYM, text, line))
                        "swipe" -> out.add(Tok(T.SYM, text, line))
                        "sleep" -> out.add(Tok(T.SYM, text, line))
                        "wait" -> out.add(Tok(T.SYM, text, line))
                        "fps" -> out.add(Tok(T.SYM, text, line))
                        "snap" -> out.add(Tok(T.SYM, text, line))
                        "stop" -> out.add(Tok(T.SYM, text, line))
                        "break" -> out.add(Tok(T.SYM, text, line))
                        "log" -> out.add(Tok(T.SYM, text, line))
                        else -> out.add(Tok(T.IDENT, text, line))
                    }
                }
                else -> i++
            }
        }
        out.add(Tok(T.EOF, "", line))
        return out
    }
}

class ScriptInterpreter(private val env: Env) {
    private val knownCommands = setOf("click", "tap", "sleep", "wait", "swipe", "log", "fps", "snap", "stop", "break")

    fun interpret(script: String) {
        val lexer = Lexer(script)
        val tokens = lexer.lex()
        
        var depth = 0
        var i = 0
        
        while (i < tokens.size) {
            val tok = tokens[i]
            
            when (tok.type) {
                T.IDENT -> {
                    if (i + 1 < tokens.size && tokens[i + 1] == Tok(T.NUM, "", 0)) {
                        // Function call with args
                    }
                    i++
                }
                T.NUM -> i++
                T.SYM -> {
                    val name = tok.text
                    when (name) {
                        "fps" -> {
                            if (i + 2 >= tokens.size) {
                                // error - need argument
                            } else {
                                val fpsValue = try {
                                    tokens[i + 1].text.toInt()
                                } catch (e: NumberFormatException) {
                                    3
                                }
                                // 1-3 FPS: старый режим (скриншоты без записи)
                                // 4-60 FPS: включение записи экрана
                                if (fpsValue < 1 || fpsValue > 60) {
                                    // error invalid FPS
                                } else {
                                    env.setShotRate(fpsValue)
                                }
                            }
                            i += 2
                        }
                        "snap" -> { env.snap(); i++ }
                        "stop" -> { throw StopSignal() }
                        "break" -> { 
                            if (depth > 0) throw BreakSignal() else throw StopSignal() 
                        }
                        else -> i++
                    }
                }
                T.EOF -> break
            }
        }
    }
}
