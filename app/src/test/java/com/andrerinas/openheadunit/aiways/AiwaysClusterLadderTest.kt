package com.andrerinas.openheadunit.aiways

import com.andrerinas.openheadunit.aiways.AiwaysClusterLadder.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiwaysClusterLadderTest {

    private val v = 20

    @Test
    fun `a fresh version starts on the safe rung`() {
        assertEquals(0, AiwaysClusterLadder.rungToAnnounce(State(v, 0, 0)))
    }

    @Test
    fun `once the safe rung streamed, the fitted one is tried`() {
        val s = AiwaysClusterLadder.withStreamed(State(v, 0, 0), 0)
        assertEquals(1, AiwaysClusterLadder.rungToAnnounce(s))
    }

    @Test
    fun `a strike on the fitted rung goes back to the safe one`() {
        val s = AiwaysClusterLadder.withFailed(AiwaysClusterLadder.withStreamed(State(v, 0, 0), 0), 1)
        assertEquals(0, AiwaysClusterLadder.rungToAnnounce(s))
    }

    @Test
    fun `a strike on the safe rung stops the test`() {
        assertEquals(-1, AiwaysClusterLadder.rungToAnnounce(AiwaysClusterLadder.withFailed(State(v, 0, 0), 0)))
        val streamedThenFailed = AiwaysClusterLadder.withFailed(AiwaysClusterLadder.withStreamed(State(v, 0, 0), 0), 0)
        assertEquals(-1, AiwaysClusterLadder.rungToAnnounce(streamedThenFailed))
    }

    @Test
    fun `strikes are kept for one app version only, the proof that a rung streamed is kept`() {
        val struck = State(v, failed = 1, streamed = 1, misses = 2)
        assertEquals(struck, AiwaysClusterLadder.forVersion(struck, v))
        assertEquals(State(v + 1, 0, 1), AiwaysClusterLadder.forVersion(struck, v + 1))
    }

    @Test
    fun `the proof is dropped when the rungs changed`() {
        val other = State(v, failed = 2, streamed = 3, ladder = AiwaysClusterLadder.LADDER_ID + 1)
        assertEquals(State(v, 0, 0), AiwaysClusterLadder.forVersion(other, v))
        assertEquals(State(v + 1, 0, 0), AiwaysClusterLadder.forVersion(other, v + 1))
    }

    @Test
    fun `30 November - two link drops right after connecting leave a proven rung on`() {
        // aiways.26 that morning: both rungs streamed
        var s = State(v, failed = 0, streamed = 3)
        assertEquals(1, AiwaysClusterLadder.rungToAnnounce(s))
        // 10:14:01 the USB link drops 1 s after discovery, 0 cluster frames; 10:14:06 again, 2 s after
        for (i in 1..2) {
            assertNotNull(AiwaysClusterLadder.strikeReason("link_lost", false, i * 1_000L, -1L, 0L))
            assertTrue(AiwaysClusterLadder.isEarlyEnd(i * 1_000L, 0L))
            s = AiwaysClusterLadder.afterStrike(s, 1, early = true)
            assertEquals(1, AiwaysClusterLadder.rungToAnnounce(s))
        }
        assertEquals(2, s.misses)
        // the next connection holds and streams
        s = AiwaysClusterLadder.withStreamed(s, 1)
        assertEquals(0, s.misses)
        assertEquals(1, AiwaysClusterLadder.rungToAnnounce(s))
    }

    @Test
    fun `a proven rung that keeps ending early is struck in the end`() {
        var s = State(v, failed = 0, streamed = 3)
        repeat(AiwaysClusterLadder.FORGIVEN_IN_A_ROW) {
            s = AiwaysClusterLadder.afterStrike(s, 1, early = true)
            assertFalse(s.failed(1))
        }
        s = AiwaysClusterLadder.afterStrike(s, 1, early = true)
        assertTrue(s.failed(1))
        assertEquals(0, s.misses)
        assertEquals(0, AiwaysClusterLadder.rungToAnnounce(s))
    }

    @Test
    fun `a session that holds starts the count again`() {
        var s = AiwaysClusterLadder.afterStrike(State(v, 0, 3), 1, early = true)
        s = AiwaysClusterLadder.afterStrike(s, 1, early = true)
        s = AiwaysClusterLadder.afterCleanEnd(s)
        assertEquals(State(v, 0, 3), s)
    }

    @Test
    fun `an unproven rung and a phone that leaves right after START are struck at once`() {
        val fresh = AiwaysClusterLadder.afterStrike(State(v, 0, 0), 0, early = true)
        assertTrue(fresh.failed(0))
        val proven = AiwaysClusterLadder.afterStrike(State(v, 0, 3), 1, early = false)
        assertTrue(proven.failed(1))
    }

    @Test
    fun `the fitted rung draws into the panel's 270 x 480`() {
        val fit = AiwaysClusterLadder.RUNGS[1]
        assertEquals(270, fit.contentWidth)
        assertEquals(480, fit.contentHeight)
        val safe = AiwaysClusterLadder.RUNGS[0]
        assertEquals(1280, safe.contentWidth)
        assertEquals(720, safe.contentHeight)
    }

    @Test
    fun `an early end before the phone streamed counts as a strike`() {
        assertNotNull(AiwaysClusterLadder.strikeReason("link_lost", false, 5_000L, -1L, 0L))
        assertNotNull(AiwaysClusterLadder.strikeReason("phone_left", false, 119_000L, -1L, 3L))
        assertNotNull(AiwaysClusterLadder.strikeReason("peer_silent", false, 1_000L, -1L, 0L))
    }

    @Test
    fun `an early end after the frames flowed is the link's, not a strike (27 November, USB dropped)`() {
        assertNull(AiwaysClusterLadder.strikeReason("link_lost", false, 4_000L, 2_000L, 33L))
        assertNull(AiwaysClusterLadder.strikeReason("link_lost", false, 60_000L, 58_000L, 1_700L))
    }

    @Test
    fun `the phone ending the session right after the cluster stream started counts, even late`() {
        assertNotNull(AiwaysClusterLadder.strikeReason("phone_left", false, 900_000L, 2_000L, 5_000L))
        assertNull(AiwaysClusterLadder.strikeReason("link_lost", false, 900_000L, 2_000L, 5_000L))
        assertNull(AiwaysClusterLadder.strikeReason("phone_left", false, 900_000L, 31_000L, 5_000L))
        assertNull(AiwaysClusterLadder.strikeReason("phone_left", false, 900_000L, -1L, 5_000L))
    }

    @Test
    fun `the driver leaving Android Auto or the car going off is no strike`() {
        assertNull(AiwaysClusterLadder.strikeReason("user_exit", false, 5_000L, 1_000L, 0L))
        assertNull(AiwaysClusterLadder.strikeReason("settings_restart", false, 5_000L, 1_000L, 0L))
        assertNull(AiwaysClusterLadder.strikeReason("phone_left", true, 5_000L, 1_000L, 0L))
    }
}
