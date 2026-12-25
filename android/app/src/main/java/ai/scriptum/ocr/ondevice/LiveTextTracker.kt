package ai.scriptum.ocr.ondevice

import kotlin.math.max
import kotlin.math.min

/** One recognised line. Edges are fractions (0..1) of the upright camera frame. */
data class LiveLine(
    val text: String,
    val confidence: Float,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
)

/**
 * Steadies live OCR. Single frames flicker, so each line on screen keeps the readings of its last frames
 * and shows the one with the most support. Clearly different text replaces it at once. A line disappears only after missing from several frames.
 */
class LiveTextTracker(private val maxMisses: Int = 2, private val maxReadings: Int = 8) {
    private class Track(var line: LiveLine) {
        val readings = ArrayDeque<Pair<String, Float>>()
        var misses = 0

        fun best(): LiveLine {
            val (text, support) = readings.groupBy({ it.first }, { it.second }).maxBy { it.value.sum() }
            return line.copy(text = text, confidence = support.max())
        }
    }

    private val tracks = mutableListOf<Track>()

    /** Adds the lines of one frame and returns the steady lines in reading order. */
    fun update(frame: List<LiveLine>): List<LiveLine> {
        val free = tracks.toMutableList()
        for (line in frame.filter { it.text.isNotBlank() }) {
            val track = free.maxByOrNull { overlap(it.line, line) }?.takeIf { overlap(it.line, line) >= MIN_OVERLAP }
            if (track != null) free.remove(track)
            val target = track ?: Track(line).also { tracks.add(it) }
            target.line = line
            target.misses = 0
            if (target.readings.isNotEmpty() && similarity(target.readings.last().first, line.text) < SAME_TEXT) target.readings.clear()
            target.readings.addLast(line.text to line.confidence.coerceAtLeast(MIN_WEIGHT))
            if (target.readings.size > maxReadings) target.readings.removeFirst()
        }
        free.forEach { it.misses++ }
        tracks.removeAll { it.misses > maxMisses }
        return inReadingOrder(tracks.map { it.best() })
    }

    fun clear() = tracks.clear()

    companion object {
        private const val MIN_OVERLAP = 0.3f
        private const val MIN_WEIGHT = 0.05f
        private const val SAME_TEXT = 0.4f

        /** Share of neighbouring letter pairs two texts have in common, 0..1. */
        private fun similarity(a: String, b: String): Float {
            if (a == b) return 1f
            val left = a.windowed(2).toMutableList()
            val right = b.windowed(2)
            if (left.isEmpty() || right.isEmpty()) return 0f
            val total = left.size + right.size
            return 2f * right.count { left.remove(it) } / total
        }

        /** Shared area divided by total area, 0..1. */
        private fun overlap(a: LiveLine, b: LiveLine): Float {
            val w = min(a.right, b.right) - max(a.left, b.left)
            val h = min(a.bottom, b.bottom) - max(a.top, b.top)
            if (w <= 0f || h <= 0f) return 0f
            val shared = w * h
            return shared / ((a.right - a.left) * (a.bottom - a.top) + (b.right - b.left) * (b.bottom - b.top) - shared)
        }

        /** Groups lines into rows from the top, then reads each row from the left. */
        fun inReadingOrder(lines: List<LiveLine>): List<LiveLine> {
            val rows = mutableListOf<MutableList<LiveLine>>()
            for (line in lines.sortedBy { it.top + it.bottom }) {
                val row = rows.lastOrNull()
                val middle = (line.top + line.bottom) / 2
                if (row != null && middle < row.first().bottom) row.add(line) else rows.add(mutableListOf(line))
            }
            return rows.flatMap { row -> row.sortedBy { it.left } }
        }
    }
}
