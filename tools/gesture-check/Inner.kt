// The numbers SpringBoard itself works out during a bottom swipe (data/*.inner.txt) against ours:
// D touch, S sample in iOS's history of the finger, begin/move/end what its judge knew after an
// event (stamp, count, way, speed, average, slow-down seen, destination), U lift, F a frame with
// the middle and scale of the front card and of the card left of it, G a frame of a swipe that began
// on the home screen (a 1 at the end of its D): size of the home screen, then the cards, newest first.
import com.therafsh.dlauncher.*
import java.io.File
import kotlin.math.*

private class Row(val t: Double, val kind: String, val v: DoubleArray)

private val GOALS = mapOf(0 to Goal.STAY, 3 to Goal.SWITCHER, 4 to Goal.HOME)

private fun Judge.secret(name: String): Any = Judge::class.java.getDeclaredField(name).run { isAccessible = true; get(this@secret) }

/** [show] prints every event and frame. */
fun inner(dir: File, name: String, lag: Double, show: Boolean): String {
    val rows = File(dir, "$name.inner.txt").readLines().map { l ->
        val f = l.split(" ")
        Row(f[0].toDouble(), f[1], f.drop(2).map { it.toDouble() }.toDoubleArray())
    }
    val out = StringBuilder()
    val way = Err(); val speed = Err(); val place = Err(); val gone = Err()
    var looks = 0; var wrongDip = 0; var wrongGoal = 0
    val home = Err(); val over = Err()
    val j = Judge(H, MM, 1e9); val s = SideMotion(H); val b = BackMotion(); b.home()
    var x0 = 0.0; var down = false; var t = 0.0; var seen = 0
    var goal: Goal? = null; var gave = false
    var begun = 0.0; var known = false; var away = false; var lifted = 0.0
    val todo = ArrayList<Pair<Double, () -> Unit>>()
    fun run(until: Double) {
        while (todo.isNotEmpty() && todo[0].first <= until) { val (at, f) = todo.removeAt(0); s.step(at - t); b.step(at - t); t = at; f() }
        s.step(until - t); b.step(until - t); t = until
    }
    for (r in rows) {
        when (r.kind) {
            "D" -> { run(r.t); todo.clear(); down = true; x0 = r.v[1]; s.full(); if (r.v.size > 3) b.home(); j.start(r.v[0], r.v[1], r.v[2], r.v.size > 3); seen = 0; known = false; away = false; lifted = 0.0; goal = null; gave = false; if (show) out.append("\n$name\n") }
            "S" -> if (down) j.move(r.v[0], r.v[1], r.v[2])
            "begin", "move" -> if (down) {
                val had = j.looks
                j.frame(r.t, 0.0)
                val v = r.v
                if (r.kind == "begin") begun = r.t
                if (j.looks == had) j.frame(r.t, 0.0)
                looks++
                way.add("x", j.tx, v[2]); way.add("y", j.ty, v[3])
                speed.add("vx", j.vx, v[4]); speed.add("vy", j.vy, v[5]); speed.add("avg", j.secret("avg") as Double, v[6])
                val dip = j.secret("dip") as Boolean
                val goal = GOALS[v[8].toInt()]
                if (dip != (v[7] == 1.0)) wrongDip++
                if (goal != null && goal != j.goal || goal == null && j.goal != Goal.OLDER && j.goal != Goal.NEWER) wrongGoal++
                if (show) out.append("%5.0f n %d/%d way %.1f,%.1f/%.1f,%.1f v %.0f,%.0f/%.0f,%.0f avg %.0f/%.0f dip %s/%d %s/%d cards %s\n".format(
                    (r.t - begun) * 1e3, j.looks, v[1].toInt(), j.tx, j.ty, v[2], v[3], j.vx, j.vy, v[4], v[5], j.secret("avg"), v[6], if (dip) 1 else 0, v[7].toInt(), j.goal, v[8].toInt(), j.cardsIn))
            }
            "end" -> if (down) {
                down = false
                val g = j.end(r.v[0], j.wayX + x0, r.v[3] + j.secret("lostY") as Double + (873.0))
                // from the home screen the simulator needs about a tenth of a second for the flight: from its own start on
                val late = if (j.home && g == Goal.OLDER) rows.first { it.kind == "G" && it.t > r.t }.t - 1 / 60.0 else 0.0
                val at = max(r.t + lag, late)
                lifted = r.t
                away = g == Goal.HOME || g == Goal.STAY
                todo.add(at to {
                    when {
                        g == Goal.HOME || g == Goal.STAY && j.home -> { s.home(); b.toHome() }
                        g == Goal.STAY -> s.back()
                        g == Goal.OLDER -> { s.slide(1); b.toApp() }
                        g == Goal.SWITCHER -> b.toDeck()
                    }
                    goal = g
                })
                if (show) out.append("%5.0f lift %s\n".format((r.t - begun) * 1e3, g))
            }
            "F" -> {
                if (down) j.frame(r.t, 1 / 60.0)
                run(r.t)
                if (r.v.size > 3 && known) {
                    // before the lift, and on the way home or back to the app
                    if (lifted == 0.0 || away && r.t < lifted + .7) {
                        val e = if (lifted == 0.0) place else gone
                        e.add("x", s.x(1), r.v[3]); e.add("y", s.y.x, r.v[4]); e.add("scale", s.s.x, r.v[5])
                        if (lifted > 0) e.add("alpha", s.alpha.x, r.v[6])
                    }
                    if (show) out.append("      %5.0f x %.1f/%.1f y %.1f/%.1f s %.3f/%.3f a %.2f/%.2f\n".format((r.t - begun) * 1e3, s.x(1), r.v[3], s.y.x, r.v[4], s.s.x, r.v[5], s.alpha.x, r.v[6]))
                }
            }
        }
        if (r.kind == "G") {
            if (down) j.frame(r.t, 1 / 60.0)
            run(r.t)
            home.add("size", b.scale.x, r.v[0])
            val v = r.v
            if (v.size > 4 && v[1] > -400 && (known || goal == Goal.OLDER) && (lifted == 0.0 || goal == Goal.OLDER)) {
                over.add("x", s.x(1), v[1]); over.add("y", s.y.x, v[2]); over.add("scale", s.s.x, v[3])
            }
            if (show) out.append("      %5.0f home %.4f/%.4f%s\n".format((r.t - begun) * 1e3, b.scale.x, v[0],
                if (v.size > 4) " x %.1f/%.1f y %.1f/%.1f s %.3f/%.3f a %.2f/%.2f".format(s.x(1), v[1], s.y.x, v[2], s.s.x, v[3], s.alpha.x, v[4]) else ""))
        }
        if (down && j.looks != seen) {
            seen = j.looks
            known = known || j.cardsIn
            run(r.t + lag)
            s.pull(j)
            if (j.home) { b.give(Ios.give(H, j.ty), !gave); gave = true }
        }
    }
    return "$name: $looks events  way $way  speed $speed\n   slow-down wrong $wrongDip, destination wrong $wrongGoal   card beside: $place\n   card beside after the lift: $gone" + (if (home.toString().isBlank()) "" else "\n   size of the home screen: $home   card over it: $over") + out
}
