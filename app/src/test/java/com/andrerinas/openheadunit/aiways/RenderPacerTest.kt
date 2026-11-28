package com.andrerinas.openheadunit.aiways

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RenderPacerTest {

    @Test
    fun `at the phone's pace every frame is shown`() {
        val p = RenderPacer()
        var shown = 0
        for (n in 0 until 27) if (p.shouldRender(1_000L + n * 37L)) shown++
        assertEquals(27, shown)
    }

    @Test
    fun `a burst after a stall shows its first frame and the ones a gap later`() {
        val p = RenderPacer()
        assertTrue(p.shouldRender(1_000L))
        // the decoder caught up: four frames handed back within a few ms
        assertFalse(p.shouldRender(1_003L))
        assertFalse(p.shouldRender(1_006L))
        assertFalse(p.shouldRender(1_010L))
        assertTrue(p.shouldRender(1_000L + RenderPacer.MIN_GAP_MS))
    }

    @Test
    fun `the first frame is always shown`() {
        assertTrue(RenderPacer().shouldRender(0L))
    }
}
