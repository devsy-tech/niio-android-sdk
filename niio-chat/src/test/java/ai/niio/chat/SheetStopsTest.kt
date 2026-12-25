package ai.niio.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SheetStopsTest {
    /** Full at 0, small at 400, gone at 1000. */
    private val stops = SheetStops(1000f, 0.6f, 320f)

    private fun end(top: Float, velocity: Float = 0f) = stops.afterDrag(top, velocity, 700f)

    @Test
    fun `let go of, it goes to the nearest place`() {
        assertEquals(SheetStop.FULL, end(0f))
        assertEquals(SheetStop.FULL, end(190f))
        assertEquals(SheetStop.SMALL, end(210f))
        assertEquals(SheetStop.SMALL, end(590f))
        assertEquals(SheetStop.CLOSED, end(610f))
    }

    @Test
    fun `a flick takes it to the next place that way`() {
        assertEquals(SheetStop.FULL, end(350f, -900f))
        assertEquals(SheetStop.SMALL, end(450f, -900f))
        assertEquals(SheetStop.SMALL, end(50f, 900f))
        assertEquals(SheetStop.CLOSED, end(450f, 900f))
    }

    @Test
    fun `no small size on a short screen or without the bar`() {
        for (stops in listOf(SheetStops(390f, 0.6f, 320f), SheetStops(1000f, null, 320f))) {
            assertNull(stops.small)
            assertEquals(0f, stops.top(SheetStop.SMALL), 0f)
            assertEquals(SheetStop.FULL, stops.afterDrag(stops.height * 0.3f, 0f, 700f))
            assertEquals(SheetStop.CLOSED, stops.afterDrag(stops.height * 0.4f, 0f, 700f))
            assertEquals(SheetStop.CLOSED, stops.afterDrag(10f, 900f, 700f))
        }
    }
}
