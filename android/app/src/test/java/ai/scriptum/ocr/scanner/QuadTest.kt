package ai.scriptum.ocr.scanner

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuadTest {
    @Test fun orderedSortsCornersClockwiseFromTopLeft() {
        val shuffled = listOf(Quad.Pt(0.9f, 0.9f), Quad.Pt(0.1f, 0.1f), Quad.Pt(0.1f, 0.9f), Quad.Pt(0.9f, 0.1f))
        val q = Quad.ordered(shuffled)
        assertEquals(listOf(Quad.Pt(0.1f, 0.1f), Quad.Pt(0.9f, 0.1f), Quad.Pt(0.9f, 0.9f), Quad.Pt(0.1f, 0.9f)), q.points)
    }

    @Test fun fullQuadHasUnitArea() = assertEquals(1f, Quad.FULL.area(), 1e-6f)

    @Test fun rotatingFourTimesReturnsOriginal() {
        val q = Quad.inset(0.1f)
        val back = q.rotated(90).rotated(90).rotated(90).rotated(90)
        assertEquals(0f, q.maxDistanceTo(back), 1e-5f)
        assertEquals(q, q.rotated(360))
    }

    @Test fun encodeDecodeRoundTrip() {
        val q = Quad.inset(0.2f)
        assertEquals(q, Quad.decode(q.encode()))
        assertNull(Quad.decode("garbage"))
        assertNull(Quad.decode(null))
    }
}
