package com.andrerinas.openheadunit.aiways

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiwaysNowPlayingPolicyTest {

    private val first = AiwaysNowPlayingPolicy.Sent(
        track = "song", artHash = 7, playing = true, positionMs = 10_000, positionAt = 100_000, sentAt = 100_000
    )

    /** [first] as the phone reports it [ms] later, still playing. */
    private fun later(ms: Long) = first.copy(positionMs = first.positionMs + ms, positionAt = first.positionAt + ms, sentAt = first.sentAt + ms)

    @Test
    fun `the first one of a session goes out`() {
        assertTrue(AiwaysNowPlayingPolicy.due(null, first))
    }

    @Test
    fun `the status every second is not passed on, only the heartbeat`() {
        for (s in 1L..4L) assertFalse("after $s s", AiwaysNowPlayingPolicy.due(first, later(s * 1000)))
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(AiwaysNowPlayingPolicy.HEARTBEAT_MS)))
    }

    @Test
    fun `a new track, its cover and a pause go out at once`() {
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(1000).copy(track = "next")))
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(1000).copy(artHash = 8)))
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(1000).copy(playing = false)))
    }

    @Test
    fun `a jump in the song goes out, the rounding to whole seconds does not`() {
        assertFalse(AiwaysNowPlayingPolicy.due(first, later(1000).copy(positionMs = 12_000)))
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(1000).copy(positionMs = 60_000)))
        assertTrue(AiwaysNowPlayingPolicy.due(first, later(1000).copy(positionMs = 0)))
    }

    @Test
    fun `a paused song is not repeated and its position stands still`() {
        val paused = first.copy(playing = false)
        assertFalse(AiwaysNowPlayingPolicy.due(paused, paused.copy(positionAt = 160_000, sentAt = 160_000)))
    }

    @Test
    fun `a player without a position still gets its heartbeat`() {
        val live = first.copy(positionMs = -1, positionAt = 0)
        assertFalse(AiwaysNowPlayingPolicy.due(live, live.copy(sentAt = 101_000)))
        assertTrue(AiwaysNowPlayingPolicy.due(live, live.copy(sentAt = 105_000)))
        // the position came: the launcher can draw its bar
        assertTrue(AiwaysNowPlayingPolicy.due(live, live.copy(positionMs = 1000, positionAt = 101_000, sentAt = 101_000)))
    }

    @Test
    fun `covers are scaled to the panel in proportion and never up`() {
        assertEquals(Pair(256, 256), AiwaysNowPlayingPolicy.fit(640, 640))
        assertEquals(Pair(256, 144), AiwaysNowPlayingPolicy.fit(1280, 720))
        assertEquals(Pair(120, 90), AiwaysNowPlayingPolicy.fit(120, 90))
        assertEquals(Pair(256, 1), AiwaysNowPlayingPolicy.fit(4000, 2))
    }

    @Test
    fun `a cover is decoded no smaller than it is shown`() {
        assertEquals(1, AiwaysNowPlayingPolicy.sampleSize(300, 300))
        assertEquals(2, AiwaysNowPlayingPolicy.sampleSize(640, 640))
        assertEquals(4, AiwaysNowPlayingPolicy.sampleSize(1280, 720))
        assertEquals(1, AiwaysNowPlayingPolicy.sampleSize(120, 90))
    }
}
