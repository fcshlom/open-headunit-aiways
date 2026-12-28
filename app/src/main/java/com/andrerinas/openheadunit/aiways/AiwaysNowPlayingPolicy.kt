package com.andrerinas.openheadunit.aiways

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

/** When [AiwaysNowPlaying] tells the launcher what plays, and how large the cover goes along. No Android, for the tests. */
internal object AiwaysNowPlayingPolicy {
    /** While playing, the launcher hears at least this often (its page goes after 15 s without). */
    const val HEARTBEAT_MS = 5_000L
    /** The driver's display panel is 270 px wide: a larger cover would only be scaled down again there. */
    const val ART_MAX_PX = 256
    /** The phone reports whole seconds: only a difference above this is a jump in the song. */
    private const val SEEK_MS = 3_000L

    /** What one broadcast said, and when (elapsedRealtime). */
    data class Sent(
        val track: String,
        val artHash: Int,
        val playing: Boolean,
        /** -1 = unknown. */
        val positionMs: Long,
        val positionAt: Long,
        val sentAt: Long
    )

    /** Whether [now] has to go out, after [before] (null = nothing sent in this session). */
    fun due(before: Sent?, now: Sent): Boolean {
        if (before == null) return true
        if (before.track != now.track || before.artHash != now.artHash || before.playing != now.playing) return true
        if (now.playing && now.sentAt - before.sentAt >= HEARTBEAT_MS) return true
        if (now.positionMs < 0) return false
        if (before.positionMs < 0) return true
        // where the launcher believes the song is, from the last broadcast
        val expected = before.positionMs + if (before.playing) now.positionAt - before.positionAt else 0L
        return abs(now.positionMs - expected) > SEEK_MS
    }

    /** The power of two to decode a [w] x [h] cover with, so it is still at least [ART_MAX_PX] on its longer side. */
    fun sampleSize(w: Int, h: Int): Int {
        var sample = 1
        while (max(w, h) / (sample * 2) >= ART_MAX_PX) sample *= 2
        return sample
    }

    /** [w] x [h] scaled down to at most [ART_MAX_PX] on the longer side, in proportion; never scaled up. */
    fun fit(w: Int, h: Int): Pair<Int, Int> {
        val longer = max(w, h)
        if (longer <= ART_MAX_PX) return Pair(w, h)
        val scale = ART_MAX_PX / longer.toDouble()
        return Pair(max(1, (w * scale).roundToInt()), max(1, (h * scale).roundToInt()))
    }
}
