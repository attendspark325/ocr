package ai.scriptum.ocr.scanner

import kotlin.math.hypot
import kotlin.math.max

/** Normalised (0..1) document corners ordered top-left, top-right, bottom-right, bottom-left. */
data class Quad(val points: List<Pt>) {
    init { require(points.size == 4) }
    data class Pt(val x: Float, val y: Float)

    fun maxDistanceTo(other: Quad): Float =
        points.zip(other.points).maxOf { (a, b) -> hypot(a.x - b.x, a.y - b.y) }

    fun area(): Float {
        var s = 0f
        for (i in 0 until 4) {
            val a = points[i]; val b = points[(i + 1) % 4]
            s += a.x * b.y - b.x * a.y
        }
        return kotlin.math.abs(s) / 2f
    }

    /** Rotates normalised coordinates clockwise by 0/90/180/270 degrees. */
    fun rotated(degrees: Int): Quad {
        val r = ((degrees % 360) + 360) % 360
        val pts = points.map { p ->
            when (r) {
                90 -> Pt(1f - p.y, p.x)
                180 -> Pt(1f - p.x, 1f - p.y)
                270 -> Pt(p.y, 1f - p.x)
                else -> p
            }
        }
        return ordered(pts)
    }

    fun encode(): String = points.joinToString(";") { "${it.x},${it.y}" }

    companion object {
        val FULL = Quad(listOf(Pt(0f, 0f), Pt(1f, 0f), Pt(1f, 1f), Pt(0f, 1f)))
        fun inset(f: Float) = Quad(listOf(Pt(f, f), Pt(1 - f, f), Pt(1 - f, 1 - f), Pt(f, 1 - f)))

        fun decode(s: String?): Quad? = runCatching {
            val pts = s!!.split(';').map { val (x, y) = it.split(','); Pt(x.toFloat(), y.toFloat()) }
            Quad(pts)
        }.getOrNull()

        /** Orders arbitrary corner points TL, TR, BR, BL using coordinate sums/differences. */
        fun ordered(pts: List<Pt>): Quad {
            val tl = pts.minBy { it.x + it.y }
            val br = pts.maxBy { it.x + it.y }
            val tr = pts.maxBy { it.x - it.y }
            val bl = pts.minBy { it.x - it.y }
            val set = listOf(tl, tr, br, bl)
            return if (set.toSet().size == 4) Quad(set) else Quad(pts)
        }

        fun edgeLengths(q: Quad, w: Float, h: Float): Pair<Float, Float> {
            val p = q.points.map { Pt(it.x * w, it.y * h) }
            val top = hypot(p[1].x - p[0].x, p[1].y - p[0].y)
            val bottom = hypot(p[2].x - p[3].x, p[2].y - p[3].y)
            val left = hypot(p[3].x - p[0].x, p[3].y - p[0].y)
            val right = hypot(p[2].x - p[1].x, p[2].y - p[1].y)
            return max(top, bottom) to max(left, right)
        }
    }
}
