package com.example.autoclicker

import kotlin.math.hypot

// Превращает записанные касания в скрипт
object Recording {
    class Point(val t: Int, val x: Int, val y: Int)

    class Stroke(val points: ArrayList<Point>) {
        val start get() = points.first().t
        val end get() = points.last().t

        fun add(t: Int, x: Int, y: Int) {
            val last = points.last()
            // палец стоял на месте (событий не было): движение не должно растянуться на эту паузу
            if (t - last.t > 40) points.add(Point(t - 8, last.x, last.y))
            points.add(Point(t, x, y))
        }
    }

    // оставляет только точки, без которых путь или его темп исказились бы больше чем на 6 пикселей
    private fun simplify(p: List<Point>): List<Point> {
        val keep = BooleanArray(p.size)
        keep[0] = true
        keep[p.size - 1] = true
        val todo = ArrayDeque<Pair<Int, Int>>()
        todo.add(0 to p.size - 1)
        while (todo.isNotEmpty()) {
            val (a, b) = todo.removeLast()
            var worst = 6f
            var at = -1
            val span = maxOf(1, p[b].t - p[a].t).toFloat()
            for (i in a + 1 until b) {
                val k = (p[i].t - p[a].t) / span
                val d = hypot(
                    p[i].x - (p[a].x + (p[b].x - p[a].x) * k),
                    p[i].y - (p[a].y + (p[b].y - p[a].y) * k)
                )
                if (d > worst) {
                    worst = d
                    at = i
                }
            }
            if (at >= 0) {
                keep[at] = true
                todo.add(a to at)
                todo.add(at to b)
            }
        }
        return p.filterIndexed { i, _ -> keep[i] }
    }

    private fun isTap(s: Stroke): Boolean {
        val f = s.points.first()
        return s.end - s.start <= 180 &&
            s.points.all { hypot((it.x - f.x).toFloat(), (it.y - f.y).toFloat()) <= 15f }
    }

    private fun action(s: Stroke, pad: String): String {
        val f = s.points.first()
        if (isTap(s)) return "${pad}click(${f.x}, ${f.y});\n"
        var path = simplify(s.points)
        if (path.size < 2) path = listOf(f, f)
        val moves = (1 until path.size).map {
            "swipe(${path[it].x}, ${path[it].y}, ${maxOf(1, path[it].t - path[it - 1].t)});"
        }
        val body = moves.chunked(3).joinToString("") { "$pad  ${it.joinToString(" ")}\n" }
        return "${pad}combo(${f.x}, ${f.y}) {\n$body$pad}\n"
    }

    fun script(strokes: List<Stroke>): String {
        val all = strokes.sortedBy { it.start }
        val out = StringBuilder("// запись действий\n")
        var i = 0
        var done = -1
        while (i < all.size) {
            // все касания, пересекающиеся по времени, идут в один multitap
            var end = all[i].end
            var j = i + 1
            while (j < all.size && all[j].start <= end) {
                end = maxOf(end, all[j].end)
                j++
            }
            if (done >= 0 && all[i].start > done) out.append("sleep(${all[i].start - done});\n")
            if (j - i == 1) {
                out.append(action(all[i], ""))
            } else {
                out.append("multitap {\n")
                for (k in i until j) {
                    val gap = if (k == i) 0 else all[k].start - all[k - 1].start
                    if (gap > 0) out.append("  sleep($gap);\n")
                    out.append(action(all[k], "  "))
                }
                out.append("}\n")
            }
            done = end
            i = j
        }
        return out.toString()
    }
}
