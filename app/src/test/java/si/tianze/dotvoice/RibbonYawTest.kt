package si.tianze.dotvoice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RibbonYawTest {
    private val turn = RibbonYaw()
    private val xy = FloatArray(2)

    @Test
    fun verticalAxisIsFixedForTheEntireTurn() {
        for (degrees in 0..360 step 5) {
            turn.setDegrees(degrees.toFloat())
            for (height in listOf(-80f, 0f, 80f)) {
                turn.project(0f, height, 0f, xy, 0)
                assertEquals(0f, xy[0], 0.001f)
                assertEquals(height, xy[1], 0.001f)
            }
        }
    }

    @Test
    fun quarterTurnExchangesHorizontalSpanAndDepth() {
        turn.setDegrees(90f)
        val toward = turn.project(-50f, 20f, 0f, xy, 0)
        val nearHeight = xy[1]
        assertEquals(0f, xy[0], 0.001f)
        val away = turn.project(50f, 20f, 0f, xy, 0)
        assertEquals(0f, xy[0], 0.001f)
        assertTrue(toward > 0f && away < 0f && nearHeight > xy[1])

        turn.project(0f, 0f, 30f, xy, 0)
        assertEquals(30f, xy[0], 0.001f)
        assertEquals(0f, xy[1], 0f)
        turn.project(0f, 0f, -30f, xy, 0)
        assertEquals(-30f, xy[0], 0.001f)
        assertEquals(0f, xy[1], 0f)
    }

    @Test
    fun completeTurnsReturnToTheAuthoredFrontProjection() {
        for (degrees in listOf(-360f, 0f, 360f)) {
            turn.setDegrees(degrees)
            val depth = turn.project(37f, -19f, 28f, xy, 0)
            assertEquals(37f, xy[0], 0.001f)
            assertEquals(-19f, xy[1], 0.001f)
            assertEquals(28f, depth, 0.001f)
        }
    }
}
