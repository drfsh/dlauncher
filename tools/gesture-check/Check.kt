// Runs the recorded iPhone gestures (data/, iOS 26.5, iPhone 17) through app/.../IosMotion.kt and
// prints how far the two are apart. Start it with ./run.sh
import com.therafsh.dlauncher.*
import java.io.File
import kotlin.math.*

const val H = 874.0
const val MM = 460 / 3.0 / 25.4          // points per millimetre of an iPhone 17
lateinit var dir: File

class Frame(val t: Double, val cards: List<DoubleArray>, val icon: Double?, val v: Map<Char, DoubleArray>)
class Touch(val t: Double, val seen: Double, val phase: Int, val x: Double, val y: Double)

fun frames(n: String): List<Frame> = File(dir, "$n.frames.txt").readLines().map { l ->
    val parts = l.split(" | ")
    val cards = ArrayList<DoubleArray>(); var icon: Double? = null; val v = HashMap<Char, DoubleArray>()
    for (p in parts.drop(1)) {
        val f = p.trim().split(" ")
        if (f[0].startsWith("C") && f[0].length > 1) {
            val m = f.filter { "=" in it }.associate { it.substringBefore("=") to it.substringAfter("=").toDouble() }
            cards.add(doubleArrayOf(f[1].toDouble(), f[2].toDouble(), f[3].toDouble(), f[4].toDouble(), m["bh"]!!, m["cr"]!!))
        } else if (f[0] == "I") icon = f.last().substringAfter("=").toDouble()
        else if (f[0].length == 1) v[f[0][0]] = f.drop(1).mapNotNull { it.toDoubleOrNull() }.toDoubleArray()
    }
    Frame(parts[0].trim().split(" ")[1].toDouble(), cards, icon, v)
}

fun touches(n: String): List<Touch> = File(dir, "$n.touches.txt").readLines().map { l ->
    val f = l.split(" ")
    Touch(f[1].toDouble(), f[2].substringAfter("=").toDouble(), f[3].substringAfter("=").toInt(), f[4].toDouble(), f[5].toDouble())
}

fun strokes(n: String): List<List<Touch>> {
    val out = ArrayList<ArrayList<Touch>>()
    for (t in touches(n)) { if (t.phase == 0) { if (out.isEmpty() || out.last().last().phase >= 3) out.add(ArrayList()); }; out.lastOrNull()?.add(t) }
    return out
}

class Err { val m = LinkedHashMap<String, ArrayList<Double>>()
    fun add(k: String, a: Double, b: Double) { m.getOrPut(k) { ArrayList() }.add(a - b) }
    fun rms(k: String) = m[k]!!.let { sqrt(it.sumOf { x -> x * x } / it.size) }
    override fun toString() = m.keys.joinToString("  ") { k -> "%s %.3g (%.3g)".format(k, rms(k), m[k]!!.maxOf { abs(it) }) } }

fun compare(e: Err, f: Frame, c: CardMotion, b: BackMotion) {
    val q = f.cards.last()
    e.add("x", c.left, q[0]); e.add("y", c.top, q[1]); e.add("w", c.w, q[2]); e.add("h", c.h, q[3])
    e.add("content", c.content, q[4]); e.add("corner", c.corner.x, q[5])
    f.icon?.let { e.add("icon", c.iconAlpha, it) }
    f.v['H']?.let { e.add("home", b.scale.x, it[0]); e.add("homeA", b.alpha.x, it[1]) }
    f.v['B']?.let { e.add("blur", b.radius, it[0]) }
    f.v['D']?.let { e.add("dim", b.dim.x, it[0]) }
    f.v['S']?.let { e.add("bar", b.bar, it[0]) }
}

val SETTINGS = IconBox(215.67, 423.0, 64.0)
val SAFARI = IconBox(125.0, 805.33, 64.0)
val CALENDAR = IconBox(30.33, 322.67, 64.0)
val NEWS = IconBox(308.0, 322.67, 64.0)
val MESSAGES = IconBox(213.0, 805.33, 64.0)

/** A sample that comes in the same frame as the lift never reaches the card. */
fun lost(st: List<Touch>) = st[st.size - 2].takeIf { st.last().seen - it.seen < .004 }

/** The finger of the recording moves our card; SpringBoard acts on every sample [lag] seconds late. */
fun closing(n: String, st: List<Touch>, icon: IconBox, lag: Double, until: Double): Pair<Err, Goal> {
    val c = CardMotion(H); val b = BackMotion(); val j = Judge(H, MM, 1e9); val e = Err()
    val up = st.last(); c.full(); b.behindApp()
    val lost = lost(st)
    var t = st[0].seen; var i = 0; var goal = Goal.STAY
    val fs = frames(n).filter { it.t > st[0].seen && it.t < up.seen + until && it.cards.isNotEmpty() && 'H' in it.v }
    for (f in fs) {
        while (i < st.size && st[i].seen + lag <= f.t) {
            val q = st[i++]; val at = q.seen + lag
            c.step(at - t); b.step(at - t); t = at
            when (q.phase) {
                0 -> j.start(q.t, q.x, q.y)
                3 -> { goal = j.end(q.t, q.x, q.y); c.home(icon, j.vx, j.vy); b.toHome() }
                else -> { j.move(q.t, q.x, q.y); j.frame(at, 0.0); if (j.begun && q !== lost) { val p = j.place(); c.pull(p); b.pull(p) } }
            }
        }
        c.step(f.t - t); b.step(f.t - t); t = f.t
        // the first frame after the lift is left out: SpringBoard was busy, its clock and the screen disagree
        if (f.t > up.seen - .1 && f.t - up.seen !in 0.0..0.03) compare(e, f, c, b)
    }
    return e to goal
}

fun opening(n: String, icon: IconBox, from: Double, start: Double): Err {
    val c = CardMotion(H); val b = BackMotion(); val e = Err(); b.home(); c.open(icon); b.toApp(); var t = from + start
    for (f in frames(n).filter { it.t >= from && it.t < from + .39 && it.cards.isNotEmpty() && 'H' in it.v }) {
        c.step(f.t - t); b.step(f.t - t); t = f.t
        if (System.getenv("SHOW") == n && abs(start + .021) < 1e-6) println("%+.3f w %.1f/%.1f corner %.1f/%.1f blur %.2f/%.2f bar %.3f/%.3f icon %.3f/%.3f".format(f.t - from - start, c.w, f.cards.last()[2], c.corner.x, f.cards.last()[5], b.radius, f.v['B']!![0], b.bar, f.v['S']!![0], c.iconAlpha, f.icon ?: -1.0))
        compare(e, f, c, b)
    }
    return e
}

/** The finger changes its mind: the card goes back to the full screen. */
fun back(lag: Double): Pair<Err, Goal> {
    val st = strokes("back1").first { abs(it.last().seen - 117.4055) < .01 }
    val c = CardMotion(H); val j = Judge(H, MM, 1e9); val e = Err(); c.full(); val lost = lost(st); var t = st[0].seen; var i = 0; var goal = Goal.HOME
    for (f in frames("back1").filter { it.t > st[0].seen && it.t < st.last().seen + .5 && it.cards.isNotEmpty() }) {
        while (i < st.size && st[i].seen + lag <= f.t) {
            val q = st[i++]; val at = q.seen + lag; c.step(at - t); t = at
            when (q.phase) { 0 -> j.start(q.t, q.x, q.y); 3 -> { goal = j.end(q.t, q.x, q.y); c.back() }; else -> { j.move(q.t, q.x, q.y); j.frame(at, 0.0); if (j.begun && q !== lost) c.pull(j.place()) } }
        }
        c.step(f.t - t); t = f.t; val q = f.cards.last()
        if (f.t > st.last().seen + .03) { e.add("x", c.left, q[0]); e.add("y", c.top, q[1]); e.add("w", c.w, q[2]) }
    }
    return e to goal
}

/** The position whose card has its left edge at [x]. */
fun placeOf(x: Double): Double {
    var a = -12.0; var b = 6.0
    repeat(48) { val m = (a + b) / 2; if (DeckShape.left(m) < x) a = m else b = m }
    return (a + b) / 2
}

/** Release into the switcher: every card flies to its place. */
fun intoDeck(n: String, up: Double): String {
    val fs = frames(n).filter { it.t > up - .06 && it.t < up + .7 && it.cards.size > 1 }; val end = fs.last().cards; val k = end.size
    val from = fs.filter { it.t > up + .02 && it.cards.size == k }; val a = from[0]; val b = from[1]
    return (0 until k).joinToString("\n") { i ->
        // cards are listed from the back to the front; the slot is found from where the card ends
        val z = end[i]; val p = placeOf(z[0])
        val m = CardMotion(H); val d = b.t - a.t
        m.cx.snap(b.cards[i][0] + b.cards[i][2] / 2); m.cy.snap(b.cards[i][1] + b.cards[i][3] / 2); m.s.snap(b.cards[i][2] / Ios.W)
        m.cx.v = (m.cx.x - a.cards[i][0] - a.cards[i][2] / 2) / d; m.cy.v = (m.cy.x - a.cards[i][1] - a.cards[i][3] / 2) / d; m.s.v = (m.s.x - a.cards[i][2] / Ios.W) / d
        m.toDeck(DeckShape.centreX(p), DeckShape.centreY(H), DeckShape.scale(p)); val e = Err(); var t = b.t
        for (f in from.drop(2)) { m.step(f.t - t); t = f.t; e.add("x", m.left, f.cards[i][0]); e.add("y", m.top, f.cards[i][1]); e.add("w", m.w, f.cards[i][2]) }
        "   card %d ends at p %.2f: slot width %.1f/%.1f  top %.1f/%.1f  | flight %s".format(i, p, DeckShape.scale(p) * Ios.W, z[2], DeckShape.centreY(H) - DeckShape.scale(p) * H / 2, z[1], e)
    }
}

fun <T> best(range: Iterable<Double>, f: (Double) -> T, score: (T) -> Double): Pair<Double, T> =
    range.map { it to f(it) }.minByOrNull { score(it.second) }!!
fun steps(a: Double, b: Double, s: Double) = (0..((b - a) / s).roundToInt()).map { a + it * s }

fun main(args: Array<String>) {
    dir = File(args[0])
    println("rms (worst) in points; icon, home, homeA, dim, bar are 0..1")
    println("\n-- closing into the icon, the recorded finger moves our card")
    for ((n, tu, icon) in listOf(Triple("flick1", 108.0398, SETTINGS), Triple("flick2", 112.6721, SAFARI))) {
        val st = strokes(n).first { abs(it.last().seen - tu) < .01 }
        val (lat, r) = best(steps(0.0, .034, .002), { closing(n, st, icon, it, .5) }) { it.first.rms("w") + it.first.rms("h") + it.first.rms("content") / 3 }
        println("$n -> ${r.second}, iOS acts %.0f ms after the finger\n   ${r.first}".format(lat * 1000))
    }
    println("\n-- opening from the icon")
    for (n in listOf("open2", "open3")) {
        val fs = frames(n); val t0 = fs.first { it.cards.isNotEmpty() && it.v['D'] != null && it.v['D']!![0] > .002 && it.v['D']!![0] < .1 }.t
        val (s, e) = best(steps(-.04, .0, .001), { opening(n, SETTINGS, t0, it) }) { it.rms("w") + it.rms("x") + it.rms("y") }
        println("$n (Settings), start %.0f ms\n   $e".format(s * 1000))
    }
    println("\n-- change of mind, back to the app")
    val (lb, rb) = best(steps(0.0, .034, .002), { back(it) }) { it.first.rms("w") }
    println("back1 -> ${rb.second}, iOS acts %.0f ms after the finger\n   ${rb.first}".format(lb * 1000))
    println("\n-- let go into the switcher")
    for ((n, up) in listOf("deck2" to 13.152, "pause1" to 15.489)) println("$n\n" + intoDeck(n, up))
    println("\n-- the deck against measured left edges")
    val p = doubleArrayOf(-2.72, -2.0, -1.72, -1.0, -0.716, 0.0, 0.28, 1.277); val l = doubleArrayOf(-9.0, -5.9, -3.4, 10.1, 19.5, 63.3, 91.7, 307.3)
    println(p.indices.joinToString("  ") { "%.2f: %.1f/%.1f".format(p[it], DeckShape.left(p[it]), l[it]) })
    println("\n-- the numbers of iOS's own judge and the card beside the front one")
    for (n in listOf("hold3", "start1", "start2", "out1", "side4", "side5", "film1", "film2", "film3", "film4")) println(inner(dir, n, .008, System.getenv("SHOW") == n))
    println("\n-- what each bottom swipe means")
    for (n in listOf("flick1", "flick2", "closeA", "icons", "dock", "drag1", "pause1", "back1", "deck2", "tapcard", "tapbeside", "open2", "open3")) for (st in strokes(n)) {
        if (st[0].y < 840 || st.last().phase < 3 || st.size < 4) continue
        val j = Judge(H, MM, 1e9); j.start(st[0].t, st[0].x, st[0].y); var t = st[0].t; var cardsAt = -1.0
        for (q in st.drop(1).dropLast(1)) { while (t + 1 / 60.0 < q.t) { t += 1 / 60.0; j.frame(t, 1 / 60.0); if (j.cardsIn && cardsAt < 0) cardsAt = t - st[0].t }; j.move(q.t, q.x, q.y); j.frame(q.t, 0.0); if (j.cardsIn && cardsAt < 0) cardsAt = q.t - st[0].t }
        val u = st.last(); while (t + 1 / 60.0 < u.t) { t += 1 / 60.0; j.frame(t, 1 / 60.0); if (j.cardsIn && cardsAt < 0) cardsAt = t - st[0].t }
        val g = j.end(u.t, u.x, u.y)
        val after = frames(n).filter { it.t > u.seen + .55 && it.t < u.seen + .75 }.lastOrNull()
        val real = when { after == null -> "?"; after.v['S']?.get(0) == 1.0 -> "HOME"; after.cards.isEmpty() -> "HOME or app"; after.cards.size >= 2 && after.cards.last()[2] < 330 -> "SWITCHER"; after.cards.last()[2] > 380 -> "STAY"; else -> "SWITCHER?" }
        println("%-10s up at %9.3f  travel %5.0f  speed %7.0f  ours %-9s iOS %-12s neighbours %s".format(n, u.seen, st[0].y - u.y, j.vy, g, real, if (cardsAt < 0) "-" else "after %.2f s".format(cardsAt)))
    }
}
