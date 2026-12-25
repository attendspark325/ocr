package ai.scriptum.ocr.ondevice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTextTrackerTest {
    private fun line(text: String, top: Float = 0.1f, left: Float = 0.1f, confidence: Float = 0.9f) =
        LiveLine(text, confidence, left, top, left + 0.4f, top + 0.05f)

    @Test fun oneBadFrameDoesNotChangeTheText() {
        val tracker = LiveTextTracker()
        repeat(3) { tracker.update(listOf(line("Invoice 2041"))) }
        assertEquals("Invoice 2041", tracker.update(listOf(line("lnvoice 2O41", top = 0.105f))).single().text)
    }

    @Test fun differentTextInTheSamePlaceReplacesItAtOnce() {
        val tracker = LiveTextTracker()
        repeat(8) { tracker.update(listOf(line("Chapter one"))) }
        assertEquals("Grand total", tracker.update(listOf(line("Grand total"))).single().text)
    }

    @Test fun lineSurvivesShortGapsThenDisappears() {
        val tracker = LiveTextTracker(maxMisses = 2)
        tracker.update(listOf(line("Total")))
        assertEquals(1, tracker.update(emptyList()).size)
        assertEquals(1, tracker.update(emptyList()).size)
        assertTrue(tracker.update(emptyList()).isEmpty())
    }

    @Test fun movingToOtherTextShowsTheNewText() {
        val tracker = LiveTextTracker()
        tracker.update(listOf(line("Page one", top = 0.1f)))
        val shown = tracker.update(listOf(line("Page two", top = 0.6f)))
        assertTrue(shown.any { it.text == "Page two" })
    }

    @Test fun linesAreReadTopToBottomThenLeftToRight() {
        val order = LiveTextTracker.inReadingOrder(listOf(line("third", top = 0.5f), line("second", left = 0.55f, top = 0.11f), line("first")))
        assertEquals(listOf("first", "second", "third"), order.map { it.text })
    }
}
